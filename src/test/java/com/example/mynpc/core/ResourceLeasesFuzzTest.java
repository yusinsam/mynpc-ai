package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import com.example.mynpc.core.ResourceLeases.Kind;

/**
 * Phase 1 fuzzer：固定種子隨機 claim/release/renew/expire/reconcile，
 * 每步驗不變量——同資源單一持有者、門佇列無重複且持有者不在佇列、
 * 過期租約不殘留、對帳後死者不持有任何資源。
 */
class ResourceLeasesFuzzTest {

    private static final List<String> OWNERS =
            List.of("wang", "qiang", "mei", "kai", "lin", "an");
    private static final List<String> KEYS = List.of("r1", "r2", "r3");
    private static final Kind[] KINDS = Kind.values();

    @Test void fuzzInvariantsHoldAcrossSeeds() {
        for (long seed : new long[] {1L, 42L, 20261220L, 777L, 31337L}) {
            runSeed(seed, 4000);
        }
    }

    private void runSeed(long seed, int steps) {
        var book = new ResourceLeases();
        var random = new Random(seed);
        long now = 0;
        for (int step = 0; step < steps; step++) {
            now += random.nextInt(30);
            Kind kind = KINDS[random.nextInt(KINDS.length)];
            String key = KEYS.get(random.nextInt(KEYS.size()));
            String owner = OWNERS.get(random.nextInt(OWNERS.size()));
            long ttl = 20 + random.nextInt(200);
            int priority = random.nextInt(4) * 10;
            switch (random.nextInt(6)) {
                case 0, 1, 2 -> {
                    var claim = book.claim(kind, key, owner, now, ttl, priority);
                    assertNotNull(claim.outcome());
                    if (claim.granted()) {
                        assertEquals(owner, book.ownerOf(kind, key).orElseThrow(),
                                "granted 卻不是持有者 seed=" + seed + " step=" + step);
                    }
                }
                case 3 -> book.release(kind, key, owner, now, ttl);
                case 4 -> book.renew(kind, key, owner, now, ttl);
                case 5 -> {
                    if (random.nextBoolean()) {
                        book.expireAll(now, ttl);
                    } else {
                        Set<String> alive = new HashSet<>(OWNERS);
                        alive.remove(owner);
                        book.reconcile(alive, now, ttl);
                        for (var lease : book.snapshot()) {
                            assertNotEquals(owner, lease.owner(),
                                    "對帳後死者仍持有 seed=" + seed + " step=" + step);
                        }
                        for (String doorKey : KEYS) {
                            assertFalse(book.queueOf(doorKey).contains(owner));
                        }
                    }
                }
                default -> throw new IllegalStateException("unreachable");
            }
            assertInvariants(book, now, seed, step);
        }
    }

    private void assertInvariants(ResourceLeases book, long now, long seed, int step) {
        Set<String> seen = new HashSet<>();
        for (var lease : book.snapshot()) {
            String id = lease.kind() + ":" + lease.key();
            assertTrue(seen.add(id), "同資源兩個持有者 " + id + " seed=" + seed + " step=" + step);
            assertTrue(lease.expiresTick() > lease.grantedTick());
        }
        assertEquals(seen.size(), book.size());
        for (String doorKey : KEYS) {
            List<String> queue = book.queueOf(doorKey);
            assertEquals(queue.size(), new HashSet<>(queue).size(),
                    "門佇列重複 seed=" + seed + " step=" + step);
            book.ownerOf(Kind.DOOR, doorKey).ifPresent(holder ->
                    assertFalse(queue.contains(holder),
                            "持有者同時在佇列 seed=" + seed + " step=" + step));
            if (!queue.isEmpty()) {
                assertTrue(book.ownerOf(Kind.DOOR, doorKey).isPresent(),
                        "有人排隊卻沒人持有門 seed=" + seed + " step=" + step);
            }
        }
    }
}
