package com.example.mynpc.core.brain;

import com.example.mynpc.core.NpcStateMachine;
import com.example.mynpc.core.NpcStateMachine.PrimaryState;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Phase 2 決策核心（core.brain，純 Java、零 Minecraft 依賴、尚未接舊行為）。
 *
 * 單向管線：Snapshot（感知）→ NpcBrain.decide → Decision（意圖）→
 * 執行層（Phase 3 接線）→ 物理結果回 Snapshot 對帳。
 * Brain 只做決策：不移動、不開門、不躺床、不改世界。
 *
 * 雙軸：PrimaryState（唯一主狀態，沿用 NpcStateMachine）× ActionPhase
 * （移動中／到點站穩／執行中／受阻）。沒 AT_SPOT 不招手，宣稱睡必對帳
 * inBed——這正是 alpha5.1 真人驗收爆掉、舊 daytest 只驗標籤沒抓到的洞。
 */
public final class NpcBrain {

    /** NPC 邏輯大類（測試分層 N1 以此分組）。 */
    public enum Archetype { SCHEDULED, NIGHT_WATCH, HIRED, FREE }

    public enum ActionPhase { MOVING, AT_SPOT, ACTING, BLOCKED, RESTING }

    /** 擴充動作集：舊 canDo 五動作＋招手／閒聊，全部單點閘門。 */
    public enum Act { SPEAK_IDLE, SPEAK_CRITICAL, TRADE, HIRE, SLEEP, MOVE, ATTACK, WAVE }

    public enum IntentKind { GO_STAND, GO_BED, GO_POST, STAY, WAVE, SPEAK, TRADE_READY, FIGHT, FOLLOW }

    /** 意圖：執行層唯一輸入。epoch 防舊世代異步回傳污染新狀態。 */
    public record Intent(IntentKind kind, String targetKey, long epoch) {}

    /** 靜態身分與作息（定義層，零座標；座標屬世界實例）。 */
    public record Profile(String id, Archetype archetype, int workStartHour, int workEndHour,
                          int sleepStartHour, boolean seeksBed, int slotPriority) {
        public Profile {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("id 不可空白");
        }
    }

    /** 感知快照：唯讀輸入，物理真值（inBed/atSpot）由執行層對帳填入。 */
    public record Snapshot(long tick, int hour, boolean alive, boolean crisis,
                           boolean interacting, boolean hasRoute, boolean atSpot,
                           boolean inBed, boolean playerNear, boolean pathBlocked) {}

    /** 決策輸出：狀態＋階段＋意圖＋受阻原因碼（永不靜默）。 */
    public record Decision(PrimaryState state, ActionPhase phase, List<Intent> intents,
                           String blockedReasonCode, long sleepCycleId) {
        public boolean blocked() { return !blockedReasonCode.isEmpty(); }
    }

    private final Profile profile;
    private final Deque<Intent> manualQueue = new ArrayDeque<>();
    private long epoch = 0;
    private long sleepCycleId = 0;
    private boolean wasSleepPhase = false;
    private long lastWaveTick = Long.MIN_VALUE / 2;
    private PrimaryState lastState = PrimaryState.IDLE;

    public NpcBrain(Profile profile) { this.profile = profile; }
    public Profile profile() { return profile; }
    public long epoch() { return epoch; }
    public long sleepCycleId() { return sleepCycleId; }

    /** 人工指令（UI／魔杖／LLM 只准走這裡）：遞增 epoch，舊意圖全作廢。 */
    public void enqueueManual(IntentKind kind, String targetKey) {
        epoch++;
        manualQueue.clear();
        manualQueue.addLast(new Intent(kind, targetKey == null ? "" : targetKey, epoch));
    }

    /** 單點動作閘門：狀態×階段×身分三重查表，全模組只准問這裡。 */
    public boolean canDoNow(PrimaryState state, ActionPhase phase, Act act, long tick) {
        if (state == PrimaryState.DEAD) return false;
        if (act == Act.WAVE) {
            // 招手鐵律：夜哨永不、沒站到點位不招、睡／走／戰／互動不招、冷卻 24 秒。
            if (profile.archetype() == Archetype.NIGHT_WATCH) return false;
            if (phase != ActionPhase.AT_SPOT) return false;
            if (state != PrimaryState.WORK && state != PrimaryState.OFF_DUTY) return false;
            return tick - lastWaveTick >= 480;
        }
        NpcStateMachine.Action legacy = switch (act) {
            case SPEAK_IDLE -> NpcStateMachine.Action.SPEAK_IDLE;
            case SPEAK_CRITICAL -> NpcStateMachine.Action.SPEAK_CRITICAL;
            case TRADE -> NpcStateMachine.Action.TRADE;
            case HIRE -> NpcStateMachine.Action.HIRE;
            case SLEEP -> NpcStateMachine.Action.SLEEP;
            case MOVE -> NpcStateMachine.Action.MOVE;
            case ATTACK -> NpcStateMachine.Action.ATTACK;
            case WAVE -> throw new IllegalStateException("WAVE 已在上方處理");
        };
        if (!NpcStateMachine.canDo(state, legacy)) return false;
        // 階段加嚴：移動中不交易、不閒聊；受阻只准講警告與移動重試。
        if (phase == ActionPhase.MOVING && (act == Act.TRADE || act == Act.SPEAK_IDLE)) return false;
        if (phase == ActionPhase.BLOCKED && act != Act.SPEAK_CRITICAL && act != Act.MOVE) return false;
        if (profile.archetype() == Archetype.NIGHT_WATCH && act == Act.SLEEP) return false;
        return true;
    }

    /** 拒絕必有原因碼（反靜默）：canDoNow=false 時永不回空字串。 */
    public String blockCode(PrimaryState state, ActionPhase phase, Act act, long tick) {
        if (canDoNow(state, phase, act, tick)) return "";
        if (act == Act.WAVE && profile.archetype() == Archetype.NIGHT_WATCH) return "NIGHT_WATCH_NO_WAVE";
        if (act == Act.WAVE && phase != ActionPhase.AT_SPOT) return "NOT_AT_SPOT";
        if (act == Act.WAVE) return "WAVE_COOLDOWN";
        return "STATE_" + state.name() + "_PHASE_" + phase.name();
    }

    private NpcStateMachine.DutyPhase dutyPhase(int hour) {
        if (profile.archetype() == Archetype.NIGHT_WATCH) {
            return inWindow(hour, profile.workStartHour(), profile.workEndHour())
                    ? NpcStateMachine.DutyPhase.WORK : NpcStateMachine.DutyPhase.REST;
        }
        if (inWindow(hour, profile.workStartHour(), profile.workEndHour()))
            return NpcStateMachine.DutyPhase.WORK;
        if (profile.seeksBed() && inWindow(hour, profile.sleepStartHour(), profile.workStartHour()))
            return NpcStateMachine.DutyPhase.SLEEP;
        return NpcStateMachine.DutyPhase.REST;
    }

    private static boolean inWindow(int hour, int start, int end) {
        if (start == end) return false;
        return start < end ? hour >= start && hour < end : hour >= start || hour < end;
    }

    /** 主決策：Snapshot → Decision。純函數式（除 epoch／睡眠週期／招手冷卻記帳）。 */
    public Decision decide(Snapshot s) {
        NpcStateMachine.DutyPhase phase = dutyPhase(s.hour());
        boolean sleepPhase = phase == NpcStateMachine.DutyPhase.SLEEP;
        if (sleepPhase && !wasSleepPhase) sleepCycleId++; // 新一晚：找床退避重置邊界
        wasSleepPhase = sleepPhase;

        PrimaryState state = NpcStateMachine.decide(new NpcStateMachine.Inputs(
                s.alive(), s.crisis(),
                profile.archetype() == Archetype.HIRED,
                s.interacting(),
                profile.archetype() == Archetype.NIGHT_WATCH,
                s.hasRoute(), phase, profile.seeksBed(), s.inBed()));
        lastState = state;

        // 人工意圖優先，但仍過閘門：睡著被下令交易照樣擋下並給原因碼。
        Intent manual = manualQueue.peekFirst();
        if (manual != null) {
            if (manual.epoch() != epoch) { manualQueue.pollFirst(); }
            else if (state == PrimaryState.DEAD || state == PrimaryState.SLEEPING
                    || state == PrimaryState.CRISIS) {
                return new Decision(state, ActionPhase.BLOCKED, List.of(),
                        "MANUAL_BLOCKED_BY_" + state.name(), sleepCycleId);
            } else {
                manualQueue.pollFirst();
                return new Decision(state, ActionPhase.ACTING, List.of(manual), "", sleepCycleId);
            }
        }

        if (s.pathBlocked() && state != PrimaryState.SLEEPING && state != PrimaryState.DEAD) {
            return new Decision(state, ActionPhase.BLOCKED,
                    List.of(new Intent(IntentKind.STAY, "", epoch)), "PATH_BLOCKED", sleepCycleId);
        }

        return switch (state) {
            case DEAD -> new Decision(state, ActionPhase.RESTING, List.of(), "", sleepCycleId);
            case CRISIS -> new Decision(state, ActionPhase.ACTING,
                    List.of(new Intent(IntentKind.FIGHT, "", epoch)), "", sleepCycleId);
            case HIRED -> new Decision(state, s.atSpot() ? ActionPhase.AT_SPOT : ActionPhase.MOVING,
                    List.of(new Intent(IntentKind.FOLLOW, "", epoch)), "", sleepCycleId);
            case INTERACTING -> new Decision(state, ActionPhase.ACTING,
                    List.of(new Intent(IntentKind.TRADE_READY, "", epoch)), "", sleepCycleId);
            case GUARD_POST, GUARD_PATROL -> new Decision(state,
                    s.atSpot() ? ActionPhase.AT_SPOT : ActionPhase.MOVING,
                    List.of(new Intent(IntentKind.GO_POST, profile.id(), epoch)), "", sleepCycleId);
            case WORK -> workDecision(s, state);
            case GO_HOME -> new Decision(state, ActionPhase.MOVING,
                    List.of(new Intent(IntentKind.GO_BED, profile.id(), epoch)), "", sleepCycleId);
            case SLEEPING -> new Decision(state, ActionPhase.RESTING, List.of(), "", sleepCycleId);
            case OFF_DUTY, IDLE -> new Decision(state,
                    s.atSpot() ? ActionPhase.AT_SPOT : ActionPhase.MOVING,
                    List.of(new Intent(IntentKind.STAY, "", epoch)), "", sleepCycleId);
        };
    }

    private Decision workDecision(Snapshot s, PrimaryState state) {
        if (!s.atSpot()) {
            // 站位優先：沒到點位只准走去站位，不招手不交易不閒聊。
            return new Decision(state, ActionPhase.MOVING,
                    List.of(new Intent(IntentKind.GO_STAND, profile.id(), epoch)), "", sleepCycleId);
        }
        if (s.playerNear() && canDoNow(state, ActionPhase.AT_SPOT, Act.WAVE, s.tick())) {
            lastWaveTick = s.tick();
            return new Decision(state, ActionPhase.AT_SPOT,
                    List.of(new Intent(IntentKind.WAVE, "", epoch)), "", sleepCycleId);
        }
        return new Decision(state, ActionPhase.AT_SPOT,
                List.of(new Intent(IntentKind.TRADE_READY, "", epoch)), "", sleepCycleId);
    }

    public PrimaryState lastState() { return lastState; }
}
