package com.example.mynpc.core;

import com.google.gson.*;
import java.util.*;

/** Slice 1 角色藍圖（零座標）：只存身分＋積木卡＋交易表，可攜帶分享。
 * 硬邊界：任何座標/dimension/placeId 欄位出現即拒收，座標只在 Place 與世界實例。 */
public final class RoleArchetype {
    private RoleArchetype() {}
    public enum Card { COUNTER, WORK_SPOT, NIGHT_REST, DANGER }
    public enum DangerMode { FLEE, DEFEND, HOLD }
    /** currency：收什麼貨幣（預設綠寶石，可換他牌貨幣物品）；舊藍圖無此欄位預設 emerald。 */
    public record Trade(String itemId, int price, int count, String currency) {
        public Trade(String itemId, int price, int count) {
            this(itemId, price, count, DEFAULT_CURRENCY);
        }
    }
    public static final String DEFAULT_CURRENCY = "minecraft:emerald";
    public record Archetype(String id, String name, String persona, int skinId,
                            Set<Card> cards, DangerMode dangerMode, boolean freeAiChat,
                            List<Trade> trades, String workLabel) {
        public Archetype {
            cards = cards == null ? Set.of() : Set.copyOf(cards);
            trades = trades == null ? List.of() : List.copyOf(trades);
        }
    }
    private static final Set<String> FORBIDDEN = Set.of("x","y","z","pos","position","dimension",
            "placeid","place_id","place","home","stall","bed","coords","coordinates");

    public static String cardLabel(Card c) {
        return switch (c) {
            case COUNTER -> "櫃台營業";
            case WORK_SPOT -> "工位作業";
            case NIGHT_REST -> "夜晚休息";
            case DANGER -> "遇險反應";
        };
    }
    /** 積木卡白話說明：這是什麼、勾了會怎樣、例子。精靈畫面直接顯示。 */
    public static String cardDescription(Card c) {
        return switch (c) {
            case COUNTER -> "白天站在櫃台旁邊賣東西，玩家右鍵就能買。例：麵包店老闆。";
            case WORK_SPOT -> "白天站在工作台/鐵砧旁邊做事，看起來像在忙。例：鐵匠打鐵。";
            case NIGHT_REST -> "晚上回自己家睡（有綁住家才回家），不睡商店；想住店裡下面另外勾。";
            case DANGER -> "遇到怪物或被打時怎麼辦，下面可以選逃跑、自衛或站著不動。";
        };
    }
    public static String dangerDescription(DangerMode m) {
        return switch (m) {
            case FLEE -> "逃跑：有危險就跑開，適合膽小的店員。";
            case DEFEND -> "自衛：被打會還手，適合脾氣硬的店主。";
            case HOLD -> "站著不動：守在原地不跑，適合夜哨。";
        };
    }
    public static String dangerLabel(DangerMode m) {
        return switch (m) { case FLEE -> "逃跑"; case DEFEND -> "自衛"; case HOLD -> "站著不動"; };
    }
    /** 一行白話預覽（無裸 enum）：精靈勾選即時顯示。 */
    public static String summary(Archetype a) {
        List<String> parts = new ArrayList<>();
        if (a.cards().contains(Card.COUNTER)) parts.add("白天在櫃台賣東西");
        if (a.cards().contains(Card.WORK_SPOT)) parts.add("在工位做事");
        if (a.cards().contains(Card.NIGHT_REST)) parts.add("晚上回自己家睡");
        if (a.cards().contains(Card.DANGER)) parts.add("遇險" + dangerLabel(a.dangerMode()));
        if (parts.isEmpty()) return a.name() + "：還沒勾任何積木，先勾一張吧";
        return a.name() + "：" + String.join("、", parts);
    }
    public static boolean needsCounterWarning(Archetype a, boolean placeHasCounter) {
        return a.cards().contains(Card.COUNTER) && !placeHasCounter;
    }

    public static Archetype sanitize(Archetype a) {
        if (a == null) return null;
        String id = PlaceModel.sanitizeId(a.id());
        String name = PlaceModel.cut(a.name(), 32);
        if (id.isEmpty() || name.isBlank()) return null;
        List<Trade> trades = new ArrayList<>();
        for (Trade t : a.trades()) {
            if (t == null || t.itemId() == null) continue;
            String item = t.itemId().strip().toLowerCase(Locale.ROOT);
            if (!item.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+")) continue;
            String currency = sanitizeCurrency(t.currency());
            if (currency == null) continue; // 貨幣格式壞/管理物品：整筆拒收不靜默改
            if (currency.equals(item)) continue; // 貨幣=販售物是套利，黑名單擋下
            trades.add(new Trade(item, Math.max(1, Math.min(64, t.price())),
                    Math.max(1, Math.min(64, t.count())), currency));
            if (trades.size() >= 24) break;
        }
        return new Archetype(id, name, PlaceModel.cut(a.persona(), 500),
                Math.max(0, Math.min(30, a.skinId())), a.cards(),
                a.dangerMode() == null ? DangerMode.FLEE : a.dangerMode(),
                a.freeAiChat(), trades, PlaceModel.cut(a.workLabel(), 24));
    }

    /** 貨幣驗證：格式合法、非管理/作弊物品（綠寶石本身是合法貨幣，不在此擋）；
     * 空值回預設 emerald（舊藍圖相容），壞格式回 null。存在性由 platform 查註冊表。 */
    public static String sanitizeCurrency(String raw) {
        if (raw == null || raw.isBlank()) return DEFAULT_CURRENCY;
        String c = TradeItemPolicy.normalize(raw);
        if (c.isEmpty()) return null;
        if (!c.equals(DEFAULT_CURRENCY) && TradeItemPolicy.isBlacklisted(c)) return null;
        return c;
    }

    public static String toJson(Archetype a) {
        JsonObject o = new JsonObject();
        o.addProperty("formatVersion", 1);
        o.addProperty("id", a.id()); o.addProperty("name", a.name());
        o.addProperty("persona", a.persona()); o.addProperty("skinId", a.skinId());
        JsonArray cards = new JsonArray();
        a.cards().stream().sorted().forEach(c -> cards.add(c.name()));
        o.add("cards", cards);
        o.addProperty("dangerMode", a.dangerMode().name());
        o.addProperty("freeAiChat", a.freeAiChat());
        o.addProperty("workLabel", a.workLabel());
        JsonArray trades = new JsonArray();
        for (Trade t : a.trades()) {
            JsonObject to = new JsonObject();
            to.addProperty("item", t.itemId()); to.addProperty("price", t.price());
            to.addProperty("count", t.count());
            to.addProperty("currency", t.currency() == null || t.currency().isBlank()
                    ? DEFAULT_CURRENCY : t.currency());
            trades.add(to);
        }
        o.add("trades", trades);
        return new GsonBuilder().setPrettyPrinting().create().toJson(o);
    }

    /** 解析藍圖；含座標類欄位（任一層）或 id 路徑穿越一律拒收回 null。 */
    public static Archetype fromJson(String json) {
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject() || hasForbidden(root)) return null;
            JsonObject o = root.getAsJsonObject();
            String rawId = str(o, "id");
            if (rawId.contains("/") || rawId.contains("\\") || rawId.contains("..")) return null;
            Set<Card> cards = EnumSet.noneOf(Card.class);
            if (o.has("cards") && o.get("cards").isJsonArray())
                for (JsonElement e : o.getAsJsonArray("cards")) {
                    try { cards.add(Card.valueOf(e.getAsString())); } catch (Exception ignored) {}
                }
            DangerMode dm = DangerMode.FLEE;
            try { dm = DangerMode.valueOf(str(o, "dangerMode")); } catch (Exception ignored) {}
            List<Trade> trades = new ArrayList<>();
            if (o.has("trades") && o.get("trades").isJsonArray())
                for (JsonElement e : o.getAsJsonArray("trades")) {
                    JsonObject to = e.getAsJsonObject();
                    trades.add(new Trade(str(to, "item"),
                            to.has("price") ? to.get("price").getAsInt() : 1,
                            to.has("count") ? to.get("count").getAsInt() : 1,
                            str(to, "currency"))); // 舊藍圖無 currency -> sanitize 補 emerald
                }
            return sanitize(new Archetype(rawId, str(o, "name"), str(o, "persona"),
                    o.has("skinId") ? o.get("skinId").getAsInt() : 0, cards, dm,
                    o.has("freeAiChat") && o.get("freeAiChat").getAsBoolean(),
                    trades, str(o, "workLabel")));
        } catch (Exception e) { return null; }
    }
    private static boolean hasForbidden(JsonElement e) {
        if (e.isJsonObject()) {
            for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) {
                if (FORBIDDEN.contains(en.getKey().toLowerCase(Locale.ROOT))) return true;
                if (hasForbidden(en.getValue())) return true;
            }
        } else if (e.isJsonArray()) {
            for (JsonElement c : e.getAsJsonArray()) if (hasForbidden(c)) return true;
        }
        return false;
    }
    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
    /** 藍圖檔名安全：只准 sanitize 後 id + .json，擋路徑穿越。 */
    public static String fileName(String id) {
        String s = PlaceModel.sanitizeId(id);
        return s.isEmpty() ? null : s + ".json";
    }
}
