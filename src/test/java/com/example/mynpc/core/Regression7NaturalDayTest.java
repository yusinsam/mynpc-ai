package com.example.mynpc.core;

import com.example.mynpc.core.NpcStateMachine.Action;
import com.example.mynpc.core.NpcStateMachine.DutyPhase;
import com.example.mynpc.core.NpcStateMachine.Inputs;
import com.example.mynpc.core.NpcStateMachine.PrimaryState;
import com.example.mynpc.core.brain.FakeWorld;
import com.example.mynpc.core.brain.NpcBrain;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 檢討報告回歸 7 項＋自然一天（不切版，只加測試、不改 main 邏輯）。
 * 1 夜哨攻擊 2 晚上睡覺 3 店長站櫃台 4 招手觸發/沒綁場所白話原因
 * 5 字重疊（引用 GuiAuditTest，不重複實作） 6 組長同步（流程項）
 * 7 說在做沒在做（流程項）。6/7 只能斷言流程文件存在且寫明門檻，
 * 無法由 JUnit 證明同步真的發生過——誠實標 beta，靠流程執行。
 * 自然一天：FakeWorld 逐 tick 跑滿兩天（真走路/真躺床/真站位），
 * 斷言狀態時序 上班站位→傍晚休息→夜晚睡覺/夜哨站崗→隔天早上起床上班，
 * 非快轉單點。真 Minecraft 行為仍 beta（Gate B/C pending）。
 */
class Regression7NaturalDayTest {

    // ---------- 回歸 1：夜哨攻擊 ----------
    @Test void regression1NightWatchAttacksAtNight() {
        // 已派夜哨站崗就打，不被 canFight 二次擋（舊 bug：整晚站著看怪）
        assertTrue(NightPolicy.nightWatchDuty(true, true, false));
        assertTrue(PlaceModel.nightWatchDutyActive(true, true, false, false));
        assertFalse(PlaceModel.nightWatchDutyActive(true, false, true, false)); // 白天不站崗
        assertFalse(PlaceModel.nightWatchDutyActive(true, true, true, true));   // 僱傭中不守店
        // 夜班守衛入夜才主動打：13000 邊界
        assertFalse(NightPolicy.nightGuardActive(true, false, true, 12999));
        assertTrue(NightPolicy.nightGuardActive(true, false, true, 13000));
        assertTrue(NightPolicy.nightGuardActive(true, false, true, 18000));
        // 追太遠放棄回哨點，不被引走
        assertFalse(PlaceModel.nightWatchShouldAbandon(PlaceModel.NIGHT_WATCH_LEASH_RANGE));
        assertTrue(PlaceModel.nightWatchShouldAbandon(PlaceModel.NIGHT_WATCH_LEASH_RANGE + 1));
        // 狀態機：站崗/巡邏可攻擊，不可交易/僱傭/睡覺
        for (PrimaryState s : new PrimaryState[]{PrimaryState.GUARD_POST, PrimaryState.GUARD_PATROL}) {
            assertTrue(NpcStateMachine.canDo(s, Action.ATTACK), s.name());
            assertFalse(NpcStateMachine.canDo(s, Action.TRADE), s.name());
            assertFalse(NpcStateMachine.canDo(s, Action.HIRE), s.name());
            assertFalse(NpcStateMachine.canDo(s, Action.SLEEP), s.name());
        }
        // Brain：夜裡 23 點夜哨是站崗意圖，白天 12 點休息不找床
        var guard = new NpcBrain(new NpcBrain.Profile("夜哨", NpcBrain.Archetype.NIGHT_WATCH,
                18, 6, -1, false, 0));
        var night = guard.decide(new NpcBrain.Snapshot(0, 23, true, false, false, false,
                true, false, false, false));
        assertEquals(PrimaryState.GUARD_POST, night.state());
        assertEquals(NpcBrain.IntentKind.GO_POST, night.intents().get(0).kind());
        assertTrue(guard.canDoNow(night.state(), night.phase(), NpcBrain.Act.ATTACK, 0));
        var day = guard.decide(new NpcBrain.Snapshot(100, 12, true, false, false, false,
                true, false, false, false));
        assertEquals(PrimaryState.OFF_DUTY, day.state());
    }

    // ---------- 回歸 2：晚上睡覺 ----------
    @Test void regression2SleepsAtNight() {
        // 睡覺時段：先 GO_HOME 走去床邊，躺下才 SLEEPING（不宣稱假睡）
        assertEquals(PrimaryState.GO_HOME, NpcStateMachine.decide(new Inputs(
                true, false, false, false, false, false, DutyPhase.SLEEP, true, false)));
        assertEquals(PrimaryState.SLEEPING, NpcStateMachine.decide(new Inputs(
                true, false, false, false, false, false, DutyPhase.SLEEP, true, true)));
        // 睡中不交易/不僱傭/不移動/不閒聊，拒絕有白話原因
        for (Action a : new Action[]{Action.TRADE, Action.HIRE, Action.MOVE, Action.SPEAK_IDLE}) {
            assertFalse(NpcStateMachine.canDo(PrimaryState.SLEEPING, a), a.name());
            assertFalse(NpcStateMachine.blockReason(PrimaryState.SLEEPING, a).isBlank(), a.name());
        }
        assertTrue(NpcStateMachine.blockReason(PrimaryState.SLEEPING, Action.TRADE).contains("睡"));
        // 半夜怕怪往家/床跑，不被嚇離床（舊 bug：整晚逃怪到不了床）
        assertEquals(NightPolicy.FleeDest.HOME, NightPolicy.fleeDest(true, true));
        // 睡著不閒聊；診斷白話說正在睡覺
        assertTrue(Depth.idleTalkBlocked(Depth.Phase.SLEEP, false, false));
        assertTrue(Diagnosis.line(new Diagnosis.State("林好", "雜貨店", true, false,
                false, false, false, false, false, "睡覺")).contains("正在睡覺"));
        // 夜哨型別上不含睡眠：夜裡站崗、白天休息，永不 GO_HOME/SLEEPING
        for (DutyPhase p : DutyPhase.values()) {
            PrimaryState s = NpcStateMachine.decide(new Inputs(
                    true, false, false, false, true, false, p, false, false));
            assertNotEquals(PrimaryState.SLEEPING, s);
            assertNotEquals(PrimaryState.GO_HOME, s);
        }
    }

    // ---------- 回歸 3：店長站櫃台 ----------
    @Test void regression3OwnerStandsAtCounter() {
        // 店長/店員站櫃台槽位，站位優先權店長最高
        assertEquals(PlaceModel.SlotType.COUNTER, PlaceModel.roleSlot(PlaceModel.Role.OWNER));
        assertEquals(PlaceModel.SlotType.COUNTER, PlaceModel.roleSlot(PlaceModel.Role.CLERK));
        assertTrue(PlaceModel.priority(PlaceModel.Role.OWNER)
                > PlaceModel.priority(PlaceModel.Role.CLERK));
        assertTrue(PlaceModel.priority(PlaceModel.Role.CLERK)
                > PlaceModel.priority(PlaceModel.Role.NIGHT_WATCH));
        // 站位候選不含櫃台本身那格（不會站上櫃台），先四鄰
        var counter = new PlaceModel.Pos(10, 64, 10);
        var cands = PlaceModel.standCandidates(counter, false);
        assertFalse(cands.contains(counter), "站位候選含櫃台本身會站上櫃台");
        assertEquals(1, Math.abs(cands.get(0).x() - counter.x())
                + Math.abs(cands.get(0).z() - counter.z()));
        // 到站判定 0.35 格內（組長門檻）；0.45 格與貼櫃台旁 1 格不算站好
        assertTrue(PlaceModel.atStandSpot(0.1225, 0.0));
        assertFalse(PlaceModel.atStandSpot(0.45 * 0.45, 0.0));
        assertFalse(PlaceModel.atStandSpot(1.0, 0.0));
        // Brain：上班沒到點位只准走去站位（不招手不交易）；到點位才營業/招手
        var owner = new NpcBrain(new NpcBrain.Profile("店長", NpcBrain.Archetype.SCHEDULED,
                6, 18, 22, true, 3));
        var walking = owner.decide(new NpcBrain.Snapshot(0, 10, true, false, false, false,
                false, false, true, false));
        assertEquals(PrimaryState.WORK, walking.state());
        assertEquals(NpcBrain.ActionPhase.MOVING, walking.phase());
        assertEquals(List.of(NpcBrain.IntentKind.GO_STAND),
                walking.intents().stream().map(NpcBrain.Intent::kind).toList());
        var standing = owner.decide(new NpcBrain.Snapshot(10_000, 10, true, false, false, false,
                true, false, true, false));
        assertEquals(NpcBrain.ActionPhase.AT_SPOT, standing.phase());
        assertTrue(standing.intents().stream().anyMatch(i ->
                i.kind() == NpcBrain.IntentKind.WAVE
                        || i.kind() == NpcBrain.IntentKind.TRADE_READY));
    }

    // ---------- 回歸 4：招手觸發 / 沒綁場所白話原因 ----------
    @Test void regression4WaveTriggerAndPlainReasons() {
        // 招手觸發：站到點位、工作時段、沒在忙、窗口內才招；夜哨永不
        assertTrue(PlaceModel.workGestureActive("OWNER", true, true, false, 0, 0));
        assertFalse(PlaceModel.workGestureActive("OWNER", true, false, false, 0, 0));
        assertFalse(PlaceModel.workGestureActive("OWNER", true, true, true, 0, 0));
        assertFalse(PlaceModel.workGestureActive("NIGHT_WATCH", true, true, false, 0, 0));
        // Brain 閘門拒絕必有原因碼（反靜默）
        var owner = new NpcBrain(new NpcBrain.Profile("店長", NpcBrain.Archetype.SCHEDULED,
                6, 18, 22, true, 3));
        assertEquals("NOT_AT_SPOT", owner.blockCode(PrimaryState.WORK,
                NpcBrain.ActionPhase.MOVING, NpcBrain.Act.WAVE, 0));
        var guard = new NpcBrain(new NpcBrain.Profile("夜哨", NpcBrain.Archetype.NIGHT_WATCH,
                18, 6, -1, false, 0));
        assertEquals("NIGHT_WATCH_NO_WAVE", guard.blockCode(PrimaryState.GUARD_POST,
                NpcBrain.ActionPhase.AT_SPOT, NpcBrain.Act.WAVE, 0));
        // 沒綁場所：綁定紀錄為空解出 null；未綁不擋僱傭、已綁擋且白話說明
        // （core 無專屬「沒綁場所」原因 API，此處測最接近的白話契約，beta）
        assertNull(PlaceModel.Binding.decode(""));
        assertNull(PlaceModel.Binding.decode(null));
        assertFalse(PlaceModel.hireBlockedByPlace(""));
        assertTrue(PlaceModel.hireBlockedByPlace("shop1"));
        assertTrue(PlaceModel.hireBlockedMessage("店長").contains("不能接個人僱傭"));
        // 沒綁場所的診斷仍給白話狀態，不空白不靜默
        String line = Diagnosis.line(new Diagnosis.State("林好", "", false, false,
                false, false, false, false, false, "上班中"));
        assertTrue(line.contains("林好") && line.contains("上班中"), line);
        // 全狀態×全動作：被擋必有白話原因（永不靜默失敗）
        for (PrimaryState s : PrimaryState.values())
            for (Action a : Action.values())
                if (!NpcStateMachine.canDo(s, a))
                    assertFalse(NpcStateMachine.blockReason(s, a).isBlank(), s + "/" + a);
        // ActionResult 失敗訊息空白時自動補白話
        assertFalse(ActionResult.fail("NO_PLACE", "").userMessage().isBlank());
    }

    // ---------- 回歸 5：字重疊（引用 GuiAuditTest） ----------
    @Test void regression5TextOverlapGuardedByGuiAudit() throws Exception {
        Path gui = Path.of("src/test/java/com/example/mynpc/core/GuiAuditTest.java");
        assertTrue(Files.isRegularFile(gui), "GuiAuditTest 不見了，字重疊防回歸失效");
        String src = Files.readString(gui);
        assertTrue(src.contains("everyScreenInitClearsWidgets"), "init clearWidgets 稽核被拿掉");
        assertTrue(src.contains("menuCollapsedAndExpandedNoOverlapAnyScale"), "選單重疊稽核被拿掉");
        assertTrue(src.contains("memberRowTextNotClippedAnyScale"), "成員列切字稽核被拿掉");
    }

    // ---------- 回歸 6/7：流程項（文件存在斷言，beta） ----------
    @Test void regression6LeaderSyncProcessDocExists() throws Exception {
        // 只能證明門檻寫在文件裡，不能證明每次真的同步過組長——beta
        Path doc = Path.of("docs/arch/PHASE3-CHECKPOINTS.md");
        assertTrue(Files.isRegularFile(doc), "組長 checkpoint 文件不見了");
        String src = Files.readString(doc);
        assertTrue(src.contains("組長"), "文件未提組長同步/裁決");
        assertTrue(src.contains("pending"), "Gate pending 標示被拿掉（未簽不宣稱通過）");
    }

    @Test void regression7NoClaimWithoutDoingProcessDocExists() throws Exception {
        // 只能證明「全勾才交、真人只驗體感」寫在矩陣裡，不能證明執行——beta
        Path doc = Path.of("docs/arch/TEST-MATRIX.md");
        assertTrue(Files.isRegularFile(doc), "測試分層矩陣不見了");
        String src = Files.readString(doc);
        assertTrue(src.contains("全勾才交"), "Gate 全勾才交門檻被拿掉");
        assertTrue(src.contains("真人只驗體感"), "真人不找低級錯誤原則被拿掉");
    }

    // ---------- 自然一天：店長＋夜哨完整一天＋隔天早上時序 ----------
    @Test void naturalDayOwnerAndNightWatchSequence() {
        var world = new FakeWorld(100, 0.5); // 每小時 100 tick，逐 tick 真走路
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("店長", NpcBrain.Archetype.SCHEDULED, 6, 18, 22, true, 3),
                0, 10, "stand:counter", -10, "bed:owner", 0));
        world.add(new FakeWorld.AgentConfig(
                new NpcBrain.Profile("夜哨", NpcBrain.Archetype.NIGHT_WATCH, 18, 6, -1, false, 0),
                5, 5, "stand:post", 0, "bed:none", 5));
        world.setPlayerNear(true);
        var r = world.run(2); // 兩天：含完整一天＋隔天早上起床上班
        assertTrue(r.ok(), () -> "自然一天不變量失敗：" + r.failures());
        assertTrue(r.sleeps() >= 2, "店長至少睡兩晚，實際 sleeps=" + r.sleeps());
        assertTrue(r.waves() >= 1, "店長站到櫃台且玩家在場應招手");

        // 店長時序（tick/100%24=小時）：凌晨睡→6點上班→18點休息→22點回家睡→隔天6點再上班
        assertSubsequence(r, "店長", new String[][]{
                {"GO_HOME", "0"}, {"SLEEPING", "0"}, {"WORK", "6"}, {"OFF_DUTY", "18"},
                {"GO_HOME", "22"}, {"SLEEPING", "22"}, {"WORK", "6"}, {"OFF_DUTY", "18"},
                {"GO_HOME", "22"}, {"SLEEPING", "22"}});
        // 夜哨時序：凌晨站崗→6點休息→18點上崗→隔天6點休息→18點再上崗，永不睡
        assertSubsequence(r, "夜哨", new String[][]{
                {"GUARD_POST", "0"}, {"OFF_DUTY", "6"}, {"GUARD_POST", "18"},
                {"OFF_DUTY", "6"}, {"GUARD_POST", "18"}});
        // 事件層：店長真躺床且早上釋放床；夜哨永不睡、永不招手
        assertTrue(countEvent(r, "店長", "SLEEP") >= 2, "店長真躺床事件不足");
        assertTrue(countEvent(r, "店長", "WAKE_RELEASE") >= 2, "店長早上起床釋放床不足");
        assertEquals(0, countEvent(r, "夜哨", "SLEEP"), "夜哨不該睡");
        assertEquals(0, countEvent(r, "夜哨", "WAVE"), "夜哨不該招手");
        // 招手只發生在店長上班時段（6–18 點），不在夜裡亂招
        r.trace().entries().stream()
                .filter(e -> e.event().equals("WAVE"))
                .forEach(e -> {
                    long hour = (e.tick() / 100) % 24;
                    assertTrue(hour >= 6 && hour < 18,
                            "招手發生在非上班時段 hour=" + hour + " tick=" + e.tick());
                });
        // 結尾（第二天夜裡）：店長躺在床上、夜哨站在哨點
        assertTrue(world.inBedOf("店長"), "第二天夜裡店長應躺床");
        assertEquals(-10.0, world.xOf("店長"), 0.35, "店長應在床邊");
        assertFalse(world.inBedOf("夜哨"), "夜哨不該躺床");
        assertEquals(5.0, world.xOf("夜哨"), 0.35, "夜哨應在哨點");
    }

    private static long countEvent(FakeWorld.Result r, String npc, String event) {
        return r.trace().entries().stream()
                .filter(e -> e.npcId().equals(npc) && e.event().equals(event)).count();
    }

    /** 斷言某 NPC 的 STATE 變化依序出現（狀態＋小時），tick 嚴格遞增。 */
    private static void assertSubsequence(FakeWorld.Result r, String npc, String[][] expected) {
        var states = r.trace().entries().stream()
                .filter(e -> e.npcId().equals(npc) && e.event().equals("STATE")).toList();
        int idx = 0;
        long lastTick = -1;
        for (var e : states) {
            if (idx >= expected.length) break;
            long hour = (e.tick() / 100) % 24;
            if (e.detail().equals(expected[idx][0])
                    && hour == Long.parseLong(expected[idx][1])) {
                assertTrue(e.tick() > lastTick, npc + " 時序 tick 未遞增");
                lastTick = e.tick();
                idx++;
            }
        }
        assertEquals(expected.length, idx,
                () -> npc + " 時序缺段，timeline=" + r.timeline());
    }
}
