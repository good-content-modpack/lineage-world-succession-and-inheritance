package com.goodcontent.lineage.worldshaping.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WorldPolicyAuthorityTest {
    @TempDir Path world;

    @Test void unreadableOrUnownedNativeReceiptIsNeverReplaced() throws Exception {
        SharedConstants.tryDetectVersion();
        Path data = Files.createDirectory(world.resolve("data"));
        Path path = data.resolve(WorldPolicyData.KEY + ".dat");
        var envelope = new CompoundTag();
        envelope.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        var store = new CompoundTag();
        store.putInt("version", 1);
        var journal = new CompoundTag();
        journal.putBoolean("turning_year", true);
        journal.putInt("seasonOriginal", 500);
        store.put("journal", journal);
        envelope.put("data", store);
        for (int sample = 0; sample < 3; sample++) {
            if (sample == 1) journal.putInt("transaction", 1);
            if (sample == 2) {
                journal.putString("transaction", "tx-future");
                store.putInt("version", 99);
            }
            NbtIo.writeCompressed(envelope, path.toFile());
            byte[] original = Files.readAllBytes(path);
            var storage = new DimensionDataStorage(data.toFile(), DataFixers.getDataFixer());
            assertThrows(IOException.class, () -> WorldPolicyData.get(storage, world, true));
            assertThrows(IOException.class, () -> WorldPolicyData.get(storage, world, false));
            storage.save();
            assertArrayEquals(original, Files.readAllBytes(path));
        }
    }

    @Test void onlyAControlledNewSuccessorCanInitializeAbsentPolicyData() throws Exception {
        SharedConstants.tryDetectVersion();
        Path data = Files.createDirectory(world.resolve("data"));
        var storage = new DimensionDataStorage(data.toFile(), DataFixers.getDataFixer());
        assertThrows(IOException.class, () -> WorldPolicyData.get(storage, world, false));
        storage.save();
        assertFalse(Files.exists(data.resolve(WorldPolicyData.KEY + ".dat")));
        WorldPolicyData.get(storage, world, true).entry("tx-approved").putBoolean("turning_year", true);
        storage.save();
        var reopened = new DimensionDataStorage(data.toFile(), DataFixers.getDataFixer());
        assertTrue(WorldPolicyData.get(reopened, world, false).entry("tx-approved").getBoolean("turning_year"));
        assertThrows(IllegalStateException.class, () -> WorldPolicyData.get(reopened, world, false).entry("tx-other"));
    }
}
