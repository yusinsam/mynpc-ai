package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SocialBondsTest {
    private static final String ID = "00000000-0000-0000-0000-000000000001";

    private static Relations.Edge edge(int affinity) {
        return new Relations.Edge(ID, "", "阿剛", affinity, "", List.of(), "", List.of(), false);
    }

    @Test
    void greetingWarmsUpButNeverTurnsRivalsIntoFamily() {
        Relations.Edge e = edge(-50);
        for (int i = 0; i < 200; i++) e = SocialBonds.apply(e, SocialBonds.Event.GREET);
        assertEquals(-30, e.affinity());
        assertSame(e, SocialBonds.apply(e, SocialBonds.Event.GREET), "到上限就不再變");
    }

    @Test
    void conflictAndRescueUseSeparateFactors() {
        Relations.Edge e = SocialBonds.apply(edge(10), SocialBonds.Event.HURT);
        assertEquals(-5, e.affinity());
        e = SocialBonds.apply(e, SocialBonds.Event.SAVED);
        assertEquals(5, e.affinity());
        assertTrue(e.factors().stream().anyMatch(f -> f.name().equals("衝突") && f.value() == -15));
        for (int i = 0; i < 20; i++) e = SocialBonds.apply(e, SocialBonds.Event.HURT);
        assertEquals(-40, e.affinity(), "衝突最多扣 60");
    }

    @Test
    void autoEdgeStaysAutoAfterEvents() {
        Relations.Edge auto = RelationKinds.mirrored(RelationKinds.ALL.get("friend"), ID, "阿剛", null).orElseThrow();
        assertTrue(RelationKinds.isAuto(SocialBonds.apply(auto, SocialBonds.Event.GREET)));
        assertFalse(RelationKinds.isAuto(SocialBonds.first(ID, "阿剛", SocialBonds.Event.MEET)), "自己認識的不會被當成自動補的邊刪掉");
    }

    @Test
    void turningPointsOnlyWhenCrossing() {
        assertEquals("甲和乙熟起來了", SocialBonds.turningPoint("甲", "乙", 19, 20));
        assertEquals("", SocialBonds.turningPoint("甲", "乙", 20, 21));
        assertEquals("甲對乙起了疙瘩", SocialBonds.turningPoint("甲", "乙", -10, -25));
        assertEquals("甲再也不想看到乙", SocialBonds.turningPoint("甲", "乙", -40, -55));
    }

    private static SocialLines.Scene scene(int seed, Depth.Emotion emo, long time, String... traits) {
        return new SocialLines.Scene(List.of(traits), emo, false, false, false, time, false, seed);
    }

    @Test
    void linesVaryByPersonAndSituation() {
        Set<String> day = new HashSet<>();
        for (int i = 0; i < 50; i++) day.add(SocialLines.greet(scene(i, Depth.Emotion.CALM, 6000), "阿珍"));
        assertTrue(day.size() >= 3, day.toString());
        for (int i = 0; i < 50; i++) {
            assertFalse(day.contains(SocialLines.greet(scene(i, Depth.Emotion.IRRITATED, 6000), "阿珍")));
            assertNotEquals(SocialLines.fear(i, List.of("timid"), "凱"), SocialLines.fear(i, List.of(), "凱"));
            assertNotEquals(SocialLines.opinion(i, 40, false), SocialLines.opinion(i, -40, false));
            for (String t : Traits.ALL.keySet()) for (Depth.Emotion e : Depth.Emotion.values())
                for (long time : new long[]{0, 6000, 13000}) {
                    String line = SocialLines.greet(scene(i, e, time, t), "阿珍");
                    assertFalse(line.contains("{"), line);
                    assertFalse(SocialLines.reply(scene(i, e, time, t), 0).isBlank());
                }
        }
        assertFalse(SocialLines.topic(3, "阿珍", "Steve攻擊了老錘").contains("{"));
    }

    @Test
    void summaryKeepsRecentRoundsVerbatim() {
        MemoryStore m = new MemoryStore();
        for (int i = 1; i <= MemoryStore.MAX_ROUNDS; i++) m.addExchange("n", "第" + i + "句", "回" + i);
        assertTrue(m.needsSummary("n"));
        var old = m.compressible("n");
        assertEquals((MemoryStore.MAX_ROUNDS - MemoryStore.KEEP_ROUNDS) * 2, old.size());
        m.applySummaryKeeping("n", "摘要", old.size());
        assertEquals("第8句", m.getHistory("n").get(0).text());
        assertEquals(MemoryStore.KEEP_ROUNDS, m.roundCount("n"));
    }
}
