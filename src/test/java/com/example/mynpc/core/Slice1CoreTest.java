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
    @Test void diagnosisPriorityAndLength() {
        var s = new Diagnosis.State("阿明","小店",true,false,true,false,false,false,false,"睡覺");
        String line = Diagnosis.line(s);
        assertTrue(line.contains("櫃台不見了")); assertTrue(line.length()<=32);
    }
}
