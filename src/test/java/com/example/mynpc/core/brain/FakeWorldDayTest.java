package com.example.mynpc.core.brain;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

/** N2 行為／舉止：FakeWorld 兩天物理模擬（真走路、真搶床站位、禁傳送）。 */
class FakeWorldDayTest {

    private static FakeWorld town() {
        var world = new FakeWorld(100, 0.5);
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("老王", NpcBrain.Archetype.SCHEDULED, 6, 18, 22, true, 3),
                0, 10, "stand:shop", -10, "bed:owner", 0));
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("小美", NpcBrain.Archetype.SCHEDULED, 8, 20, 22, true, 2),
                2, 12, "stand:shop2", -12, "bed:clerk", 0));
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("阿強", NpcBrain.Archetype.NIGHT_WATCH, 18, 6, -1, false, 1),
                5, 5, "stand:post", 0, "bed:none", 5));
        world.setPlayerNear(true);
        return world;
    }

    @Test void twoDaysPhysicalInvariants() {
        var r = town().run(2);
        assertTrue(r.ok(), () -> "不變量失敗：" + r.failures());
        assertTrue(r.sleeps() >= 4, "老王+小美兩晚應各睡，實際 sleeps=" + r.sleeps());
        assertTrue(r.waves() >= 1, "玩家在場且站到點位應有招手");
        assertTrue(r.timeline().contains("老王@6=WORK"), r.timeline());
        assertTrue(r.timeline().contains("阿強@18=GUARD_POST"), r.timeline());
    }

    @Test void bedContentionLoserNeverClaimsSleeping() {
        var world = new FakeWorld(100, 0.5);
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("甲", NpcBrain.Archetype.SCHEDULED, 6, 18, 22, true, 2),
                0, 10, "stand:a", -10, "bed:shared", 0));
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("乙", NpcBrain.Archetype.SCHEDULED, 6, 18, 22, true, 2),
                1, 11, "stand:b", -10, "bed:shared", 0));
        var r = world.run(2);
        assertTrue(r.ok(), () -> "搶床不變量失敗：" + r.failures());
        assertFalse(r.trace().beforeFailure("bed:shared", Long.MAX_VALUE / 2, Long.MAX_VALUE / 2).isEmpty());
    }

    @Test void slotPreemptionByPriority() {
        var world = new FakeWorld(100, 0.5);
        // 店員先到主站位，店長同 slot 高優先搶佔，店員被踢不疊格宣稱
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("店員", NpcBrain.Archetype.SCHEDULED, 6, 18, 22, true, 1),
                10, 10, "stand:main", -10, "bed:a", 0));
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("店長", NpcBrain.Archetype.SCHEDULED, 6, 18, 22, true, 3),
                0, 10, "stand:main", -12, "bed:b", 0));
        var r = world.run(1);
        assertTrue(r.ok(), () -> r.failures().toString());
        boolean evicted = r.trace().entries().stream()
                .anyMatch(e -> e.event().equals("SLOT_EVICT"));
        assertTrue(evicted, "高優先應搶佔並留下 SLOT_EVICT 因果紀錄");
    }
}
