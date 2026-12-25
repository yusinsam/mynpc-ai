package com.example.mynpc.core;

import com.example.mynpc.core.BuildingFinder.Cell;
import com.example.mynpc.core.BuildingFinder.Outcome;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ClaimWandTest {
    /** y<0 是天然地面，其他預設是空的。 */
    private static final class Fake implements BuildingFinder.World {
        final Map<String, Cell> cells = new HashMap<>();
        void set(int x, int y, int z, Cell c) { cells.put(x + "," + y + "," + z, c); }
        /** 空心盒子：牆和屋頂用 wall，裡面是空的。 */
        void house(int x0, int z0, int w, int h, int d, Cell wall) {
            for (int x = 0; x < w; x++) for (int y = 0; y < h; y++) for (int z = 0; z < d; z++)
                if (x == 0 || z == 0 || x == w - 1 || z == d - 1 || y == h - 1) set(x0 + x, y, z0 + z, wall);
        }
        @Override public Cell at(int x, int y, int z) {
            return cells.getOrDefault(x + "," + y + "," + z, y < 0 ? Cell.NATURAL : Cell.OPEN);
        }
    }

    @Test void findsWholeHouseFromAnyWall() {
        Fake w = new Fake();
        w.house(10, 20, 7, 5, 9, Cell.BUILT);
        var found = BuildingFinder.find(w, 10, 1, 24, 9, 1, 24);
        assertEquals(Outcome.HOUSE, found.outcome());
        assertEquals(new ClaimBox(10, 0, 20, 16, 4, 28), found.box());
        assertEquals(found.box(), BuildingFinder.find(w, 13, 4, 24, 13, 5, 24).box(), "指屋頂也是同一棟");
    }

    @Test void stairRoofTouchingOnlyDiagonallyCounts() {
        Fake w = new Fake();
        w.house(0, 0, 5, 3, 5, Cell.BUILT);
        w.set(5, 3, 2, Cell.BUILT); // 只有邊碰到
        assertEquals(new ClaimBox(0, 0, 0, 5, 3, 4), BuildingFinder.find(w, 0, 1, 2, -1, 1, 2).box());
    }

    @Test void naturalStoneHouseIsFoundFromInside() {
        Fake w = new Fake();
        w.house(0, 0, 6, 4, 6, Cell.NATURAL);
        assertEquals(Outcome.NOT_A_HOUSE, BuildingFinder.find(w, 0, 1, 2, -1, 1, 2).outcome(), "從外面看不出來");
        var inside = BuildingFinder.find(w, 0, 1, 2, 1, 1, 2);
        assertEquals(Outcome.ROOM, inside.outcome());
        assertEquals(new ClaimBox(0, -1, 0, 5, 3, 5), inside.box(), "含牆、屋頂和地板");
    }

    @Test void rowOfShopsFallsBackToTheRoomYouPointAt() {
        Fake w = new Fake();
        for (int i = 0; i < 8; i++) w.house(i * 6, 0, 7, 4, 7, Cell.BUILT); // 共用牆，連成 49 格寬
        assertEquals(Outcome.TOO_BIG, BuildingFinder.find(w, 0, 1, 3, -1, 1, 3).outcome());
        var room = BuildingFinder.find(w, 6, 1, 3, 7, 1, 3);
        assertEquals(Outcome.ROOM, room.outcome());
        assertEquals(new ClaimBox(6, -1, 0, 12, 3, 6), room.box());
    }

    @Test void groundAndLoneFurnitureAreNotHouses() {
        Fake w = new Fake();
        w.set(3, 0, 3, Cell.BUILT);
        assertEquals(Outcome.NOT_A_HOUSE, BuildingFinder.find(w, 3, 0, 3, 3, 1, 3).outcome());
        assertEquals(Outcome.NOT_A_HOUSE, BuildingFinder.find(w, 8, -1, 8, 8, 0, 8).outcome());
        assertFalse(BuildingFinder.find(w, 8, -1, 8, 8, 0, 8).ok());
    }

    @Test void flatCornersGrowIntoOneStorey() {
        assertEquals(5, ClaimBox.corners(5, 64, 5, 1, 64, 1).sizeY());
        assertEquals(5, ClaimBox.corners(5, 65, 5, 1, 64, 1).sizeY());
        assertEquals(new ClaimBox(1, 60, 1, 5, 66, 5), ClaimBox.corners(5, 66, 5, 1, 60, 1));
    }

    @Test void pushMovesOnlyThatFaceAndStopsAtLimits() {
        ClaimBox b = new ClaimBox(0, 0, 0, 4, 4, 4);
        assertEquals(new ClaimBox(0, 0, 0, 4, 5, 4), b.push(1, 1));
        assertEquals(new ClaimBox(0, 0, -1, 4, 4, 4), b.push(2, 1));
        assertEquals(new ClaimBox(1, 0, 0, 4, 4, 4), b.push(4, -1));
        for (int face = 0; face < 6; face++) {
            assertFalse(b.push(face, 99).tooBig(), "face " + face);
            ClaimBox small = b.push(face, -99);
            assertTrue(small.sizeX() >= 1 && small.sizeY() >= 1 && small.sizeZ() >= 1, "face " + face);
        }
        assertEquals(PlaceModel.MAX_Y, b.push(1, 99).sizeY());
    }

    @Test void aimedFaceIsTheOneYouSee() {
        ClaimBox b = new ClaimBox(0, 0, 0, 4, 4, 4);
        assertEquals(4, b.aimedFace(-10, 2, 2, 1, 0, 0), "從西邊看是西面");
        assertEquals(5, b.aimedFace(2, 2, 2, 1, 0, 0), "在裡面往東看是東面");
        assertEquals(1, b.aimedFace(2, 20, 2, 0, -1, 0));
        assertEquals(0, b.aimedFace(2, 2, 2, 0, -1, 0));
        assertEquals(3, b.aimedFace(2, 2, 20, 0, 0, -1));
        assertEquals(2, b.aimedFace(2, 2, 2, 0, 0, -1));
        assertEquals(-1, b.aimedFace(-10, 2, 2, -1, 0, 0), "背對著");
        assertEquals(-1, b.aimedFace(-10, 20, 2, 1, 0, 0), "看歪了");
    }

    @Test void containsAndOverlap() {
        ClaimBox b = new ClaimBox(0, 0, 0, 4, 4, 4);
        assertTrue(b.contains(4, 4, 4, 0));
        assertFalse(b.contains(5, 4, 4, 0));
        assertTrue(b.contains(5, 4, 4, 1));
        assertTrue(b.overlaps(new ClaimBox(4, 4, 4, 9, 9, 9)));
        assertFalse(b.overlaps(new ClaimBox(5, 0, 0, 9, 4, 4)));
    }

    @Test void namesAndSummary() {
        var bed = PlaceModel.SlotType.BED;
        var counter = PlaceModel.SlotType.COUNTER;
        var work = PlaceModel.SlotType.WORK_SPOT;
        assertEquals("2 張床、1 個櫃台", ClaimText.summary(List.of(bed, counter, bed)));
        assertEquals("", ClaimText.summary(List.of()));
        assertEquals("鐵匠鋪", ClaimText.suggestName(List.of(work), List.of("鐵砧工位"), List.of()));
        assertEquals("店面3", ClaimText.suggestName(List.of(counter, bed), List.of(), List.of("店面", "店面2")));
        assertEquals("住家", ClaimText.suggestName(List.of(bed, work), List.of("儲物工位"), List.of()));
        assertEquals("我的建築", ClaimText.suggestName(List.of(), List.of(), List.of()));
    }

    @Test void hintPhrasesAreNeverSplitInTheMiddle() {
        String s = ClaimText.idle(true) + "　Ctrl+滾輪：換模式　Shift+右鍵：選單";
        for (int w : new int[]{456, 400, 300, 200}) {
            var lines = HudText.phrases(s, w);
            assertEquals(s, String.join("　", lines), "一個字都不能少");
            for (String l : lines) assertTrue(HudText.estWidth(l) <= w && !l.startsWith("："), w + ":" + l);
        }
        assertTrue(HudText.phrases("", 100).isEmpty());
        assertTrue(HudText.phrases("左鍵左鍵左鍵左鍵左鍵左鍵左鍵", 80).size() > 1);
    }

    @Test void hintsAlwaysSayWhatRightClickDoes() {
        ClaimBox b = new ClaimBox(0, 0, 0, 8, 4, 6);
        assertTrue(ClaimText.corner(b).contains("寬9×高5×深7") && ClaimText.corner(b).contains("右鍵"));
        assertTrue(ClaimText.corner(new ClaimBox(0, 0, 0, 40, 4, 6)).contains("太大"));
        assertTrue(ClaimText.draft(b, true, "Alt").contains("右鍵：認領"));
        assertTrue(ClaimText.draft(b, false, "Alt").contains("右鍵：改圈那一棟"));
        assertTrue(ClaimText.saved("麵包店", 2).contains("右鍵：開管理頁"));
        assertTrue(ClaimText.idle(true).contains("右鍵：自動圈這棟"));
    }
}
