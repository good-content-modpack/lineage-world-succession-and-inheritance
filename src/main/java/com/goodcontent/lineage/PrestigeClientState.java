package com.goodcontent.lineage;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class PrestigeClientState {
    private static PrestigeNetwork.StatePacket state;
    private static int revision;
    private static int syncSaved;
    private static int syncPresent;
    private static int syncFailed;
    private static SchematicDownloadSession downloads;
    private static java.lang.ref.WeakReference<Connection> retired = new java.lang.ref.WeakReference<>(null);
    private static boolean manifestSeen;
    private static Future<?> manifestCheck;
    private static final ThreadPoolExecutor MANIFEST_IO = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1), job -> {
                Thread thread = new Thread(job, "lineage-schematic-manifest");
                thread.setDaemon(true);
                return thread;
            });

    private PrestigeClientState() {}
    public static PrestigeNetwork.StatePacket state() { return state; }
    public static int revision() { return revision; }

    static void accept(Connection source, PrestigeNetwork.StatePacket next) {
        if (source == null || source != activeConnection()
                || !(Minecraft.getInstance().screen instanceof WorldCondenserScreen screen) || !screen.acceptsState(next)) return;
        state = next; revision++;
    }
    public static void clear() { state = null; revision++; }

    static void disconnect(Connection source) {
        retired = new java.lang.ref.WeakReference<>(source);
        if (downloads == null || downloads.belongsTo(source)) {
            clear();
            resetDownloads();
        }
    }

    private static void resetDownloads() {
        downloads = null;
        manifestSeen = false;
        if (manifestCheck != null) {
            manifestCheck.cancel(true);
            manifestCheck = null;
            MANIFEST_IO.purge();
        }
        syncSaved = syncPresent = syncFailed = 0;
    }

    private static Connection activeConnection() {
        var listener = Minecraft.getInstance().getConnection();
        Connection current = listener == null ? null : listener.getConnection();
        return current == null || current == retired.get() || !current.isConnected() ? null : current;
    }

    private static SchematicDownloadSession session(Connection source) {
        if (source == null || source != activeConnection()) return null;
        if (downloads == null || !downloads.belongsTo(source)) {
            resetDownloads();
            downloads = new SchematicDownloadSession(source);
        }
        return downloads;
    }

    static void requestDownload(BlockPos pos, PrestigeNetwork.ClientEntry entry) {
        var session = session(activeConnection());
        if (session == null) return;
        long token = session.register(List.of(entry), false, System.nanoTime());
        if (token > 0) PrestigeNetwork.requestDownload(token, pos, entry.id());
    }

    static void saveDownload(Connection source, PrestigeNetwork.DownloadPacket packet) {
        if (source != activeConnection() || downloads == null || !downloads.accept(source, packet.token(),
                packet.automatic(), packet.ordinal(), packet.total(), packet.author(), packet.name(), packet.sha256(),
                packet.data().length, System.nanoTime())) return;
        Minecraft minecraft = Minecraft.getInstance();
        try {
            if (packet.data().length == 0) throw new IOException("server could not read the published schematic");
            var result = SchematicDownloadStore.save(FMLPaths.GAMEDIR.get(), packet.author(), packet.name(), packet.sha256(), packet.data());
            if (packet.automatic()) {
                if (result.status() == SchematicDownloadStore.Status.SAVED) syncSaved++; else syncPresent++;
            } else if (minecraft.player != null) minecraft.player.displayClientMessage(
                    Component.literal((result.status() == SchematicDownloadStore.Status.SAVED ? "Downloaded" : "Already have")
                            + " lineage schematic " + result.path().getFileName()), false);
        } catch (Exception error) {
            if (packet.automatic()) syncFailed++;
            else if (minecraft.player != null) minecraft.player.displayClientMessage(
                    Component.literal("Schematic download failed: " + error.getMessage()), false);
        }
        if (packet.automatic() && packet.ordinal() == packet.total()) {
            if (minecraft.player != null) minecraft.player.displayClientMessage(Component.literal("Lineage schematics synced: " + syncSaved + " added, "
                    + syncPresent + " already present" + (syncFailed == 0 ? "." : ", " + syncFailed + " failed.")), false);
            syncSaved = syncPresent = syncFailed = 0;
        }
    }

    static void acceptManifest(Connection source, List<PrestigeNetwork.ClientEntry> entries) {
        var active = session(source);
        if (active == null || manifestSeen || entries.isEmpty()) return;
        manifestSeen = true;
        Path game = FMLPaths.GAMEDIR.get();
        List<PrestigeNetwork.ClientEntry> offered = List.copyOf(entries);
        manifestCheck = MANIFEST_IO.submit(() -> {
            List<PrestigeNetwork.ClientEntry> missing = new ArrayList<>();
            for (var entry : offered) {
                if (Thread.currentThread().isInterrupted()) return;
                if (!SchematicDownloadStore.contains(game, entry.author(), entry.name(), entry.sha256())) missing.add(entry);
            }
            Minecraft.getInstance().execute(() -> {
                if (downloads != active || source != activeConnection()) return;
                manifestCheck = null;
                long token = active.register(missing, true, System.nanoTime());
                if (token > 0) PrestigeNetwork.requestAutomaticSync(token, missing.stream().map(PrestigeNetwork.ClientEntry::id).toList());
            });
        });
    }
}
