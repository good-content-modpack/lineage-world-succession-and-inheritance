package com.goodcontent.lineage.feasibility;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import cpw.mods.modlauncher.api.INameMappingService;
import net.minecraft.server.players.GameProfileCache;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Pinned vanilla cache access confined to the disposable native lifecycle fixture. */
public final class FixtureProfileCache {
    private final GameProfileCache cache;
    private final Map<?, ?> byName, byId;
    private final Path file;

    public FixtureProfileCache(GameProfileCache cache, Path expectedFile) throws IOException {
        this(cache, expectedFile, name -> ObfuscationReflectionHelper.remapName(INameMappingService.Domain.FIELD, name));
    }

    FixtureProfileCache(GameProfileCache cache, Path expectedFile, UnaryOperator<String> remap) throws IOException {
        this.cache = cache;
        try {
            byName = (Map<?, ?>) field(cache, remap, "f_10966_", "profilesByName");
            byId = (Map<?, ?>) field(cache, remap, "f_10967_", "profilesByUUID");
            file = ((File) field(cache, remap, "f_10970_", "file")).toPath().toAbsolutePath().normalize();
        } catch (ReflectiveOperationException e) {
            throw new IOException("Cannot isolate the pinned native profile cache", e);
        }
        if (!file.equals(expectedFile.toAbsolutePath().normalize())) throw new IOException("Unexpected native profile cache path: " + file);
    }

    private static Object field(GameProfileCache cache, UnaryOperator<String> remap, String srg, String official)
            throws ReflectiveOperationException {
        java.lang.reflect.Field field;
        try { field = GameProfileCache.class.getDeclaredField(remap.apply(srg)); }
        catch (NoSuchFieldException unmapped) { field = GameProfileCache.class.getDeclaredField(official); }
        field.setAccessible(true);
        return field.get(cache);
    }

    public void requireAbsent(GameProfile profile) throws IOException {
        if (byId.containsKey(profile.getId()) || byName.containsKey(name(profile)))
            throw new IOException("Native fixture profile collides with an existing cache entry: " + profile.getName());
    }

    public void forgetOwned(GameProfile profile) throws IOException {
        UUID id = profile.getId();
        String name = name(profile);
        Object entry = byId.get(id);
        if (entry == null && !byName.containsKey(name)) return; // admission may have failed before cache insertion
        if (entry == null || byName.get(name) != entry || cache.get(id).orElse(null) != profile)
            throw new IOException("Cannot prove exact native fixture profile ownership: " + profile.getName());
        if (!byName.remove(name, entry) || !byId.remove(id, entry))
            throw new IOException("Native profile indexes changed during restoration: " + profile.getName());
        requireAbsent(profile);
    }

    public void verifyNotRepublished(Path disposableRoot, Collection<GameProfile> profiles) throws IOException {
        if (profiles.isEmpty()) return;
        LifecycleFixtureGuard.requireOwnedPath(disposableRoot, file);
        if (Files.exists(file) && !Files.isRegularFile(file)) throw new IOException("Native profile cache is not a regular file");
        // Remove the old bytes first so a swallowed save failure cannot be mistaken for a clean fresh save.
        // The caller has already retained the original cache bytes in its fixture restoration ledger.
        Files.deleteIfExists(file);
        cache.save();
        try (var reader = Files.newBufferedReader(file)) {
            for (var entry : JsonParser.parseReader(reader).getAsJsonArray()) {
                var row = entry.getAsJsonObject();
                for (GameProfile profile : profiles) {
                    if (row.get("uuid").getAsString().equalsIgnoreCase(profile.getId().toString())
                            || row.get("name").getAsString().equalsIgnoreCase(profile.getName()))
                        throw new IOException("Native cache save reintroduced fixture profile: " + profile.getName());
                }
            }
        }
        for (GameProfile profile : profiles) requireAbsent(profile);
    }

    private static String name(GameProfile profile) { return profile.getName().toLowerCase(Locale.ROOT); }
}
