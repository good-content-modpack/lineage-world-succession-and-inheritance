package com.goodcontent.lineage.worldshaping;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.saveddata.SavedData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AxiomSavedDataScopeTest {
    @Test void ordinaryAtomicSaveDoesNotRequireDirectoryReadButReceiptScopeDoes(@TempDir Path root) throws Exception {
        SharedConstants.tryDetectVersion();
        Path directory = Files.createDirectory(root.resolve("data"));
        Path target = directory.resolve("state.dat");
        var payload = new SavedData() {
            public CompoundTag save(CompoundTag tag) { tag.putString("saved", "ordinary"); return tag; }
        };
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(directory).supportsFileAttributeView("posix"));
        Set<PosixFilePermission> old = Files.getPosixFilePermissions(directory);
        try {
            Files.setPosixFilePermissions(directory, Set.of(PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
            assertFalse(Files.isReadable(directory));
            payload.setDirty();
            assertThrows(IOException.class, () -> AxiomSavedDataWriter.withReceiptDurability(directory,
                    () -> fail("strict receipt work must be rejected before changing native state")));
            assertFalse(Files.exists(target));
            assertTrue(payload.isDirty());
            AxiomSavedDataWriter.writeScoped(payload, target);
            assertFalse(payload.isDirty());
            assertEquals("ordinary", NbtIo.readCompressed(target.toFile()).getCompound("data").getString("saved"));
        } finally { Files.setPosixFilePermissions(directory, old); }
    }
}
