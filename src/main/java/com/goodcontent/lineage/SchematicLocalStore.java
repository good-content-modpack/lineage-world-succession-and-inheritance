package com.goodcontent.lineage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class SchematicLocalStore {
    static final int MAX_LOCAL = 256;

    record Entry(String name, long size) {}

    private SchematicLocalStore() {}

    static List<Entry> list(Path gameDirectory) throws IOException {
        Path root = root(gameDirectory);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(root)) return List.of();
        List<Entry> result = new ArrayList<>();
        try (DirectoryStream<Path> paths = Files.newDirectoryStream(root)) {
            int scanned = 0;
            for (Path path : paths) {
                if (++scanned > SchematicLibrary.MAX_DIRECTORY_SCAN) throw new IllegalStateException(
                        "local schematic directory exceeds " + SchematicLibrary.MAX_DIRECTORY_SCAN + " entries");
                String name = path.getFileName().toString();
                if (!SchematicLibrary.safeFileName(name)
                        || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) continue;
                long size = Files.size(path);
                if (size < 2 || size > SchematicLibrary.MAX_BYTES) continue;
                if (result.size() >= MAX_LOCAL) throw new IllegalStateException(
                        "local schematic catalog exceeds " + MAX_LOCAL + " entries");
                result.add(new Entry(name, size));
            }
        }
        result.sort(Comparator.comparing(Entry::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Entry::name));
        return List.copyOf(result);
    }

    static byte[] read(Path gameDirectory, String name) throws IOException {
        if (!SchematicLibrary.safeFileName(name)) throw new IllegalArgumentException("unsafe local schematic filename");
        return readCandidate(gameDirectory, name);
    }

    static byte[] readCandidate(Path gameDirectory, String name) throws IOException {
        Path game = gameDirectory.toRealPath();
        Path root = root(game);
        Path leaf = game.getFileSystem().getPath(name);
        if (leaf.getNameCount() != 1 || leaf.isAbsolute() || name.equals(".") || name.equals("..")) {
            throw new IllegalArgumentException("local schematic path is not a filename");
        }
        BasicFileAttributes directory = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!directory.isDirectory()) throw new IllegalArgumentException("local schematic directory is unsafe");
        try (DirectoryStream<Path> paths = Files.newDirectoryStream(game)) {
            if (paths instanceof SecureDirectoryStream<Path> secure) {
                try (var schematics = secure.newDirectoryStream(root.getFileName(), LinkOption.NOFOLLOW_LINKS)) {
                    var attributes = schematics.getFileAttributeView(leaf, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
                    var before = attributes.readAttributes();
                    checkRegularSize(before);
                    byte[] data;
                    try (var channel = schematics.newByteChannel(leaf, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                        data = readExact(Channels.newInputStream(channel), before.size());
                    }
                    checkUnchanged(before, attributes.readAttributes());
                    return data;
                }
            }
        }
        // Providers without directory handles still reject aliased parents and refuse
        // the result when the verified parent or file changes around the bounded read.
        Path source = root.resolve(leaf);
        var before = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        checkRegularSize(before);
        checkUnchanged(directory, Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
        byte[] data;
        try (InputStream input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) { data = readExact(input, before.size()); }
        checkUnchanged(before, Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
        checkUnchanged(directory, Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
        return data;
    }

    private static void checkRegularSize(BasicFileAttributes attributes) {
        if (!attributes.isRegularFile()) throw new IllegalArgumentException("local schematic is not a regular file");
        if (attributes.size() < 2 || attributes.size() > SchematicLibrary.MAX_BYTES) {
            throw new IllegalArgumentException("local schematic is outside the size limit");
        }
    }

    private static void checkUnchanged(BasicFileAttributes before, BasicFileAttributes after) throws IOException {
        if (before.isDirectory() != after.isDirectory() || before.isRegularFile() != after.isRegularFile()
                || !Objects.equals(before.fileKey(), after.fileKey()) || before.size() != after.size()
                || !before.lastModifiedTime().equals(after.lastModifiedTime())) {
            throw new IOException("local schematic or its directory changed while reading");
        }
    }

    static byte[] readExact(InputStream input, long size) throws IOException {
        if (size < 2 || size > SchematicLibrary.MAX_BYTES) throw new IllegalArgumentException("local schematic is outside the size limit");
        byte[] data = input.readNBytes((int) size);
        if (data.length != size || input.read() != -1) throw new IOException("local schematic changed while reading");
        return data;
    }

    private static Path root(Path gameDirectory) {
        return gameDirectory.toAbsolutePath().normalize().resolve("schematics").normalize();
    }
}
