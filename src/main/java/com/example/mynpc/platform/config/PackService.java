package com.example.mynpc.platform.config;

import com.example.mynpc.core.ContentPack;
import com.example.mynpc.platform.encounter.EncounterDirector;
import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Slice4：內容包安裝（/mynpc pack <id>，OP）。
 *
 * 把 jar 內 bundled 包（resources mynpc-presets/<pack>/）寫入 config/mynpc/
 * 對應子資料夾（worlds/professions/npcs/archetypes/encounters）。
 * 紅線：目標檔已存在一律跳過並回報，絕不覆蓋玩家改過的檔；
 * 裝完 PresetStore.reload()＋EncounterDirector.reloadLines()，
 * 職業清單/模板/街道事件台詞立刻生效，不用重啟。
 */
public final class PackService {
    private static final Logger LOGGER = LogUtils.getLogger();

    private PackService() {}

    public static Path configRoot() {
        return FMLPaths.CONFIGDIR.get().resolve("mynpc");
    }

    /** /mynpc pack list：有哪些包、每個包含什麼。 */
    public static String list() {
        StringBuilder sb = new StringBuilder("[MyNPC] 內容包（/mynpc pack <id> 安裝，OP）：");
        for (ContentPack.Pack p : ContentPack.PACKS.values()) {
            sb.append("\n- ").append(p.id()).append("（").append(p.name()).append("）：")
                    .append(p.description()).append("，共 ").append(p.entries().size()).append(" 個檔");
        }
        return sb.toString();
    }

    /** /mynpc pack status：每個包的檔案在不在、載入了沒。 */
    public static String status() {
        StringBuilder sb = new StringBuilder("[MyNPC] 內容包狀態：");
        for (ContentPack.Pack p : ContentPack.PACKS.values()) {
            int present = 0;
            List<String> missing = new ArrayList<>();
            for (ContentPack.Entry entry : p.entries()) {
                if (Files.exists(configRoot().resolve(entry.configSubdir()).resolve(entry.fileName()))) {
                    present++;
                } else {
                    missing.add(entry.configPath());
                }
            }
            sb.append("\n- ").append(p.id()).append("（").append(p.name()).append("）：檔案 ")
                    .append(present).append("/").append(p.entries().size());
            if (!missing.isEmpty()) sb.append("，缺 ").append(missing);
        }
        sb.append("\n已載入職業：").append(PresetStore.professionIds());
        sb.append("\n街道事件台詞：").append(EncounterDirector.linesPackId().isBlank()
                ? "內建預設" : "覆寫包 " + EncounterDirector.linesPackId());
        return sb.toString();
    }

    /**
     * 安裝一個包。回傳白話報告（裝了哪些/跳過哪些/失敗哪些＋下一步指令）。
     * 未知 id 回清單提示，不寫任何檔。
     */
    public static String install(String packId) {
        ContentPack.Pack pack = ContentPack.pack(packId);
        if (pack == null) {
            return "找不到內容包「" + packId + "」。可用：" + ContentPack.packIds()
                    + "（/mynpc pack list 看內容）";
        }
        List<String> installed = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (ContentPack.Entry entry : pack.entries()) {
            Path target = configRoot().resolve(entry.configSubdir()).resolve(entry.fileName());
            if (Files.exists(target)) {
                skipped.add(entry.configPath());
                continue;
            }
            try (InputStream in = PackService.class.getResourceAsStream(entry.resourcePath())) {
                if (in == null) {
                    failed.add(entry.configPath() + "（jar 內找不到 " + entry.resourcePath() + "）");
                    continue;
                }
                Files.createDirectories(target.getParent());
                Files.write(target, in.readAllBytes());
                installed.add(entry.configPath());
            } catch (Exception ex) {
                failed.add(entry.configPath() + "（" + ex.getMessage() + "）");
                LOGGER.warn("[MyNPC] pack install failed {}: {}", entry.configPath(), ex.toString());
            }
        }
        // 裝完立刻 reload：職業清單/模板/世界觀/事件台詞不用重啟就出現
        int[] counts = PresetStore.reload();
        EncounterDirector.reloadLines();
        LOGGER.info("[MyNPC] pack installed id={} installed={} skipped={} failed={}",
                pack.id(), installed.size(), skipped.size(), failed.size());
        StringBuilder sb = new StringBuilder();
        sb.append("[MyNPC] 內容包 ").append(pack.id()).append("（").append(pack.name()).append("）安裝完成");
        sb.append("\n新寫入 ").append(installed.size()).append(" 個：").append(installed);
        if (!skipped.isEmpty()) {
            sb.append("\n已存在跳過 ").append(skipped.size())
                    .append(" 個（不覆蓋你改過的檔）：").append(skipped);
        }
        if (!failed.isEmpty()) sb.append("\n失敗 ").append(failed.size()).append(" 個：").append(failed);
        sb.append("\n已 reload：世界觀 ").append(counts[0]).append(" 個、NPC 模板 ").append(counts[1])
                .append(" 個；街道事件台詞=").append(EncounterDirector.linesPackId().isBlank()
                        ? "內建預設" : "覆寫包 " + EncounterDirector.linesPackId());
        if ("cyberpunk".equals(pack.id())) {
            sb.append("\n下一步：/mynpc summon cyber_clerk 生櫃台店員、")
                    .append("/mynpc summon cyber_captain 生保全隊長、")
                    .append("/mynpc summon cyber_street_hacker 生街頭駭客；")
                    .append("街道事件測試 /mynpc encounter trigger city dispute。")
                    .append("完整 30 分鐘流程見 docs/賽博街景30分鐘指南.md");
        }
        return sb.toString();
    }
}
