package com.goodcontent.lineage.harness;

import com.simibubi.create.content.schematics.cannon.SchematicannonScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.nio.file.Files;
import java.nio.file.Path;

public final class VisualHarnessScreenshot {
    private static final VisualCaptureQueue QUEUE = new VisualCaptureQueue();
    private static boolean installed;

    private VisualHarnessScreenshot() {}

    static void request(String name) {
        if (!QUEUE.offer(name)) {
            String message = VisualCaptureQueue.validName(name) ? "WLM_VISUAL capture refused (busy or duplicate): " + name
                    : "WLM_VISUAL capture refused: invalid name";
            System.err.println(message);
            var player = Minecraft.getInstance().player;
            if (player != null) player.sendSystemMessage(net.minecraft.network.chat.Component.literal(message));
            return;
        }
        System.out.println("WLM_VISUAL client queued capture request: " + name);
        if (!installed) {
            MinecraftForge.EVENT_BUS.register(VisualHarnessScreenshot.class);
            installed = true;
        }
    }

    @SubscribeEvent
    public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) { QUEUE.clearPending(); }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.getInstance();
        String fileName = QUEUE.tick(minecraft.screen instanceof SchematicannonScreen);
        if (fileName == null) return;
        Path output = minecraft.gameDirectory.toPath().resolve("screenshots").resolve(fileName);
        if (Files.exists(output, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            QUEUE.done(fileName);
            System.err.println("WLM_VISUAL capture refused: output already exists " + fileName);
            return;
        }
        try {
            Screenshot.grab(minecraft.gameDirectory, fileName, minecraft.getMainRenderTarget(), message -> minecraft.execute(() -> {
                QUEUE.done(fileName);
                if (!Files.isRegularFile(output)) throw new IllegalStateException("WLM visual screenshot failed: " + message.getString());
                System.out.println("WLM_VISUAL captured " + output.toAbsolutePath());
            }));
        } catch (RuntimeException | Error failure) {
            QUEUE.done(fileName);
            throw failure;
        }
    }
}
