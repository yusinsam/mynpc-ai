package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 創建畫面的關係種類：有向邊、自動補對方、不覆寫手寫關係、Client 資料清洗。 */
class RelationKindsTest {
    private static final String ME = "00000000-0000-0000-0000-00000000000a";
    private static final String OTHER = "00000000-0000-0000-0000-00000000000b";

    private static RelationKinds.Kind kind(String id) {
        return RelationKinds.byId(id).orElseThrow();
    }

    private static Relations.Edge handWritten(String uuid) {
        return new Relations.Edge(uuid, "brick", "磚頭", 45, "師徒", List.of("敬佩"), "教過他打鐵", List.of("fact_1"), false);
    }

    @Test void everyKindFitsEdgeLimitsAndRoundTrips() {
        for (RelationKinds.Kind k : RelationKinds.ALL.values()) {
            assertNotNull(RelationKinds.ALL.get(k.reverseId()), k.id());
            if (k.isNone()) continue;
            Relations.Edge e = RelationKinds.chosen(k, OTHER, "阿珍", null).orElseThrow();
            assertEquals(k.id(), RelationKinds.idOf(e), "截斷或撞名會讓編輯畫面認錯種類");
            assertEquals(k.affinity(), e.affinity());
            assertEquals(k.tags(), e.tags());
            assertFalse(RelationKinds.isAuto(e));
        }
    }

    /** 八卦立場門檻是 ±20：好友類要過正門檻、冤家要過負門檻，其餘不改態度。 */
    @Test void affinityMatchesWhatTheScreenPromises() {
        for (String id : List.of("family", "friend", "admire")) assertTrue(kind(id).affinity() >= 20, id);
        assertTrue(kind("rival").affinity() <= -20);
        for (String id : List.of("known", "neighbor", "business", "fear"))
            assertTrue(Math.abs(kind(id).affinity()) < 20, id);
    }

    @Test void noneRemovesAndUnknownIsNotAKind() {
        assertTrue(RelationKinds.chosen(kind("none"), OTHER, "阿珍", handWritten(OTHER)).isEmpty());
        assertTrue(RelationKinds.byId("custom").isEmpty());
        assertTrue(RelationKinds.byId(null).isEmpty());
        assertEquals("none", RelationKinds.idOf(null));
        assertEquals("custom", RelationKinds.idOf(handWritten(OTHER)));
    }

    @Test void changingKindKeepsKnownFactsAndTemplateId() {
        Relations.Edge e = RelationKinds.chosen(kind("friend"), OTHER, "磚頭", handWritten(OTHER)).orElseThrow();
        assertEquals(List.of("fact_1"), e.knownFacts());
        assertEquals("brick", e.toTemplateId());
        assertEquals(35, e.affinity());
    }

    @Test void mirrorFillsMissingEdgeAndFollowsLaterChanges() {
        Relations.Edge auto = RelationKinds.mirrored(kind("family"), ME, "小滿", null).orElseThrow();
        assertTrue(RelationKinds.isAuto(auto));
        assertEquals("family", RelationKinds.idOf(auto));
        assertEquals(ME, auto.toUuid());
        // 「怕他」不代表對方也怕：對方只是認識
        assertEquals("known", RelationKinds.idOf(RelationKinds.mirrored(kind("fear"), ME, "小滿", auto).orElseThrow()));
        assertTrue(RelationKinds.mirrored(kind("none"), ME, "小滿", auto).isEmpty());
    }

    @Test void mirrorNeverTouchesHandWrittenOrPlayerEdges() {
        Relations.Edge hand = handWritten(ME);
        Relations.Edge player = RelationKinds.chosen(kind("rival"), ME, "小滿", null).orElseThrow();
        for (String id : List.of("family", "none")) {
            assertSame(hand, RelationKinds.mirrored(kind(id), ME, "小滿", hand).orElseThrow());
            assertSame(player, RelationKinds.mirrored(kind(id), ME, "小滿", player).orElseThrow());
        }
    }

    @Test void unloadedChangesMergeBackOnLoad() {
        Relations.Edge hand = handWritten(OTHER);
        Relations.Edge family = RelationKinds.mirrored(kind("family"), ME, "小滿", null).orElseThrow();
        Relations.Edge rival = RelationKinds.mirrored(kind("rival"), ME, "小滿", null).orElseThrow();
        assertEquals(List.of(hand, family), RelationKinds.mergeAuto(List.of(hand), List.of(hand, family)), "卸載期間新增");
        assertEquals(List.of(hand), RelationKinds.mergeAuto(List.of(hand, family), List.of(hand)), "卸載期間取消");
        assertEquals(List.of(hand, rival), RelationKinds.mergeAuto(List.of(hand, family), List.of(hand, rival)), "卸載期間改種類");
        assertEquals(List.of(hand), RelationKinds.mergeAuto(List.of(hand), List.of()), "手寫邊以活體為準");
        assertEquals(List.of(), RelationKinds.mergeAuto(List.of(), List.of(hand)), "名冊的手寫邊不倒灌");
    }

    @Test void sanitizeDropsGarbageAndCaps() {
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("not-a-uuid", "friend");
        raw.put(OTHER, "god");
        raw.put(ME, null);
        assertTrue(RelationKinds.sanitize(raw).isEmpty());
        assertTrue(RelationKinds.sanitize(null).isEmpty());
        for (int i = 0; i < 50; i++) raw.put(new UUID(1, i).toString(), "friend");
        assertEquals(Relations.MAX_EDGES, RelationKinds.sanitize(raw).size());
    }
}
