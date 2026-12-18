package com.example.mynpc.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 林好蛋糕定點遷移（1.16.4 方案 B，Slice 0 抽 core 供 L1 測試）。
 * 只認精確舊簽名 buy=emerald×2＋buyB=wheat×3＋sell=cake×1，
 * 改 emerald×3 移除 buyB；無牛奶桶補一筆。冪等：已標記或已是新表不動。
 * 檔案 IO 與備份在 platform PresetStore，這裡只做 JSON 變換。
 */
public final class MerchantMigration {
    private MerchantMigration() {}

    public static final String MIGRATION_ID = "merchant_ama-cake-milk-1164";

    public record Result(boolean changed, boolean cakeFixed, boolean milkAdded) {}

    public static boolean hasMarker(JsonObject root) {
        if (root == null || !root.has("appliedMigrations")
                || !root.get("appliedMigrations").isJsonArray()) return false;
        for (JsonElement e : root.getAsJsonArray("appliedMigrations")) {
            if (e.isJsonPrimitive() && MIGRATION_ID.equals(e.getAsString())) return true;
        }
        return false;
    }

    private static boolean itemIs(JsonObject trade, String key, String item, int count) {
        if (!trade.has(key) || !trade.get(key).isJsonObject()) return false;
        JsonObject o = trade.getAsJsonObject(key);
        return o.has("item") && item.equals(o.get("item").getAsString())
                && o.has("count") && o.get("count").getAsInt() == count;
    }

    private static JsonObject itemJson(String item, int count) {
        JsonObject o = new JsonObject();
        o.addProperty("item", item);
        o.addProperty("count", count);
        return o;
    }

    /** 就地變換 root；回傳是否改動。呼叫端負責備份與寫檔。 */
    public static Result apply(JsonObject root) {
        if (root == null || !root.has("id")
                || !"merchant_ama".equals(root.get("id").getAsString())) {
            return new Result(false, false, false);
        }
        if (hasMarker(root)) return new Result(false, false, false);
        if (!root.has("trades") || !root.get("trades").isJsonArray()) {
            return new Result(false, false, false);
        }
        JsonArray trades = root.getAsJsonArray("trades");
        boolean cakeFixed = false;
        boolean hasMilk = false;
        for (JsonElement el : trades) {
            if (!el.isJsonObject()) continue;
            JsonObject t = el.getAsJsonObject();
            if (itemIs(t, "sell", "minecraft:milk_bucket", 1)) hasMilk = true;
            if (itemIs(t, "buy", "minecraft:emerald", 2)
                    && itemIs(t, "buyB", "minecraft:wheat", 3)
                    && itemIs(t, "sell", "minecraft:cake", 1)) {
                t.add("buy", itemJson("minecraft:emerald", 3));
                t.remove("buyB");
                cakeFixed = true;
            }
        }
        boolean milkAdded = false;
        if (!hasMilk) {
            JsonObject milk = new JsonObject();
            milk.add("buy", itemJson("minecraft:emerald", 2));
            milk.add("sell", itemJson("minecraft:milk_bucket", 1));
            milk.addProperty("maxUses", 4);
            milk.addProperty("restock", "daily");
            trades.add(milk);
            milkAdded = true;
        }
        if (!cakeFixed && !milkAdded) return new Result(false, false, false);
        JsonArray markers = root.has("appliedMigrations")
                && root.get("appliedMigrations").isJsonArray()
                ? root.getAsJsonArray("appliedMigrations") : new JsonArray();
        markers.add(MIGRATION_ID);
        root.add("appliedMigrations", markers);
        return new Result(true, cakeFixed, milkAdded);
    }
}
