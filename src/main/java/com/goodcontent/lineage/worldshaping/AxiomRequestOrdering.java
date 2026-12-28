package com.goodcontent.lineage.worldshaping;

/** Response order and content revision are distinct: a load error has no ordered content. */
public final class AxiomRequestOrdering {
    private AxiomRequestOrdering() {}

    public static boolean admitted(long now, Long previous) {
        return previous == null || now < previous || now - previous >= 2;
    }

    public static boolean mayDispatchOpen(boolean explicitOpen, boolean condenserScreen) { return explicitOpen && condenserScreen; }

    public static boolean settles(long pending, long response) { return pending > 0 && pending == response; }

    static boolean currentDraft(AxiomView.Basis basis, long generation, long epoch) {
        return basis.generation() == generation && basis.epoch() == epoch;
    }

    public static boolean accepts(AxiomView.Basis lastGood, long lastResponse, AxiomView incoming) {
        if (incoming.response() != 0 && incoming.response() < lastResponse) return false;
        return !incoming.loaded() || lastGood == null || incoming.basis().compareTo(lastGood) >= 0;
    }

    public static boolean canSaveArchive(AxiomView.Basis authoredAgainst, AxiomView current) {
        return current.loaded() && !current.locked() && current.operator() && current.basis().equals(authoredAgainst);
    }
}
