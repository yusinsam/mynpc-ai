package com.example.mynpc.core;

import com.google.gson.*;
import java.util.*;

/** Slice 1 Place 純模型（零 Minecraft import）：場所邊界＋具型別錨點槽位。
 * 座標只存在這裡（世界實例）與 SavedData，絕不進 RoleArchetype 藍圖。 */
public final class PlaceModel {
    private PlaceModel() {}
    public enum SlotType { COUNTER, WORK_SPOT, BED, POST }
    public enum SlotStatus { OK, MISSING, BLOCKED }
    /** 一個場所有多位 NPC 時的分工。白話：店主/店員站櫃台旁賣東西，
     * 工匠站工位做事，夜哨站崗位守夜。 */
    public enum Role { OWNER, CLERK, WORKER, NIGHT_WATCH }
    public static String roleLabel(Role r) {
        return switch (r == null ? Role.CLERK : r) {
            case OWNER -> "店主（站櫃台旁賣東西）";
            case CLERK -> "店員（站櫃台旁幫忙賣）";
            case WORKER -> "工匠（站工位做事）";
            case NIGHT_WATCH -> "夜哨（站崗位守夜）";
        };
    }
    /** 顯示用短職位名（診斷/HUD）：自訂名優先，沒職位回空字串不顯示。 */
    public static String roleShort(String roleName, String customName) {
        if (customName != null && !customName.isBlank()) return customName.strip();
        if (roleName == null || roleName.isBlank()) return "";
        return switch (roleName) {
            case "OWNER" -> "店主";
            case "CLERK" -> "店員";
            case "WORKER" -> "工匠";
            case "NIGHT_WATCH" -> "夜哨";
            default -> roleName.strip();
        };
    }
    /** 自訂職位的工作積木：賣東西/做事/站哨/自由，映射到既有分工行為。 */
    public enum Duty { SELL, WORK, GUARD, FREE }
    public static String dutyLabel(Duty d) {
        return switch (d == null ? Duty.FREE : d) {
            case SELL -> "賣東西（站櫃台旁）";
            case WORK -> "做事（站工位）";
            case GUARD -> "站哨（晚上守夜不睡）";
            case FREE -> "自由（站你點的位置）";
        };
    }
    public static Role dutyRole(Duty d) {
        return switch (d == null ? Duty.FREE : d) {
            case SELL, FREE -> Role.CLERK;
            case WORK -> Role.WORKER;
            case GUARD -> Role.NIGHT_WATCH;
        };
    }
    /** 一間店的自訂職位（廚師/保全/接待…），名稱顯示用、積木決定行為。 */
    public record Position(String name, Duty duty) {
        public String encode() { return name + "|" + (duty == null ? Duty.FREE : duty).name(); }
        public static Position decode(String v) {
            if (v == null || v.isBlank()) return null;
            String[] t = v.split("\\|", -1);
            Duty d = Duty.FREE;
            if (t.length > 1) try { d = Duty.valueOf(t[1]); } catch (Exception ignored) {}
            String n = sanitizePositionName(t[0]);
            return n.isEmpty() ? null : new Position(n, d);
        }
    }
    public static String sanitizePositionName(String raw) {
        if (raw == null) return "";
        String s = raw.strip().replaceAll("[|\\r\\n\\t]", " ").strip();
        return s.length() > 16 ? s.substring(0, 16).strip() : s;
    }
    public static SlotType roleSlot(Role r) {
        return switch (r == null ? Role.CLERK : r) {
            case OWNER, CLERK -> SlotType.COUNTER;
            case WORKER -> SlotType.WORK_SPOT;
            case NIGHT_WATCH -> SlotType.POST;
        };
    }
    /** 勤務模式：作息制才有班表/住家；常駐執勤（如夜哨）不找床不睡。 */
    public enum DutyMode { SCHEDULED, RESIDENT }
    public static DutyMode dutyModeFor(Role r) {
        return r == Role.NIGHT_WATCH ? DutyMode.RESIDENT : DutyMode.SCHEDULED;
    }
    public static String dutyModeLabel(DutyMode m) {
        return m == DutyMode.RESIDENT ? "常駐執勤" : "作息制";
    }
    /** 站位仲裁優先權：店長3 > 店員2 > 工匠1 > 夜哨0（數字大先選格）。 */
    public static int priority(Role r) {
        return switch (r == null ? Role.CLERK : r) {
            case OWNER -> 3; case CLERK -> 2; case WORKER -> 1; case NIGHT_WATCH -> 0;
        };
    }
    /** alpha6.7 站位到達判定：水平 0.35 格內才算站到點位（舊 0.5 格讓
     *  林好 standDist=0.45/0.47 就停步，組長門檻 ≤0.35 恆不過）。 */
    public static final double STAND_ARRIVE_DIST_SQ = 0.1225D; // 0.35^2
    public static boolean atStandSpot(double distSq, double dy) {
        return distSq <= STAND_ARRIVE_DIST_SQ && Math.abs(dy) <= 0.6D;
    }
    /** alpha6.7 站位偏移修：導航宣稱完成（navDone）但人還在 0.5 格外
     *  （林好隔櫃台 1.5 格、navTarget 正確卻 done）不是到崗，必須進
     *  最後接近/繞行恢復（0.45 格同樣要修進 0.35 內）；通勤保底只准 atStandSpot 豁免，舊版
     *  2 格內豁免讓偏移永遠沒人修、招手恆不觸發。 */
    public static final double STAND_RECOVERY_DIST_SQ = 12.25D; // 3.5 格
    public static boolean standRecoveryNeeded(double distSq, double dy, boolean navDone) {
        return navDone && !atStandSpot(distSq, dy) && distSq <= STAND_RECOVERY_DIST_SQ
                && Math.abs(dy) <= 1.0D;
    }
    public static boolean standCommuteExempt(double distSq, double dy) {
        return atStandSpot(distSq, dy);
    }
    /** alpha6.7 收口站位收斂（組長）：0.35 是驗收門檻不是停步點，
     *  貼著 0.34–0.35 外緣停下沒緩衝、Day2 反算 0.352 跨門檻。
     *  最後接近繼續往中心收斂到 0.20 格內才停，門檻不放寬。 */
    public static final double STAND_SETTLE_DIST_SQ = 0.04D; // 0.20^2
    /** standDiag標籤語意：依當下距離/時段現算，夜間離站位11格不得沿用白天settle舊標籤。 */
    public static String standDiagLabel(double dist, boolean workPhase, String navDiag) {
        if (!workPhase) return "off-duty";
        if (dist <= 0.20D) return "settled";
        if (dist <= 0.35D) return navDiag != null && navDiag.startsWith("settle") ? navDiag : "at-stand";
        return navDiag == null || navDiag.isBlank() || navDiag.startsWith("settle") ? "away" : navDiag;
    }
    public static boolean standSettled(double distSq, double dy) {
        return distSq <= STAND_SETTLE_DIST_SQ + 1.0E-9D && Math.abs(dy) <= 0.6D; // epsilon 防 0.2*0.2 浮點溢出
    }
    /** alpha6.7 收口未綁 Place 白話提示：有職位卻沒綁場所時招手/站櫃台
     *  靜默不觸發（placeId 空），玩家誤判壞掉。回白話原因，已綁或
     *  無職位（自由 NPC）回空字串不吵人。 */
    public static String unboundPlaceHint(String roleName, String customName, String placeId) {
        return unboundPlaceHint(roleName, customName, placeId, false);
    }
    /** 正常解綁會清職位（提示不該吵已離店的人）；真正靜默失效的是
     *  有站位/職位卻沒綁場所的不一致狀態（林好 placeId 空站櫃台不招手）。 */
    public static String unboundPlaceHint(String roleName, String customName,
                                          String placeId, boolean hasStand) {
        if (placeId != null && !placeId.isBlank()) return "";
        String role = roleShort(roleName, customName);
        if (role.isBlank() && !hasStand) return "";
        return "還沒綁場所：有" + (role.isBlank() ? "站位" : "職位（" + role + "）")
                + "但沒派到店/建築，所以不會站櫃台招手。去「我的場所」派他上班。";
    }
    /** 站崗保護範圍：工作時段在站位恢復範圍內（還沒站準也算站崗中），
     *  社交迴避不准拖離櫃台——舊版只認 0.35 內，Day2 停在 0.42 就被
     *  社交拖到 0.55，越修越遠。 */
    public static boolean onDutyStandGuard(double distSq, double dy) {
        return distSq <= STAND_RECOVERY_DIST_SQ && Math.abs(dy) <= 1.0D;
    }
    /** alpha5.2 工作招手/擺臂：以前 WORK+綁場所就整天連續大擺（夜哨也擺、
     *  沒到站位也擺、像人機）。現在：夜哨永不招手；店主/店員/工匠（舊存檔
     *  空職位視同店員）必須先站到點位、沒在忙（對話/交易/僱傭/戰鬥/移動中）
     *  才偶爾擺一下：每 24 秒一個 2 秒窗口，依 UUID 錯開不同步。 */
    public static final long GESTURE_CYCLE_TICKS = 480L;
    public static final long GESTURE_WINDOW_TICKS = 40L;
    public static boolean workGestureActive(String roleName, boolean workPhase,
            boolean atSpot, boolean busy, long tick, int hash) {
        if (!workPhase || !atSpot || busy) return false;
        String r = roleName == null ? "" : roleName.strip();
        if (!r.isEmpty() && !r.equals("OWNER") && !r.equals("CLERK") && !r.equals("WORKER"))
            return false; // NIGHT_WATCH 與未知職位不招手
        long phase = Math.floorMod(tick + Math.floorMod(hash, GESTURE_CYCLE_TICKS),
                GESTURE_CYCLE_TICKS);
        return phase < GESTURE_WINDOW_TICKS;
    }
    /** 睡覺地點（與工作場所解耦）：回自己家／住店裡／不指定。
     * 預設不強迫睡商店；住家無時晚上就近找床睡。 */
    public enum SleepMode { HOME, WORK, NONE }
    /** 住家下拉「無」的哨兵值：明確不指定住家（與空字串=沿用既有住家區分）。 */
    public static final String NO_HOME = "__none__";
    /** 夜哨晚上站崗不睡，派人介面不顯示晚上睡哪/住家選單。 */
    public static boolean needsSleepMenu(Role r) { return r != Role.NIGHT_WATCH; }
    /** 戰鬥標籤（alpha1.10）：夜哨只派具攻擊能力的 NPC。
     * 內建戰鬥職業：雇傭兵/守衛/士兵/魔法師/騎士/弓箭手/獵人等；
     * 自訂職業在 JSON 寫 "canFight": true（或 "tags":["combat"]）即具戰鬥標籤，
     * 明寫 canFight=false 則即使名稱像戰鬥職業也不算（尊重作者設定）。 */
    public static final java.util.Set<String> FIGHT_PROFESSION_IDS = java.util.Set.of(
            "mercenary", "guard", "soldier", "mage", "wizard", "knight",
            "archer", "hunter", "paladin", "warrior", "fighter", "ranger");
    public static final java.util.List<String> FIGHT_PROFESSION_NAMES = java.util.List.of(
            "雇傭兵", "傭兵", "守衛", "士兵", "魔法師", "法師", "騎士", "聖騎士",
            "弓箭手", "獵人", "戰士", "遊俠", "保全", "護衛");
    public static boolean canFightProfession(String professionId, String professionName,
                                             Boolean explicitCanFight) {
        if (explicitCanFight != null) return explicitCanFight;
        if (professionId != null && FIGHT_PROFESSION_IDS.contains(professionId.strip().toLowerCase()))
            return true;
        if (professionName != null)
            for (String n : FIGHT_PROFESSION_NAMES)
                if (professionName.contains(n)) return true;
        return false;
    }
    /** 夜哨改派資格：非夜哨不限；夜哨必須具戰鬥標籤。 */
    public static boolean nightWatchAllowed(Role r, boolean canFight) {
        return r != Role.NIGHT_WATCH || canFight;
    }
    /** alpha1.11 夜哨攻擊：夜間站崗(WORK時段)主動索敵哨點周邊敵對怪，不是擺設。 */
    public static final double NIGHT_WATCH_AGGRO_RANGE = 16.0;
    public static final double NIGHT_WATCH_LEASH_RANGE = 24.0;
    public static boolean nightWatchDutyActive(boolean nightWatch, boolean workPhase,
                                               boolean canFight, boolean hired) {
        // alpha6.1 已派夜哨就打，canFight 只管派工資格、不二次擋站崗攻擊
        return NightPolicy.nightWatchDuty(nightWatch, workPhase, hired);
    }
    /** 目標離哨點太遠就放棄追擊回哨點，保護店家不被引走。 */
    public static boolean nightWatchShouldAbandon(double targetDistFromPost) {
        return targetDistFromPost > NIGHT_WATCH_LEASH_RANGE;
    }
    /** alpha1.11 屬於店家期間不接個人僱傭；解綁後恢復。 */
    public static boolean hireBlockedByPlace(String placeId) {
        return placeId != null && !placeId.isBlank();
    }
    public static String hireBlockedMessage(String roleName) {
        return "我現在在店家" + (roleName == null || roleName.isBlank() ? "上班" : "當" + roleName)
                + "，不能接個人僱傭。先讓我離店（解綁）再談。";
    }
    public static final String NIGHT_WATCH_REJECT =
            "夜哨要能打的人（雇傭兵/士兵/魔法師這類有戰鬥標籤的職業），這位不行，換一位或改派其他職位";
    public static String sleepLabel(SleepMode m) {
        return switch (m == null ? SleepMode.NONE : m) {
            case HOME -> "回自己家睡（晚上回家、早上來上班）";
            case WORK -> "住店裡（睡商店的床）";
            case NONE -> "無（不指定住家，晚上就近找床睡）";
        };
    }
    /** NPC 綁定紀錄。舊存檔格式 placeId|archetypeId 也能讀（role 預設店員、睡覺不指定）。 */
    public record Binding(String placeId, String archetypeId, Role role, String slotId,
                          String homePlaceId, SleepMode sleepMode, String jobTitle,
                          int priority, DutyMode dutyMode) {
        public Binding(String placeId, String archetypeId, Role role, String slotId) {
            this(placeId, archetypeId, role, slotId, "", SleepMode.NONE);
        }
        public Binding(String placeId, String archetypeId, Role role, String slotId,
                       String homePlaceId, SleepMode sleepMode) {
            this(placeId, archetypeId, role, slotId, homePlaceId, sleepMode, "",
                    PlaceModel.priority(role), dutyModeFor(role));
        }
        public String encode() {
            Role r = role == null ? Role.CLERK : role;
            return placeId + "|" + (archetypeId == null ? "" : archetypeId)
                    + "|" + r.name()
                    + "|" + (slotId == null ? "" : slotId)
                    + "|" + (homePlaceId == null ? "" : homePlaceId)
                    + "|" + (sleepMode == null ? SleepMode.NONE : sleepMode).name()
                    + "|" + sanitizePositionName(jobTitle)
                    + "|" + Math.max(0, Math.min(3, priority))
                    + "|" + (dutyMode == null ? dutyModeFor(r) : dutyMode).name();
        }
        public static Binding decode(String v) {
            if (v == null || v.isBlank()) return null;
            String[] t = v.split("\\|", -1);
            Role r = Role.CLERK;
            if (t.length > 2) try { r = Role.valueOf(t[2]); } catch (Exception ignored) {}
            SleepMode sm = SleepMode.NONE;
            if (t.length > 5) try { sm = SleepMode.valueOf(t[5]); } catch (Exception ignored) {}
            int prio = PlaceModel.priority(r);
            if (t.length > 7) try { prio = Math.max(0, Math.min(3, Integer.parseInt(t[7]))); }
            catch (Exception ignored) {}
            DutyMode dm = dutyModeFor(r);
            if (t.length > 8) try { dm = DutyMode.valueOf(t[8]); } catch (Exception ignored) {}
            return new Binding(t[0], t.length > 1 ? t[1] : "", r, t.length > 3 ? t[3] : "",
                    t.length > 4 ? t[4] : "", sm, t.length > 6 ? sanitizePositionName(t[6]) : "",
                    prio, dm);
        }
    }
    /** 家具旁站位候選（純邏輯）：先四鄰、再斜角、再外圈，永遠不含家具本身那格，
     * 所以 NPC 不會站在櫃台/鐵砧上面。platform 再逐格驗地板與頭頂空間。 */
    public static List<Pos> standCandidates(Pos slot, boolean manual) {
        List<Pos> out = new ArrayList<>();
        if (manual) out.add(slot); // 手動槽位記的本來就是玩家站的地板格
        int[][] ring = {{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1},
                {2,0},{-2,0},{0,2},{0,-2},{2,1},{2,-1},{-2,1},{-2,-1},
                {1,2},{1,-2},{-1,2},{-1,-2}};
        for (int[] d : ring) out.add(new Pos(slot.x() + d[0], slot.y(), slot.z() + d[1]));
        return out;
    }
    public record Pos(int x, int y, int z) {}
    public record Slot(String id, SlotType type, Pos pos, String label, SlotStatus status) {
        public Slot withStatus(SlotStatus s) { return new Slot(id, type, pos, label, s); }
    }
    public record Place(String id, String name, String dimension, Pos min, Pos max,
                        List<Slot> slots, boolean noRandomEvents) {
        public Place { slots = slots == null ? List.of() : List.copyOf(slots); }
        public Optional<Slot> firstSlot(SlotType t) {
            return slots.stream().filter(s -> s.type() == t && s.status() == SlotStatus.OK).findFirst();
        }
        /** alpha6.7 櫃台挑選：原木/木板排優先於圍欄半磚，同級離場所中心近優先。
         * 舊版 firstSlot 抓掃描序第一格，模擬空間抓到外圍柵欄，店主站牆角不站櫃台。 */
        public Optional<Slot> bestCounterSlot() {
            int cx = (min.x() + max.x()) / 2, cz = (min.z() + max.z()) / 2;
            return slots.stream().filter(s -> s.type() == SlotType.COUNTER && s.status() == SlotStatus.OK)
                    .min(java.util.Comparator
                            .comparingInt((Slot s) -> s.label() != null && s.label().contains("原木") ? 0 : 1)
                            .thenComparingInt(s -> Math.abs(s.pos().x() - cx) + Math.abs(s.pos().z() - cz)));
        }
        /** 改名：id/邊界/槽位不變，綁定不用動。 */
        public Place withName(String newName) {
            String n = cut(newName, 32);
            return new Place(id, n.isBlank() ? name : n, dimension, min, max, slots, noRandomEvents);
        }
        public boolean contains(Pos p) {
            return p.x() >= min.x() && p.x() <= max.x() && p.y() >= min.y() && p.y() <= max.y()
                    && p.z() >= min.z() && p.z() <= max.z();
        }
    }
    public static final int MAX_X = 32, MAX_Y = 16, MAX_Z = 32, MAX_SLOTS = 48;

    /** 兩對角正規化＋體積上限；超限回 null（拒收不夾限，避免圈錯建築還假裝成功）。 */
    public static Place create(String id, String name, String dimension, Pos a, Pos b, List<Slot> slots) {
        if (a == null || b == null) return null;
        Pos min = new Pos(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
        Pos max = new Pos(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
        if (max.x() - min.x() + 1 > MAX_X || max.y() - min.y() + 1 > MAX_Y || max.z() - min.z() + 1 > MAX_Z)
            return null;
        String pid = sanitizeId(id);
        if (pid.isEmpty()) return null;
        List<Slot> clean = new ArrayList<>();
        Set<String> usedIds = new HashSet<>();
        if (slots != null) for (Slot s : slots) {
            if (s == null || s.type() == null || s.pos() == null) continue;
            if (s.pos().x() < min.x() || s.pos().x() > max.x() || s.pos().y() < min.y()
                    || s.pos().y() > max.y() || s.pos().z() < min.z() || s.pos().z() > max.z()) continue;
            // client 帶來的 slot id 尊重保留；撞號才加後綴，不靜默改掉別人的 id。
            String sid = sanitizeId(s.id()).isEmpty() ? "slot" + clean.size() : sanitizeId(s.id());
            String base = sid; int n = 2;
            while (!usedIds.add(sid)) sid = base + "_" + (n++);
            // label 上限 28：「手動站位:CUSTOM:」12 字＋自訂職位名最多 16 字，
            // 舊上限 24 會把 >12 字的職位名截掉導致站位對不到職位
            clean.add(new Slot(sid,
                    s.type(), s.pos(), cut(s.label(), 28),
                    s.status() == null ? SlotStatus.OK : s.status()));
            if (clean.size() >= MAX_SLOTS) break;
        }
        return new Place(pid, cut(name, 32).isBlank() ? "未命名場所" : cut(name, 32),
                dimension == null || dimension.isBlank() ? "minecraft:overworld" : cut(dimension, 64),
                min, max, clean, true);
    }

    /** 中心半徑圈選（半徑上限 15、直徑 31；Y 獨立夾窄 -3..+5，bounds 高 9）。 */
    public static Place createRadius(String id, String name, String dimension, Pos center, int radius,
                                     List<Slot> slots) {
        int r = Math.max(1, Math.min(15, radius)); // 半徑16直徑33超32上限，夾15
        return create(id, name, dimension,
                new Pos(center.x() - r, center.y() - 3, center.z() - r),
                new Pos(center.x() + r, center.y() + 5, center.z() + r), slots);
    }

    /** 重掃合併（純邏輯）：同 id 場所重認領時，舊 POST 與手動槽位（label 含「手動」）
     * 不被新掃描洗掉，排前面（手動櫃台優先綁定）；新槽位與舊槽位同 type+pos 時
     * 保留舊 slotId（手動 label 一併保留，下次重掃還認得）。新清單內部同 type+pos 去重。 */
    public static List<Slot> mergeSlots(List<Slot> oldSlots, List<Slot> newSlots) {
        List<Slot> old = oldSlots == null ? List.of() : oldSlots;
        List<Slot> fresh = newSlots == null ? List.of() : newSlots;
        Map<String, Slot> oldByKey = new LinkedHashMap<>();
        for (Slot s : old) if (s != null && s.type() != null && s.pos() != null)
            oldByKey.putIfAbsent(slotKey(s), s);
        List<Slot> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        // 先放要保留的舊 POST/手動槽位（新清單同位置者視為同一槽位，不重複放）
        for (Slot s : old) {
            if (s == null || s.type() == null || s.pos() == null) continue;
            boolean keep = s.type() == SlotType.POST
                    || (s.label() != null && s.label().contains("手動"));
            if (keep && seen.add(slotKey(s))) out.add(s);
        }
        for (Slot s : fresh) {
            if (s == null || s.type() == null || s.pos() == null) continue;
            if (!seen.add(slotKey(s))) continue;
            Slot prev = oldByKey.get(slotKey(s));
            if (prev != null && prev.id() != null && !prev.id().isBlank()) {
                String label = prev.label() != null && prev.label().contains("手動")
                        ? prev.label() : s.label();
                out.add(new Slot(prev.id(), s.type(), s.pos(), label, s.status()));
            } else out.add(s);
        }
        return List.copyOf(out);
    }
    private static String slotKey(Slot s) {
        return s.type() + "@" + s.pos().x() + "," + s.pos().y() + "," + s.pos().z();
    }

    public static String sanitizeId(String raw) {
        if (raw == null) return "";
        String s = raw.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_")
                .replaceAll("_+", "_").replaceAll("^_+|_+$", "");
        return s.length() > 48 ? s.substring(0, 48) : s;
    }
    static String cut(String s, int n) {
        if (s == null) return "";
        String t = s.strip().replaceAll("[\r\n\t]", " ");
        return t.length() > n ? t.substring(0, n) : t;
    }

    public static String toJson(Place p) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.id()); o.addProperty("name", p.name());
        o.addProperty("dimension", p.dimension());
        o.add("min", posJson(p.min())); o.add("max", posJson(p.max()));
        o.addProperty("noRandomEvents", p.noRandomEvents());
        JsonArray arr = new JsonArray();
        for (Slot s : p.slots()) {
            JsonObject so = new JsonObject();
            so.addProperty("id", s.id()); so.addProperty("type", s.type().name());
            so.add("pos", posJson(s.pos())); so.addProperty("label", s.label());
            so.addProperty("status", s.status().name());
            arr.add(so);
        }
        o.add("slots", arr);
        return o.toString();
    }
    private static JsonObject posJson(Pos p) {
        JsonObject o = new JsonObject();
        o.addProperty("x", p.x()); o.addProperty("y", p.y()); o.addProperty("z", p.z());
        return o;
    }
    public static Place fromJson(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            List<Slot> slots = new ArrayList<>();
            if (o.has("slots") && o.get("slots").isJsonArray())
                for (JsonElement e : o.getAsJsonArray("slots")) {
                    // 逐 slot 跳過壞資料（型別/狀態/座標壞掉只丟那一格，不整間店消失）
                    try {
                        if (!e.isJsonObject()) continue;
                        JsonObject so = e.getAsJsonObject();
                        SlotType type = SlotType.valueOf(str(so, "type"));
                        SlotStatus status = SlotStatus.OK;
                        if (so.has("status")) {
                            try { status = SlotStatus.valueOf(str(so, "status")); }
                            catch (Exception ignored) { status = SlotStatus.OK; }
                        }
                        if (!so.has("pos") || !so.get("pos").isJsonObject()) continue;
                        slots.add(new Slot(str(so, "id"), type,
                                pos(so.getAsJsonObject("pos")), str(so, "label"), status));
                    } catch (Exception ignored) { }
                }
            Place p = create(str(o, "id"), str(o, "name"), str(o, "dimension"),
                    pos(o.getAsJsonObject("min")), pos(o.getAsJsonObject("max")), slots);
            if (p == null) return null;
            boolean nre = !o.has("noRandomEvents") || o.get("noRandomEvents").getAsBoolean();
            return new Place(p.id(), p.name(), p.dimension(), p.min(), p.max(), p.slots(), nre);
        } catch (Exception e) { return null; }
    }
    private static Pos pos(JsonObject o) {
        return new Pos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
    }
    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
