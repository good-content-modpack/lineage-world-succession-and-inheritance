package com.goodcontent.lineage.feasibility;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.players.GameProfileCache;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

final class FixtureProfileCacheTest {
    @TempDir Path temp;

    @Test void laterCacheSaveDoesNotReintroduceRetiredProfile() throws Exception {
        var path = temp.resolve("usercache.json");
        var cache = new GameProfileCache(null, path.toFile());
        var scope = new FixtureProfileCache(cache, path, UnaryOperator.identity());
        var retained = new GameProfile(UUID.randomUUID(), "Retained");
        var actor = new GameProfile(UUID.randomUUID(), "FixtureActor");
        cache.add(retained);
        scope.requireAbsent(actor);
        cache.add(actor);
        assertTrue(Files.readString(path).contains(actor.getId().toString()));
        scope.forgetOwned(actor);
        scope.verifyNotRepublished(temp, List.of(actor));
        var reopened = new GameProfileCache(null, path.toFile());
        assertTrue(reopened.get(actor.getId()).isEmpty());
        assertEquals(retained, reopened.get(retained.getId()).orElseThrow());
    }

    @Test void noCaseInsensitiveNameClobberOrUnprovenEviction() throws Exception {
        var path = temp.resolve("usercache.json");
        var cache = new GameProfileCache(null, path.toFile());
        var scope = new FixtureProfileCache(cache, path, UnaryOperator.identity());
        var foreign = new GameProfile(UUID.randomUUID(), "FixtureActor");
        cache.add(foreign);
        assertThrows(IOException.class, () -> scope.requireAbsent(new GameProfile(UUID.randomUUID(), "fixtureactor")));
        assertThrows(IOException.class, () -> scope.forgetOwned(new GameProfile(foreign.getId(), foreign.getName())));
        assertSame(foreign, cache.get(foreign.getId()).orElseThrow());
    }
}
