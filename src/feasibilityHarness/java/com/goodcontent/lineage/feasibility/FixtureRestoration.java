package com.goodcontent.lineage.feasibility;

import java.io.IOException;

/** Collect cleanup failures without skipping unrelated owned restoration steps. */
public final class FixtureRestoration {
    @FunctionalInterface public interface Action { void run() throws Exception; }
    private IOException failure;

    public void attempt(String operation, Action action) {
        try { action.run(); }
        catch (Exception | AssertionError | LinkageError error) {
            if (failure == null) failure = new IOException("Native fixture restoration failed");
            failure.addSuppressed(new IOException(operation, error));
        }
    }

    public boolean clean() { return failure == null; }
    public IOException failure() { return failure; }
    public void requireClean() throws IOException { if (failure != null) throw failure; }

    /** Register ownership as it is acquired; try-with-resources preserves an original test failure. */
    public static final class Scope implements AutoCloseable {
        private record Step(String label, Action action) {}
        private final java.util.ArrayDeque<Step> steps = new java.util.ArrayDeque<>();
        public void defer(String label, Action action) { steps.addFirst(new Step(label, action)); }
        @Override public void close() {
            var restoration = new FixtureRestoration();
            while (!steps.isEmpty()) {
                Step next = steps.removeFirst();
                restoration.attempt(next.label(), next.action());
            }
            if (!restoration.clean()) throw new java.io.UncheckedIOException(restoration.failure());
        }
    }
}
