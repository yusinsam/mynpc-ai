package com.example.mynpc.core;

import java.util.Locale;
import java.util.Set;

/**
 * 交易物品政策（Slice 0）：註冊表放行＋黑名單，取代舊白名單。
 * 純邏輯不碰 Minecraft：這裡只判 id 格式與黑名單，
 * 「物品是否真的存在」由 platform 層查 BuiltInRegistries。
 * 他牌模組物品（任何命名空間）只要存在於註冊表就能上架。
 */
public final class TradeItemPolicy {
    private TradeItemPolicy() {}

    /** 不可販售：貨幣本身（防套利）與管理/作弊物品。 */
    public static final Set<String> BLACKLIST = Set.of(
            "minecraft:emerald", "minecraft:air", "minecraft:bedrock",
            "minecraft:barrier", "minecraft:command_block",
            "minecraft:chain_command_block", "minecraft:repeating_command_block",
            "minecraft:structure_block", "minecraft:jigsaw",
            "minecraft:debug_stick", "minecraft:knowledge_book",
            "minecraft:structure_void", "minecraft:light", "minecraft:spawner",
            "minecraft:trial_spawner", "minecraft:vault", "mynpc:place_wand", "mynpc:command_baton");

    /** 正規化：去空白、小寫、無命名空間補 minecraft:。壞格式回 ""。 */
    public static String normalize(String raw) {
        if (raw == null) return "";
        String s = raw.replace("\uFEFF", "").strip().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return "";
        if (!s.contains(":")) s = "minecraft:" + s;
        String[] p = s.split(":", -1);
        if (p.length != 2) return "";
        if (!p[0].matches("[a-z0-9_.-]+") || !p[1].matches("[a-z0-9_/.-]+")) return "";
        return s;
    }

    public static boolean isBlacklisted(String raw) {
        String id = normalize(raw);
        if (id.isEmpty()) return false;
        if (BLACKLIST.contains(id)) return true;
        String path = id.substring(id.indexOf(':') + 1);
        // 認領魔杖、指揮棒（任何命名空間同名）是管理工具，不可販售
        if (path.equals("place_wand") || path.equals("command_baton")) return true;
        // 生怪蛋類（任何命名空間）：xxx_spawn_egg / spawn_egg 本身
        return path.equals("spawn_egg") || path.endsWith("_spawn_egg");
    }

    /** 格式合法且不在黑名單（存在性另查註冊表）。 */
    public static boolean isSellableId(String raw) {
        String id = normalize(raw);
        return !id.isEmpty() && !isBlacklisted(id);
    }
}
