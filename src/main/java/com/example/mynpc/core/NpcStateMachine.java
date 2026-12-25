package com.example.mynpc.core;
import java.util.*;
/** alpha1.16 單一權威狀態機：一隻 NPC 同時恰好一個主狀態。
 * INVARIANT 主狀態只由 decide() 決定，其他系統只能查 canDo，不得另存一份「正在做什麼」。
 * 優先序 危機>僱傭>互動>勤務作息>待機。發話/交易/僱傭/睡覺/移動/攻擊全查 canDo，
 * 不再各系統存一份布林互打。純邏輯，L1/L2 共用。
 * 真行為接線（CustomNpc）：openTrade/tradeClosedReason 查 TRADE、hireRefusal 查 HIRE
 * （續約豁免、與他人互動中另擋）、BehaviorGoal 查 MOVE、sleepBehavior 查 SLEEP、
 * 索敵/近戰/遠程/魔法查 ATTACK 前置（睡中/交易中不開打）、sayLine 查 SPEAK_IDLE。 */
public final class NpcStateMachine {
  public enum PrimaryState { DEAD, CRISIS, HIRED, INTERACTING, GUARD_POST, GUARD_PATROL,
    WORK, GO_HOME, SLEEPING, OFF_DUTY, IDLE }
  public enum Action { SPEAK_IDLE, SPEAK_CRITICAL, TRADE, HIRE, SLEEP, MOVE, ATTACK }
  public enum DutyPhase { WORK, REST, SLEEP }
  /** hasHome 語意：有睡覺去處/會找床（住家錨點或 alpha1.13 就近找床），
   *  不是字面有房子。住家「無」的店員晚上仍找附近床睡，呼叫端要傳 true；
   *  完全不跑睡覺行為者（Behavior.NONE）才傳 false -> OFF_DUTY。 */
  public record Inputs(boolean alive, boolean crisis, boolean hired, boolean interacting,
      boolean nightWatch, boolean hasRoute, DutyPhase phase, boolean hasHome, boolean inBed) {}
  private NpcStateMachine() {}

  public static PrimaryState decide(Inputs in) {
    if (!in.alive()) return PrimaryState.DEAD;
    if (in.crisis()) return PrimaryState.CRISIS;
    if (in.hired()) return PrimaryState.HIRED;               // 僱傭壓作息：不睡不打烊
    if (in.interacting()) return PrimaryState.INTERACTING;
    if (in.nightWatch()) {                                    // 夜哨型別上不含睡眠
      if (in.phase() == DutyPhase.WORK)
        return in.hasRoute() ? PrimaryState.GUARD_PATROL : PrimaryState.GUARD_POST;
      return PrimaryState.OFF_DUTY;                           // 白天休息，不折返不找床
    }
    return switch (in.phase()) {
      case WORK -> PrimaryState.WORK;
      case REST -> PrimaryState.OFF_DUTY;
      case SLEEP -> in.inBed() ? PrimaryState.SLEEPING
          : in.hasHome() ? PrimaryState.GO_HOME : PrimaryState.OFF_DUTY; // 無睡覺行為不強迫
    };
  }

  /** 不該做什麼的唯一查表。
   *  HIRE 含 INTERACTING：僱傭鈕在對話面板裡（與本人互動中）按，
   *  與「他人」互動中由實體層另擋；已僱傭者續約/解僱不走此表。 */
  public static boolean canDo(PrimaryState s, Action a) {
    return switch (a) {
      case SPEAK_IDLE -> s == PrimaryState.WORK || s == PrimaryState.OFF_DUTY
          || s == PrimaryState.IDLE || s == PrimaryState.GUARD_POST;
      case SPEAK_CRITICAL -> s != PrimaryState.DEAD;          // 警告/解約永遠講得出
      case TRADE -> s == PrimaryState.WORK || s == PrimaryState.INTERACTING;
      case HIRE -> s == PrimaryState.WORK || s == PrimaryState.OFF_DUTY
          || s == PrimaryState.IDLE || s == PrimaryState.INTERACTING;
      case SLEEP -> s == PrimaryState.SLEEPING || s == PrimaryState.GO_HOME;
      case MOVE -> s != PrimaryState.DEAD && s != PrimaryState.SLEEPING
          && s != PrimaryState.INTERACTING;
      case ATTACK -> s == PrimaryState.CRISIS || s == PrimaryState.HIRED
          || s == PrimaryState.GUARD_POST || s == PrimaryState.GUARD_PATROL;
    };
  }
  /** 拒絕一定有白話原因（反靜默）：canDo=false 時永不回空字串。 */
  public static String blockReason(PrimaryState s, Action a) {
    if (canDo(s, a)) return "";
    return switch (s) {
      case SLEEPING, GO_HOME -> "他睡了，明早再來。";
      case CRISIS -> "他正在應付危險，沒空。";
      case HIRED -> "他現在在僱傭中，先解約再談。";
      case GUARD_POST, GUARD_PATROL -> "他在站哨，不能接這個。";
      case DEAD -> "他已經不在了。";
      default -> "他現在沒空。";
    };
  }
  /** 違規組合檢查：夜哨入睡、僱傭中狀態被作息蓋掉。 */
  public static boolean illegalCombo(PrimaryState s, boolean nightWatch, boolean hired) {
    if (nightWatch && (s == PrimaryState.SLEEPING || s == PrimaryState.GO_HOME)) return true;
    if (hired && s != PrimaryState.HIRED && s != PrimaryState.CRISIS && s != PrimaryState.DEAD) return true;
    return false;
  }
  /** 真行為違規檢查（runtime 稽核＋daytest 共用）：狀態與身體實際在做的事對不起來。
   *  inBed=真的躺在床上、trading=交易介面開著、hasTarget=有攻擊目標。 */
  public static boolean illegalObserved(PrimaryState s, boolean nightWatch, boolean hired,
      boolean inBed, boolean trading, boolean hasTarget) {
    if (illegalCombo(s, nightWatch, hired)) return true;
    if (inBed && hired) return true;                          // 合約中不睡（contractTick 應叫醒）
    if (inBed && nightWatch && s != PrimaryState.OFF_DUTY) return true; // 站崗中躺床
    if (inBed && trading) return true;                        // 躺著開交易介面
    if (inBed && hasTarget) return true;                      // 躺著鎖定攻擊目標
    if (trading && (s == PrimaryState.SLEEPING || s == PrimaryState.GO_HOME
        || s == PrimaryState.GUARD_POST || s == PrimaryState.GUARD_PATROL
        || s == PrimaryState.DEAD)) return true;              // 交易中卻是睡/哨/死狀態
    return false;
  }

  /** 狀態追蹤：最小駐留防抽搐、人工命令 epoch 強切、翻轉計數。
   *  事件/勤務型狀態（危機/死亡/僱傭/互動/入睡出睡/回家/站崗）進出不吃駐留，
   *  立刻生效，不然剛躺下 3 秒內還能交易、夜哨上崗 3 秒內還能接僱傭；
   *  只有 WORK<->OFF_DUTY 吃 3 秒駐留防作息邊界抽搐（勤務切換時刻單調不回跳）。 */
  public static final class Tracker {
    private PrimaryState current = PrimaryState.IDLE;
    private long sinceTick = Long.MIN_VALUE / 2, epoch = 0;
    private final Deque<Long> flips = new ArrayDeque<>();
    private int totalFlips = 0, maxFlipsPerMinute = 0;
    public PrimaryState current() { return current; }
    public long epoch() { return epoch; }
    public int totalFlips() { return totalFlips; }
    public int maxFlipsPerMinute() { return maxFlipsPerMinute; }
    private static boolean eventDriven(PrimaryState s) {
      return s != PrimaryState.WORK && s != PrimaryState.OFF_DUTY && s != PrimaryState.IDLE;
    }
    public boolean transition(PrimaryState next, long nowTick, boolean manual) {
      if (next == current) return false;
      boolean urgent = eventDriven(next) || eventDriven(current);
      if (!manual && !urgent && nowTick - sinceTick < 60) return false; // 3秒最小駐留
      if (manual) epoch++;
      current = next; sinceTick = nowTick; flips.addLast(nowTick); totalFlips++;
      while (!flips.isEmpty() && nowTick - flips.peekFirst() > 1200) flips.removeFirst();
      maxFlipsPerMinute = Math.max(maxFlipsPerMinute, flips.size());
      return true;
    }
    public int flipsLastMinute(long nowTick) {
      int n = 0; for (long t : flips) if (nowTick - t <= 1200) n++; return n;
    }
  }

  /** blocked=被 canDo 擋下的次數、silent=擋下卻沒給原因的次數（必須 0）、
   *  failures=Should/ShouldNOT 斷言失敗數。ok 三者全過才 true。 */
  public record DayResult(boolean ok, int illegal, int maxFlipsPerMinute,
      int blocked, int silent, int failures, String timeline) {}

  /** 人的一天 L2 真行為斷言：店長/店員(住家無、就近找床)/夜哨/僱傭中凱，
   *  兩天逐小時驗狀態＋Should/ShouldNOT（交易/僱傭/睡覺/移動/攻擊/發話），
   *  再加打斷情境（危機/互動/巡邏路線/死亡）與邊界翻轉壓力。
   *  與 CustomNpc 真行為對齊：店員無住家仍找床睡（alpha1.13）、凱合約中不睡不交易、
   *  夜哨夜間站崗可攻擊不可接僱傭、白天休息不睡。 */
  public static DayResult simulateDay() {
    StringBuilder tl = new StringBuilder();
    int[] c = {0, 0, 0, 0}; // illegal, blocked, silent, failures
    // name, nightWatch, hired, seeksBed(hasHome語意), workStart, workEnd, sleepStart
    Object[][] people = {
      {"店長", false, false, true, 6, 18, 22},
      {"店員", false, false, true, 8, 18, 22},   // 住家無但會就近找床
      {"夜哨", true, false, false, 18, 6, -1},
      {"凱", false, true, true, 6, 18, 22}};
    int maxFlips = 0;
    for (Object[] p : people) {
      Tracker tr = new Tracker(); PrimaryState prev = null;
      for (int h = 0; h < 48; h++) { // 兩天，含隔天早上醒來上班
        int hour = h % 24;
        DutyPhase phase;
        if ((boolean) p[1]) phase = (hour >= 18 || hour < 6) ? DutyPhase.WORK : DutyPhase.REST;
        else if (hour >= (int) p[4] && hour < (int) p[5]) phase = DutyPhase.WORK;
        else if (hour >= (int) p[6] || hour < (int) p[4]) phase = DutyPhase.SLEEP;
        else phase = DutyPhase.REST;
        // 睡覺時段第一小時還在走去床邊（GO_HOME），之後躺下（SLEEPING）
        boolean sleepFirstHour = phase == DutyPhase.SLEEP
            && ((hour - (int) p[6] + 24) % 24 == 0 || hour == 0 && (int) p[6] < 0);
        boolean inBed = phase == DutyPhase.SLEEP && (boolean) p[3]
            && !(boolean) p[2] && !sleepFirstHour;
        PrimaryState s = decide(new Inputs(true, false, (boolean) p[2], false,
            (boolean) p[1], false, phase, (boolean) p[3], inBed));
        tr.transition(s, h * 1000L, false);
        if (illegalObserved(s, (boolean) p[1], (boolean) p[2], inBed, false, false)) c[0]++;
        expectDay(c, tl, (String) p[0], hour, s, phase, (boolean) p[1], (boolean) p[2]);
        if (prev != s && h < 24) tl.append(p[0]).append('@').append(hour).append('=').append(s).append(' ');
        prev = s;
      }
      maxFlips = Math.max(maxFlips, tr.maxFlipsPerMinute());
    }
    // ---- 打斷情境：真行為入口會遇到的組合 ----
    // 睡到一半危機（被打醒反擊）：CRISIS，可攻擊可移動，不可交易/僱傭/閒聊
    scenario(c, tl, "危機打斷睡眠", decide(new Inputs(true, true, false, false, false, false,
        DutyPhase.SLEEP, true, true)), PrimaryState.CRISIS,
        new Action[]{Action.ATTACK, Action.MOVE, Action.SPEAK_CRITICAL},
        new Action[]{Action.TRADE, Action.HIRE, Action.SPEAK_IDLE, Action.SLEEP});
    // 工作中與本人對話：INTERACTING，可交易可僱傭（面板鈕），不可移動/閒聊插話
    scenario(c, tl, "對話中面板", decide(new Inputs(true, false, false, true, false, false,
        DutyPhase.WORK, true, false)), PrimaryState.INTERACTING,
        new Action[]{Action.TRADE, Action.HIRE, Action.SPEAK_CRITICAL},
        new Action[]{Action.MOVE, Action.SPEAK_IDLE, Action.SLEEP, Action.ATTACK});
    // 僱傭中與僱主對話：HIRED 蓋互動，不可交易/睡覺，可移動可攻擊
    scenario(c, tl, "僱傭中對話", decide(new Inputs(true, false, true, true, false, false,
        DutyPhase.SLEEP, true, false)), PrimaryState.HIRED,
        new Action[]{Action.MOVE, Action.ATTACK, Action.SPEAK_CRITICAL},
        new Action[]{Action.TRADE, Action.HIRE, Action.SLEEP, Action.SPEAK_IDLE});
    // 夜哨有巡邏路線：GUARD_PATROL，可攻擊移動，不可交易/僱傭/睡/閒聊
    scenario(c, tl, "夜哨巡邏", decide(new Inputs(true, false, false, false, true, true,
        DutyPhase.WORK, false, false)), PrimaryState.GUARD_PATROL,
        new Action[]{Action.ATTACK, Action.MOVE, Action.SPEAK_CRITICAL},
        new Action[]{Action.TRADE, Action.HIRE, Action.SLEEP, Action.SPEAK_IDLE});
    // 無睡覺行為者（Behavior.NONE）夜裡：OFF_DUTY，不睡但也不交易
    scenario(c, tl, "無睡覺行為", decide(new Inputs(true, false, false, false, false, false,
        DutyPhase.SLEEP, false, false)), PrimaryState.OFF_DUTY,
        new Action[]{Action.MOVE, Action.SPEAK_IDLE},
        new Action[]{Action.TRADE, Action.SLEEP, Action.ATTACK});
    // 死亡：什麼都不行，連警告台詞都不行
    scenario(c, tl, "死亡", decide(new Inputs(false, true, true, true, false, false,
        DutyPhase.WORK, true, false)), PrimaryState.DEAD,
        new Action[]{},
        Action.values());
    // ---- 翻轉壓力：作息邊界每 0.5 秒來回跳 1 分鐘，駐留要壓住抽搐 ----
    Tracker osc = new Tracker();
    osc.transition(PrimaryState.WORK, 0, false);
    for (long t = 10; t <= 1200; t += 10)
      osc.transition(t % 20 == 0 ? PrimaryState.WORK : PrimaryState.OFF_DUTY, t, false);
    if (osc.maxFlipsPerMinute() > 21) { // 1200/60+1，超過就是駐留失效
      c[3]++; tl.append("FAIL翻轉壓力=").append(osc.maxFlipsPerMinute()).append(' ');
    }
    maxFlips = Math.max(maxFlips, osc.maxFlipsPerMinute());
    // 事件型翻轉不吃駐留但要計數：危機進出 5 次全記到
    Tracker ev = new Tracker();
    ev.transition(PrimaryState.WORK, 0, false);
    for (int i = 0; i < 5; i++) {
      ev.transition(PrimaryState.CRISIS, 100 + i * 20L, false);
      ev.transition(PrimaryState.WORK, 110 + i * 20L, false);
    }
    if (ev.totalFlips() != 11 || ev.flipsLastMinute(200) != 11) {
      c[3]++; tl.append("FAIL事件翻轉計數=").append(ev.totalFlips()).append(' ');
    }
    boolean ok = c[0] == 0 && c[2] == 0 && c[3] == 0;
    return new DayResult(ok, c[0], maxFlips, c[1], c[2], c[3], tl.toString().trim());
  }

  /** 逐小時 Should/ShouldNOT：依人物身分與時段寫死期望，不從 canDo 反推。 */
  private static void expectDay(int[] c, StringBuilder tl, String name, int hour,
      PrimaryState s, DutyPhase phase, boolean nightWatch, boolean hired) {
    Action[] should, shouldNot;
    PrimaryState want;
    if (hired) { // 凱：全天合約中
      want = PrimaryState.HIRED;
      should = new Action[]{Action.MOVE, Action.ATTACK, Action.SPEAK_CRITICAL};
      shouldNot = new Action[]{Action.SLEEP, Action.TRADE, Action.HIRE, Action.SPEAK_IDLE};
    } else if (nightWatch && phase == DutyPhase.WORK) { // 夜哨站崗
      want = PrimaryState.GUARD_POST;
      should = new Action[]{Action.ATTACK, Action.MOVE, Action.SPEAK_IDLE, Action.SPEAK_CRITICAL};
      shouldNot = new Action[]{Action.SLEEP, Action.TRADE, Action.HIRE};
    } else if (phase == DutyPhase.WORK) { // 店長/店員上班
      want = PrimaryState.WORK;
      should = new Action[]{Action.TRADE, Action.HIRE, Action.MOVE, Action.SPEAK_IDLE};
      shouldNot = new Action[]{Action.SLEEP, Action.ATTACK};
    } else if (phase == DutyPhase.REST) { // 休息（含夜哨白天）：不交易不睡，可接僱傭
      want = PrimaryState.OFF_DUTY;
      should = new Action[]{Action.HIRE, Action.MOVE, Action.SPEAK_IDLE};
      shouldNot = new Action[]{Action.TRADE, Action.SLEEP, Action.ATTACK};
    } else if (s == PrimaryState.GO_HOME) { // 走去睡：可移動，不接客不閒聊
      want = PrimaryState.GO_HOME;
      should = new Action[]{Action.MOVE, Action.SLEEP, Action.SPEAK_CRITICAL};
      shouldNot = new Action[]{Action.TRADE, Action.HIRE, Action.SPEAK_IDLE, Action.ATTACK};
    } else { // 躺下睡：只剩警告台詞
      want = PrimaryState.SLEEPING;
      should = new Action[]{Action.SLEEP, Action.SPEAK_CRITICAL};
      shouldNot = new Action[]{Action.TRADE, Action.HIRE, Action.SPEAK_IDLE,
          Action.MOVE, Action.ATTACK};
    }
    if (s != want) {
      c[3]++; tl.append("FAIL").append(name).append('@').append(hour)
          .append(" want=").append(want).append(" got=").append(s).append(' ');
    }
    checkActions(c, tl, name + "@" + hour, s, should, shouldNot);
  }

  private static void scenario(int[] c, StringBuilder tl, String label, PrimaryState s,
      PrimaryState want, Action[] should, Action[] shouldNot) {
    if (s != want) {
      c[3]++; tl.append("FAIL").append(label).append(" want=").append(want)
          .append(" got=").append(s).append(' ');
    }
    checkActions(c, tl, label, s, should, shouldNot);
  }

  private static void checkActions(int[] c, StringBuilder tl, String label, PrimaryState s,
      Action[] should, Action[] shouldNot) {
    for (Action a : should) if (!canDo(s, a)) {
      c[3]++; tl.append("FAIL").append(label).append(" should ").append(a)
          .append(" in ").append(s).append(' ');
    }
    for (Action a : shouldNot) {
      if (canDo(s, a)) {
        c[3]++; tl.append("FAIL").append(label).append(" shouldNOT ").append(a)
            .append(" in ").append(s).append(' ');
      } else {
        c[1]++; // blocked
        if (blockReason(s, a).isBlank()) c[2]++; // silent：擋了卻沒原因
      }
    }
  }
}
