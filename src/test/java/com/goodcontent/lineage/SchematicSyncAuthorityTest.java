package com.goodcontent.lineage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SchematicSyncAuthorityTest {
    private static PrestigeNetwork.ClientEntry entry(String name, String digest, long size) {
        return new PrestigeNetwork.ClientEntry(digest.substring(0, 16) + "-builder", "Builder", name, size, digest);
    }

    private static boolean reply(SchematicDownloadSession session, Object source, long token, boolean automatic,
                                 int ordinal, int total, PrestigeNetwork.ClientEntry entry, int bytes) {
        return session.accept(source, token, automatic, ordinal, total, entry.author(), entry.name(), entry.sha256(), bytes, 0);
    }

    @Test void unsolicitedWrongConnectionMalformedAndRepeatedRepliesCannotReachTheStore() {
        var connection = new Object();
        var session = new SchematicDownloadSession(connection);
        var first = entry("plan.nbt", "a".repeat(64), 24);
        assertFalse(reply(session, connection, 1, false, 1, 1, first, 24));
        long token = session.register(List.of(first), false, 0);
        assertFalse(reply(session, new Object(), token, false, 1, 1, first, 24));
        assertFalse(reply(session, connection, token, true, 1, 1, first, 24));
        assertFalse(reply(session, connection, token, false, 1, 1, first, 23));
        assertFalse(reply(session, connection, token, false, 1, 1, entry("other.nbt", first.sha256(), 24), 24));
        assertTrue(reply(session, connection, token, false, 1, 1, first, 24));
        assertFalse(reply(session, connection, token, false, 1, 1, first, 24));
        assertFalse(reply(new SchematicDownloadSession(new Object()), connection, token, false, 1, 1, first, 24));
    }

    @Test void failedMiddleAndFinalEntriesConsumeOnlyTheirOwnOutstandingSlots() {
        var connection = new Object();
        var session = new SchematicDownloadSession(connection);
        var a = entry("planA.nbt", "a".repeat(64), 24);
        var b = entry("planB.nbt", "b".repeat(64), 26);
        var c = entry("planC.nbt", "c".repeat(64), 28);
        long token = session.register(List.of(a, b, c), true, 0);
        assertFalse(reply(session, connection, token, true, 2, 3, b, 0));
        assertTrue(reply(session, connection, token, true, 1, 3, a, 24));
        assertTrue(reply(session, connection, token, true, 2, 3, b, 0));
        assertTrue(reply(session, connection, token, true, 3, 3, c, 0));
        assertFalse(reply(session, connection, token, true, 3, 3, c, 0));
        assertEquals(0, session.register(List.of(a), true, 1));
    }

    @Test void manifestRejectsNoncanonicalDigestAndUnboundMetadataBeforeLookup() {
        var invalidDigest = entry("plan.nbt", "a/".repeat(32), 24);
        assertThrows(IllegalArgumentException.class, () -> new PrestigeNetwork.SyncManifestPacket(List.of(invalidDigest)));
        var invalidId = new PrestigeNetwork.ClientEntry("unrelated", "Builder", "plan.nbt", 24, "a".repeat(64));
        assertThrows(IllegalArgumentException.class, () -> new PrestigeNetwork.SyncManifestPacket(List.of(invalidId)));
        var valid = entry("plan.nbt", "a".repeat(64), 24);
        assertEquals(List.of(valid), new PrestigeNetwork.SyncManifestPacket(List.of(valid)).entries());
        assertThrows(IllegalArgumentException.class, () -> new PrestigeNetwork.SyncManifestPacket(List.of(valid, valid)));
    }

    @Test void sharedTickBudgetRotatesAcrossPlayersAndTheirFailures() {
        var batches = new LinkedHashMap<String, Integer>();
        for (String player : List.of("a", "b", "c", "d", "e")) batches.put(player, 2);
        var processed = new ArrayList<String>();
        SchematicSyncSlice.drain(batches, 4, (player, pending) -> {
            processed.add(player);
            return !player.equals("b");
        });
        assertEquals(List.of("a", "b", "c", "d"), processed);
        batches.remove("d"); // logout retires the batch while the rotation is underway
        SchematicSyncSlice.drain(batches, 3, (player, pending) -> { processed.add(player); return false; });
        assertEquals(List.of("a", "b", "c", "d", "e", "a", "c"), processed);
        assertTrue(batches.isEmpty());
    }
}
