package com.example.mynpc.core;
import java.util.*;
/** alpha1.16 單一權威狀態機：一隻 NPC 同時恰好一個主狀態。
 * 優先序 危機>僱傭>互動>勤務作息>待機。發話/交易/僱傭/睡覺全查 canDo，
 * 不再各系統存一份布林互打。純邏輯，L1/L2 共用。 */
public final class NpcStateMachine {
  public enum PrimaryState { DEAD, CRISIS, HIRED, INTERACTING, GUARD_POST, GUARD_PATROL,
    WORK, GO_HOME, SLEEPING, OFF_DUTY, IDLE }
  public enum Action { SPEAK_IDLE, SPEAK_CRITICAL, TRADE, HIRE, SLEEP, MOVE, ATTACK }
  public enum DutyPhase { WORK, REST, SLEEP }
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
          : in.hasHome() ? PrimaryState.GO_HOME : PrimaryState.OFF_DUTY; // 住家無不強迫睡商店
    };
  }

  /** 不該做什麼的唯一查表。 */
  public static boolean canDo(PrimaryState s, Action a) {
    return switch (a) {
      case SPEAK_IDLE -> s == PrimaryState.WORK || s == PrimaryState.OFF_DUTY
          || s == PrimaryState.IDLE || s == PrimaryState.GUARD_POST;
      case SPEAK_CRITICAL -> s != PrimaryState.DEAD;          // 警告/解約永遠講得出
      case TRADE -> s == PrimaryState.WORK || s == PrimaryState.INTERACTING;
      case HIRE -> s == PrimaryState.WORK || s == PrimaryState.OFF_DUTY || s == PrimaryState.IDLE;
      case SLEEP -> s == PrimaryState.SLEEPING || s == PrimaryState.GO_HOME;
      case MOVE -> s != PrimaryState.DEAD && s != PrimaryState.SLEEPING
          && s != PrimaryState.INTERACTING;
      case ATTACK -> s == PrimaryState.CRISIS || s == PrimaryState.HIRED
          || s == PrimaryState.GUARD_POST || s == PrimaryState.GUARD_PATROL;
    };
  }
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
  /** 違規組合檢查：睡眠碎念、夜哨入睡、戰鬥交易、僱傭睡覺。 */
  public static boolean illegalCombo(PrimaryState s, boolean nightWatch, boolean hired) {
    if (nightWatch && (s == PrimaryState.SLEEPING || s == PrimaryState.GO_HOME)) return true;
    if (hired && s != PrimaryState.HIRED && s != PrimaryState.CRISIS && s != PrimaryState.DEAD) return true;
    return false;
  }

  /** 狀態追蹤：最小駐留防抽搐、人工命令 epoch 強切、翻轉計數。 */
  public static final class Tracker {
    private PrimaryState current = PrimaryState.IDLE;
    private long sinceTick = Long.MIN_VALUE / 2, epoch = 0;
    private final Deque<Long> flips = new ArrayDeque<>();
    public PrimaryState current() { return current; }
    public long epoch() { return epoch; }
    public boolean transition(PrimaryState next, long nowTick, boolean manual) {
      if (next == current) return false;
      boolean urgent = next == PrimaryState.CRISIS || next == PrimaryState.DEAD
          || next == PrimaryState.HIRED || current == PrimaryState.CRISIS;
      if (!manual && !urgent && nowTick - sinceTick < 60) return false; // 3秒最小駐留
      if (manual) epoch++;
      current = next; sinceTick = nowTick; flips.addLast(nowTick);
      while (!flips.isEmpty() && nowTick - flips.peekFirst() > 1200) flips.removeFirst();
      return true;
    }
    public int flipsLastMinute(long nowTick) {
      int n = 0; for (long t : flips) if (nowTick - t <= 1200) n++; return n;
    }
  }

  public record DayResult(boolean ok, int illegal, int maxFlipsPerMinute, String timeline) {}
  /** 人的一天 L2：店長/店員(住家無)/夜哨/僱傭中凱，24h 每小時 Should/ShouldNOT。 */
  public static DayResult simulateDay() {
    StringBuilder tl = new StringBuilder(); int illegal = 0, maxFlips = 0;
    // name, nightWatch, hired, hasHome, workStart, workEnd, sleepStart
    Object[][] people = {
      {"店長", false, false, true, 6, 18, 22},
      {"店員", false, false, false, 8, 18, 22},
      {"夜哨", true, false, false, 18, 6, -1},
      {"凱", false, true, true, 6, 18, 22}};
    for (Object[] p : people) {
      Tracker tr = new Tracker(); PrimaryState prev = null;
      for (int h = 0; h < 48; h++) { // 兩天
        int hour = h % 24;
        DutyPhase phase;
        if ((boolean) p[1]) phase = (hour >= 18 || hour < 6) ? DutyPhase.WORK : DutyPhase.REST;
        else if (hour >= (int) p[4] && hour < (int) p[5]) phase = DutyPhase.WORK;
        else if (hour >= (int) p[6] || hour < (int) p[4]) phase = DutyPhase.SLEEP;
        else phase = DutyPhase.REST;
        boolean inBed = phase == DutyPhase.SLEEP && (boolean) p[3] && !(boolean) p[2];
        PrimaryState s = decide(new Inputs(true, false, (boolean) p[2], false,
            (boolean) p[1], false, phase, (boolean) p[3], inBed));
        tr.transition(s, h * 1000L, false);
        if (illegalCombo(s, (boolean) p[1], (boolean) p[2])) illegal++;
        if (s == PrimaryState.SLEEPING && canDo(s, Action.SPEAK_IDLE)) illegal++;
        if ((boolean) p[2] && s != PrimaryState.HIRED) illegal++;
        if (prev != s && h < 24) tl.append(p[0]).append('@').append(hour).append('=').append(s).append(' ');
        prev = s;
      }
      maxFlips = Math.max(maxFlips, tr.flipsLastMinute(47_000L));
    }
    boolean ok = illegal == 0;
    return new DayResult(ok, illegal, maxFlips, tl.toString().trim());
  }
}
