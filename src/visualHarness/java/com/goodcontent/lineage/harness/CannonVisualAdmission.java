package com.goodcontent.lineage.harness;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

final class CannonVisualAdmission {
    private CannonVisualAdmission() {}
    static boolean owns(Path server, Path world, String declared) throws IOException {
        if (declared == null || declared.isBlank()) return false;
        Path root = Path.of(declared);
        if (!root.isAbsolute() || !root.equals(root.normalize()) || !root.equals(root.toRealPath())
                || !root.equals(server.toRealPath())) return false;
        if (!world.toAbsolutePath().normalize().equals(root.resolve("world")) || !world.toRealPath().equals(root.resolve("world")))
            return false;
        Path marker = root.resolve(".lineage-cannon-visual-disposable");
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) return false;
        byte[] expected = ("lineage-cannon-visual-v1\n" + root + "\n").getBytes(StandardCharsets.UTF_8);
        try (var in = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
            return Arrays.equals(expected, in.readNBytes(expected.length + 1));
        }
    }
    static <T> T place(boolean owned, BooleanSupplier empty, BooleanSupplier create, Supplier<T> actual) {
        return owned && empty.getAsBoolean() && create.getAsBoolean() ? actual.get() : null;
    }
}
