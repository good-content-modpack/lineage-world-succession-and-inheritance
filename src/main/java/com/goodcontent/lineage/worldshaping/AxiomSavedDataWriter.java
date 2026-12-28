package com.goodcontent.lineage.worldshaping;

import com.goodcontent.lineage.DurableControlFile;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.saveddata.SavedData;

/** Ordinary public writer API, outside the Mixin package; interception retains its exact owner guards. */
public final class AxiomSavedDataWriter {
    private static final ThreadLocal<Boolean> RECEIPT_SCOPE = new ThreadLocal<>();
    private AxiomSavedDataWriter() {}

    @FunctionalInterface
    interface ReceiptWork { void run() throws IOException; }

    static void withReceiptDurability(Path dataDirectory, ReceiptWork work) throws IOException {
        // Reject filesystems lacking a receipt-grade barrier before any effect changes native state.
        DurableControlFile.requireDirectoryBarrier(dataDirectory);
        Boolean previous = RECEIPT_SCOPE.get();
        RECEIPT_SCOPE.set(Boolean.TRUE);
        try { work.run(); }
        finally {
            if (previous == null) RECEIPT_SCOPE.remove(); else RECEIPT_SCOPE.set(previous);
        }
    }

    static void recoverNativeSave(RuntimeException primary, BooleanSupplier retry) {
        try {
            if (!retry.getAsBoolean()) primary.addSuppressed(new IllegalStateException("World-law recovery save did not complete"));
        } catch (RuntimeException recovery) {
            if (recovery != primary) primary.addSuppressed(recovery);
        }
    }

    public static void writeScoped(SavedData data, Path file) { write(data, file, Boolean.TRUE.equals(RECEIPT_SCOPE.get())); }

    public static void write(SavedData data, Path file) { write(data, file, true); }

    private static void write(SavedData data, Path file, boolean receipt) {
        if (!data.isDirty()) return;
        try {
            CompoundTag root = new CompoundTag();
            root.put("data", data.save(new CompoundTag()));
            // This is exactly the version helper called by the pinned vanilla SavedData.save(File).
            NbtUtils.addCurrentDataVersion(root);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(root, bytes);
            if (receipt) AxiomContracts.atomic(file, bytes.toByteArray());
            else DurableControlFile.replaceOrdinarySave(file, bytes.toByteArray());
            // For receipts this is only reached after the file AND its parent directory are forced.
            data.setDirty(false);
        } catch (IOException failure) {
            throw new UncheckedIOException("Atomic world-law SavedData save failed: " + file, failure);
        } catch (RuntimeException failure) {
            // No fallback to vanilla's direct/truncating write, and no dirty-bit clearing on failure.
            throw new UncheckedIOException("Atomic world-law SavedData encoding/save failed: " + file, new IOException(failure));
        }
    }
}
