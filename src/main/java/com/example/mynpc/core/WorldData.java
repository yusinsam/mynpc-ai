package com.example.mynpc.core;

import java.util.Map;

/**
 * 一個世界觀的定義（config/mynpc/worlds/*.json）。
 * NPC 的 worldId 指到這裡，對話時 worldPrompt 會進 system prompt 的「世界觀」段。
 * 純 Java，core 層零 Minecraft import，換版本整包搬走。
 */
public final class WorldData {
    public static final int CURRENT_FORMAT_VERSION = 1;

    public final String id;          // 唯一 ID，NPC 的 worldId 對應這個
    public final String name;        // 顯示名稱
    public final String worldPrompt; // 世界觀內容：歷史、勢力、經濟、禁忌…
    public final int formatVersion;

    public WorldData(String id, String name, String worldPrompt, int formatVersion) {
        this.id = id == null ? "" : id.trim();
        this.name = name == null ? "" : name;
        this.worldPrompt = worldPrompt == null ? "" : worldPrompt;
        this.formatVersion = formatVersion;
    }

    public String toJson() {
        return "{"
                + "\"formatVersion\":" + formatVersion + ","
                + "\"id\":\"" + JsonUtil.escape(id) + "\","
                + "\"name\":\"" + JsonUtil.escape(name) + "\","
                + "\"worldPrompt\":\"" + JsonUtil.escape(worldPrompt) + "\""
                + "}";
    }

    /** 從 JSON 還原。缺欄位給預設值，不丟例外（壞檔由載入端跳過並 log）。 */
    public static WorldData fromJson(String json) {
        Map<String, String> m = JsonUtil.parseFlatObject(json);
        int fv = CURRENT_FORMAT_VERSION;
        try {
            if (m.get("formatVersion") != null) fv = Integer.parseInt(m.get("formatVersion").trim());
        } catch (NumberFormatException ignored) {
        }
        return new WorldData(m.getOrDefault("id", ""), m.getOrDefault("name", ""),
                m.getOrDefault("worldPrompt", ""), fv);
    }

    @Override public String toString() {
        return "WorldData[" + id + "/" + name + "]";
    }
}
