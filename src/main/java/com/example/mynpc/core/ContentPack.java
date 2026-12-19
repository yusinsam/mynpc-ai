package com.example.mynpc.core;

import java.util.List;
import java.util.Map;

/**
 * Slice4：bundled 內容包清單（core 純資料，L1 可測）。
 *
 * 每個檔案：jar 內 resource 路徑 → 安裝到 config/mynpc/<configSubdir>/<fileName>。
 * 安裝規則（platform PackService 執行）：目標已存在一律跳過不覆蓋玩家檔，
 * 裝完 reload 讓職業/模板/世界觀清單立刻出現。零改碼：玩家只用
 * /mynpc pack <id> 指令、UI 與改 JSON 就能換世界觀內容。
 */
public final class ContentPack {
    private ContentPack() {}

    /** 一個要安裝的檔案。configSubdir 相對 config/mynpc/。 */
    public record Entry(String resourcePath, String configSubdir, String fileName) {
        /** 安裝後相對 config/mynpc/ 的路徑（回報用）。 */
        public String configPath() { return configSubdir + "/" + fileName; }
    }

    public record Pack(String id, String name, String description, List<Entry> entries) {}

    private static Entry e(String pack, String subdir, String file) {
        return new Entry("/mynpc-presets/" + pack + "/" + subdir + "/" + file, subdir, file);
    }

    /** 賽博試金石包：櫃台＋保全小隊＋街道事件，30 分鐘零改碼賽博街景。 */
    public static final Pack CYBERPUNK = new Pack("cyberpunk", "賽博龐克・霓虹街區",
            "世界觀 cyber_neon＋職業 cyber_vendor/cyber_security/cyber_hacker"
                    + "＋模板 櫃台店員・霓子/保全隊長・鐵面/街頭駭客・零"
                    + "＋藍圖 2 張＋街道事件賽博台詞",
            List.of(
                    e("cyberpunk", "worlds", "cyber_neon.json"),
                    e("cyberpunk", "professions", "cyber_vendor.json"),
                    e("cyberpunk", "professions", "cyber_security.json"),
                    e("cyberpunk", "professions", "cyber_hacker.json"),
                    e("cyberpunk", "npcs", "cyber_clerk.json"),
                    e("cyberpunk", "npcs", "cyber_captain.json"),
                    e("cyberpunk", "npcs", "cyber_street_hacker.json"),
                    e("cyberpunk", "archetypes", "cyber_counter_clerk.json"),
                    e("cyberpunk", "archetypes", "cyber_security_guard.json"),
                    e("cyberpunk", "encounters", "cyberpunk.json")));

    public static final Map<String, Pack> PACKS = Map.of(CYBERPUNK.id(), CYBERPUNK);

    public static Pack pack(String id) {
        return id == null ? null : PACKS.get(id.strip().toLowerCase());
    }

    public static List<String> packIds() {
        return List.copyOf(PACKS.keySet());
    }
}
