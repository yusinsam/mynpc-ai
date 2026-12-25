package com.example.mynpc.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BehaviorProfileTest {
    private static final java.util.Set<String> ALL = java.util.Set.of("flee", "retaliate");

    private static BehaviorProfile of(int temper, boolean fighter, String... traits) {
        return BehaviorProfile.resolve(temper, List.of(traits), fighter);
    }

    @Test
    void ordinaryPersonKeepsOldDistances() {
        BehaviorProfile p = BehaviorProfile.DEFAULT;
        assertEquals(16.0, p.aggroRange());
        assertEquals(12.0, p.followAggroRange());
        assertEquals(20.0, p.guardLeash());
        assertEquals(24.0, p.nightLeash());
        assertTrue(p.shouldRetreat(8, 20));
        assertFalse(p.shouldRetreat(9, 20));
        assertEquals("", p.promptSentence(ALL), "普通人不塞廢話進 prompt");
    }

    @Test
    void personalityChangesWhatTwoGuardsDo() {
        BehaviorProfile brave = of(3, true, "brave", "grudging"), timid = of(1, true, "timid");
        assertTrue(brave.aggroRange() > timid.aggroRange() + 6, brave.diag() + " / " + timid.diag());
        assertTrue(brave.guardLeash() > timid.guardLeash() + 6);
        assertTrue(brave.retreatHpRatio() < timid.retreatHpRatio());
        assertEquals(BehaviorProfile.NightTier.INTERCEPT, brave.nightTier());
        assertEquals(BehaviorProfile.NightTier.PASSIVE, timid.nightTier());
        assertNotEquals(brave.promptSentence(ALL), timid.promptSentence(ALL));
    }

    @Test
    void timidCivilianFleesAtOnceButTimidFighterUsesThreshold() {
        assertTrue(of(2, false, "timid").shouldRetreat(20, 20));
        assertFalse(of(2, true, "timid").shouldRetreat(20, 20));
        assertTrue(of(2, true, "timid").shouldRetreat(10, 20));
    }

    /** 全部合法特質組合：夾限與「追擊比索敵遠」恆成立，否則邊界上會反覆鎖定又放棄。 */
    @Test
    void invariantsHoldForEveryCombination() {
        List<String> ids = new ArrayList<>(Traits.ALL.keySet());
        for (int mask = 0; mask < 1 << ids.size(); mask++) {
            List<String> traits = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) if ((mask >> i & 1) == 1) traits.add(ids.get(i));
            for (int temper = 0; temper <= 4; temper += 2) {
                BehaviorProfile p = BehaviorProfile.resolve(temper, traits, (mask & 1) == 0);
                assertTrue(p.aggroMult() >= 0.5 && p.aggroMult() <= 1.6);
                assertTrue(p.retreatHpRatio() >= 0 && p.retreatHpRatio() <= 0.65);
                if (p.fighter()) assertTrue(p.aggroMult() >= 0.6 && p.retreatHpRatio() <= 0.60, p.diag());
                else assertTrue(p.aggroMult() <= 1.3 && p.retreatHpRatio() >= 0.15, p.diag());
                assertTrue(p.guardLeash() >= p.aggroRange() + 4 && p.guardLeash() <= 32);
                assertTrue(p.nightLeash() >= p.aggroRange() + 4 && p.nightLeash() <= 32);
            }
        }
    }

    /** 反差要數值極端又有性格來源才成立；普通人與單一特質不會亂跳出來。 */
    @Test
    void contrastNeedsExtremeValuesAndASource() {
        assertEquals(BehaviorProfile.Contrast.NONE, BehaviorProfile.DEFAULT.contrast());
        assertEquals(BehaviorProfile.Contrast.WARN_THEN_RETREAT, of(1, true, "timid").contrast());
        assertEquals(BehaviorProfile.Contrast.NONE, of(1, false, "timid").contrast(), "膽小平民直接逃，不算反差");
        assertEquals(BehaviorProfile.Contrast.DEFEND_STALL, of(4, false, "brave", "ruthless").contrast());
        assertEquals(BehaviorProfile.Contrast.NONE, of(4, true, "brave", "ruthless").contrast(), "會打架的人本來就會打");
    }

    /** 模塊關掉的事，AI 和畫面都不能說他會做。 */
    @Test
    void onlyClaimsWhatEnabledModulesReallyDo() {
        BehaviorProfile timid = of(1, true, "timid"), bold = of(4, false, "brave", "ruthless");
        java.util.Set<String> none = java.util.Set.of();
        assertTrue(timid.promptSentence(ALL).contains("先喊人再退") && timid.playerSummary(ALL).contains("先喊人再退"));
        assertFalse(timid.promptSentence(none).contains("先喊人再退") || timid.playerSummary(none).contains("先喊人再退"));
        assertTrue(bold.promptSentence(ALL).contains("攤位") && bold.playerSummary(ALL).contains("攤位"));
        assertFalse(bold.promptSentence(none).contains("攤位") || bold.playerSummary(none).contains("攤位"));
    }

    /** 除錯行要看得出每個性格各加減多少。 */
    @Test
    void diagShowsEachContribution() {
        assertTrue(of(1, true, "timid").diag().matches("(?s).*\\(索敵[+-]\\d\\.\\d\\d 追擊[+-]\\d\\.\\d\\d 撤退[+-]\\d\\.\\d\\d\\).*"),
                of(1, true, "timid").diag());
    }

    @Test
    void hireLeashKeepsAGap() {
        assertTrue(HireGuardPolicy.ABANDON_TARGET_RANGE >= HireGuardPolicy.LOCK_RANGE + 4);
        assertTrue(HireGuardPolicy.ABANDON_NPC_RANGE >= HireGuardPolicy.LOCK_RANGE + 4);
    }

    @Test
    void promptCarriesNoNumbers() {
        for (String t : Traits.ALL.keySet()) {
            assertFalse(of(4, true, t).promptSentence(ALL).matches(".*\\d.*"), t);
        }
    }

    @Test
    void doorBiasOnlyChangesScoreNotEligibility() {
        for (var y : BehaviorProfile.DoorYield.values()) {
            assertEquals(Double.MAX_VALUE, DoorPolicy.yieldScore(-1.5, 2.4, 2.5, 1.4, 1.5, y));
            assertEquals(Double.MAX_VALUE, DoorPolicy.yieldScore(-1.5, -2.4, 2.5, 1.4, 0.2, y));
        }
        // 近的 2.0 格 vs 遠的 2.9 格：蠻橫的人挑近的，客氣的人挑遠的
        var low = BehaviorProfile.DoorYield.LOW;
        var high = BehaviorProfile.DoorYield.HIGH;
        assertTrue(DoorPolicy.yieldScore(-1.5, -1.9, 2.0, 0.6, 1.2, low) < DoorPolicy.yieldScore(-1.5, -2.8, 2.9, 1.6, 1.2, low));
        assertTrue(DoorPolicy.yieldScore(-1.5, -2.8, 2.9, 1.6, 1.2, high) < DoorPolicy.yieldScore(-1.5, -1.9, 2.0, 0.6, 1.2, high));
        assertEquals(low, of(4, false, "ruthless").doorYield());
        assertEquals(high, of(1, false, "kind").doorYield());
    }

    @Test
    void bedModeAndBindingLabels() {
        assertEquals(BehaviorProfile.BedMode.STRICT_OWNER, of(2, false, "greedy").bedMode());
        assertEquals(BehaviorProfile.BedMode.FLEX_POOL, BehaviorProfile.DEFAULT.bedMode());
        assertEquals("床被老陳占用", BindingStatus.occupied("老陳").label("床"));
        assertFalse(BindingStatus.UNKNOWN.broken(), "看不到不等於壞了");
        assertTrue(BindingStatus.invalid("床不見了").broken());
    }
}
