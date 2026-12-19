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
    @Test void diagnosisPriorityAndLength() {
        var s = new Diagnosis.State("阿明","小店",true,false,true,false,false,false,false,"睡覺");
        String line = Diagnosis.line(s);
        assertTrue(line.contains("櫃台不見了")); assertTrue(line.length()<=32);
    }
}
