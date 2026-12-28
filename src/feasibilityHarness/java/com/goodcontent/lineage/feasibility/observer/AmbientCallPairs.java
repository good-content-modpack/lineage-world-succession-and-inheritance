package com.goodcontent.lineage.feasibility.observer;

/** Scalar correlation only. A missing return cannot accumulate world context or consume another depth's slot. */
final class AmbientCallPairs {
    record Call(long id, long started) {}
    private final Call[][] stages = new Call[2][4];

    boolean head(int stage, int depth, long id, long started) {
        Call[] calls = stages[stage];
        if (depth < 1 || depth > calls.length) return false;
        java.util.Arrays.fill(calls, depth - 1, calls.length, null);
        calls[depth - 1] = new Call(id, started);
        return true;
    }

    Call returned(int stage, int depth) {
        Call[] calls = stages[stage];
        if (depth < 1 || depth > calls.length) return null;
        Call call = calls[depth - 1];
        java.util.Arrays.fill(calls, depth - 1, calls.length, null);
        return call;
    }
}
