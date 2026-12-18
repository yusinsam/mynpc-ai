package com.example.mynpc.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * 自訂交易 CSV 純邏輯解析（硬化）：格式陷阱全部明講，不靜默吞錯。
 * 支援舊格式 bread:3:1、bread:3、bread，以及他牌 farmersdelight:xxx:5:1。
 * 存在性/堆疊上限由 platform 注入（maxStackOf 查註冊表，缺項回 -1）。
 */
public final class TradeCsvPolicy {
    private TradeCsvPolicy() {}

    public static final int MAX_TRADES = 24;
    public static final int MAX_PRICE = 64;

    public record Entry(String item, int price, int count) {}
    public record Result(List<Entry> entries, List<String> rejected, List<String> warnings) {}

    public static Result parse(String csv, ToIntFunction<String> maxStackOf) {
        List<Entry> out = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (csv == null) return new Result(out, rejected, warnings);
        String clean = csv.replace("\uFEFF", ""); // BOM
        if (clean.isBlank()) return new Result(out, rejected, warnings);
        Set<String> seen = new LinkedHashSet<>();
        for (String part : clean.split(",", -1)) {
            String token = part.strip();
            if (token.isEmpty()) continue; // 連續逗號/尾逗號不算錯
            if (out.size() >= MAX_TRADES) {
                rejected.add(token + "（超過 " + MAX_TRADES + " 筆上限）");
                continue;
            }
            String[] f = token.split(":", -1);
            String itemRaw;
            String priceRaw = null, countRaw = null;
            if (f.length >= 4) { // namespace:item:price:count，多欄位拒收
                if (f.length > 4) { rejected.add(token + "（欄位太多，格式 物品:價格:數量）"); continue; }
                itemRaw = f[0].strip() + ":" + f[1].strip();
                priceRaw = f[2]; countRaw = f[3];
            } else {
                itemRaw = f[0].strip();
                if (f.length > 1) priceRaw = f[1];
                if (f.length > 2) countRaw = f[2];
            }
            String item = TradeItemPolicy.normalize(itemRaw);
            if (item.isEmpty()) { rejected.add(token + "（物品 id 格式不對）"); continue; }
            if (TradeItemPolicy.isBlacklisted(item)) {
                rejected.add(token + "（黑名單物品，不能賣）"); continue;
            }
            Integer price = parseStrict(priceRaw, 1);
            Integer count = parseStrict(countRaw, 1);
            if (price == null || count == null) {
                rejected.add(token + "（價格/數量要是整數）"); continue;
            }
            if (price < 1) { rejected.add(token + "（價格至少 1 綠寶石）"); continue; }
            if (count < 1) { rejected.add(token + "（數量至少 1）"); continue; }
            if (price > MAX_PRICE) {
                warnings.add(token + " 價格超過 " + MAX_PRICE + "，已鉗到 " + MAX_PRICE);
                price = MAX_PRICE;
            }
            int maxStack = maxStackOf == null ? 64 : maxStackOf.applyAsInt(item);
            if (maxStack < 0) { rejected.add(token + "（物品不存在，可能模組沒裝）"); continue; }
            if (maxStack >= 1 && count > maxStack) {
                warnings.add(token + " 數量超過堆疊上限 " + maxStack + "，已鉗到 " + maxStack);
                count = maxStack;
            }
            if (!seen.add(item)) { rejected.add(token + "（重複上架，保留第一筆）"); continue; }
            out.add(new Entry(item, price, count));
        }
        return new Result(out, rejected, warnings);
    }

    /** null=用預設；非整數/溢位回 null 標記（與預設區分靠呼叫端傳 sentinel 不便，改回 Integer null）。 */
    private static Integer parseStrict(String raw, int def) {
        if (raw == null || raw.strip().isEmpty()) return def;
        try {
            String s = raw.strip();
            if (!s.matches("[+-]?\\d+")) return null;
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
