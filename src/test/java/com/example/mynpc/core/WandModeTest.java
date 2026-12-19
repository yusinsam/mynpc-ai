package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.example.mynpc.core.WandMode.Target;

class WandModeTest {
    @Test void defaultInspectAndCycleWraps() {
        assertEquals(WandMode.INSPECT, WandMode.fromName(null));
        assertEquals(WandMode.INSPECT, WandMode.fromName("亂寫"));
        assertEquals(WandMode.PLACE, WandMode.INSPECT.cycle(1));
        assertEquals(WandMode.SPOT, WandMode.INSPECT.cycle(-1)); // alpha1.16 瘦身三模式
        assertEquals(WandMode.INSPECT, WandMode.SPOT.cycle(1));
    }
    /** 統一極性：左=主要/設定、右=次要/移除。 */
    @Test void leftPrimaryRightSecondary() {
        assertEquals("select", WandMode.INSPECT.actionFor(Target.NPC, true, false));
        assertEquals("edit", WandMode.INSPECT.actionFor(Target.NPC, false, false));
        assertEquals("corner1", WandMode.PLACE.actionFor(Target.BLOCK, true, false));
        assertEquals("corner2", WandMode.PLACE.actionFor(Target.BLOCK, false, false));
        assertEquals("radius", WandMode.PLACE.actionFor(Target.BLOCK, true, true));
        assertEquals("set_spot", WandMode.SPOT.actionFor(Target.BLOCK, true, false));
        assertEquals("clear_spot", WandMode.SPOT.actionFor(Target.BLOCK, false, false));
        assertEquals("route_add", WandMode.ROUTE.actionFor(Target.BLOCK, true, false));
        assertEquals("route_remove", WandMode.ROUTE.actionFor(Target.BLOCK, false, false));
        assertEquals("bind", WandMode.BIND.actionFor(Target.NPC, true, false));
        assertEquals("unbind", WandMode.BIND.actionFor(Target.NPC, false, false));
        assertEquals("none", WandMode.INSPECT.actionFor(Target.BLOCK, true, false));
        assertEquals("none", WandMode.INSPECT.actionFor(Target.BLOCK, false, false));
        // alpha1.15：設站位/巡邏路線左鍵點 NPC 直接選對象，不再死路；圈房子不誤選
        assertEquals("select", WandMode.SPOT.actionFor(Target.NPC, true, false));
        assertEquals("select", WandMode.ROUTE.actionFor(Target.NPC, true, false));
        assertEquals("none", WandMode.PLACE.actionFor(Target.NPC, true, false));
        for (WandMode m : new WandMode[]{WandMode.PLACE, WandMode.SPOT, WandMode.ROUTE})
            assertEquals("none", m.actionFor(Target.NPC, false, false));
    }
    @Test void panelAndUndo() {
        assertEquals("panel", WandMode.PLACE.actionFor(Target.AIR, false, true));
        assertEquals("undo", WandMode.PLACE.actionFor(Target.AIR, true, true));
        assertEquals("state", WandMode.PLACE.actionFor(Target.AIR, false, false));
        assertTrue(WandMode.ROUTE.hudLine("米米", "").contains("巡邏路線：左鍵加巡邏點、右鍵移除巡邏點"));
        assertTrue(WandMode.ROUTE.hudLine("米米", "").contains("Ctrl+滾輪切模式"));
    }
    @Test void diagnosisShowsRole() {
        var s = new Diagnosis.State("aa", "我的建築", false, false, false, false,
                false, false, false, "工作中", false, "店主");
        assertEquals("aa・店主：工作中（我的建築）", Diagnosis.line(s));
        var custom = new Diagnosis.State("aa", "我的建築", false, false, false, false,
                false, false, false, "工作中", false,
                PlaceModel.roleShort("CLERK", "廚師"));
        assertTrue(Diagnosis.line(custom).startsWith("aa・廚師："));
        var none = new Diagnosis.State("aa", "", false, false, false, false,
                false, false, false, "工作中", false, PlaceModel.roleShort("", ""));
        assertEquals("aa：工作中", Diagnosis.line(none));
    }

    @org.junit.jupiter.api.Test
    void hudWrapNeverExceedsScreen() {
        String hud = WandMode.SPOT.hudLine("阿嬤商人・林好・店員", "aa");
        for (int w : new int[]{480, 427, 320, 240}) {
            var lines = HudText.wrap(hud, w - 16);
            org.junit.jupiter.api.Assertions.assertFalse(lines.isEmpty());
            for (String l : lines)
                org.junit.jupiter.api.Assertions.assertTrue(HudText.estWidth(l) <= w - 16, w + ":" + l);
        }
    }

    @org.junit.jupiter.api.Test
    void selectionNotStaleAcrossModes() {
        org.junit.jupiter.api.Assertions.assertTrue(WandMode.INSPECT.hudLine("林好・店員", "aa").startsWith("選取：林好"));
        String spot = WandMode.SPOT.hudLine("林好・店員", "aa");
        org.junit.jupiter.api.Assertions.assertTrue(spot.startsWith("對象：林好"), spot);
        org.junit.jupiter.api.Assertions.assertFalse(spot.contains("店面：aa"), spot);
        org.junit.jupiter.api.Assertions.assertFalse(WandMode.PLACE.hudLine("林好・店員", "aa").contains("林好"));
        org.junit.jupiter.api.Assertions.assertFalse(WandMode.BIND.hudLine("林好・店員", "aa").contains("林好"));
        // alpha1.15 選取跨模式保留（HUD 不顯示≠清除）：看狀態選人後
        // Ctrl+滾輪經圈房子到巡邏路線，對象還在，不再永遠沒對象
        // alpha1.16 瘦身：看狀態->圈房子->設站位（路線併入 Shift+左鍵），選取全程保留
        WandMode m = WandMode.INSPECT;
        for (int i = 0; i < 2; i++) { m = m.cycle(1); org.junit.jupiter.api.Assertions.assertTrue(m.keepsSelection(), m.name()); }
        org.junit.jupiter.api.Assertions.assertEquals(WandMode.SPOT, m);
        org.junit.jupiter.api.Assertions.assertEquals("route_add", WandMode.SPOT.actionFor(Target.BLOCK, true, true));
    }
}
