package com.example.mynpc.core;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 一隻 NPC 的「定義資料」（角色模板）。活在世界裡的實體資料之後走 NBT，
 * 這份 JSON 只存模板（組長結論：config JSON 不存活體）。
 * formatVersion 從第一天就帶，未來改格式寫遷移程式，舊檔不爆。
 */
public final class NpcData {
    public static final int CURRENT_FORMAT_VERSION = 1;

    public final String id;            // 唯一 ID（UUID 字串）
    public final String name;          // 顯示名稱
    public final String profession;    // 職業：商人/雇傭兵/村民/守衛/自訂
    public final String personaPrompt; // 人設（背景、個性、說話風格全寫這一段）
    public final String worldId;       // 所屬世界觀 ID，可為空字串
    public final int skinId;           // 內建貼圖編號（1.13a 內建庫，不做外部動態 Skin）
    public final String skinModel;     // classic/slim（1.13a，舊檔缺欄位=classic）
    public final int formatVersion;
    public final List<String> idleLines; // 閒置台詞（第六步），可為空清單

    public NpcData(String id, String name, String profession, String personaPrompt,
                   String worldId, int skinId, int formatVersion) {
        this(id, name, profession, personaPrompt, worldId, skinId, formatVersion, List.of());
    }

    public NpcData(String id, String name, String profession, String personaPrompt,
                   String worldId, int skinId, int formatVersion, List<String> idleLines) {
        this(id, name, profession, personaPrompt, worldId, skinId, formatVersion, idleLines, "classic");
    }

    public NpcData(String id, String name, String profession, String personaPrompt,
                   String worldId, int skinId, int formatVersion, List<String> idleLines,
                   String skinModel) {
        this.id = id == null || id.isBlank() ? UUID.randomUUID().toString() : id;
        this.name = name == null ? "" : name;
        this.profession = profession == null ? "" : profession;
        this.personaPrompt = personaPrompt == null ? "" : personaPrompt;
        this.worldId = worldId == null ? "" : worldId;
        this.skinId = skinId;
        this.skinModel = SkinModel.sanitize(skinModel).id();
        this.formatVersion = formatVersion;
        this.idleLines = idleLines == null ? List.of() : List.copyOf(idleLines);
    }

    /** 新建一隻 NPC（自動給 UUID 與目前格式版本）。 */
    public static NpcData create(String name, String profession, String personaPrompt, String worldId, int skinId) {
        return new NpcData(null, name, profession, personaPrompt, worldId, skinId, CURRENT_FORMAT_VERSION);
    }

    public String toJson() {
        return "{"
                + "\"formatVersion\":" + formatVersion + ","
                + "\"id\":\"" + JsonUtil.escape(id) + "\","
                + "\"name\":\"" + JsonUtil.escape(name) + "\","
                + "\"profession\":\"" + JsonUtil.escape(profession) + "\","
                + "\"personaPrompt\":\"" + JsonUtil.escape(personaPrompt) + "\","
                + "\"worldId\":\"" + JsonUtil.escape(worldId) + "\","
                + "\"skinId\":" + skinId + ","
                + "\"skinModel\":\"" + skinModel + "\","
                + "\"idleLines\":" + idleLinesJson()
                + "}";
    }

    private String idleLinesJson() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < idleLines.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(JsonUtil.escape(idleLines.get(i))).append("\"");
        }
        return sb.append("]").toString();
    }

    /** 從 JSON 還原。缺欄位給預設值，不丟例外（舊檔也要能讀）。 */
    public static NpcData fromJson(String json) {
        Map<String, String> m = JsonUtil.parseFlatObject(json);
        return new NpcData(
                m.getOrDefault("id", ""),
                m.getOrDefault("name", ""),
                m.getOrDefault("profession", ""),
                m.getOrDefault("personaPrompt", ""),
                m.getOrDefault("worldId", ""),
                parseIntOr(m.get("skinId"), 0),
                parseIntOr(m.get("formatVersion"), CURRENT_FORMAT_VERSION),
                JsonUtil.parseStringArray(json, "idleLines"),
                m.getOrDefault("skinModel", "classic"));
    }

    private static int parseIntOr(String s, int fallback) {
        if (s == null) return fallback;
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof NpcData other)) return false;
        return skinId == other.skinId && skinModel.equals(other.skinModel) && formatVersion == other.formatVersion
                && id.equals(other.id) && name.equals(other.name)
                && profession.equals(other.profession) && personaPrompt.equals(other.personaPrompt)
                && worldId.equals(other.worldId) && idleLines.equals(other.idleLines);
    }

    @Override public int hashCode() {
        return Objects.hash(id, name, profession, personaPrompt, worldId, skinId, skinModel, formatVersion, idleLines);
    }

    @Override public String toString() {
        return "NpcData[" + name + "/" + profession + " id=" + id + "]";
    }
}
