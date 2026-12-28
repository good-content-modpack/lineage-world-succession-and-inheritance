package com.goodcontent.lineage.harness;

import java.util.ArrayDeque;

/** Bounded FIFO owned by the visual harness client thread. */
final class VisualCaptureQueue {
    static final int MAX_NAME = 64;
    private static final int MAX_PENDING = 4;
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private String writing;
    private int settled;

    static boolean validName(String name) {
        return name != null && name.length() <= MAX_NAME && name.matches("[a-zA-Z0-9][a-zA-Z0-9._-]*");
    }

    boolean offer(String name) {
        if (!validName(name)) return false;
        String png = name.endsWith(".png") ? name : name + ".png";
        if (queue.size() >= MAX_PENDING || png.equals(writing) || queue.contains(png)) return false;
        return queue.offer(png);
    }

    String tick(boolean ready) {
        if (!ready || writing != null || queue.isEmpty()) { settled = 0; return null; }
        if (++settled < 20) return null;
        settled = 0;
        writing = queue.removeFirst();
        return writing;
    }

    void done(String fileName) { if (fileName.equals(writing)) writing = null; }
    void clearPending() { queue.clear(); settled = 0; }
}
