package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class Slice1CoreTest {
    @Test void placeRoundTripAndBoundsReject() {
        var slot = new PlaceModel.Slot("c1", PlaceModel.SlotType.COUNTER,
                new PlaceModel.Pos(1,64,1), "櫃台", PlaceModel.SlotStatus.OK);
        var p = PlaceModel.create("shop","小店","minecraft:overworld",
                new PlaceModel.Pos(5,70,5), new PlaceModel.Pos(0,63,0), List.of(slot));
        assertNotNull(p); assertTrue(p.noRandomEvents());
        var back = PlaceModel.fromJson(PlaceModel.toJson(p));
        assertEquals(p, back);
        assertNull(PlaceModel.create("big","大","minecraft:overworld",
                new PlaceModel.Pos(0,0,0), new PlaceModel.Pos(32,0,0), List.of()));
        assertNull(PlaceModel.create("big","大","minecraft:overworld",
                new PlaceModel.Pos(0,0,0), new PlaceModel.Pos(0,16,0), List.of()));
        assertNotNull(PlaceModel.createRadius("r","店","minecraft:overworld",
                new PlaceModel.Pos(0,64,0), 99, List.of()));
    }
    @Test void archetypeZeroCoordinatesAndTraversal() {
        String good = "{\"id\":\"shopkeeper\",\"name\":\"店主\",\"cards\":[\"COUNTER\",\"NIGHT_REST\"],\"trades\":[{\"item\":\"farmersdelight:tomato\",\"price\":2,\"count\":1}]}";
        var a = RoleArchetype.fromJson(good);
        assertNotNull(a);
        String json = RoleArchetype.toJson(a);
        assertFalse(json.contains("placeId")); assertFalse(json.contains("dimension"));
        assertNull(RoleArchetype.fromJson("{\"id\":\"x\",\"name\":\"x\",\"placeId\":\"shop\"}"));
        assertNull(RoleArchetype.fromJson("{\"id\":\"x\",\"name\":\"x\",\"pos\":{\"x\":1}}"));
        assertNull(RoleArchetype.fromJson("{\"id\":\"../evil\",\"name\":\"x\"}"));
        assertEquals("shopkeeper.json", RoleArchetype.fileName("shopkeeper"));
        assertNull(RoleArchetype.fileName("///"));
    }
    @Test void summaryNoRawEnum() {
        var a = RoleArchetype.sanitize(new RoleArchetype.Archetype("s","阿明","",0,
                EnumSet.of(RoleArchetype.Card.COUNTER, RoleArchetype.Card.DANGER),
                RoleArchetype.DangerMode.FLEE, true, List.of(), ""));
        String s = RoleArchetype.summary(a);
        assertTrue(s.contains("櫃台")); assertFalse(s.contains("COUNTER")); assertFalse(s.contains("FLEE"));
        assertTrue(RoleArchetype.needsCounterWarning(a, false));
    }
    @Test void scanHeadOnlyAndCap24() {
        List<PlaceScanPolicy.Candidate> raw = new ArrayList<>();
        raw.add(new PlaceScanPolicy.Candidate(PlaceModel.SlotType.BED,
                new PlaceModel.Pos(0,64,0),"床",false,false,false));
        for (int i=0;i<40;i++) raw.add(new PlaceScanPolicy.Candidate(
                PlaceModel.SlotType.WORK_SPOT, new PlaceModel.Pos(i,64,0),"工位",false,false,false));
        var out = PlaceScanPolicy.refine(raw);
        assertEquals(24, out.size());
        assertTrue(out.stream().noneMatch(c -> c.type()==PlaceModel.SlotType.BED));
        assertTrue(out.get(0).defaultChecked());
    }
    @Test void radius15BoundsAndClamp99() {
        var p15 = PlaceModel.createRadius("r15","店","minecraft:overworld",
                new PlaceModel.Pos(100,64,100), 15, List.of());
        assertNotNull(p15);
        assertEquals(31, p15.max().x() - p15.min().x() + 1);
        assertEquals(9, p15.max().y() - p15.min().y() + 1); // Y -3..+5
        assertEquals(31, p15.max().z() - p15.min().z() + 1);
        var p99 = PlaceModel.createRadius("r99","店","minecraft:overworld",
                new PlaceModel.Pos(100,64,100), 99, List.of());
        assertNotNull(p99);
        assertEquals(31, p99.max().x() - p99.min().x() + 1);
        assertEquals(p15.min(), p99.min()); assertEquals(p15.max(), p99.max());
    }
    @Test void scanOrderBedWorkBeforeCounter() {
        List<PlaceScanPolicy.Candidate> raw = new ArrayList<>();
        // 30 個裝飾柵欄 COUNTER 先進來，也不能擠掉床/工位
        for (int i=0;i<30;i++) raw.add(new PlaceScanPolicy.Candidate(
                PlaceModel.SlotType.COUNTER, new PlaceModel.Pos(i,64,0),"櫃台（推薦）",false,true,true));
        raw.add(new PlaceScanPolicy.Candidate(PlaceModel.SlotType.BED,
                new PlaceModel.Pos(0,64,5),"床",true,false,true));
        raw.add(new PlaceScanPolicy.Candidate(PlaceModel.SlotType.WORK_SPOT,
                new PlaceModel.Pos(1,64,5),"工位",false,false,true));
        raw.add(new PlaceScanPolicy.Candidate(PlaceModel.SlotType.POST,
                new PlaceModel.Pos(2,64,5),"崗位",false,false,false));
        var out = PlaceScanPolicy.refine(raw);
        assertEquals(24, out.size());
        assertEquals(PlaceModel.SlotType.BED, out.get(0).type());
        assertEquals(PlaceModel.SlotType.WORK_SPOT, out.get(1).type());
        assertEquals(PlaceModel.SlotType.COUNTER, out.get(2).type());
    }
    @Test void tradeCurrencyRoundTripAndLegacyDefault() {
        String json = "{\"id\":\"shop\",\"name\":\"店主\",\"cards\":[\"COUNTER\"],"
                + "\"trades\":[{\"item\":\"minecraft:bread\",\"price\":2,\"count\":1,"
                + "\"currency\":\"minecraft:gold_ingot\"}]}";
        var a = RoleArchetype.fromJson(json);
        assertNotNull(a);
        assertEquals("minecraft:gold_ingot", a.trades().get(0).currency());
        String out = RoleArchetype.toJson(a);
        assertTrue(out.contains("\"currency\": \"minecraft:gold_ingot\""));
        assertEquals(a, RoleArchetype.fromJson(out));
        // 舊藍圖無 currency -> 預設 emerald，寫出時補上
        var legacy = RoleArchetype.fromJson(
                "{\"id\":\"old\",\"name\":\"老店\",\"trades\":[{\"item\":\"minecraft:bread\",\"price\":1,\"count\":1}]}");
        assertNotNull(legacy);
        assertEquals("minecraft:emerald", legacy.trades().get(0).currency());
        assertTrue(RoleArchetype.toJson(legacy).contains("minecraft:emerald"));
        // 貨幣=販售物擋下；貨幣格式壞整筆拒收
        var bad = RoleArchetype.fromJson(
                "{\"id\":\"bad\",\"name\":\"壞\",\"trades\":["
                + "{\"item\":\"minecraft:gold_ingot\",\"price\":1,\"count\":1,\"currency\":\"minecraft:gold_ingot\"},"
                + "{\"item\":\"minecraft:bread\",\"price\":1,\"count\":1,\"currency\":\"!!bad!!\"}]}");
        assertNotNull(bad); assertTrue(bad.trades().isEmpty());
    }
    @Test void mergeSlotsKeepsManualPostAndOldIds() {
        var oldPost = new PlaceModel.Slot("manual_post_1", PlaceModel.SlotType.POST,
                new PlaceModel.Pos(1,64,1), "手動崗位", PlaceModel.SlotStatus.OK);
        var oldCounter = new PlaceModel.Slot("manual_counter_2", PlaceModel.SlotType.COUNTER,
                new PlaceModel.Pos(2,64,2), "手動櫃台", PlaceModel.SlotStatus.OK);
        var oldBed = new PlaceModel.Slot("bed_old", PlaceModel.SlotType.BED,
                new PlaceModel.Pos(3,64,3), "床", PlaceModel.SlotStatus.OK);
        var fresh = List.of(
                new PlaceModel.Slot("counter_2_64_2", PlaceModel.SlotType.COUNTER,
                        new PlaceModel.Pos(2,64,2), "櫃台（推薦）", PlaceModel.SlotStatus.OK),
                new PlaceModel.Slot("bed_3_64_3", PlaceModel.SlotType.BED,
                        new PlaceModel.Pos(3,64,3), "床", PlaceModel.SlotStatus.OK));
        var merged = PlaceModel.mergeSlots(List.of(oldPost, oldCounter, oldBed), fresh);
        assertEquals(3, merged.size());
        assertTrue(merged.stream().anyMatch(s -> s.id().equals("manual_post_1")));
        assertTrue(merged.stream().anyMatch(s -> s.id().equals("manual_counter_2")
                && s.label().contains("手動")));
        assertTrue(merged.stream().anyMatch(s -> s.id().equals("bed_old"))); // 同type+pos保留舊id
    }
    @Test void standCandidatesNeverOnFurniture() {
        var slot = new PlaceModel.Pos(10, 64, 10);
        var cands = PlaceModel.standCandidates(slot, false);
        assertFalse(cands.contains(slot)); // 不站櫃台/鐵砧上
        assertTrue(cands.stream().allMatch(c -> c.y() == 64));
        assertTrue(cands.size() >= 8); // 多人同店有夠多旁邊站點
        assertEquals(new PlaceModel.Pos(11, 64, 10), cands.get(0));
        var manual = PlaceModel.standCandidates(slot, true);
        assertEquals(slot, manual.get(0)); // 手動槽位本來就是地板站位
    }
    @Test void bindingLegacyAndRoles() {
        var legacy = PlaceModel.Binding.decode("shop|arch1");
        assertEquals("shop", legacy.placeId());
        assertEquals(PlaceModel.Role.CLERK, legacy.role());
        var b = new PlaceModel.Binding("shop", "", PlaceModel.Role.NIGHT_WATCH, "post1");
        assertEquals(b, PlaceModel.Binding.decode(b.encode()));
        assertEquals(PlaceModel.SlotType.COUNTER, PlaceModel.roleSlot(PlaceModel.Role.OWNER));
        assertEquals(PlaceModel.SlotType.COUNTER, PlaceModel.roleSlot(PlaceModel.Role.CLERK));
        assertEquals(PlaceModel.SlotType.WORK_SPOT, PlaceModel.roleSlot(PlaceModel.Role.WORKER));
        assertEquals(PlaceModel.SlotType.POST, PlaceModel.roleSlot(PlaceModel.Role.NIGHT_WATCH));
        for (var r : PlaceModel.Role.values())
            assertFalse(PlaceModel.roleLabel(r).contains(r.name())); // 白話無裸 enum
        for (var c : RoleArchetype.Card.values())
            assertTrue(RoleArchetype.cardDescription(c).length() > 10);
    }
    @Test void spawnTokenOneTimeOnly() {
        SpawnTokenPolicy.clearForTest();
        assertTrue(SpawnTokenPolicy.claim("p1", "token-1234", 1000));
        assertFalse(SpawnTokenPolicy.claim("p1", "token-1234", 1001)); // 連點重送擋
        assertTrue(SpawnTokenPolicy.claim("p2", "token-1234", 1002)); // 不同玩家各自算
        assertTrue(SpawnTokenPolicy.claim("p1", "token-5678", 1003)); // 新精靈新 token
        assertFalse(SpawnTokenPolicy.claim("p1", "", 1004));
        assertFalse(SpawnTokenPolicy.claim("p1", "bad token!", 1005));
        assertFalse(SpawnTokenPolicy.claim("", "token-9999", 1006));
    }
    @Test void placeRenameKeepsIdBoundsSlots() {
        var slot = new PlaceModel.Slot("c1", PlaceModel.SlotType.COUNTER,
                new PlaceModel.Pos(1,64,1), "櫃台", PlaceModel.SlotStatus.OK);
        var p = PlaceModel.create("shop","小店","minecraft:overworld",
                new PlaceModel.Pos(0,63,0), new PlaceModel.Pos(5,70,5), List.of(slot));
        var renamed = p.withName("麵包店");
        assertEquals("麵包店", renamed.name());
        assertEquals(p.id(), renamed.id());
        assertEquals(p.min(), renamed.min()); assertEquals(p.max(), renamed.max());
        assertEquals(p.slots(), renamed.slots());
        assertEquals("麵包店", renamed.withName("  ").name()); // 空名不覆蓋
        assertTrue(renamed.contains(new PlaceModel.Pos(1,64,1)));
        assertFalse(renamed.contains(new PlaceModel.Pos(99,64,1)));
    }
    @Test void bindingSleepModeCompat() {
        var old = PlaceModel.Binding.decode("shop|arch|CLERK|slot1");
        assertEquals(PlaceModel.SleepMode.NONE, old.sleepMode()); // 舊存檔預設不睡商店
        var b = new PlaceModel.Binding("shop","",PlaceModel.Role.OWNER,"c1","my_home",
                PlaceModel.SleepMode.HOME);
        assertEquals(b, PlaceModel.Binding.decode(b.encode()));
        assertFalse(PlaceModel.sleepLabel(PlaceModel.SleepMode.HOME).contains("HOME"));
    }
    @Test void diagnosisPriorityAndLength() {
        var s = new Diagnosis.State("阿明","小店",true,false,true,false,false,false,false,"睡覺");
        String line = Diagnosis.line(s);
        assertTrue(line.contains("櫃台不見了")); assertTrue(line.length()<=32);
    }

    @Test void nightWatchNeverSleepsAndNoSleepMenu() {
        var s = Depth.Schedule.DEFAULT; // 睡 13000-0
        assertEquals(Depth.Phase.WORK, Depth.nightWatchPhase(s, 18000)); // 半夜站崗
        assertEquals(Depth.Phase.WORK, Depth.nightWatchPhase(s, 13000));
        assertEquals(Depth.Phase.REST, Depth.nightWatchPhase(s, 6000));  // 白天休息
        assertEquals(Depth.Phase.REST, Depth.nightWatchPhase(s, 12000));
        for (long t = 0; t < 24000; t += 500)
            assertNotEquals(Depth.Phase.SLEEP, Depth.effectivePhase(s, t, true));
        assertEquals(Depth.Phase.SLEEP, Depth.effectivePhase(s, 18000, false));
        // alpha1.15 白天休息穩定：漫步對角必須小於回錨門檻，不來回跑
        assertEquals(2, Depth.restStrollRadius(true));
        int r = Depth.restStrollRadius(false);
        assertTrue(2.0 * r * r < Depth.restReturnDistSq());
        assertFalse(PlaceModel.needsSleepMenu(PlaceModel.Role.NIGHT_WATCH));
        assertTrue(PlaceModel.needsSleepMenu(PlaceModel.Role.OWNER));
        assertTrue(PlaceModel.sleepLabel(PlaceModel.SleepMode.NONE).contains("無"));
    }

    @Test void alpha18BindingJobPriorityDutyMode() {
        var b = new PlaceModel.Binding("shop","",PlaceModel.Role.OWNER,"c1","",
                PlaceModel.SleepMode.NONE,"店長",3,PlaceModel.DutyMode.SCHEDULED);
        assertEquals(b, PlaceModel.Binding.decode(b.encode()));
        assertTrue(PlaceModel.priority(PlaceModel.Role.OWNER)
                > PlaceModel.priority(PlaceModel.Role.CLERK));
        assertTrue(PlaceModel.priority(PlaceModel.Role.CLERK)
                > PlaceModel.priority(PlaceModel.Role.NIGHT_WATCH));
        assertEquals(PlaceModel.DutyMode.RESIDENT,
                PlaceModel.dutyModeFor(PlaceModel.Role.NIGHT_WATCH));
        var legacy = PlaceModel.Binding.decode("shop|arch|NIGHT_WATCH|post");
        assertEquals(PlaceModel.DutyMode.RESIDENT, legacy.dutyMode());
        assertEquals("", legacy.homePlaceId()); // 住家可為無
    }

    @Test void customPositionDutyAndEncode() {
        var pos = new PlaceModel.Position("廚師", PlaceModel.Duty.WORK);
        assertEquals(pos, PlaceModel.Position.decode(pos.encode()));
        assertEquals(PlaceModel.Role.WORKER, PlaceModel.dutyRole(PlaceModel.Duty.WORK));
        assertEquals(PlaceModel.Role.NIGHT_WATCH, PlaceModel.dutyRole(PlaceModel.Duty.GUARD));
        assertEquals(PlaceModel.Role.CLERK, PlaceModel.dutyRole(PlaceModel.Duty.SELL));
        assertEquals("", PlaceModel.sanitizePositionName("  "));
        assertFalse(PlaceModel.sanitizePositionName("a|b").contains("|"));
        assertNull(PlaceModel.Position.decode(""));
    }

    @Test void nightWatchOnlyCombatProfession() {
        // 內建戰鬥分類
        assertTrue(PlaceModel.canFightProfession("mercenary", "雇傭兵", null));
        assertTrue(PlaceModel.canFightProfession("guard", "守衛", null));
        assertTrue(PlaceModel.canFightProfession("mage", "魔法師", null));
        assertTrue(PlaceModel.canFightProfession("", "士兵", null));
        assertFalse(PlaceModel.canFightProfession("merchant", "商人", null));
        assertFalse(PlaceModel.canFightProfession("priest", "牧師", null));
        assertFalse(PlaceModel.canFightProfession("", "", null));
        // 自訂職業明寫優先
        assertTrue(PlaceModel.canFightProfession("chef", "廚師", true));
        assertFalse(PlaceModel.canFightProfession("mercenary", "雇傭兵", false));
        // 夜哨資格
        assertFalse(PlaceModel.nightWatchAllowed(PlaceModel.Role.NIGHT_WATCH, false));
        assertTrue(PlaceModel.nightWatchAllowed(PlaceModel.Role.NIGHT_WATCH, true));
        assertTrue(PlaceModel.nightWatchAllowed(PlaceModel.Role.CLERK, false));
    }

    @Test
    void nightWatchAttacksAndPlaceBlocksHire() {
        // alpha1.11 夜哨夜間站崗主動攻擊，白天休息/非戰鬥/已僱傭不啟動
        assertTrue(PlaceModel.nightWatchDutyActive(true, true, true, false));
        assertFalse(PlaceModel.nightWatchDutyActive(true, false, true, false));
        assertTrue(PlaceModel.nightWatchDutyActive(true, true, false, false)); // alpha6.1 已派夜哨就打
        assertFalse(PlaceModel.nightWatchDutyActive(true, true, true, true));
        assertFalse(PlaceModel.nightWatchDutyActive(false, true, true, false));
        assertFalse(PlaceModel.nightWatchShouldAbandon(16));
        assertTrue(PlaceModel.nightWatchShouldAbandon(25));
        // 屬於店家期間不接個人僱傭，解綁（空 placeId）恢復
        assertTrue(PlaceModel.hireBlockedByPlace("shop1"));
        assertFalse(PlaceModel.hireBlockedByPlace(""));
        assertFalse(PlaceModel.hireBlockedByPlace(null));
        assertTrue(PlaceModel.hireBlockedMessage("夜哨").contains("夜哨"));
        assertTrue(PlaceModel.hireBlockedMessage("夜哨").contains("解綁"));
    }
    @Test void bestCounterPrefersLogRowOverFence() {
        var fence = new PlaceModel.Slot("f1", PlaceModel.SlotType.COUNTER,
                new PlaceModel.Pos(-12,-59,-6), "櫃台（圍欄/半磚）", PlaceModel.SlotStatus.OK);
        var log = new PlaceModel.Slot("c1", PlaceModel.SlotType.COUNTER,
                new PlaceModel.Pos(-9,-59,0), "櫃台（原木排）", PlaceModel.SlotStatus.OK);
        var p = PlaceModel.create("shop","店","minecraft:overworld",
                new PlaceModel.Pos(-18,-62,-10), new PlaceModel.Pos(-2,-54,10), List.of(fence, log));
        assertEquals("c1", p.bestCounterSlot().orElseThrow().id());
    }
}
