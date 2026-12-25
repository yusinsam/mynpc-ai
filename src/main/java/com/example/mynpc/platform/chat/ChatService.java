package com.example.mynpc.platform.chat;

import com.example.mynpc.core.AiProvider;
import com.example.mynpc.core.Depth;
import com.example.mynpc.core.Economy;
import com.example.mynpc.core.AntigravityProvider;
import com.example.mynpc.core.ClaudeCodeProvider;
import com.example.mynpc.core.GeminiCliProvider;
import com.example.mynpc.core.GeminiProvider;
import com.example.mynpc.core.MemoryStore;
import com.example.mynpc.core.Message;
import com.example.mynpc.core.MockProvider;
import com.example.mynpc.core.NpcData;
import com.example.mynpc.core.PromptBuilder;
import com.example.mynpc.platform.config.PresetStore;
import com.example.mynpc.platform.entity.CustomNpc;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 對話管線（platform 層）：玩家說話 → 背景呼叫 AI → 切回主執行緒以 NPC 名義回話。
 * 鐵律：HTTP 等待絕不在伺服器主執行緒；拿到回覆用 server.execute 切回來才碰遊戲狀態。
 */
public final class ChatService {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** 寫死測試人設：雇傭兵・凱（presets/npcs/mercenary_kai.json）。 */
    public static final NpcData KAI = new NpcData(
            "mercenary_kai", "雇傭兵・凱", "雇傭兵",
            "你是凱，前王國斥候，因拒絕燒村莊被除名，現在接護衛和找人的活，不接暗殺。"
                    + "話少，先講價錢和風險，不畫大餅。幽默感很乾，緊張時反而講冷笑話。"
                    + "過河時你只說『戰術上我負責岸邊』，寧可繞路走橋，不解釋原因。"
                    + "對僱主忠誠到任務結束，結束後立刻結清走人。",
            "", 1, NpcData.CURRENT_FORMAT_VERSION,
            List.of("……僱主還沒來。先說好，過河我負責岸邊。",
                    "護衛、找人可以談。暗殺不接。",
                    "價錢先講清楚，路上不加價。"));

    private static final MemoryStore MEMORY = new MemoryStore();
    /** 已從 entity NBT 還原過記憶的 NPC UUID（避免每句話都重讀、蓋掉新對話）。 */
    private static final java.util.Set<UUID> MEMORY_LOADED = ConcurrentHashMap.newKeySet();
    /** 玩家 UUID -> 正在對話的 NPC UUID（右鍵 NPC 後，下一句聊天就是對他說）。 */
    private static final ConcurrentHashMap<UUID, UUID> PENDING = new ConcurrentHashMap<>();
    /** 1.6.1：玩家 UUID -> 對話 GUI 開著的 NPC UUID（回覆同時送進 GUI）。 */
    private static final ConcurrentHashMap<UUID, UUID> GUI_OPEN = new ConcurrentHashMap<>();

    private static AiProvider provider;
    private static boolean mockMode;

    // ---- 1.0 防護（組長第二次審查）----
    /** 玩家輸入上限（字元），超過截斷，避免洗版與 token 爆炸。 */
    public static final int MAX_INPUT_CHARS = 200;
    /** AI 呼叫固定執行緒池：同時最多 4 個請求在飛，其餘排隊，不無限開執行緒。 */
    private static final ExecutorService AI_EXECUTOR = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "mynpc-ai");
        t.setDaemon(true);
        return t;
    });
    /** 正在等 AI 回覆的 NPC（isThinking 鎖）：連點/多人同時問同一隻只受理第一個。 */
    private static final java.util.Set<UUID> THINKING = ConcurrentHashMap.newKeySet();
    /** 每玩家每 NPC 上次受理對話時間（冷卻用，key=玩家UUID|NPC UUID）；主控台用固定 key。
     *  1.16.1：由每玩家全域改每玩家每 NPC，連續跟不同 NPC 說話不互擋；
     *  防刷 API 仍靠全域每小時上限（hourlyLimit）＋同 NPC thinking 鎖＋固定執行緒池。 */
    private static final ConcurrentHashMap<String, Long> LAST_TALK = new ConcurrentHashMap<>();
    private static final UUID CONSOLE_KEY = new UUID(0, 0);
    /** 全域呼叫時間窗（最近一小時），超過上限降級 Mock。 */
    private static final ConcurrentLinkedDeque<Long> CALL_TIMES = new ConcurrentLinkedDeque<>();
    private static final AiProvider FALLBACK = new MockProvider();

    // 1.1：設定快取（審查第 32 項）——不再每句話在主執行緒讀硬碟；
    // 只 stat 修改時間，變了才重讀；/mynpc reload 也會強制更新（含金鑰）。
    private static Properties guardCache;
    private static long guardCacheMtime = -1L;

    /** 1.6.1 首次啟動自動產生 config/mynpc.properties（含金鑰空欄與說明），已存在不覆寫。 */
    public static void ensureConfigFile() {
        Path cfg = configFile();
        try {
            if (Files.exists(cfg)) return;
            Files.createDirectories(cfg.getParent());
            Files.writeString(cfg, """
                    # MyNPC AI 設定檔（改完存檔後重開遊戲或打 /mynpc reload）
                    #
                    # 用哪個 AI 當 NPC 大腦：
                    #   claude    = 本機的 Claude Code（claude -p，用你自己的 Claude Code 登入，不用金鑰）
                    #   geminicli = 本機的 Gemini CLI（gemini -p，用你自己的 Google 帳號登入，不用金鑰）
                    #   antigravity = 正在執行的 Google Antigravity（只回應單人模式的房主；見下方風險說明）
                    #   gemini    = Google Gemini API（要填下面的 gemini.api.key）
                    #   mock   = 簡易假回覆（測試用）
                    #   auto   = 有 Gemini 金鑰就用 Gemini，沒有就 Mock
                    # 用本機 AI 工具（claude / geminicli / antigravity）前，請先讀 README 的「使用警語」。
                    aiProvider=auto
                    #
                    # ---- Claude Code 設定 ----
                    # claude 執行檔路徑（留空自動找 %USERPROFILE%\\.local\\bin\\claude.exe 或 PATH）
                    claudePath=
                    # 模型（留空用 Claude Code 預設）。想回得快一點可以填 haiku，也可以填 sonnet、opus
                    claudeModel=
                    # 思考力度：low/medium/high/xhigh/max（留空用預設；閒聊用 low 回得比較快）
                    claudeEffort=low
                    # 單次回覆最多等幾秒
                    claudeTimeoutSeconds=60
                    #
                    # ---- Gemini CLI 設定 ----
                    # gemini.js 或 gemini 執行檔路徑（留空自動找 npm 全域安裝的 @google/gemini-cli）
                    geminiCliPath=
                    # node 執行檔路徑（留空自動找）
                    geminiCliNode=
                    # 模型（留空用 Gemini CLI 預設），例如 gemini-3.5-flash
                    geminiCliModel=
                    # 單次回覆最多等幾秒
                    geminiCliTimeoutSeconds=60
                    #
                    # ---- Antigravity 設定 ----
                    # ⚠ 風險：Antigravity 的代理有終端機／檔案工具，模組沒辦法把它關掉。
                    #   模組的防護：只把單人模式房主說的話交給它、每次要求不准用工具、
                    #   一旦偵測到代理動用工具就立刻停用 Antigravity 模式（要 /mynpc reload 才恢復）。
                    #   強烈建議在 Antigravity 設定裡把「終端機指令自動執行」改成 Off（關閉）。
                    #   每句 NPC 台詞都會在 Antigravity 裡新增一個「MyNPC NPC 對話」。
                    #   這個模式下不做記憶摘要壓縮；「AI 完善」也只有房主能用。
                    # language_server.exe 路徑（留空自動找 %LOCALAPPDATA%\\Programs\\antigravity）
                    antigravityExe=
                    # 模型：flash_lite（最快）、flash、pro
                    antigravityModel=flash_lite
                    # 單次回覆最多等幾秒
                    antigravityTimeoutSeconds=60
                    #
                    # ---- Gemini 設定 ----
                    # 把你的 Gemini API 金鑰填在下面等號後面（不要加引號）。
                    # 金鑰申請：https://aistudio.google.com/apikey
                    gemini.api.key=
                    # 相容舊欄位名（填上面那個就好，這行不用動）
                    geminiApiKey=
                    # 模型（留空用預設 gemini-3.5-flash-lite）
                    geminiModel=
                    # 每位玩家對話冷卻秒數（0=關閉）
                    cooldownSeconds=5
                    # 每小時 AI 呼叫上限（超過降級簡易回覆）
                    hourlyLimit=200
                    """);
            LOGGER.info("[MyNPC] 已自動產生設定檔 config/mynpc.properties，填入 Gemini 金鑰後重開或 /mynpc reload");
        } catch (IOException e) {
            LOGGER.warn("[MyNPC] 設定檔自動產生失敗：{}", e.toString());
        }
    }

    private static Path configFile() {
        return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("mynpc.properties");
    }

    private static synchronized Properties guardConfig() {
        Path cfg = configFile();
        long mtime = -1L;
        try {
            if (Files.exists(cfg)) mtime = Files.getLastModifiedTime(cfg).toMillis();
        } catch (IOException ignored) {
        }
        if (guardCache != null && mtime == guardCacheMtime) return guardCache;
        Properties p = new Properties();
        if (mtime >= 0) {
            try (InputStream in = Files.newInputStream(cfg)) {
                p.load(in);
            } catch (IOException e) {
                LOGGER.warn("[MyNPC] 讀不到 config/mynpc.properties：{}", e.toString());
            }
        }
        guardCache = p;
        guardCacheMtime = mtime;
        return p;
    }

    /** /mynpc reload：清設定快取與 provider，下次對話重讀（換金鑰不用重啟）。 */
    public static synchronized void reloadConfig() {
        guardCache = null;
        guardCacheMtime = -1L;
        provider = null;
    }

    /** 過濾換行與控制字元並限長，防止 NPC 回話冒充系統/玩家訊息（審查第 3 項）。 */
    public static String sanitize(String s, int maxChars) {
        if (s == null) return "";
        String clean = s.replaceAll("[\\r\\n\\p{Cntrl}]", " ").strip();
        return clean.length() > maxChars ? clean.substring(0, maxChars) : clean;
    }

    /** 摘要壓縮中的 NPC（避免同時壓兩次）。 */
    private static final java.util.Set<UUID> SUMMARIZING = ConcurrentHashMap.newKeySet();
    /** 記憶世代號：forget/remove 時 +1，在飛的舊回覆回來直接作廢（審查第 15 項）。 */
    private static final ConcurrentHashMap<UUID, Long> GENERATION = new ConcurrentHashMap<>();
    /** D1：每隻 NPC 每位玩家上一句輸入（審查第 17 項：A 問過不算 B 重複）。 */
    private static final ConcurrentHashMap<String, String> LAST_INPUT = new ConcurrentHashMap<>();

    private static long generation(UUID id) { return GENERATION.getOrDefault(id, 0L); }

    /**
     * 1.1：伺服器停止時清空全部靜態狀態（審查第 13 項）。
     * 單人模式同 JVM 重開世界時，舊記憶/鎖/對話對象不能殘留到新世界。
     */
    public static synchronized void clearStaticState() {
        MEMORY.forgetAll();
        MEMORY_LOADED.clear();
        PENDING.clear();
        GUI_OPEN.clear();
        THINKING.clear();
        LAST_TALK.clear();
        CALL_TIMES.clear();
        SUMMARIZING.clear();
        GENERATION.clear();
        LAST_INPUT.clear();
        LAST_REFINE.clear();
        provider = null;
        guardCache = null;
        guardCacheMtime = -1L;
        LOGGER.info("[MyNPC] static state cleared (server stopped)");
    }

    /** NPC 被 remove 時清掉他的全部對話狀態。 */
    /** NPC 不在了：正在跟他講話的人都關畫面並說原因，不留下按了沒反應的按鈕。 */
    public static void closeAllFor(CustomNpc npc, String why) {
        if (npc.getServer() == null) return;
        for (var en : java.util.Map.copyOf(PENDING).entrySet()) {
            ServerPlayer player = en.getValue().equals(npc.getUUID())
                    ? npc.getServer().getPlayerList().getPlayer(en.getKey()) : null;
            if (player == null || !forceCloseUi(player, npc)) continue;
            player.sendSystemMessage(Component.literal("（" + sanitize(npc.getNpcName(), 32) + why + "，對話結束）"));
        }
    }

    public static void onNpcRemoved(CustomNpc npc) {
        closeAllFor(npc, "離開了");
        UUID id = npc.getUUID();
        GENERATION.merge(id, 1L, Long::sum);
        MEMORY.forget(id.toString());
        MEMORY_LOADED.remove(id);
        THINKING.remove(id);
        SUMMARIZING.remove(id);
        PENDING.values().removeIf(v -> v.equals(id));
        GUI_OPEN.values().removeIf(v -> v.equals(id));
        LAST_INPUT.keySet().removeIf(k -> k.startsWith(id.toString()));
        LAST_TALK.keySet().removeIf(k -> k.endsWith("|" + id));
    }

    private static long configLong(Properties p, String key, long fallback) {
        try {
            return Long.parseLong(p.getProperty(key, "").strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private ChatService() {
    }

    /**
     * 金鑰來源：環境變數 GEMINI_API_KEY，或 config/mynpc.properties 裡的 geminiApiKey=。
     * 都沒有就用 MockProvider 測試模式。金鑰絕不寫死在程式裡。
     */
    public static synchronized AiProvider provider() {
        if (provider != null) {
            return provider;
        }
        String choice = guardConfig().getProperty("aiProvider", "auto").strip().toLowerCase(java.util.Locale.ROOT);
        if (choice.equals("claude")) {
            Properties p = guardConfig();
            String exe = ClaudeCodeProvider.locateExecutable(p.getProperty("claudePath", ""));
            if (exe == null) {
                // 找不到也照樣建立：對話時會回「找不到 Claude Code」的提示，而不是默默變 Mock。
                exe = "/nonexistent/mynpc-claude-not-found";
                LOGGER.warn("[MyNPC] 找不到 claude 執行檔，請安裝 Claude Code 或在 config/mynpc.properties 填 claudePath");
            }
            String cModel = p.getProperty("claudeModel", "").strip();
            String cEffort = p.getProperty("claudeEffort", "").strip().toLowerCase(java.util.Locale.ROOT);
            int cTimeout = (int) configLong(p, "claudeTimeoutSeconds", 60);
            Path work = net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("mynpc-claude-work");
            try {
                provider = new ClaudeCodeProvider(exe, cModel, cEffort, cTimeout, work);
            } catch (IllegalArgumentException e) {
                LOGGER.warn("[MyNPC] Claude 設定不合法，改用預設模型與力度：{}", e.getMessage());
                provider = new ClaudeCodeProvider(exe, "", "", cTimeout, work);
            }
            mockMode = false;
            LOGGER.info("[MyNPC] AI 模式：Claude Code exe={} model={}", exe,
                    ((ClaudeCodeProvider) provider).model());
            return provider;
        }
        if (choice.equals("geminicli")) {
            Properties p = guardConfig();
            List<String> launcher = GeminiCliProvider.locateLauncher(
                    p.getProperty("geminiCliPath", ""), p.getProperty("geminiCliNode", ""));
            if (launcher == null) {
                // 找不到也照樣建立：對話時會回「找不到 Gemini CLI」的提示，而不是默默變 Mock。
                launcher = List.of("/nonexistent/mynpc-gemini-not-found");
                LOGGER.warn("[MyNPC] 找不到 Gemini CLI，請用 npm install -g @google/gemini-cli 安裝，或在 config/mynpc.properties 填 geminiCliPath");
            }
            String gModel = p.getProperty("geminiCliModel", "").strip();
            int gTimeout = (int) configLong(p, "geminiCliTimeoutSeconds", 60);
            Path work = net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("mynpc-geminicli-work");
            try {
                provider = new GeminiCliProvider(launcher, gModel, gTimeout, work);
            } catch (IllegalArgumentException e) {
                LOGGER.warn("[MyNPC] Gemini CLI 設定不合法，改用預設模型：{}", e.getMessage());
                provider = new GeminiCliProvider(launcher, "", gTimeout, work);
            }
            mockMode = false;
            LOGGER.info("[MyNPC] AI 模式：Gemini CLI launcher={} model={}",
                    ((GeminiCliProvider) provider).launcherDescription(), ((GeminiCliProvider) provider).model());
            return provider;
        }
        if (choice.equals("antigravity")) {
            Properties p = guardConfig();
            String exe = AntigravityProvider.locateExecutable(p.getProperty("antigravityExe", ""));
            if (exe == null) {
                exe = "/nonexistent/mynpc-antigravity-not-found";
                LOGGER.warn("[MyNPC] 找不到 Antigravity 的 language_server.exe，請確認已安裝 Antigravity，或在 config/mynpc.properties 填 antigravityExe");
            }
            String aModel = p.getProperty("antigravityModel", "").strip();
            int aTimeout = (int) configLong(p, "antigravityTimeoutSeconds", 60);
            try {
                provider = new AntigravityProvider(exe, AntigravityProvider.defaultDataDir(), aModel, aTimeout);
            } catch (IllegalArgumentException e) {
                LOGGER.warn("[MyNPC] Antigravity 設定不合法，改用 flash_lite：{}", e.getMessage());
                provider = new AntigravityProvider(exe, AntigravityProvider.defaultDataDir(), "", aTimeout);
            }
            mockMode = false;
            LOGGER.warn("[MyNPC] AI 模式：Antigravity model={}（代理有工具且無法關閉；只回應房主，偵測到工具使用會自動停用）",
                    ((AntigravityProvider) provider).model());
            return provider;
        }
        if (choice.equals("mock")) {
            provider = new MockProvider();
            mockMode = true;
            LOGGER.info("[MyNPC] AI 模式：Mock 測試模式（設定 aiProvider=mock）");
            return provider;
        }
        String key = System.getenv("GEMINI_API_KEY");
        if (key == null || key.isBlank()) {
            Path cfg = configFile();
            if (Files.exists(cfg)) {
                Properties p = new Properties();
                try (InputStream in = Files.newInputStream(cfg)) {
                    p.load(in);
                    key = p.getProperty("gemini.api.key", "");
                    if (key == null || key.isBlank()) key = p.getProperty("geminiApiKey", "");
                } catch (IOException e) {
                    LOGGER.warn("[MyNPC] 讀不到 config/mynpc.properties：{}", e.toString());
                }
            }
        }
        if (key != null && !key.isBlank()) {
            String model = System.getenv("GEMINI_MODEL");
            if (model == null || model.isBlank()) {
                model = guardConfig().getProperty("geminiModel", "").strip();
            }
            try {
                provider = model.isBlank() ? new GeminiProvider(key.strip())
                        : new GeminiProvider(key.strip(), model);
            } catch (IllegalArgumentException e) {
                LOGGER.warn("[MyNPC] geminiModel 不合法改用預設：{}", e.getMessage());
                provider = new GeminiProvider(key.strip());
            }
            mockMode = false;
            LOGGER.info("[MyNPC] AI 模式：Gemini model={}（已讀到金鑰，不顯示內容）",
                    ((GeminiProvider) provider).model());
        } else {
            provider = new MockProvider();
            mockMode = true;
            LOGGER.info("[MyNPC] AI 模式：Mock 測試模式（沒金鑰，照人設關鍵字回固定台詞）");
        }
        return provider;
    }

    public static boolean isMockMode() {
        provider();
        return mockMode;
    }

    /** 1.7 AI 完善可用旗標（只傳布林給 Client，金鑰永不下放）。 */
    public static boolean canUseAiEnrich() {
        return !isMockMode();
    }

    private static final ConcurrentHashMap<UUID, Long> LAST_REFINE = new ConcurrentHashMap<>();

    /**
     * 1.7 AI 幫我完善（組長規格）：防洗白硬約束、JSON 回傳、Server 四道驗證
     * （去標記/空值保底/截斷/clamp）、每玩家冷卻 12 秒、共用全域每小時上限。
     * 結果 S2C 回填，Client 備份原稿可還原。Mock 模式直接回白話錯誤不呼叫。
     */
    public static void refinePersona(ServerPlayer player, String draftJson) {
        java.util.function.BiConsumer<String, Boolean> reply = (json, ok) ->
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new com.example.mynpc.platform.network.PersonaPayloads.Result(json, ok));
        if (isMockMode()) {
            reply.accept("{\"error\":\"還沒填 AI 金鑰，AI 完善不能用。填好 config/mynpc.properties 後打 /mynpc reload 再試。\"}", false);
            return;
        }
        long now = System.currentTimeMillis();
        Long last = LAST_REFINE.get(player.getUUID());
        if (last != null && now - last < 12_000L) {
            reply.accept("{\"error\":\"太快了，等幾秒再按一次。\"}", false);
            return;
        }
        // 解析草稿（白名單欄位，長度截斷）
        String name = "", profession = "", persona = "", secretTopic = "";
        try {
            com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(
                    draftJson == null ? "{}" : draftJson).getAsJsonObject();
            name = cut(str(o, "name"), 32);
            profession = cut(str(o, "profession"), 32);
            persona = cut(str(o, "persona"), 500);
            secretTopic = cut(str(o, "secretTopic"), 60);
        } catch (Exception e) {
            reply.accept("{\"error\":\"草稿讀不懂，先把名字和人設填好再按。\"}", false);
            return;
        }
        if (name.isBlank() && persona.isBlank()) {
            reply.accept("{\"error\":\"先寫一點東西：至少填名字，或寫一句他是怎樣的人。\"}", false);
            return;
        }
        // 全域上限共用 CALL_TIMES
        Properties guard = guardConfig();
        long hourlyLimit = Math.max(1, configLong(guard, "hourlyLimit", 200));
        while (!CALL_TIMES.isEmpty() && now - CALL_TIMES.peekFirst() > 3600_000L) CALL_TIMES.pollFirst();
        if (CALL_TIMES.size() >= hourlyLimit) {
            reply.accept("{\"error\":\"這一小時 AI 用太多次了，晚點再試。\"}", false);
            return;
        }
        LAST_REFINE.put(player.getUUID(), now);
        CALL_TIMES.addLast(now);
        String system = """
                你是 Minecraft 角色設定輔助編輯器。根據玩家草稿補全欄位。
                核心原則：嚴格保留玩家已設定的性格基調、道德立場、職業身分與專有名詞，
                只能順暢潤飾或補充合理細節，禁止推翻既有設定或強行洗白反派。
                只輸出合法 JSON，不要 Markdown 標記或額外說明，格式：
                {"persona":"完善後人設，200字內，含身分/記憶點/講話方式/底線",
                 "secretTopic":"秘密話題，20字內，沒有就空字串",
                 "secretEvade":"被問到秘密時的迴避台詞，30字內",
                 "suggestedPatience":55,
                 "traits":["brave"]}
                traits 只能從這些選最多3個：grudging記仇 forgiving寬容 honest誠實 cunning狡詐 greedy貪婪 content知足 timid膽小 brave勇敢 smart聰明 dull遲鈍 chatty健談 quiet寡言 kind善良 ruthless冷酷 veteran老兵 rookie新手。
                耐心：暴躁20~35、普通45~65、沉穩75~90。""";
        String user = "名稱：" + name + "\n職業：" + profession
                + "\n人設草稿：" + persona + "\n秘密話題：" + secretTopic;
        String fPersona = persona, fTopic = secretTopic;
        var server = player.getServer();
        AiProvider enrichWith = provider();
        if (enrichWith instanceof AntigravityProvider && !isLocalHost(server, player)) {
            reply.accept("{\"error\":\"這個伺服器用 Antigravity 當 AI，為了安全只有房主能用 AI 完善。你的草稿還在。\"}", false);
            return;
        }
        CompletableFuture.supplyAsync(
                () -> enrichWith.chatStrict(List.of(Message.user(user)), system).join(), AI_EXECUTOR)
                .whenComplete((raw, err) -> server.execute(() -> {
                    if (raw == null || raw.isBlank()) {
                        reply.accept("{\"error\":\"AI 沒回應，稍後再按一次。你的草稿還在。\"}", false);
                        return;
                    }
                    try {
                        String cleaned = raw.replaceAll("(?s)```json|```", "").strip();
                        int a = cleaned.indexOf('{'), b = cleaned.lastIndexOf('}');
                        if (a >= 0 && b > a) cleaned = cleaned.substring(a, b + 1);
                        com.google.gson.JsonObject o =
                                com.google.gson.JsonParser.parseString(cleaned).getAsJsonObject();
                        com.google.gson.JsonObject out = new com.google.gson.JsonObject();
                        String newPersona = cut(str(o, "persona"), 500);
                        out.addProperty("persona", newPersona.isBlank() ? fPersona : newPersona);
                        String topic = cut(str(o, "secretTopic"), 60);
                        out.addProperty("secretTopic", topic.isBlank() ? fTopic : topic);
                        out.addProperty("secretEvade", cut(str(o, "secretEvade"), 80));
                        int patience = o.has("suggestedPatience") ? o.get("suggestedPatience").getAsInt() : 60;
                        out.addProperty("suggestedPatience", Math.max(20, Math.min(100, patience)));
                        com.google.gson.JsonArray traits = new com.google.gson.JsonArray();
                        java.util.List<String> ids = new java.util.ArrayList<>();
                        if (o.has("traits") && o.get("traits").isJsonArray()) {
                            for (var el : o.getAsJsonArray("traits")) {
                                if (el.isJsonPrimitive()) ids.add(el.getAsString());
                            }
                        }
                        com.example.mynpc.core.Traits.sanitize(ids).forEach(traits::add);
                        out.add("traits", traits);
                        LOGGER.info("[MyNPC] persona refined player={} chars={}",
                                player.getGameProfile().getName(), newPersona.length());
                        reply.accept(out.toString(), true);
                    } catch (Exception e) {
                        LOGGER.warn("[MyNPC] persona refine parse failed: {}", e.toString());
                        reply.accept("{\"error\":\"AI 回的格式怪怪的，再按一次。你的草稿還在。\"}", false);
                    }
                }));
    }

    private static String str(com.google.gson.JsonObject o, String key) {
        try { return o.has(key) ? o.get(key).getAsString().strip() : ""; }
        catch (Exception e) { return ""; }
    }

    private static String cut(String s, int max) {
        s = s == null ? "" : s.strip();
        return s.length() > max ? s.substring(0, max) : s;
    }

    public static void startConversation(ServerPlayer player, CustomNpc npc) {
        PENDING.put(player.getUUID(), npc.getUUID());
        GUI_OPEN.put(player.getUUID(), npc.getUUID());
        npc.beginConversation(player.getUUID());
        // 診斷 log：右鍵面板封包實際欄位（交易鈕顯示與否由這三個值決定）
        LOGGER.info("[MyNPC] chat panel open npc={} profession={} hasTrades={} canTrade={} canHire={} canRevive={} trades={}",
                npc.getNpcName(), npc.getData().profession, npc.hasTrades(), npc.canTrade(),
                npc.canHire(), npc.canRevive(), npc.tradeCount());
        // 1.6.1：右鍵直接開對話 GUI，不用手動開聊天欄
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new com.example.mynpc.platform.network.ChatPayloads.Open(
                        npc.getUUID().toString(), npc.getNpcName(), npc.hasTrades(),
                        npc.hireButtonVisible(player.getUUID()), npc.canRevive(), npc.hirePrice(player.getUUID()),
                        npc.tradeClosedReason(), npc.hasQuests(),
                        npc.hasActiveQuest(player.getUUID()),
                        npc.isHiredBy(player.getUUID()), npc.hireRemainingMinutes()));
    }

    public static void stopConversation(ServerPlayer player) {
        UUID npcId = PENDING.remove(player.getUUID());
        boolean wasOpen = GUI_OPEN.remove(player.getUUID()) != null;
        if (npcId != null && player.serverLevel().getEntity(npcId) instanceof CustomNpc npc) {
            npc.endConversation(player.getUUID());
        }
        if (wasOpen && npcId != null) {
            try {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new com.example.mynpc.platform.network.ChatPayloads.Close(npcId.toString()));
            } catch (UnsupportedOperationException ignored) {
            }
        }
    }

    /**
     * 紅線強關：清該玩家對這隻 NPC 的對話狀態並叫 Client 關對話 GUI。
     * 回傳原本 GUI 是否開著（驗證 log 用）。交易視窗由呼叫端 closeContainer。
     */
    public static boolean forceCloseUi(ServerPlayer player, CustomNpc npc) {
        if (player == null || npc == null) return false;
        boolean wasOpen = npc.getUUID().equals(GUI_OPEN.get(player.getUUID()));
        if (npc.getUUID().equals(PENDING.get(player.getUUID()))) {
            PENDING.remove(player.getUUID());
        }
        if (wasOpen) GUI_OPEN.remove(player.getUUID());
        npc.endConversation(player.getUUID());
        try {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                    new com.example.mynpc.platform.network.ChatPayloads.Close(
                            npc.getUUID().toString()));
        } catch (UnsupportedOperationException e) {
            // 對方 client 沒裝模組（optional 測試/原版玩家）：Server 狀態已清，
            // 封包送不出去不能中斷前搖流程（實測抓到）
            LOGGER.info("[MyNPC] forceclose packet skipped (client has no mod) player={}",
                    player.getGameProfile().getName());
        }
        return wasOpen;
    }

    /** 私人對話回覆：GUI 開著進 GUI，沒開只私訊該玩家，永不廣播。 */
    public static void replyPrivate(ServerPlayer player, CustomNpc npc, String line) {
        deliver(player, npc, line);
    }

    public static boolean isGuiOpen(ServerPlayer player, CustomNpc npc) {
        return npc.getUUID().equals(GUI_OPEN.get(player.getUUID()));
    }

    private static void deliver(ServerPlayer player, CustomNpc npc, String line) {
        if (player == null) return;
        // GUI 開著只顯示在 GUI，避免聊天欄＋GUI 同一句跳兩遍
        if (!npc.getUUID().equals(GUI_OPEN.get(player.getUUID()))) {
            player.sendSystemMessage(Component.literal(line));
        } else {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                    new com.example.mynpc.platform.network.ChatPayloads.Reply(
                            npc.getUUID().toString(), line));
        }
    }

    public static UUID pendingNpc(ServerPlayer player) {
        return PENDING.get(player.getUUID());
    }

    /**
     * 送一句話給 NPC。player 可為 null（主控台 /mynpc talk 測試用同一條管線）。
     * 必須在伺服器主執行緒呼叫；AI 呼叫本身在背景執行緒。
     */
    public static void talk(MinecraftServer server, ServerPlayer player, CustomNpc npc, String text) {
        if (player != null) npc.beginConversation(player.getUUID());
        NpcData data = npc.getData().name.isBlank() ? KAI : npc.getData();
        // 防護 1：輸入上限 200 字截斷
        String input = sanitize(text == null ? "" : text.strip(), MAX_INPUT_CHARS);
        if (input.length() > MAX_INPUT_CHARS) {
            LOGGER.info("[MyNPC] input truncated npc={} from={} to={}", data.name, input.length(), MAX_INPUT_CHARS);
            input = input.substring(0, MAX_INPUT_CHARS);
        }
        if (input.isBlank()) {
            return;
        }
        UUID playerKey = player != null ? player.getUUID() : CONSOLE_KEY;
        String speakerName = sanitize(player != null ? player.getGameProfile().getName() : "主控台", 32);
        // D1 作息：睡覺中說話走吵醒流程（警告/吵醒扣耐心/同晚第二次拒絕，設計 3.3）。
        String wakeLine = npc.wakeCheck(playerKey);
        if (wakeLine != null) {
            LOGGER.info("[MyNPC] talk blocked (sleeping) npc={} patience={}", data.name, npc.getPatience(playerKey));
            deliver(player, npc, "<" + sanitize(data.name, 32) + "> " + sanitize(wakeLine, 200));
            return;
        }
        // 1.8.1 打烊台詞：休息/睡覺時段問買賣，程式直接回打烊，不呼叫 API、不開交易。
        String closedReason = npc.tradeClosedReason();
        if (!closedReason.isBlank() && (input.contains("交易") || input.contains("買東西")
                || input.contains("賣東西") || input.contains("開店") || input.contains("買賣"))) {
            LOGGER.info("[MyNPC] talk trade closed npc={} reason={}", data.name, closedReason);
            deliver(player, npc, "<" + sanitize(data.name, 32) + "> " + closedReason);
            return;
        }
        // D1 耐心耗盡：直接回台詞包拒絕句，不呼叫 API（設計 1.2）。
        if (npc.getPatience(playerKey) <= 0) {
            String tired = npc.emotionLine("TIRED");
            if (tired.isBlank()) tired = "夠了，我要休息。明天再聊。";
            LOGGER.info("[MyNPC] talk refused (patience exhausted) npc={} apiCalled=false", data.name);
            deliver(player, npc, "<" + sanitize(data.name, 32) + "> " + sanitize(tired, 200));
            return;
        }
        // D1 耐心快翻臉（≤20%）：拒絕任務類請求（設計 1.2 門檻）。
        if (Depth.patienceTier(npc.getPatience(playerKey), npc.getPatienceMax()) == 1
                && (input.contains("有委託") || input.contains("委託嗎") || input.contains("僱傭"))) {
            String refuse = npc.emotionLine("REFUSE");
            if (refuse.isBlank()) refuse = "現在沒力氣接活，改天再說。";
            LOGGER.info("[MyNPC] talk refused (low patience task) npc={} patience={}",
                    data.name, npc.getPatience(playerKey));
            deliver(player, npc, "<" + sanitize(data.name, 32) + "> " + sanitize(refuse, 200));
            return;
        }
        // 第七步對話觸發任務：關鍵字意圖由程式處理，任務內容以 questPool 為準，
        // AI 不能發明委託或獎勵。處理完直接回程式訊息，不呼叫 API。
        String questReply = null;
        java.util.UUID questKey = playerKey;
        // 7d 對話談價/解僱：程式報價與結清，AI 不編價
        if (input.contains("解僱") || input.contains("不用跟了")) {
            questReply = npc.isHired() && playerKey.equals(npc.getEmployerUuid())
                    ? npc.endContract("dismiss") : "我們沒有合約。";
        } else if (input.contains("僱你") || input.contains("雇你") || input.contains("護衛我") || input.contains("陪我去")) {
            questReply = npc.hireOfferLine(playerKey);
        }
        // 審查第 1 項：任務對話觸發也要距離驗證
        if (questReply == null && (input.contains("帶來了") || input.contains("交任務") || input.contains("東西帶來")
                || input.contains("取消委託") || input.contains("取消任務") || input.contains("有委託")
                || input.contains("委託嗎") || input.contains("任務嗎") || input.contains("要幫忙嗎")
                || input.contains("有什麼要幫"))) {
            questReply = npc.questDistanceRefusal(player);
        }
        if (questReply != null) {
            // 已處理（談價/解僱/距離拒絕）
        } else if (input.contains("帶來了") || input.contains("交任務") || input.contains("東西帶來")) {
            questReply = player != null ? npc.turnInQuest(player) : npc.turnInQuestSimulated(questKey);
        } else if (input.contains("取消委託") || input.contains("取消任務")) {
            questReply = npc.cancelQuest(questKey);
        } else if (input.contains("有委託") || input.contains("委託嗎") || input.contains("任務嗎")
                || input.contains("要幫忙嗎") || input.contains("有什麼要幫")) {
            questReply = npc.acceptQuest(questKey);
        }
        if (questReply != null) {
            LOGGER.info("[MyNPC] quest via chat npc={} apiCalled=false", data.name);
            if (player != null) {
                deliver(player, npc, sanitize(questReply, 300));
            } else {
                LOGGER.info("[MyNPC] quest reply (console) npc={} msg={}", data.name, questReply);
            }
            return;
        }
        // 防護 2：isThinking 鎖，同一隻 NPC 等回覆時擋新請求
        if (!THINKING.add(npc.getUUID())) {
            LOGGER.info("[MyNPC] talk blocked (thinking) npc={}", data.name);
            deliver(player, npc, "<" + sanitize(data.name, 32) + "> 等等，我想一下……");
            return;
        }
        // 防護 3：每玩家每 NPC 冷卻（config cooldownSeconds，預設 5 秒；0=關閉）
        Properties guard = guardConfig();
        long cooldownMs = Math.max(0, configLong(guard, "cooldownSeconds", 5)) * 1000L;
        UUID talkerKey = player != null ? player.getUUID() : CONSOLE_KEY;
        String talkKey = talkerKey + "|" + npc.getUUID();
        long now = System.currentTimeMillis();
        Long last = LAST_TALK.get(talkKey);
        if (cooldownMs > 0 && last != null && now - last < cooldownMs) {
            THINKING.remove(npc.getUUID());
            LOGGER.info("[MyNPC] talk blocked (cooldown) npc={} waitMs={}", data.name, cooldownMs - (now - last));
            deliver(player, npc, "（說太快了，等 " + ((cooldownMs - (now - last)) / 1000 + 1) + " 秒再問）");
            return;
        }
        LAST_TALK.put(talkKey, now);
        // 防 map 無限長：超過 4096 筆清掉已過冷卻的舊紀錄
        if (LAST_TALK.size() > 4096) {
            long cutoff = now - Math.max(cooldownMs, 60_000L);
            LAST_TALK.entrySet().removeIf(e -> e.getValue() < cutoff);
        }
        // D1 耐心消耗：每輪 -2、重複問 -8、休息時段加倍（設計 1.2）。
        String normalized = input.replaceAll("\\s+", "");
        String lastKey = npc.getUUID() + "|" + playerKey;
        boolean repeat = normalized.equals(LAST_INPUT.get(lastKey));
        LAST_INPUT.put(lastKey, normalized);
        int patienceCost = repeat ? Depth.COST_REPEAT : Depth.COST_CHAT;
        // 特質機制：遲鈍重複問耐心消耗減半
        if (repeat && com.example.mynpc.core.Traits.has(npc.getTraits(), "dull")) patienceCost /= 2;
        if (npc.currentPhase() == Depth.Phase.REST) patienceCost *= 2;
        npc.drainPatience(playerKey, patienceCost, repeat ? "repeat" : "chat");
        // 審查第 17 項：聊天好感改回覆成功後才加（見下方 reply 處理）
        // 防護 4：全域每小時呼叫上限（config hourlyLimit，預設 200），超過降級 Mock
        long hourlyLimit = Math.max(1, configLong(guard, "hourlyLimit", 200));
        while (!CALL_TIMES.isEmpty() && now - CALL_TIMES.peekFirst() > 3600_000L) {
            CALL_TIMES.pollFirst();
        }
        // 沒勾「可以跟他自由聊天」的店員、小隊裡的一般士兵：只講簡單回話，不花 AI 額度
        final boolean simpleTalk = !npc.isFreeAiChat() || npc.isUnit();
        boolean degraded = simpleTalk || CALL_TIMES.size() >= hourlyLimit;
        if (simpleTalk) {
            LOGGER.debug("[MyNPC] simple talk only npc={}", data.name);
        } else if (!degraded) {
            CALL_TIMES.addLast(now);
        } else {
            LOGGER.warn("[MyNPC] hourly limit reached limit={} degraded to mock npc={}", hourlyLimit, data.name);
            deliver(player, npc, "（已達每小時 AI 呼叫上限，先用簡易回覆）");
        }
        ensureMemoryLoaded(npc);
        String npcId = npc.getUUID().toString();
        List<Message> history = new ArrayList<>(MEMORY.getHistory(npcId));
        history.add(Message.user("[" + speakerName + "] " + input, speakerName));
        // 第五步：NPC 的 worldId 對應的世界觀進 system prompt；找不到就空段（不爆）。
        String worldPrompt = PresetStore.worldPromptOf(data.worldId);
        // 組長調整 3：動態狀態壓極短標頭放 prompt 尾端，防注意力稀釋。
        int affinityNow = npc.getAffinity(playerKey);
        String depthSentence = "[當前狀態：情緒=" + Depth.emotionName(npc.getEmotion())
                + "｜耐心=" + npc.getPatience(playerKey) + "/" + npc.getPatienceMax()
                + "｜時段=" + (npc.isHired() ? "僱傭中" : Depth.phaseName(npc.currentPhase()))
                + "｜好感=" + affinityNow
                + (npc.isHired() && playerKey.equals(npc.getEmployerUuid())
                        ? "｜合約剩餘約" + npc.hireRemainingMinutes() + "分鐘" : "")
                + "]\n對話對象[" + speakerName + "]；別人的私事/秘密不透露，只迴避。";
        // 7a：關係描述句＋秘密段落（未達門檻真相不進 prompt）接在標頭後。
        // 耐心/情緒語氣句接線（硬核測試：標頭只有數字 NPC 不會變臉）
        String toneSentence = Depth.promptSentence(npc.getEmotion(), npc.getEmotionIntensity(),
                npc.getPatience(playerKey), npc.getPatienceMax());
        if (!toneSentence.isBlank()) depthSentence += "\n" + toneSentence;
        String growthSentence = com.example.mynpc.core.Growth.promptSentence(npc.getGrowthLevel());
        if (!growthSentence.isBlank()) depthSentence += "\n" + growthSentence;
        // 回覆不編造價格：交易/僱傭/任務報酬由程式報價，AI 只演態度
        depthSentence += "\n價格報酬不編數字，金額由系統決定；數字、天數、沒聊過的記憶不編，不記得就說不記得。";
        String affinitySentence = Economy.affinitySentence(affinityNow);
        if (!affinitySentence.isBlank()) depthSentence += "\n" + affinitySentence;
        // 1.5 關係段落：最多 3 條邊＋2 條事實、≤300 字、數字不進 prompt
        String relationSection = com.example.mynpc.platform.relation.RelationService
                .promptSection((net.minecraft.server.level.ServerLevel) npc.level(), npc, input);
        if (!relationSection.isBlank()) depthSentence += "\n" + relationSection;
        // 特質描述句（機制在程式，prompt 只負責演）
        String traitLines = com.example.mynpc.core.Traits.promptLines(npc.getTraits());
        if (!traitLines.isBlank()) depthSentence += "\n" + traitLines
                + (com.example.mynpc.core.Traits.has(npc.getTraits(), "quiet") ? "回話盡量短，一兩句就好。" : "");
        // 作風句：與實際索敵/撤退/睡床同一份參數，不會說一套做一套
        String styleSentence = npc.profile().promptSentence(npc.getBehaviorModules());
        if (!styleSentence.isBlank()) depthSentence += "\n" + styleSentence;
        // 1.6.1 怕水：聊天提水情緒害怕＋prompt 緊張註記（死不承認）
        if ((input.contains("水") || input.contains("河") || input.contains("游泳")
                || input.contains("過河") || input.contains("下水")) && npc.onWaterMention()) {
            depthSentence += "\n剛剛被提到水，你明顯緊張冒冷汗，但死不承認怕水，只說戰術上負責岸邊、要走橋。";
        }
        String factionLine = com.example.mynpc.core.Factions.promptLine(npc.getFactionId());
        if (!factionLine.isBlank()) depthSentence += "\n" + factionLine;
        for (String hostile : com.example.mynpc.core.Factions.hostileNames(npc.getFactionId())) {
            if (input.contains(hostile)) {
                depthSentence += "\n若對方自稱「" + hostile + "」等敵對勢力，則保持戒心：拒絕透露情報與幫忙，不熱情招呼。";
                break;
            }
        }
        if (npc.isWeak()) depthSentence += "\n你剛被復活，身體虛弱、講話帶倦意，想休息。";
        if (npc.canRevive()) depthSentence += "\n牧師：問復活叫他按「復活別人」按鈕，費用照選單。";
        if (!npc.tradeClosedReason().isBlank()) {
            depthSentence += "\n現在打烊（" + npc.tradeClosedReason()
                    + "）不能交易，不要答應現在賣東西，叫他開店再來。";
        }
        String secretSection = npc.secretPromptSection(affinityNow);
        if (!secretSection.isBlank()) depthSentence += "\n" + secretSection;
        // 審查第 2 項：共享摘要/釘選可能含高好感時聊出的秘密，低好感加遮罩指示
        if (npc.revealedSecretCount(affinityNow) < npc.getSecrets().size()) {
            depthSentence += "\n未揭露話題在記憶裡也不透露。";
        }
        LOGGER.info("[MyNPC] secret gate npc={} affinity={} secrets={} revealed={} secretSectionChars={}",
                data.name, affinityNow, npc.getSecrets().size(),
                npc.revealedSecretCount(affinityNow), secretSection.length());
        String summaryWithPinned = MEMORY.getSummary(npcId);
        if (!npc.getPinnedMemories().isEmpty()) {
            summaryWithPinned = (summaryWithPinned.isBlank() ? "" : summaryWithPinned + "\n")
                    + "大事：" + String.join("；", npc.getPinnedMemories());
        }
        String systemPrompt = PromptBuilder.buildSystemPrompt(worldPrompt, data,
                summaryWithPinned, depthSentence);
        long startTick = server.getTickCount();
        final String finalInput = input;
        // 1.1：log 不印對話/摘要/人設全文（審查第 9 項），只留長度與前 20 字。
        LOGGER.info("[MyNPC] talk start tick={} npc={} mock={} degraded={} worldId={} worldPromptChars={} systemPromptChars={} memoryRounds={} summaryChars={} textChars={} patience={}/{} emotion={}/{} phase={} depthSentenceChars={}",
                startTick, data.name, isMockMode(), degraded, data.worldId, worldPrompt.length(), systemPrompt.length(), MEMORY.roundCount(npcId),
                MEMORY.getSummary(npcId).length(), finalInput.length(),
                // D1 log 證明：耐心/情緒/作息與描述句長度（數字只進 log，不進 prompt）
                
                npc.getPatience(playerKey), npc.getPatienceMax(), npc.getEmotion(),
                npc.getEmotionIntensity(), npc.currentPhase(), depthSentence.length());
        AiProvider chosen = degraded ? FALLBACK : provider();
        // Antigravity 的代理有工具且關不掉：只讓單人模式房主的話進去，其他玩家一律走簡易台詞。
        final boolean agyBlocked = chosen instanceof AntigravityProvider && !isLocalHost(server, player);
        if (agyBlocked) {
            LOGGER.info("[MyNPC] antigravity: non-host input routed to fallback npc={}", data.name);
        }
        AiProvider use = agyBlocked ? FALLBACK : chosen;
        // 1.10 安全修復：Antigravity 有工具，歷史/摘要/釘選可能含其他玩家預埋內容，
        // 只送房主當前這一句，人設 prompt 不帶記憶摘要與釘選。
        final List<Message> sendHistory = use instanceof AntigravityProvider
                ? List.of(Message.user("[" + speakerName + "] " + input, speakerName)) : history;
        final String sendPrompt = use instanceof AntigravityProvider
                ? PromptBuilder.buildSystemPrompt(worldPrompt, data, "", depthSentence) : systemPrompt;
        final long gen = generation(npc.getUUID());
        // 防護 5：固定執行緒池 4，呼叫在池內等結果，主執行緒不卡。
        CompletableFuture.supplyAsync(() -> use.chat(sendHistory, sendPrompt).join(), AI_EXECUTOR)
                .whenComplete((raw, err) -> {
            // 這裡在背景執行緒，絕不直接碰遊戲狀態，切回主執行緒再說。
            server.execute(() -> {
                THINKING.remove(npc.getUUID());
                // 1.1：在飛期間被 forget/remove、或 NPC 已移除，舊回覆作廢（審查第 15 項）。
                if (gen != generation(npc.getUUID()) || npc.isRemoved()) {
                    LOGGER.info("[MyNPC] talk reply discarded (stale) npc={}", data.name);
                    return;
                }
                String replyRaw = err != null ? "" : raw;
                PromptBuilder.Reply parsed = PromptBuilder.parseReply(replyRaw);
                // say 過濾換行/控制字元並限 200 字，防冒充訊息（審查第 3 項）。
                // D1：耐心低回話長度上限減半（程式截斷，設計 1.2）。
                PromptBuilder.Reply reply = new PromptBuilder.Reply(
                        sanitize(parsed.say(), Depth.sayLimit(npc.getPatience(playerKey), npc.getPatienceMax())),
                        parsed.action());
                MEMORY.addExchange(npcId, finalInput, reply.say(), speakerName);
                if (err == null) npc.onChatAffinity(playerKey, repeat);
                writeMemoryBack(npc);
                // 1.1：回覆只發給對話玩家，不全服廣播（審查第 1 項）。
                // 主控台測試（player=null）只看 log 的 talk reply 行。
                deliver(player, npc, "<" + sanitize(data.name, 32) + "> " + reply.say());
                if (agyBlocked) {
                    deliver(player, npc, "（這個伺服器的 NPC 用 Antigravity 當大腦，為了安全只回應房主；你聽到的是簡易台詞）");
                } else if (!degraded && !isMockMode()) {
                    String hint = errorHint(use.lastErrorStatus());
                    if (!hint.isBlank()) deliver(player, npc, hint);
                    if (use instanceof AntigravityProvider agy && agy.isTripped()
                            && use.lastErrorStatus() == AntigravityProvider.ERR_TRIPPED) {
                        LOGGER.error("[MyNPC] Antigravity 模式已停用：{}", agy.tripReason());
                    }
                }
                LOGGER.info("[MyNPC] talk reply tick={} waitedTicks={} npc={} sayChars={} action={}",
                        server.getTickCount(), server.getTickCount() - startTick,
                        data.name, reply.say().length(), reply.action());
                // 第六步動作白名單：parseReply 已把清單外的 action 變 NONE，
                // 這裡再逐一對應執行；FOLLOW 沒玩家（主控台測試）就忽略不爆。
                boolean actionAllowed = player != null && npc.isAlive()
                        && player.distanceToSqr(npc) <= 144.0D
                        && npc.getTradingPlayer() == null
                        && (!npc.isHired() || player.getUUID().equals(npc.getEmployerUuid()));
                if (!actionAllowed && reply.action() != com.example.mynpc.core.PromptBuilder.Action.NONE) {
                    LOGGER.info("[MyNPC] action {} ignored (guard) npc={}", reply.action(), data.name);
                }
                switch (actionAllowed ? reply.action()
                        : com.example.mynpc.core.PromptBuilder.Action.NONE) {
                    case FOLLOW -> {
                        if (player != null) npc.setBehavior(CustomNpc.Behavior.FOLLOW, player.getUUID());
                        else LOGGER.info("[MyNPC] action FOLLOW ignored (no player) npc={}", data.name);
                    }
                    case STOP, STAY -> npc.setBehavior(CustomNpc.Behavior.STAY, null);
                    case PATROL -> npc.setBehavior(CustomNpc.Behavior.PATROL, null);
                    case WANDER -> npc.setBehavior(CustomNpc.Behavior.WANDER, null);
                    case HOME -> npc.setBehavior(CustomNpc.Behavior.HOME, null);
                    case NONE -> {
                    }
                }
                maybeSummarize(server, npc, data);
            });
        });
    }

    /** 1.8b：API 失敗狀態轉白話提示（401/403 金鑰、429 額度、503 忙碌、-1 斷網）。 */
    /**
     * 是不是「這台電腦上的房主」：單人模式（含開放區域網路）的世界擁有者。
     * 專用伺服器上一律不是；沒有玩家（主控台測試）時只在非專用伺服器算是。
     */
    static boolean isLocalHost(MinecraftServer server, ServerPlayer player) {
        if (server == null || server.isDedicatedServer()) return false;
        if (player == null) return true;
        if (!server.isSingleplayerOwner(player.getGameProfile())) return false;
        // 1.10：名字可冒名（離線 LAN），再驗本機記憶體連線；欄位 protected 用反射，失敗即擋
        try {
            java.lang.reflect.Field f = player.connection.getClass().getSuperclass()
                    .getDeclaredField("connection");
            f.setAccessible(true);
            Object conn = f.get(player.connection);
            return conn != null && (Boolean) conn.getClass()
                    .getMethod("isMemoryConnection").invoke(conn);
        } catch (Exception e) {
            LOGGER.warn("[MyNPC] 房主連線檢查失敗，Antigravity 視為非房主：{}", e.toString());
            return false;
        }
    }

    public static String errorHint(int status) {
        AiProvider current = provider;
        if (current instanceof ClaudeCodeProvider) {
            switch (status) {
                case ClaudeCodeProvider.ERR_NOT_LOGGED_IN, 403:
                    return "（Claude Code 還沒登入：在終端機執行 claude 並用 /login 登入，再打 /mynpc reload）";
                case ClaudeCodeProvider.ERR_NOT_FOUND:
                    return "（找不到 Claude Code，請先安裝，或在 config/mynpc.properties 填 claudePath，再打 /mynpc reload）";
                case ClaudeCodeProvider.ERR_TIMEOUT:
                    return "（Claude 想太久了，等一下再問一次；也可以調大 claudeTimeoutSeconds）";
                case 429:
                    return "（Claude Code 的用量額度暫時用完了，晚點再聊）";
                default:
                    if (status == -1) return "（Claude Code 執行失敗，看一下 logs/latest.log）";
                    if (status >= 500) return "（Claude 現在回不了話，稍後再試）";
                    if (status >= 400) return "（Claude 回了錯誤 " + status + "，稍後再試）";
                    return "";
            }
        }
        if (current instanceof AntigravityProvider) {
            switch (status) {
                case AntigravityProvider.ERR_NOT_RUNNING:
                    return "（Antigravity 沒有開著：先打開 Antigravity，再跟 NPC 說話）";
                case AntigravityProvider.ERR_NOT_FOUND:
                    return "（找不到 Antigravity，請確認已安裝，或在 config/mynpc.properties 填 antigravityExe，再打 /mynpc reload）";
                case AntigravityProvider.ERR_TIMEOUT:
                    return "（Antigravity 想太久了，等一下再問一次；也可以調大 antigravityTimeoutSeconds）";
                case AntigravityProvider.ERR_TRIPPED:
                    return "（⚠ 偵測到 Antigravity 代理動用了工具，為了安全已停用 Antigravity 模式。請到 Antigravity 檢查最新的「MyNPC NPC 對話」，確認沒問題後打 /mynpc reload 才會恢復）";
                default:
                    if (status == -1) return "（Antigravity 呼叫失敗，看一下 logs/latest.log）";
                    if (status >= 400) return "（Antigravity 現在回不了話，稍後再試）";
                    return "";
            }
        }
        if (current instanceof GeminiCliProvider) {
            switch (status) {
                case GeminiCliProvider.ERR_NOT_LOGGED_IN, 403:
                    return "（Gemini CLI 還沒登入：在終端機執行 gemini，選「Sign in with Google」登入，再打 /mynpc reload）";
                case GeminiCliProvider.ERR_NOT_FOUND:
                    return "（找不到 Gemini CLI，請先安裝（npm install -g @google/gemini-cli），或在 config/mynpc.properties 填 geminiCliPath，再打 /mynpc reload）";
                case GeminiCliProvider.ERR_TIMEOUT:
                    return "（Gemini 想太久了，等一下再問一次；也可以調大 geminiCliTimeoutSeconds）";
                case 429:
                    return "（Gemini CLI 的免費額度暫時用完了，晚點再聊）";
                default:
                    if (status == -1) return "（Gemini CLI 執行失敗，看一下 logs/latest.log）";
                    if (status >= 500) return "（Gemini 現在回不了話，稍後再試）";
                    if (status >= 400) return "（Gemini 回了錯誤 " + status + "，稍後再試）";
                    return "";
            }
        }
        return switch (status) {
            case 401, 403 -> "（AI 金鑰好像不對或已失效，檢查 config/mynpc.properties 的 gemini.api.key，改好打 /mynpc reload）";
            case 429 -> "（AI 免費額度這一分鐘用完了，等一分鐘再聊）";
            case 503 -> "（AI 服務現在很忙，等幾秒再問一次）";
            case -1 -> "（連不上 AI 服務，檢查網路後再試）";
            default -> status >= 400 ? "（AI 服務回了錯誤 " + status + "，稍後再試）" : "";
        };
    }

    // ---- 贈書學習（1.13.2 與右鍵讀書/指令 book read 統一同一條路）----
    /**
     * 主手拿書（成書或書與筆皆可）按［贈書學習］：與手持書右鍵 NPC、/mynpc book read
     * 完全相同行為——同冷卻（30 秒）、同內容防重、同釘選條數、同 XP 與年表，不消耗書。
     */
    public static String learnFromBook(ServerPlayer player, CustomNpc npc) {
        var stack = player.getMainHandItem();
        if (stack.isEmpty()
                || !com.example.mynpc.platform.book.MemoryBookService.isReadableBook(stack)) {
            return "先把書拿在主手（成書或書與筆都可以），再按［贈書學習］；"
                    + "也可以直接手持書右鍵他，效果一樣。";
        }
        return com.example.mynpc.platform.book.MemoryBookService
                .readBookToNpc(player, npc, stack);
    }

    /** 第一次跟這隻 NPC 說話時，把 NBT 裡的記憶還原進 MemoryStore。 */
    private static void ensureMemoryLoaded(CustomNpc npc) {
        if (MEMORY_LOADED.add(npc.getUUID())) {
            String npcId = npc.getUUID().toString();
            MEMORY.load(npcId, npc.getMemorySummary(),
                    MemoryStore.parseHistoryJson(npc.getMemoryHistoryJson()));
            LOGGER.info("[MyNPC] memory loaded npc={} rounds={} summaryChars={}",
                    npc.getNpcName(), MEMORY.roundCount(npcId), MEMORY.getSummary(npcId).length());
        }
    }

    /** 把 MemoryStore 的最新狀態寫回 entity，下次存檔跟著 NBT 一起存。 */
    private static void writeMemoryBack(CustomNpc npc) {
        String npcId = npc.getUUID().toString();
        npc.setMemory(MEMORY.getSummary(npcId), MEMORY.exportHistoryJson(npcId));
    }

    /** 1.8.1 成書產書前：確保記憶已載入並把最新摘要/歷史寫回 entity，書才拿到最新內容。 */
    public static void syncMemoryForBook(CustomNpc npc) {
        ensureMemoryLoaded(npc);
        writeMemoryBack(npc);
    }

    /** /mynpc forget：清掉一隻 NPC 的全部記憶（摘要＋最近對話），存檔也跟著清。 */
    public static void forget(CustomNpc npc) {
        GENERATION.merge(npc.getUUID(), 1L, Long::sum);
        SUMMARIZING.remove(npc.getUUID());
        MEMORY.forget(npc.getUUID().toString());
        MEMORY_LOADED.add(npc.getUUID());
        npc.setMemory("", "");
        LOGGER.info("[MyNPC] memory forgotten npc={}", npc.getNpcName());
    }

    /** /mynpc memory：回報目前記憶狀態（輪數＋摘要），給玩家/主控台確認用。 */
    public static String memoryInfo(CustomNpc npc) {
        ensureMemoryLoaded(npc);
        String npcId = npc.getUUID().toString();
        String summary = MEMORY.getSummary(npcId);
        return npc.getNpcName() + " 的記憶：最近 " + MEMORY.roundCount(npcId) + " 輪對話，摘要 "
                + summary.length() + " 字" + (summary.isBlank() ? "（尚無）" : "：" + summary);
    }

    /**
     * 記憶滿 10 輪就壓摘要，不擋對話。
     * Mock 模式用規則式假摘要（驗證管線）；Gemini 模式在背景真呼叫 AI 壓。
     */
    private static void maybeSummarize(MinecraftServer server, CustomNpc npc, NpcData data) {
        String npcId = npc.getUUID().toString();
        if (!MEMORY.needsSummary(npcId)) {
            return;
        }
        if (isMockMode()) {
            String fake = MEMORY.buildFakeSummary(npcId);
            MEMORY.applySummaryKeeping(npcId, fake, MEMORY.compressible(npcId).size());
            writeMemoryBack(npc);
            LOGGER.info("[MyNPC] memory summarized (mock) npc={} summaryChars={} summary={}",
                    data.name, fake.length(), fake);
            return;
        }
        // 1.1：快照壓縮＋嚴格模式（審查第 14 項）：
        // - 只壓快照裡的輪次，壓縮期間的新對話保留；
        // - API 失敗回 null，記憶原封不動，絕不把備援台詞存成摘要。
        // Antigravity 模式不做摘要：記憶裡可能有其他玩家的話，不能交給有工具的代理。
        if (provider() instanceof AntigravityProvider) return;
        if (!SUMMARIZING.add(npc.getUUID())) return;
        List<Message> snapshot = MEMORY.compressible(npcId);
        String prompt = MEMORY.buildSummaryPrompt(npcId, data, snapshot);
        final long gen = generation(npc.getUUID());
        CompletableFuture.supplyAsync(() -> provider().chatStrict(List.of(Message.user(prompt)),
                        "你負責把對話壓成 " + com.example.mynpc.core.MemoryStore.MAX_SUMMARY_CHARS
                                + " 字以內的摘要，只回摘要本身。").join(), AI_EXECUTOR)
                .whenComplete((summary, err) -> server.execute(() -> {
                    SUMMARIZING.remove(npc.getUUID());
                    if (gen != generation(npc.getUUID()) || npc.isRemoved()) {
                        LOGGER.info("[MyNPC] summary discarded (stale) npc={}", data.name);
                        return;
                    }
                    if (err != null || summary == null || summary.isBlank()) {
                        LOGGER.warn("[MyNPC] summary failed, memory kept npc={} rounds={}",
                                data.name, MEMORY.roundCount(npcId));
                        return;
                    }
                    MEMORY.applySummaryKeeping(npcId, summary, snapshot.size());
                    writeMemoryBack(npc);
                    LOGGER.info("[MyNPC] memory summarized (gemini) npc={} summaryChars={} keptRounds={}",
                            data.name, MEMORY.getSummary(npcId).length(), MEMORY.roundCount(npcId));
                }));
    }
}
