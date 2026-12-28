package com.goodcontent.lineage;

import org.junit.jupiter.api.Assumptions;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** A permission-limited provider may disable symlink-specific fixtures, not ordinary assertions. */
final class FixtureLinks {
    private FixtureLinks() {}

    static Path create(Path link, Path target) throws IOException {
        try { return Files.createSymbolicLink(link, target); }
        catch (UnsupportedOperationException | AccessDeniedException unavailable) {
            return Assumptions.abort("Cannot create symbolic links in the fixture: " + unavailable);
        } catch (FileSystemException unavailable) {
            String reason = String.valueOf(unavailable.getReason()).toLowerCase(Locale.ROOT);
            if (System.getProperty("os.name", "").startsWith("Windows") && reason.contains("privilege")) {
                return Assumptions.abort("Windows symbolic-link privilege unavailable: " + unavailable);
            }
            throw unavailable;
        }
    }
}
