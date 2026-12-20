package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import com.example.mynpc.core.ResourceLeases.Kind;
import com.example.mynpc.core.ResourceLeases.Outcome;

/** Phase 1 資源租約：床獨佔、門排隊、站位搶佔、到期與對帳。 */
class ResourceLeasesTest {

    @Test void bedIsExclusiveAndReleaseFreesIt() {
        var book = new ResourceLeases();
        assertEquals(Outcome.GRANTED, book.claim(Kind.BED, "bed1", "wang", 0, 100, 0).outcome());
        var denied = book.claim(Kind.BED, "bed1", "qiang", 1, 100, 0);
        assertEquals(Outcome.HELD_BY_OTHER, denied.outcome());
        assertEquals("wang", denied.holder());
        assertFalse(book.release(Kind.BED, "bed1", "qiang", 2, 100).released());
        assertTrue(book.release(Kind.BED, "bed1", "wang", 2, 100).released());
        assertEquals(Outcome.GRANTED, book.claim(Kind.BED, "bed1", "qiang", 3, 100, 0).outcome());
    }

    @Test void bedReclaimByOwnerRenews() {
        var book = new ResourceLeases();
        book.claim(Kind.BED, "bed1", "wang", 0, 100, 0);
        assertEquals(Outcome.ALREADY_HELD, book.claim(Kind.BED, "bed1", "wang", 90, 100, 0).outcome());
        assertEquals(190, book.leaseOf(Kind.BED, "bed1").orElseThrow().expiresTick());
    }

    @Test void expiredBedCanBeClaimedNextNight() {
        var book = new ResourceLeases();
        book.claim(Kind.BED, "bed1", "wang", 0, 100, 0);
        assertEquals(Outcome.GRANTED, book.claim(Kind.BED, "bed1", "qiang", 100, 100, 0).outcome());
    }

    @Test void doorQueuesFifoAndReleasePromotesHead() {
        var book = new ResourceLeases();
        assertEquals(Outcome.GRANTED, book.claim(Kind.DOOR, "door1", "a", 0, 50, 0).outcome());
        var second = book.claim(Kind.DOOR, "door1", "b", 1, 50, 0);
        var third = book.claim(Kind.DOOR, "door1", "c", 2, 50, 0);
        assertEquals(Outcome.QUEUED, second.outcome());
        assertEquals(1, second.queuePosition());
        assertEquals(2, third.queuePosition());
        // 重複申請不重複排隊
        assertEquals(1, book.claim(Kind.DOOR, "door1", "b", 3, 50, 0).queuePosition());
        var release = book.release(Kind.DOOR, "door1", "a", 4, 50);
        assertTrue(release.released());
        assertEquals("b", release.nextHolder());
        assertEquals("b", book.ownerOf(Kind.DOOR, "door1").orElseThrow());
        assertEquals(List.of("c"), book.queueOf("door1"));
    }

    @Test void doorExpiryPromotesQueueBeforeNewcomer() {
        var book = new ResourceLeases();
        book.claim(Kind.DOOR, "door1", "a", 0, 50, 0);
        book.claim(Kind.DOOR, "door1", "b", 1, 50, 0);
        var newcomer = book.claim(Kind.DOOR, "door1", "c", 60, 50, 0);
        assertEquals("b", book.ownerOf(Kind.DOOR, "door1").orElseThrow());
        assertEquals(Outcome.QUEUED, newcomer.outcome());
    }

    @Test void slotHigherPriorityPreemptsAndNamesEvicted() {
        var book = new ResourceLeases();
        book.claim(Kind.SLOT, "counter", "clerk", 0, 100, 10);
        var denied = book.claim(Kind.SLOT, "counter", "otherClerk", 1, 100, 10);
        assertEquals(Outcome.HELD_BY_OTHER, denied.outcome());
        var preempt = book.claim(Kind.SLOT, "counter", "owner", 2, 100, 30);
        assertEquals(Outcome.PREEMPTED, preempt.outcome());
        assertEquals("clerk", preempt.evictedOwner());
        assertEquals("owner", book.ownerOf(Kind.SLOT, "counter").orElseThrow());
    }

    @Test void renewOnlyForHolderBeforeExpiry() {
        var book = new ResourceLeases();
        book.claim(Kind.BED, "bed1", "wang", 0, 100, 0);
        assertFalse(book.renew(Kind.BED, "bed1", "qiang", 10, 100));
        assertTrue(book.renew(Kind.BED, "bed1", "wang", 10, 100));
        assertFalse(book.renew(Kind.BED, "bed1", "wang", 200, 100));
    }

    @Test void reconcileClearsDeadOwnersAndPromotesDoor() {
        var book = new ResourceLeases();
        book.claim(Kind.BED, "bed1", "dead", 0, 1000, 0);
        book.claim(Kind.DOOR, "door1", "dead", 0, 1000, 0);
        book.claim(Kind.DOOR, "door1", "alive", 1, 1000, 0);
        book.claim(Kind.DOOR, "door1", "ghost", 2, 1000, 0);
        var removed = book.reconcile(Set.of("alive"), 10, 100);
        assertEquals(2, removed.size());
        assertTrue(book.ownerOf(Kind.BED, "bed1").isEmpty());
        assertEquals("alive", book.ownerOf(Kind.DOOR, "door1").orElseThrow());
        assertTrue(book.queueOf("door1").isEmpty());
    }

    @Test void kindsDoNotCollideOnSameKey() {
        var book = new ResourceLeases();
        book.claim(Kind.BED, "x", "a", 0, 100, 0);
        assertEquals(Outcome.GRANTED, book.claim(Kind.SLOT, "x", "b", 0, 100, 0).outcome());
        assertEquals(2, book.size());
    }

    @Test void blankArgumentsFailLoudly() {
        var book = new ResourceLeases();
        assertThrows(IllegalArgumentException.class,
                () -> book.claim(Kind.BED, "", "a", 0, 100, 0));
        assertThrows(IllegalArgumentException.class,
                () -> book.claim(Kind.BED, "bed1", " ", 0, 100, 0));
        assertThrows(IllegalArgumentException.class,
                () -> book.claim(Kind.BED, "bed1", "a", 0, 0, 0));
    }
}
