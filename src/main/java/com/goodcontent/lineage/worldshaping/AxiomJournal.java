package com.goodcontent.lineage.worldshaping;

import com.goodcontent.lineage.DurableControlFile;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** Write-ahead, generation-bound effect receipts. Never treat a prepared effect as completed. */
public final class AxiomJournal {
    public record Receipt(String state, String actor, String dimension, BlockPos anchor) {}
    private final Path path;
    private final String transaction, digest;
    private final Map<String, Receipt> receipts = new TreeMap<>();
    private boolean needsReopen;
    private AxiomJournal(Path path, String transaction, String digest) { this.path = path; this.transaction = transaction; this.digest = digest; }
    public static AxiomJournal open(MinecraftServer server) throws IOException {
        AxiomContracts.Build build = WorldAxiomService.active(server).orElseThrow(() -> new IllegalStateException("No active world laws"));
        return open(server.getWorldPath(LevelResource.ROOT).resolve("data/lineage/world-axiom-journal-v1.json"), build);
    }

    static AxiomJournal open(Path path, AxiomContracts.Build build) throws IOException {
        AxiomJournal journal = new AxiomJournal(path, build.transaction(), AxiomContracts.digest(build));
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            return journal;
        }
        if (!attributes.isRegularFile()) throw new IOException("World-law application journal is not a regular file");
        byte[] bytes;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(AxiomContracts.MAX_BYTES + 1);
        }
        if (bytes.length > AxiomContracts.MAX_BYTES) throw new IOException("Oversized world-law application journal");
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            JsonObject root = AxiomContracts.strictJson(json).getAsJsonObject();
            if (!root.keySet().equals(Set.of("schema", "transaction", "build_sha256", "receipts"))
                || !stringField(root, "schema").equals("world_axiom_journal_v1")
                || !stringField(root, "transaction").equals(journal.transaction)
                || !stringField(root, "build_sha256").equals(journal.digest)) throw new IOException("World-law journal identity mismatch");
            for (var entry : root.getAsJsonObject("receipts").entrySet()) {
                String id = entry.getKey();
                if (!id.equals("world") && (!AxiomCatalog.inheritance().contains(id) || !build.selected().contains(id))) throw new IOException("Unexpected world-law receipt");
                JsonObject tag = entry.getValue().getAsJsonObject();
                if (!tag.keySet().equals(Set.of("state", "actor", "dimension", "x", "y", "z"))) throw new IOException("Invalid world-law receipt fields");
                String state = stringField(tag, "state"), actor = stringField(tag, "actor"), dimension = stringField(tag, "dimension");
                if (!Set.of("prepared", "applied", "released").contains(state)) throw new IOException("Unknown world-law receipt state");
                if (id.equals("world") ? !actor.isEmpty() : !java.util.UUID.fromString(actor).toString().equals(actor)) {
                    throw new IOException("Unexpected actor for world-law receipt " + id);
                }
                var dimensionId = net.minecraft.resources.ResourceLocation.tryParse(dimension);
                if (dimensionId == null || dimensionId.getPath().isEmpty() || !dimensionId.toString().equals(dimension)) {
                    throw new IOException("Invalid receipt dimension");
                }
                BlockPos anchor = new BlockPos(intField(tag, "x"), intField(tag, "y"), intField(tag, "z"));
                if (Math.abs((long) anchor.getX()) > 30_000_000 || Math.abs((long) anchor.getZ()) > 30_000_000 || Math.abs((long) anchor.getY()) > 4096) throw new IOException("Receipt anchor outside bounds");
                journal.receipts.put(id, new Receipt(state, actor, dimension, anchor));
            }
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException malformed) {
            throw new IOException("Invalid world-law application journal", malformed);
        }
        // A prior call may have installed visible bytes and failed its directory barrier.
        // Confirm these exact validated bytes before a reopened receipt can authorize replay.
        DurableControlFile.confirm(path, bytes);
        return journal;
    }

    private static String stringField(JsonObject object, String field) throws IOException {
        var value = object.get(field);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IOException("Invalid world-law journal string: " + field);
        return value.getAsString();
    }

    private static int intField(JsonObject object, String field) throws IOException {
        var value = object.get(field);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IOException("Invalid world-law journal coordinate: " + field);
        return Integer.parseInt(value.getAsString());
    }
    public Map<String, Receipt> receipts() { return Map.copyOf(receipts); }
    public Receipt receipt(String id) { return receipts.get(id); }
    public boolean completed(String id) { return receipts.containsKey(id) && !receipts.get(id).state().equals("prepared"); }
    public Receipt prepare(String id, String actor, String dimension, BlockPos anchor) throws IOException {
        requireWritable();
        Receipt existing = receipts.get(id);
        if (existing != null) return existing;
        Receipt value = new Receipt("prepared", actor, dimension, anchor.immutable());
        persist(id, value);
        return value;
    }
    public void complete(String id) throws IOException { transition(id, "applied"); }
    public void released(String id) throws IOException { transition(id, "released"); }
    private void transition(String id, String state) throws IOException {
        requireWritable();
        Receipt old = receipts.get(id); if (old == null) throw new IllegalStateException("Effect has no durable prepare record");
        if (old.state().equals("released")) return;
        persist(id, new Receipt(state, old.actor(), old.dimension(), old.anchor()));
    }
    private void requireWritable() throws IOException {
        if (needsReopen) throw new IOException("Reopen the world-law journal to confirm the installed receipt before updating it");
    }
    private void persist(String id, Receipt receipt) throws IOException {
        var proposed = new TreeMap<>(receipts);
        proposed.put(id, receipt);
        try { save(proposed); }
        catch (DurableControlFile.DurabilityUnconfirmed failure) {
            needsReopen = true;
            throw failure;
        }
        receipts.put(id, receipt);
    }
    private void save(Map<String, Receipt> proposed) throws IOException {
        JsonObject root = new JsonObject(); root.addProperty("schema", "world_axiom_journal_v1");
        root.addProperty("transaction", transaction); root.addProperty("build_sha256", digest);
        JsonObject entries = new JsonObject();
        proposed.forEach((id, value) -> {
            JsonObject tag = new JsonObject(); tag.addProperty("state", value.state()); tag.addProperty("actor", value.actor()); tag.addProperty("dimension", value.dimension());
            tag.addProperty("x", value.anchor().getX()); tag.addProperty("y", value.anchor().getY()); tag.addProperty("z", value.anchor().getZ()); entries.add(id, tag);
        });
        root.add("receipts", entries);
        AxiomContracts.atomic(path, (new GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
