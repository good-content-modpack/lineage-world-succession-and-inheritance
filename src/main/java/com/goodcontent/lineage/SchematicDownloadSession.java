package com.goodcontent.lineage;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Main-thread request authority. Validate packet identity before any client filesystem work. */
final class SchematicDownloadSession {
    private static final long MAX_SESSION_BYTES = 2L * SchematicLibrary.MAX_PUBLISHED * SchematicLibrary.MAX_BYTES;
    private static final int MAX_PENDING_BATCHES = 8;
    private static final long TIMEOUT_NANOS = java.util.concurrent.TimeUnit.MINUTES.toNanos(5);
    private final Object connection;
    private final Map<Long, Batch> pending = new HashMap<>();
    private long nextToken;
    private long budget = MAX_SESSION_BYTES;
    private boolean autoRequested;

    private static final class Batch {
        final List<PrestigeNetwork.ClientEntry> expected;
        final boolean automatic;
        final long expires;
        int consumed;
        Batch(List<PrestigeNetwork.ClientEntry> expected, boolean automatic, long now) {
            this.expected = List.copyOf(expected);
            this.automatic = automatic;
            this.expires = now + TIMEOUT_NANOS;
        }
    }

    SchematicDownloadSession(Object connection) { this.connection = java.util.Objects.requireNonNull(connection); }
    boolean belongsTo(Object source) { return connection == source; }

    long register(List<PrestigeNetwork.ClientEntry> entries, boolean automatic, long now) {
        pending.values().removeIf(batch -> now - batch.expires >= 0);
        if (entries.isEmpty() || entries.size() > SchematicLibrary.MAX_PUBLISHED || (!automatic && entries.size() != 1)
                || (automatic && autoRequested) || pending.size() >= MAX_PENDING_BATCHES || nextToken == Long.MAX_VALUE) return 0;
        long bytes = 0;
        var ids = new java.util.HashSet<String>();
        for (var entry : entries) {
            SchematicLibrary.validateEntry(entry.id(), entry.author(), entry.name(), entry.size(), entry.sha256());
            if (!ids.add(entry.id())) return 0;
            bytes += entry.size();
        }
        if (bytes > budget) return 0;
        budget -= bytes;
        if (automatic) autoRequested = true;
        pending.put(++nextToken, new Batch(entries, automatic, now));
        return nextToken;
    }

    boolean accept(Object source, long token, boolean automatic, int ordinal, int total,
                   String author, String name, String sha256, int size, long now) {
        if (!belongsTo(source)) return false;
        var batch = pending.get(token);
        if (batch == null) return false;
        if (now - batch.expires >= 0) { pending.remove(token); return false; }
        if (batch.automatic != automatic || total != batch.expected.size() || ordinal != batch.consumed + 1) return false;
        var entry = batch.expected.get(batch.consumed);
        if (!entry.author().equals(author) || !entry.name().equals(name) || !entry.sha256().equals(sha256)
                || (size != 0 && size != entry.size())) return false;
        if (++batch.consumed == total) pending.remove(token);
        return true;
    }
}
