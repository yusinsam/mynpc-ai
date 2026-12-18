package com.example.mynpc.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Slice 0 L1：core 純邏輯測試，紅燈不交付。 */
class CorePolicyTest {

    // ---- 交易物品政策：註冊表放行＋黑名單（存在性在 platform 查）----
    @Test void tradePolicyAllowsModItems() {
        assertTrue(TradeItemPolicy.isSellableId("farmersdelight:tomato"));
        assertTrue(TradeItemPolicy.isSellableId("create:chocolate_glazed_berries"));
        assertEquals("minecraft:bread", TradeItemPolicy.normalize("bread"));
        assertEquals("farmersdelight:tomato",
                TradeItemPolicy.normalize(" FarmersDelight:Tomato "));
    }

    @Test void tradePolicyBlacklistAndBadFormat() {
        assertFalse(TradeItemPolicy.isSellableId("minecraft:emerald")); // 貨幣防套利
        assertFalse(TradeItemPolicy.isSellableId("emerald"));
        assertFalse(TradeItemPolicy.isSellableId("minecraft:bedrock"));
        assertFalse(TradeItemPolicy.isSellableId(""));
        assertFalse(TradeItemPolicy.isSellableId(null));
        assertFalse(TradeItemPolicy.isSellableId("a:b:c"));
        assertFalse(TradeItemPolicy.isSellableId("bad id!"));
    }

    // ---- 護主遲滯：鎖 18 / 棄 22，邊界徘徊不反覆 ----
    @Test void guardHysteresis() {
        assertTrue(HireGuardPolicy.shouldLock(18.0));
        assertFalse(HireGuardPolicy.shouldLock(18.1));
        assertFalse(HireGuardPolicy.shouldAbandon(10, 20));   // 已鎖定 20 格不放棄
        assertFalse(HireGuardPolicy.shouldAbandon(10, 22));
        assertTrue(HireGuardPolicy.shouldAbandon(10, 22.1));
        assertTrue(HireGuardPolicy.shouldAbandon(20.1, 10)); // 傭兵被帶太遠
        assertTrue(HireGuardPolicy.LOCK_RANGE < HireGuardPolicy.ABANDON_TARGET_RANGE);
    }

    // ---- 僱主誤傷滑窗 ----
    @Test void employerHitWindow() {
        List<Long> hits = List.of(0L, 50L, 100L, 150L, 200L);
        assertEquals(5, HireGuardPolicy.countHitsInWindow(hits, 200));
        assertEquals(4, HireGuardPolicy.countHitsInWindow(hits, 201)); // 最舊出窗
        assertEquals(0, HireGuardPolicy.countHitsInWindow(hits, 1000));
        assertTrue(HireGuardPolicy.isWarningHit(2));
        assertTrue(HireGuardPolicy.isWarningHit(4));
        assertFalse(HireGuardPolicy.isWarningHit(3));
        assertTrue(HireGuardPolicy.isDismissHit(5));
        assertFalse(HireGuardPolicy.isDismissHit(4));
    }

    // ---- 蛋糕遷移冪等＋自訂不誤傷 ----
    @Test void merchantMigrationIdempotent() {
        var root = JsonParser.parseString("""
                {"id":"merchant_ama","trades":[
                  {"buy":{"item":"minecraft:emerald","count":2},
                   "buyB":{"item":"minecraft:wheat","count":3},
                   "sell":{"item":"minecraft:cake","count":1}}]}""").getAsJsonObject();
        var r1 = MerchantMigration.apply(root);
        assertTrue(r1.changed() && r1.cakeFixed() && r1.milkAdded());
        var r2 = MerchantMigration.apply(root); // 第二次不動
        assertFalse(r2.changed());
        assertEquals(2, root.getAsJsonArray("trades").size());
    }

    @Test void merchantMigrationLeavesCustomAlone() {
        var root = JsonParser.parseString("""
                {"id":"merchant_ama","trades":[
                  {"buy":{"item":"minecraft:emerald","count":5},
                   "sell":{"item":"minecraft:cake","count":1}},
                  {"buy":{"item":"minecraft:emerald","count":2},
                   "sell":{"item":"minecraft:milk_bucket","count":1}}]}""").getAsJsonObject();
        assertFalse(MerchantMigration.apply(root).changed()); // 自訂價不改、已有牛奶不補
        var other = JsonParser.parseString(
                "{\"id\":\"someone_else\",\"trades\":[]}").getAsJsonObject();
        assertFalse(MerchantMigration.apply(other).changed());
    }

    // ---- 粒子技能白名單＋夾限 ----
    @Test void particleSkillsClampAndFilter() {
        var ok = new ParticleSkills.ParticleSkill("flame", "combat", 1, 999, 9, 9, 9).clamped();
        assertNotNull(ok);
        assertEquals(ParticleSkills.MIN_INTERVAL_TICKS, ok.intervalTicks());
        assertEquals(ParticleSkills.MAX_COUNT, ok.count());
        assertNull(new ParticleSkills.ParticleSkill("lava", "combat", 20, 1, 0, 0, 0).clamped());
        assertNull(new ParticleSkills.ParticleSkill("flame", "explode", 20, 1, 0, 0, 0).clamped());
        assertEquals(ParticleSkills.MAX_SKILLS, ParticleSkills.normalize(List.of(
                ok, ok, ok, ok, ok, ok)).size());
    }

    // ---- 作息階段 ----
    @Test void schedulePhases() {
        var s = Depth.Schedule.DEFAULT;
        assertEquals(Depth.Phase.WORK, Depth.phaseAt(s, 1000));
        assertEquals(Depth.Phase.SLEEP, Depth.phaseAt(s, 20000));
    }
}
