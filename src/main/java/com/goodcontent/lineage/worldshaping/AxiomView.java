package com.goodcontent.lineage.worldshaping;

import java.io.IOException;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;

/** Active world laws and the independent successor draft are explicitly different projections. */
public record AxiomView(long generation, long revision, boolean operator, boolean locked,
                        Set<String> selected, CompoundTag configuration, String error, String forecast,
                        Set<String> active, CompoundTag activeConfiguration,
                        long draftEpoch, long response, int menuId, boolean loaded, String discardToken) {
    public record Basis(long generation, long epoch, long revision) implements Comparable<Basis> {
        @Override public int compareTo(Basis other) {
            int ordering = Long.compare(generation, other.generation);
            if (ordering == 0) ordering = Long.compare(epoch, other.epoch);
            return ordering == 0 ? Long.compare(revision, other.revision) : ordering;
        }
    }
    public AxiomView {
        selected = Set.copyOf(selected); active = Set.copyOf(active);
        configuration = configuration.copy(); activeConfiguration = activeConfiguration.copy();
    }
    public AxiomView(long generation, long revision, boolean operator, boolean locked,
                     Set<String> selected, CompoundTag configuration, String error, String forecast,
                     Set<String> active, CompoundTag activeConfiguration) {
        this(generation, revision, operator, locked, selected, configuration, error, forecast,
                active, activeConfiguration, 0, 0, -1, true, "");
    }
    public AxiomView(long generation, long revision, boolean operator, boolean locked, Set<String> selected,
                     CompoundTag configuration, String error, String forecast) {
        this(generation, revision, operator, locked, selected, configuration, error, forecast, Set.of(), new CompoundTag());
    }
    static final String UNAVAILABLE = "World-law view unavailable; the last action may have applied. Refresh to verify before retrying.";

    @FunctionalInterface interface Loader { AxiomView get() throws IOException; }

    static AxiomView loadResponse(Loader load, Function<String, AxiomView> fallback) {
        try { return load.get(); }
        catch (IOException | RuntimeException failure) {
            String detail = failure.getMessage();
            return fallback.apply(detail == null || detail.isBlank() ? UNAVAILABLE
                    : UNAVAILABLE + " " + detail.substring(0, Math.min(detail.length(), 384)));
        }
    }

    public Basis basis() { return new Basis(generation, draftEpoch, revision); }
    AxiomView responding(long id, int menu, String errorMessage) {
        return new AxiomView(generation, revision, operator, locked, selected, configuration, errorMessage, forecast,
                active, activeConfiguration, draftEpoch, id, menu, loaded, discardToken);
    }
    @Override public CompoundTag configuration() { return configuration.copy(); }
    @Override public CompoundTag activeConfiguration() { return activeConfiguration.copy(); }
    public int budget() { return AxiomCatalog.budget(generation); }
}
