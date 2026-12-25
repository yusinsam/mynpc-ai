package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 指揮棒：隊形、守點地點存取、命令白名單。 */
class FormationTest {
    @Test void everyShapeGivesThirtyOneDistinctCellsWithCaptainInTheMiddle() {
        for (var kind : Formation.Kind.values()) for (int facing = 0; facing < 4; facing++) {
            Set<Formation.Slot> seen = new HashSet<>();
            for (int i = 0; i < 31; i++) assertTrue(seen.add(Formation.slot(kind, i, facing)), kind + " " + facing + " #" + i);
            assertEquals(new Formation.Slot(0, 0), Formation.slot(kind, 0, facing));
        }
    }

    @Test void nobodyStandsRightNextToAnother() {
        for (var kind : Formation.Kind.values()) for (int a = 0; a < 25; a++) for (int b = 0; b < a; b++) {
            var p = Formation.slot(kind, a, 0);
            var q = Formation.slot(kind, b, 0);
            assertTrue(Math.max(Math.abs(p.dx() - q.dx()), Math.abs(p.dz() - q.dz())) >= 2, kind + " " + a + "/" + b);
        }
    }

    @Test void lineSpreadsSidewaysAndColumnGoesBack() {
        // 面向北（負 z）：橫排只差 x；縱隊越後面 z 越大
        for (int i = 1; i < 9; i++) assertEquals(0, Formation.slot(Formation.Kind.LINE, i, 2).dz());
        assertEquals(2, Formation.slot(Formation.Kind.LINE, 9, 2).dz());
        assertEquals(4, Formation.slot(Formation.Kind.COLUMN, 4, 2).dz());
        // 面向東（正 x）：縱隊往負 x 排
        assertEquals(-4, Formation.slot(Formation.Kind.COLUMN, 4, 3).dx());
    }

    @Test void smallRingIsBalanced() {
        int x = 0, z = 0;
        for (int i = 0; i < 5; i++) { x += Formation.slot(Formation.Kind.RING, i, 0).dx(); z += Formation.slot(Formation.Kind.RING, i, 0).dz(); }
        assertEquals(0, x); assertEquals(0, z);
    }

    @Test void facingMatchesMinecraftYaw() {
        assertEquals(0, Formation.facing(0)); assertEquals(1, Formation.facing(90));
        assertEquals(2, Formation.facing(-180)); assertEquals(3, Formation.facing(-90)); assertEquals(0, Formation.facing(359));
        assertEquals(new Formation.Slot(0, 1), Formation.forward(0)); assertEquals(new Formation.Slot(1, 0), Formation.forward(3));
    }

    @Test void postSurvivesSquadSaveAndBadDataIsIgnored() {
        var post = new Formation.Post("minecraft:overworld", -12, -60, 300, 3, Formation.Kind.LINE);
        var saved = OrgModel.decodeSquad(OrgModel.encodeSquad(new OrgModel.Squad("s1", "kingdom", "一隊", "cap", "FOLLOW").ordered("MOVE", 90, "owner", post.encode())));
        assertEquals(post, Formation.parsePost(saved.post()).orElseThrow());
        assertEquals("", saved.ordered("STAY", 95, "owner").post(), "換命令就忘掉舊地點");
        for (String bad : new String[]{null, "", "a;b", "d;1;2;x;0;RING", ";1;2;3;0;RING"}) assertTrue(Formation.parsePost(bad).isEmpty(), "" + bad);
        assertEquals("", OrgModel.decodeSquad("s1|kingdom|一隊|cap|STAY|5|x").post(), "舊存檔沒有這一欄");
    }

    @Test void onlyStayAndMoveHoldPosition() {
        assertTrue(OrgTree.validOrder("MOVE") && OrgTree.validOrder("REST"));
        assertTrue(OrgTree.holdsPosition("STAY") && OrgTree.holdsPosition("MOVE"));
        for (String o : new String[]{"FOLLOW", "PATROL", "REST", null}) assertFalse(OrgTree.holdsPosition(o));
        assertTrue(TradeItemPolicy.isBlacklisted("mynpc:command_baton"), "指揮棒不能拿去賣");
    }
}
