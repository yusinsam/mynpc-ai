package com.example.mynpc.core;

/**
 * 深度系統 D1（耐心＋情緒＋作息）的純 Java 規則（core 層，零 Minecraft import）。
 * 總原則：狀態只由程式管，AI 只把狀態講得像人話；數字不進 Prompt，只塞描述句。
 */
public final class Depth {
    private Depth() {
    }

    /** 情緒 4 種＋平靜（設計 1.1）。強度用 5 級量表 0–4，0 等於平靜。 */
    public enum Emotion {CALM, HAPPY, IRRITATED, SCARED, SAD}

    /** 作息三段（設計 3.1）。 */
    public enum Phase {WORK, REST, SLEEP}

    /** 作息表：Minecraft dayTime（0=清晨6點，6000=正午，12000=黃昏，18000=午夜）。 */
    public record Schedule(int workStart, int workEnd, int restStart, int restEnd,
                           int sleepStart, int sleepEnd) {
        public static final Schedule DEFAULT = new Schedule(0, 11000, 11000, 13000, 13000, 0);

        public Schedule clamped() {
            return new Schedule(clampTime(workStart), clampTime(workEnd), clampTime(restStart),
                    clampTime(restEnd), clampTime(sleepStart), clampTime(sleepEnd));
        }

        private static int clampTime(int t) {
            return Math.floorMod(t, 24000);
        }
    }

    /** 某 dayTime 落在哪個時段。區間可跨午夜（start > end）；三段都沒中就當工作。 */
    public static Phase phaseAt(Schedule s, long dayTime) {
        int t = (int) Math.floorMod(dayTime, 24000L);
        if (inRange(t, s.sleepStart(), s.sleepEnd())) return Phase.SLEEP;
        if (inRange(t, s.restStart(), s.restEnd())) return Phase.REST;
        return Phase.WORK;
    }

    /** 夜哨勤務固定夜間窗口 13000–24000（與預設睡覺時段一致）站崗（WORK），
     *  其餘時間休息（REST），永不睡覺。不隨個人睡覺表反轉：以前把睡覺表改成
     *  白天睡，夜哨就變成白天站崗、晚上休息，勤務整個反掉。schedule 參數保留相容呼叫端。 */
    public static final int NIGHT_WATCH_START = 13000;
    public static Phase nightWatchPhase(Schedule s, long dayTime) {
        int t = (int) Math.floorMod(dayTime, 24000L);
        return t >= NIGHT_WATCH_START ? Phase.WORK : Phase.REST;
    }

    /** alpha1.15 休息穩定：夜哨白天只在休息錨點 2 格內小晃，其餘 6 格。
     *  回錨門檻 10 格必須大於漫步方形對角（6,6)=8.5 格，否則走到邊界
     *  就被拉回錨點、再漫步出去，白天在店門口來回跑循環。 */
    public static int restStrollRadius(boolean nightWatch) { return nightWatch ? 2 : 6; }
    public static double restReturnDistSq() { return 100.0D; }

    /** alpha5.3 夜間不主動講話：睡覺時段（非夜哨、非僱傭）閒置/社交台詞全擋，
     *  不只靠狀態機——住家無＋行為 NONE 時狀態曾漏成 OFF_DUTY，阿嬤半夜在外面講話。
     *  被吵醒期間 currentPhase 回 REST，不受此擋。 */
    public static boolean idleTalkBlocked(Phase phase, boolean nightWatch, boolean hired) {
        return phase == Phase.SLEEP && !nightWatch && !hired;
    }

    /** 有效作息時段：夜哨固定夜間窗口，其餘照作息表。 */
    public static Phase effectivePhase(Schedule s, long dayTime, boolean nightWatch) {
        return nightWatch ? nightWatchPhase(s, dayTime) : phaseAt(s, dayTime);
    }

    private static boolean inRange(int t, int start, int end) {
        if (start == end) return false;
        if (start < end) return t >= start && t < end;
        return t >= start || t < end;
    }

    // ---- 耐心消耗/恢復（設計 1.2，數字先保守）----
    public static final int COST_CHAT = 2;
    public static final int COST_REPEAT = 8;
    public static final int COST_WAKE = 25;
    public static final int COST_HURT = 30;
    public static final int REGEN_WORK_PER_HOUR = 5;
    public static final int REGEN_REST_PER_HOUR = 15;
    public static final int REGEN_SLEEP_PER_HOUR = 25;
    /** 一遊戲小時 = 1000 tick。 */
    public static final int TICKS_PER_HOUR = 1000;

    public static int regenPerHour(Phase phase) {
        return switch (phase) {
            case WORK -> REGEN_WORK_PER_HOUR;
            case REST -> REGEN_REST_PER_HOUR;
            case SLEEP -> REGEN_SLEEP_PER_HOUR;
        };
    }

    /** 耐心狀態三段門檻（設計 1.2）：0 耗盡、1 快翻臉（≤20%）、2 不耐煩（≤50%）、3 正常。 */
    public static int patienceTier(int patience, int patienceMax) {
        if (patience <= 0) return 0;
        if (patienceMax <= 0) return 3;
        double ratio = (double) patience / patienceMax;
        if (ratio <= 0.20) return 1;
        if (ratio <= 0.50) return 2;
        return 3;
    }

    /** 回話長度上限（程式截斷 say）：不耐煩減半、快翻臉再減。 */
    public static int sayLimit(int patience, int patienceMax) {
        return switch (patienceTier(patience, patienceMax)) {
            case 0, 1 -> 60;
            case 2 -> 100;
            default -> 200;
        };
    }

    /**
     * 情緒＋耐心加工成 Prompt 描述句（≤80 字，數字不出現，設計 1.3）。
     * 平靜且耐心正常回空字串，不塞廢話。
     */
    public static String promptSentence(Emotion emotion, int intensity, int patience, int patienceMax) {
        StringBuilder sb = new StringBuilder();
        if (emotion != null && emotion != Emotion.CALM && intensity > 0) {
            sb.append(switch (emotion) {
                case HAPPY -> intensity >= 3 ? "你現在很開心，話會多一點，也會主動提議。"
                        : "你現在心情不錯，講話輕鬆一點。";
                case IRRITATED -> intensity >= 3 ? "你現在很煩躁，講話帶刺，想快點結束。"
                        : "你現在有點煩躁，講話會比較短。";
                case SCARED -> intensity >= 3 ? "你現在很害怕，講話斷續，想離開這裡。"
                        : "你現在有點不安，講話小心翼翼。";
                case SAD -> intensity >= 3 ? "你現在很難過，話很少，提不起勁。"
                        : "你現在有點低落，講話平平的。";
                case CALM -> "";
            });
        }
        int tier = patienceTier(patience, patienceMax);
        if (tier == 2) sb.append("你有點不耐煩，回答簡短一點。");
        else if (tier == 1) sb.append("你耐心快沒了：若對方要求長聊/教學/額外幫忙，則短句拒絕並表示要休息。");
        else if (tier == 0) sb.append("你耐心耗盡了，只想休息。");
        String out = sb.toString();
        return out.length() > 80 ? out.substring(0, 80) : out;
    }

    /** 情緒中文名（指令顯示用）。 */
    public static String emotionName(Emotion e) {
        return switch (e == null ? Emotion.CALM : e) {
            case CALM -> "平靜";
            case HAPPY -> "開心";
            case IRRITATED -> "煩躁";
            case SCARED -> "害怕";
            case SAD -> "難過";
        };
    }

    public static String phaseName(Phase p) {
        return switch (p) {
            case WORK -> "工作";
            case REST -> "休息";
            case SLEEP -> "睡覺";
        };
    }
}
