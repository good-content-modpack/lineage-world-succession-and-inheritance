package com.goodcontent.lineage;

final class WorldCondenserAccess {
    private WorldCondenserAccess() {}

    static boolean canEditDraft(boolean operator, boolean remote, String status) {
        return operator && !remote && "draft".equals(status);
    }

    static boolean canCommit(boolean operator, boolean remote, String status) {
        return operator && !remote && "staged".equals(status);
    }

    static boolean canRecover(boolean operator, boolean remote, PrestigeService.Recovery recovery) {
        return operator && !remote && recovery != PrestigeService.Recovery.NONE;
    }
}
