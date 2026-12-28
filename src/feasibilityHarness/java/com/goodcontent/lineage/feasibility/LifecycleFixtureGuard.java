package com.goodcontent.lineage.feasibility;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** A destructive lifecycle fixture may only use an explicitly provisioned disposable server root. */
public final class LifecycleFixtureGuard {
    static final String CASE = "sequentialactualservicelifecycleandcommunalclaims";
    static final String ROOT_PROPERTY = "world_axioms.lifecycleFixtureRoot";
    private static final String MARKER = ".lineage-lifecycle-fixture";
    private static final String CONTAMINATED = ".lineage-lifecycle-contaminated";
    private LifecycleFixtureGuard() {}

    static void requireSelection() {
        if (!Boolean.getBoolean("world_axioms.nativeFixtures")
                || !"lifecycle".equals(System.getProperty("world_axioms.campaign"))
                || !CASE.equals(System.getProperty("world_axioms.test"))) {
            throw new IllegalArgumentException("Lifecycle fixture requires the native runner and the exact lifecycle case");
        }
    }

    public static Path requireDisposable(MinecraftServer server) throws IOException {
        requireSelection();
        return requireDisposable(server.getServerDirectory().toPath(), server.getWorldPath(LevelResource.ROOT),
                System.getProperty(ROOT_PROPERTY, ""));
    }

    static Path requireDisposable(Path server, Path world, String declaredRoot) throws IOException {
        if (declaredRoot.isBlank()) throw new IOException("Missing explicit disposable lifecycle root (" + ROOT_PROPERTY + ")");
        Path root = Path.of(declaredRoot).normalize();
        if (!root.isAbsolute() || root.getFileName() == null
                || !root.getFileName().toString().matches("lineage-lifecycle-[0-9a-f]{32}")
                || !root.equals(root.toRealPath()) || !root.equals(server.toRealPath())) {
            throw new IOException("The server is not the declared disposable lifecycle root");
        }
        Path expectedWorld = root.resolve("world");
        if (!expectedWorld.equals(world.toAbsolutePath().normalize()) || !expectedWorld.equals(world.toRealPath())) {
            throw new IOException("The lifecycle fixture must use the owned world directly below the disposable root");
        }
        try {
            Files.readAttributes(root.resolve(CONTAMINATED), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            throw new IOException("Lifecycle fixture is quarantined after a failed restoration; preserve this attempt");
        } catch (NoSuchFileException genuinelyAbsent) { }
        Path marker = root.resolve(MARKER);
        byte[] expected = ("world-axiom-lifecycle-v1\n" + root.getFileName() + "\n").getBytes(StandardCharsets.UTF_8);
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing disposable lifecycle marker");
        try (var input = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
            if (!Arrays.equals(expected, input.readNBytes(expected.length + 1))) throw new IOException("Disposable lifecycle marker does not match the attempt root");
        }
        for (String relative : new String[]{".lineage/control", "kubejs/config", "world/data/lineage", "world/playerdata",
                "world/stats", "world/advancements", "world-axiom-lifecycle-evidence", "axiom-native-results"}) {
            requireOwnedPath(root, root.resolve(relative));
        }
        return root;
    }

    public static void quarantine(Path root, String reason) throws IOException {
        Path marker = root.resolve(CONTAMINATED);
        requireOwnedPath(root, marker);
        try { Files.writeString(marker, reason + "\n", java.nio.file.StandardOpenOption.CREATE_NEW); }
        catch (java.nio.file.FileAlreadyExistsException priorFailure) { /* immutable quarantine evidence */ }
    }

    public static void requireOwnedPath(Path root, Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        if (!path.startsWith(root)) throw new IOException("Lifecycle fixture path is outside the attempt root: " + path);
        Path current = root;
        for (Path part : root.relativize(path)) {
            current = current.resolve(part);
            BasicFileAttributes attributes;
            try {
                attributes = Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException missing) {
                return;
            }
            if (attributes.isSymbolicLink()) throw new IOException("Lifecycle fixture path contains a symlink: " + current);
        }
    }
}
