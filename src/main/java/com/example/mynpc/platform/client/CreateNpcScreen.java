package com.example.mynpc.platform.client;

import com.example.mynpc.core.BehaviorModules;
import com.example.mynpc.core.Factions;
import com.example.mynpc.core.RelationKinds;
import com.example.mynpc.core.Traits;
import com.example.mynpc.platform.network.CreateNpcPayload;
import com.example.mynpc.platform.spawn.NpcSpawner;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 1.7 創建/編輯 NPC：三步內完成——1 填名字人設 2（可選）AI 幫我完善 3 按創建。
 * 基本頁：名字、人設、外觀、職業；進階頁：特質多選（互斥自動擋）、耐心滑桿、
 * 秘密、勢力。外觀（31 種）/職業/勢力都是點開列表直接選，不再循環點；
 * 勢力列表另有「自訂」可打新勢力名，編碼成 factionId="custom:&lt;名稱&gt;"
 * 沿用既有 extraJson 欄位送出（Server 端需放行 custom: 前綴才會真的存下）。
 * 全部白話標籤＋說明行，新手不用打指令。
 */
public class CreateNpcScreen extends Screen {
    private static final String[] SKIN_NAMES = {"林好風", "凱風", "磚頭風", "米米風", "無名風", "鯨鯨風",
            "老錘風", "青囊風", "星婆風", "阿海風", "墨先生風", "小六風", "小爵爺風", "鍋爺風",
            "鐵皮風", "阿泉風", "老金風", "白鴿風", "黑牙風", "小波風", "安瑟風",
            "老霧風", "阿月風", "大川風", "小滿風", "鈴風", "紅梅風", "巴雪風", "冬青風", "鐵柱風", "阿風風"};
    private static final String[][] BUILTIN_PROFESSIONS = {
            {"villager", "村民（作息生活）"}, {"merchant", "商人（開店交易）"},
            {"mercenary", "雇傭兵（可僱傭護衛）"}, {"guard", "守衛（巡邏打怪）"},
            {"wanderer", "旅人（到處遊走）"}, {"blacksmith", "鐵匠"}, {"herbalist", "藥師"},
            {"fortuneteller", "占卜師"}, {"priest", "牧師（可復活別人）"}};
    private static final String[] FACTION_IDS =
            {"none", "river_village", "holy_church", "kingdom", "guild", "scavengers", "wasteland_gang"};

    private final String editUuid;
    private final boolean canUseAi;
    // 狀態保存（init 重建/resize 不遺失）
    private String name;
    private String persona;
    private int skinId;
    private String localSkin = ""; // 本機皮膚檔名，空＝內建外觀
    private List<LocalSkins.Skin> localSkins = List.of(); // 開頁或重新讀取時才掃資料夾
    private boolean localSkinPage = false; // 外觀頁裡的「我的皮膚」
    private boolean slimSkin = false; // 1.13a classic/slim
    private final List<String[]> professions = new ArrayList<>();
    private int professionIdx = 0;
    private int factionIdx = 0;
    private boolean customFaction = false;   // 目前選的是自訂勢力（非既有 7 個）
    private String customFactionName = "";   // 已套用的自訂勢力名
    private String customFactionDraft = "";  // 輸入框草稿，按「用這個勢力」才套用
    private boolean factionCustomEditing = false; // 勢力頁是否展開自訂輸入框
    private int patience = 65;
    private String secretTopic = "";
    private String secretEvade = "";
    private final List<String[]> worldRows = new ArrayList<>(); // {id, 名稱}
    private String worldId = "", initialWorldId = "";
    private final Set<String> selectedTraits = new LinkedHashSet<>();
    private final Set<String> selectedWeaknesses = new LinkedHashSet<>(); // water/fire/thunder/dark，行為弱點多選
    private boolean advancedPage = false;
    private boolean professionPage = false;
    private boolean skinPage = false;
    private boolean factionPage = false;
    private boolean behaviorPage = false;
    private boolean schedulePage = false;
    private boolean tradePage = false;
    private boolean interactionPage = false; // 1.15 身分互動多選＋血量
    private boolean equipmentPage = false; // alpha1.5 裝備分頁（只限編輯已選NPC）
    private boolean relationPage = false; // 認識誰：NPC 名單 → 選關係種類
    private RelationRow relationTarget = null; // 非 null＝正在替這位選關係
    private final List<RelationRow> relationRows = new ArrayList<>();
    private int initialProfessionIdx = -1; // 編輯時職業沒換就保留原作息/交易
    private String schedulePreset = "profession"; // profession/early/nightowl/guard/custom
    private int workStartHour = 6, workEndHour = 18, sleepStartHour = 22;
    private boolean scheduleTouched = false;
    private String tradePreset = "profession"; // profession/none/food/grocery/smith/custom
    private final Set<String> selectedTradeItems = new LinkedHashSet<>();
    private boolean handheldPicked = false; // 手持上架旗標：賣什麼由 Server 讀主手
    private String handheldPickedId = "";   // 按下當下的 id（只用來從自訂清單排除，不送 Server）
    private int tradePrice = 1, tradeCount = 1;
    private boolean tradeTouched = false;
    private final java.util.List<String[]> parsedTrades = new ArrayList<>(); // 編輯預填原交易表（逐筆價格數量）
    private static final String[][] TRADE_ITEMS = {
            {"apple","蘋果"},{"bread","麵包"},{"torch","火把"},{"coal","煤炭"},
            {"iron_ingot","鐵錠"},{"cake","蛋糕"},{"cookie","餅乾"},{"pumpkin_pie","南瓜派"},
            {"cooked_beef","熟牛肉"},{"sugar","糖"},{"wheat","小麥"},{"egg","雞蛋"},
            {"milk_bucket","牛奶桶"}};
    private final Set<String> selectedModules = new LinkedHashSet<>(); // 行為模塊多選
    private boolean modulesWereManual = false; private String initialBehavior = ""; // 編輯時的原值：沒改就不送
    private boolean modulesTouched = false; // 沒碰過模塊就不送欄位（自動推導預設）
    private String selectedBehavior = ""; // ""=依職業預設
    // 1.15 互動多選：沒碰過依職業預設顯示，第一次點以預設為底再開關
    private boolean interactionsTouched = false;
    private boolean selTrade, selHire, selQuest, selRevive;
    private int maxHealth = 20;
    private String statusLine = "";
    private int savedTemperament = -1; // 編輯既有 NPC 才有
    private String savedProfession = "";
    private boolean savedCanFight = false;
    private boolean aiWaiting = false;
    private int aiWaitTicks = 0;
    private String backupPersona;
    private String backupTopic;
    private String backupEvade;

    // 1.8.1 版面：面板高度由內容算出再置中，Scale2/3/4 同一套公式不重疊。
    private int layPanelTop, layTitleY, layContentY, layStatusY, layBottomY, layPanelBottom;
    private int layX, layContentW, layH, layGap;
    // 1.13.2 小視窗（Scale 3/4）：內容區可捲動，狀態行與底部按鈕固定不互壓
    private int layViewportBottom, layMaxScroll, scrollOffset;
    private String lastPageKey = "";
    private final java.util.Map<AbstractWidget, Integer> contentBaseY = new java.util.IdentityHashMap<>();
    private String label1 = "", label2 = "", label3 = "";
    private int label1Y, label2Y, label3Y;
    private boolean suppressNextSaveBoxes = false; // AI 回填/還原後 init 不可用舊框覆寫

    /** 關係名單的一列；kind 跟 original 不同才送 Server，模板寫好的關係沒碰就不會被覆寫。 */
    private static final class RelationRow {
        final String uuid, name, detail, original, originalLabel;
        String kind;

        RelationRow(String uuid, String name, String detail, String original, String originalLabel) {
            this.uuid = uuid; this.name = name; this.detail = detail;
            this.original = original; this.originalLabel = originalLabel;
            this.kind = original;
        }
        boolean known() { return !RelationKinds.NONE.equals(kind); }
        String kindLabel() {
            return RelationKinds.byId(kind).map(RelationKinds.Kind::label)
                    .orElse(originalLabel.isBlank() ? "原本的關係" : originalLabel);
        }
    }

    private EditBox nameBox;
    private EditBox personaBox;
    private EditBox secretBox;
    private EditBox factionBox;
    private Button confirmButton;
    private Button aiButton;

    public CreateNpcScreen(boolean canUseAi, String professionsJson, String worldsJson, String relationsJson) {
        this(null, "", "", 0, "", canUseAi, professionsJson, worldsJson, relationsJson);
    }

    public CreateNpcScreen(String editUuid, String name, String persona, int skinId,
                           String extraJson, boolean canUseAi, String professionsJson,
                           String worldsJson, String relationsJson) {
        super(Component.literal(editUuid == null ? "創建 NPC" : "編輯 NPC"));
        this.editUuid = editUuid;
        this.canUseAi = canUseAi;
        this.name = name == null ? "" : name;
        this.persona = persona == null ? "" : persona;
        this.skinId = Math.max(0, Math.min(NpcSpawner.SKIN_COUNT - 1, skinId));
        loadProfessions(professionsJson);
        loadWorlds(worldsJson);
        parseExtra(extraJson);
        loadRelations(relationsJson);
        initialProfessionIdx = professionIdx;
    }

    /** 1.16.3：職業清單由 Server 送來（含自訂職業，如魔法師）；解析失敗退回內建 9 種。 */
    private void loadProfessions(String json) {
        professions.clear();
        try {
            if (json != null && !json.isBlank()) {
                for (var el : JsonParser.parseString(json).getAsJsonArray()) {
                    var o = el.getAsJsonObject();
                    String id = o.get("id").getAsString();
                    String nm = o.has("name") ? o.get("name").getAsString() : id;
                    if (o.has("canFight") && o.get("canFight").getAsBoolean()) nm += " ⚔戰鬥";
                    if (!id.isBlank()) professions.add(new String[]{id, nm});
                }
            }
        } catch (Exception ignored) { professions.clear(); }
        if (professions.isEmpty()) {
            for (String[] b : BUILTIN_PROFESSIONS) professions.add(new String[]{b[0], b[1]});
        }
    }

    /** 世界觀清單由 Server 送來；第一格固定是「不指定」。 */
    private void loadWorlds(String json) {
        worldRows.add(new String[]{"", "不指定"});
        try {
            for (var el : JsonParser.parseString(json).getAsJsonArray()) {
                JsonObject o = el.getAsJsonObject();
                worldRows.add(new String[]{o.get("id").getAsString(), o.get("name").getAsString()});
            }
        } catch (RuntimeException e) {
            statusLine = "世界觀清單讀不到，這次先不能換；關掉再開一次試試。";
        }
    }

    private Component worldLabel() {
        String shown = worldId; // 清單裡沒有（檔案被刪）就直接顯示 id
        for (String[] w : worldRows) if (w[0].equals(worldId)) shown = w[1];
        return Component.literal(font.plainSubstrByWidth("世界觀：" + shown + "（點我換）", layContentW - 10));
    }

    /** 可設關係的 NPC 名單由 Server 送來；壞掉就當沒有名單，並講明白。 */
    private void loadRelations(String json) {
        if (json == null || json.isBlank()) return;
        try {
            for (var el : JsonParser.parseString(json).getAsJsonArray()) {
                JsonObject o = el.getAsJsonObject();
                int dist = o.get("m").getAsInt();
                String job = o.get("p").getAsString();
                relationRows.add(new RelationRow(o.get("u").getAsString(), o.get("n").getAsString(),
                        (job.isBlank() ? "" : job + "，") + (dist < 0 ? "在別的世界" : dist + " 格外"),
                        o.get("r").getAsString(), o.get("l").getAsString()));
            }
        } catch (RuntimeException e) {
            relationRows.clear();
            statusLine = "關係名單讀不到，這次先不能設關係；關掉再開一次試試。";
        }
    }

    private void parseExtra(String json) {
        if (json == null || json.isBlank()) return;
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            String prof = o.has("professionId") ? o.get("professionId").getAsString() : "";
            boolean foundProf = false;
            for (int i = 0; i < professions.size(); i++) {
                if (professions.get(i)[0].equals(prof)) { professionIdx = i; foundProf = true; }
            }
            if (!foundProf && !prof.isBlank()) {
                professions.add(new String[]{prof, prof + "（自訂）"});
                professionIdx = professions.size() - 1;
            }
            if (o.has("temperament")) {
                savedTemperament = o.get("temperament").getAsInt();
                savedProfession = prof;
                savedCanFight = o.has("canFight") && o.get("canFight").getAsBoolean();
            }
            if (o.has("traits") && o.get("traits").isJsonArray()) {
                for (var el : o.getAsJsonArray("traits")) {
                    if (el.isJsonPrimitive()) selectedTraits.add(el.getAsString());
                }
            }
            if (o.has("weaknesses") && o.get("weaknesses").isJsonPrimitive()) {
                for (String w : o.get("weaknesses").getAsString().split(",")) {
                    if (!w.isBlank()) selectedWeaknesses.add(w.strip());
                }
            }
            if (o.has("behaviorModules") && o.get("behaviorModules").isJsonPrimitive()) {
                for (String m : o.get("behaviorModules").getAsString().split(",")) {
                    if (!m.isBlank()) selectedModules.add(m.strip());
                }
                modulesTouched = modulesWereManual = true;
            }
            if (o.has("worldId")) worldId = initialWorldId = o.get("worldId").getAsString();
            if (o.has("localSkin")) localSkin = o.get("localSkin").getAsString();
            if (o.has("skinModel")) slimSkin = "slim".equals(o.get("skinModel").getAsString());
            if (o.has("behavior") && o.get("behavior").isJsonPrimitive()) {
                selectedBehavior = initialBehavior = o.get("behavior").getAsString();
            }
            if (o.has("patience")) patience = Math.max(20, Math.min(100, o.get("patience").getAsInt()));
            if (o.has("interactions") && o.get("interactions").isJsonObject()) {
                var in = o.getAsJsonObject("interactions");
                selTrade = in.has("trade") && in.get("trade").getAsBoolean();
                selHire = in.has("hire") && in.get("hire").getAsBoolean();
                selQuest = in.has("quest") && in.get("quest").getAsBoolean();
                selRevive = in.has("revive") && in.get("revive").getAsBoolean();
                interactionsTouched = true;
            }
            if (o.has("maxHealth")) maxHealth = Math.max(1, Math.min(200, o.get("maxHealth").getAsInt()));
            if (o.has("secretTopic")) secretTopic = o.get("secretTopic").getAsString();
            if (o.has("secretEvade")) secretEvade = o.get("secretEvade").getAsString();
            String faction = o.has("factionId") ? o.get("factionId").getAsString() : "none";
            boolean knownFaction = false;
            for (int i = 0; i < FACTION_IDS.length; i++) {
                if (FACTION_IDS[i].equals(faction)) { factionIdx = i; knownFaction = true; }
            }
            if (!knownFaction && faction != null && !faction.isBlank()) {
                // 自訂勢力：本畫面編碼為 custom:<名稱>；裸字串也當自訂名接住（相容舊存檔）
                customFaction = true;
                customFactionName = faction.startsWith("custom:")
                        ? faction.substring("custom:".length()).strip() : faction.strip();
                customFactionDraft = customFactionName;
                if (customFactionName.isBlank()) customFaction = false;
            }
            if (o.has("schedule") && o.get("schedule").isJsonObject()) {
                var sc = o.getAsJsonObject("schedule");
                if (sc.has("workStart")) workStartHour = sc.get("workStart").getAsInt();
                if (sc.has("workEnd")) workEndHour = sc.get("workEnd").getAsInt();
                if (sc.has("sleepStart")) sleepStartHour = sc.get("sleepStart").getAsInt();
                schedulePreset = "custom";
            }
            if (o.has("trades") && o.get("trades").isJsonObject()) {
                var tr = o.getAsJsonObject("trades");
                if (tr.has("custom") && tr.get("custom").isJsonArray()) {
                    for (var el : tr.getAsJsonArray("custom")) {
                        if (el.isJsonObject() && el.getAsJsonObject().has("sell")) {
                            var co = el.getAsJsonObject();
                            parsedTrades.add(new String[]{co.get("sell").getAsString(),
                                    co.has("price") ? co.get("price").getAsString() : "1",
                                    co.has("count") ? co.get("count").getAsString() : "1"});
                            selectedTradeItems.add(el.getAsJsonObject().get("sell").getAsString());
                            if (el.getAsJsonObject().has("price"))
                                tradePrice = el.getAsJsonObject().get("price").getAsInt();
                            if (el.getAsJsonObject().has("count"))
                                tradeCount = el.getAsJsonObject().get("count").getAsInt();
                        }
                    }
                }
                tradePreset = "custom";
            }
        } catch (Exception ignored) { }
    }

    private void saveBoxes() {
        if (suppressNextSaveBoxes) { suppressNextSaveBoxes = false; return; }
        boolean basic = !advancedPage && !skinPage && !professionPage && !factionPage
                && !behaviorPage && !schedulePage && !tradePage && !interactionPage
                && !equipmentPage && !relationPage;
        if (basic && nameBox != null) name = nameBox.getValue();
        if (basic && personaBox != null) persona = personaBox.getValue();
        if (advancedPage && !factionPage && secretBox != null) secretTopic = secretBox.getValue();
        // 只在自訂輸入框還開著時讀，避免離開勢力頁後舊框覆寫草稿
        if (factionBox != null && factionPage && factionCustomEditing) {
            customFactionDraft = factionBox.getValue();
        }
    }

    private int contentHeight() {
        int h = layH, g = layGap;
        if (professionPage) { int rows = Math.max(1, (professions.size() + 2) / 3); return 11 + rows * (h + g) - g + g + h; }
        if (skinPage && localSkinPage) return 11 + (Math.max(1, (localSkins.size() + 1) / 2) + 2) * (h + g) + h; // 檔案列+工具列+手臂+返回
        if (skinPage) return h + g + 11 + 8 * (h + g) - g + g + h + g + h; // 31 skin 8 列+模型切換+返回
        if (factionPage) return 11 + 4 * (h + g) - g + g
                + (factionCustomEditing ? h + g : 0) + h; // 7 勢力+自訂 / 2 欄 = 4 列
        if (behaviorPage) return 11 + 4 * (h + g) - g + g + 11 + 3 * (h + g) - g + g + h; // 模塊4列+行為3列+返回
        if (schedulePage) return 11 + 2 * (h + g) - g + g + 3 * (h + g) - g + g + h; // 預設2列+3滑桿+返回
        if (tradePage) return 11 + 2 * (h + g) - g + g + 11 + 4 * (h + g) - g + g + (h + g) + 2 * (h + g) - g + g + h; // 預設2列+物品4列+手持上架1列+2滑桿+返回
        if (interactionPage) return 11 + 2 * (h + g) - g + g + 11 + (h + g) - g + g + h + g + h; // 互動2列+血量預設1列+滑桿+返回
        if (equipmentPage) return 11 + 6 * (h + g) - g + g + h; // 裝備範本4列+清除+返回
        if (relationPage && relationTarget != null) return 11 + 3 * (h + g) + h; // 9 種 3 列+返回
        if (relationPage) return 11 + relationRows.size() * (h + g) + h; // 一人一列+返回
        if (advancedPage) return 11 + 4 * (h + g) - g + g + h + g + 11 + 2 * (h + g) + h; // 特質4列+耐心+秘密+世界觀+勢力列
        // 基本頁：3 標籤＋10 列，編輯時多 1 列裝備分頁入口
        return 33 + (editUuid == null ? 10 : 11) * h + (editUuid == null ? 9 : 10) * g;
    }

    private void computeLayout() {
        layH = this.height >= 340 ? 20 : 18;
        layGap = this.height >= 340 ? 6 : 4;
        int panelW = Math.min(360, Math.max(160, this.width - 16));
        layContentW = panelW - 28;
        layX = this.width / 2 - layContentW / 2;
        int panelH = 18 + contentHeight() + 4 + 26 + 4 + layH + 6;
        if (panelH > this.height - 8) { // 小視窗縮一級，仍放不下就捲動內容（不疊、不出畫面）
            layH = 16; layGap = 3;
            panelH = Math.min(this.height - 8,
                    18 + contentHeight() + 4 + 26 + 4 + layH + 6);
        }
        layPanelTop = Math.max(4, (this.height - panelH) / 2);
        layPanelBottom = layPanelTop + panelH;
        layTitleY = layPanelTop + 6;
        layContentY = layPanelTop + 18;
        layBottomY = layPanelBottom - 6 - layH;
        layStatusY = layBottomY - 4 - 26;
        layViewportBottom = layStatusY - 4;
        layMaxScroll = Math.max(0, contentHeight() - (layViewportBottom - layContentY));
        scrollOffset = Math.max(0, Math.min(layMaxScroll, scrollOffset));
    }

    private String pageKey() {
        return skinPage ? localSkinPage ? "localSkin" : "skin" : professionPage ? "prof" : factionPage ? "faction"
                : behaviorPage ? "behavior" : schedulePage ? "schedule" : tradePage ? "trade"
                : interactionPage ? "interaction" : equipmentPage ? "equipment"
                : relationPage ? (relationTarget == null ? "relation" : "relationKind")
                : advancedPage ? "advanced" : "basic";
    }

    /** 內容元件依捲動位移；超出可視區的隱藏，避免壓到狀態行/底部按鈕。 */
    private void applyScroll() {
        for (var e : contentBaseY.entrySet()) {
            AbstractWidget w = e.getKey();
            int y = e.getValue() - scrollOffset;
            w.setY(y);
            w.visible = y >= layContentY - 2 && y + w.getHeight() <= layViewportBottom + 2;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        boolean inPanel = mouseX >= layX - 14 && mouseX < layX + layContentW + 14
                && mouseY >= layPanelTop && mouseY < layPanelBottom;
        if (inPanel && layMaxScroll > 0 && scrollY != 0) {
            scrollOffset = Math.max(0, Math.min(layMaxScroll,
                    scrollOffset + (scrollY < 0 ? 1 : -1) * (layH + layGap)));
            applyScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    protected void init() {
        saveBoxes();
        clearWidgets();
        if (!pageKey().equals(lastPageKey)) { lastPageKey = pageKey(); scrollOffset = 0; }
        computeLayout();
        contentBaseY.clear();
        label1 = ""; label2 = ""; label3 = "";
        if (!skinPage) localSkinPage = false;
        if (skinPage && localSkinPage) initLocalSkin();
        else if (skinPage) initSkin();
        else if (professionPage) initProfession();
        else if (factionPage) initFaction();
        else if (behaviorPage) initBehavior();
        else if (schedulePage) initSchedule();
        else if (tradePage) initTrade();
        else if (interactionPage) initInteraction();
        else if (equipmentPage) initEquipment();
        else if (relationPage && relationTarget != null) initRelationKind();
        else if (relationPage) initRelation();
        else if (!advancedPage) initBasic();
        else initAdvanced();
        for (var child : children()) {
            if (child instanceof AbstractWidget w) contentBaseY.put(w, w.getY());
        }
        applyScroll();
        int cancelW = Math.min(70, Math.max(48, layContentW / 4));
        int confirmW = layContentW - cancelW - 6;
        confirmButton = UiButton.of(
                Component.literal(editUuid == null ? "✔ 創建（就這樣）" : "✔ 存檔修改"), b -> confirm()).kind(UiButton.Kind.PRIMARY)
                .bounds(layX, layBottomY, confirmW, layH).build();
        addRenderableWidget(confirmButton);
        addRenderableWidget(UiButton.of(Component.literal("取消"), b -> onClose())
                .bounds(layX + confirmW + 6, layBottomY, cancelW, layH).build());
        updateConfirmState();
    }

    private void initBasic() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = "① 他是誰：名字"; label1Y = y; y += 11;
        nameBox = new EditBox(font, x, y, w, h, Component.literal("名字"));
        nameBox.setMaxLength(NpcSpawner.MAX_NAME_LENGTH);
        nameBox.setHint(Component.literal("例如：阿珍"));
        nameBox.setValue(name);
        addRenderableWidget(nameBox); y += h + g;
        label2 = "② 他是怎樣的人（一句話也行）・③ 他做什麼在下面選"; label2Y = y; y += 11;
        personaBox = new EditBox(font, x, y, w, h, Component.literal("人設"));
        personaBox.setMaxLength(NpcSpawner.MAX_PERSONA_LENGTH);
        personaBox.setHint(Component.literal("一句話也行：怕水的雇傭兵，講話很直"));
        personaBox.setValue(persona);
        addRenderableWidget(personaBox); y += h + g;
        int aiW = backupPersona != null ? w - 116 : Math.min(220, w);
        aiButton = UiButton.of(Component.literal(aiWaiting ? "AI 思考中…"
                        : canUseAi ? "✨ AI 幫我完善人設" : "✨ AI 完善（需先填金鑰）"), b -> askAi())
                .bounds(x, y, aiW, h).build();
        aiButton.active = canUseAi && !aiWaiting;
        addRenderableWidget(aiButton);
        if (backupPersona != null) {
            addRenderableWidget(UiButton.of(Component.literal("還原我的原稿"), b -> {
                        persona = backupPersona; secretTopic = backupTopic; secretEvade = backupEvade;
                        backupPersona = null; statusLine = "已還原你寫的版本。";
                        suppressNextSaveBoxes = true; // init 的 saveBoxes 不可拿 AI 版框覆寫還原
                        rebuildWidgets();
                    }).bounds(x + aiW + 6, y, 110, h).build());
        }
        y += h + g;
        label3 = "弱點（真的會躲：怕水繞岸、怕火遠離火）"; label3Y = y; y += 11;
        String[][] weaks = {{"water","怕水"},{"fire","怕火"},{"thunder","怕打雷"},{"dark","怕黑"}};
        int weakW = (w - 18) / 4;
        for (int i = 0; i < weaks.length; i++) {
            String wid = weaks[i][0];
            addRenderableWidget(UiButton.of(Component.literal(
                    (selectedWeaknesses.contains(wid) ? "✔ " : "") + weaks[i][1]), b -> {
                        if (!selectedWeaknesses.remove(wid)) selectedWeaknesses.add(wid);
                        saveBoxes(); rebuildWidgets();
                    }).bounds(x + i * (weakW + 6), y, weakW, h).build());
        }
        y += h + g;
        int half = (w - 6) / 2;
        // 外觀：點開列表直接選（不再循環點 21 次，比照職業選單）
        addRenderableWidget(UiButton.of(skinLabel(), b -> {
                    saveBoxes(); skinPage = true; rebuildWidgets();
                }).bounds(x, y, half, h).build());
        // 職業：點開列表直接選（不再循環點九次）
        addRenderableWidget(UiButton.of(professionLabel(), b -> {
                    saveBoxes(); professionPage = true; rebuildWidgets();
                }).bounds(x + half + 6, y, w - half - 6, h).build());
        y += h + g;
        addRenderableWidget(UiButton.of(behaviorLabel(), b -> {
                    saveBoxes(); behaviorPage = true; statusLine = profileLine(); rebuildWidgets();
                }).bounds(x, y, w, h).build());
        y += h + g;
        addRenderableWidget(UiButton.of(scheduleLabel(), b -> {
                    saveBoxes(); schedulePage = true; rebuildWidgets();
                }).bounds(x, y, half, h).build());
        addRenderableWidget(UiButton.of(tradeLabel(), b -> {
                    saveBoxes(); tradePage = true; rebuildWidgets();
                }).bounds(x + half + 6, y, w - half - 6, h).build());
        y += h + g;
        addRenderableWidget(UiButton.of(interactionLabel(), b -> {
                    saveBoxes(); interactionPage = true; rebuildWidgets();
                }).bounds(x, y, w, h).build());
        y += h + g;
        addRenderableWidget(UiButton.of(relationLabel(), b -> {
                    saveBoxes(); relationPage = true; relationTarget = null; rebuildWidgets();
                }).bounds(x, y, w, h).build());
        y += h + g;
        if (editUuid != null) {
            addRenderableWidget(UiButton.of(Component.literal("🛡 穿裝備（複製範本，不耗背包）→"), b -> {
                        saveBoxes(); equipmentPage = true; rebuildWidgets();
                    }).bounds(x, y, w, h).build());
            y += h + g;
        }
        addRenderableWidget(UiButton.of(Component.literal("進階（特質/耐心/秘密/勢力，平常不用開）→"), b -> {
                    saveBoxes(); advancedPage = true; rebuildWidgets();
                }).bounds(x, y, w, h).build());
        setInitialFocus(nameBox);
    }

    /** alpha1.5 裝備分頁：只限編輯已選 NPC，範本複製穿上不耗背包，
     * Server 重驗 OP/槽位/黑名單。世界點擊不扒裝。 */
    private void initEquipment() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = "裝備範本（點了直接穿上，複製的不耗你背包）"; label1Y = y; label2 = ""; y += 11;
        String[][] templates = {
                {"minecraft:iron_sword", "鐵劍（主手）"}, {"minecraft:diamond_sword", "鑽石劍（主手）"},
                {"minecraft:shield", "盾牌（副手）"}, {"minecraft:iron_helmet", "鐵頭盔"},
                {"minecraft:iron_chestplate", "鐵胸甲"}, {"minecraft:iron_leggings", "鐵護腿"},
                {"minecraft:iron_boots", "鐵靴子"}, {"minecraft:diamond_chestplate", "鑽石胸甲"},
                {"minecraft:bow", "弓（主手，會遠射）"}, {"minecraft:crossbow", "弩（主手，會遠射）"}};
        int half = (w - 6) / 2;
        for (int i = 0; i < templates.length; i++) {
            String item = templates[i][0];
            addRenderableWidget(UiButton.of(Component.literal(templates[i][1]), b -> {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        new com.example.mynpc.platform.network.PlacePayloads.Action(
                                "equip_template", "{\"npcUuid\":\"" + editUuid
                                        + "\",\"item\":\"" + item + "\"}"));
                statusLine = "已送出穿裝備（看聊天訊息確認）";
            }).bounds(x + (i % 2) * (half + 6), y + (i / 2) * (h + g), half, h).build());
        }
        y += 5 * (h + g);
        addRenderableWidget(UiButton.of(Component.literal("清除全部裝備"), b -> {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    new com.example.mynpc.platform.network.PlacePayloads.Action(
                            "equip_template", "{\"npcUuid\":\"" + editUuid
                                    + "\",\"item\":\"clear\"}"));
            statusLine = "已送出清除裝備";
        }).bounds(x, y, w, h).build());
        y += h + g;
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡"), b -> {
            equipmentPage = false; rebuildWidgets();
        }).bounds(x, y, w, h).build());
    }

    /** 職業列表頁：全部 9 種一次攤開，點哪個選哪個，選完回基本頁。 */
    private void initProfession() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = "選職業（點一個就好，共 " + professions.size() + " 種，含自訂）"; label1Y = y; label2 = ""; y += 11;
        int colW = (w - 12) / 3;
        for (int i = 0; i < professions.size(); i++) {
            final int idx = i;
            int bx = x + (i % 3) * (colW + 6);
            int by = y + (i / 3) * (h + g);
            addRenderableWidget(UiButton.of(Component.literal(
                            (idx == professionIdx ? "✔ " : "") + professions.get(idx)[1]), b -> {
                        professionIdx = idx;
                        professionPage = false;
                        statusLine = "職業選好了：" + professions.get(idx)[1] + "。";
                        rebuildWidgets();
                    }).bounds(bx, by, colW, h).build());
        }
        y += Math.max(1, (professions.size() + 2) / 3) * (h + g) - g + g;
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡（不改職業）"), b -> {
                    professionPage = false; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    /** 外觀列表頁：31 種 skin 全部攤開（4 欄 × 8 列），點哪個選哪個，選完回基本頁。 */
    private void initSkin() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        addRenderableWidget(UiButton.of(Component.literal(
                        (localSkin.isEmpty() ? "" : "✔ " + localSkin + "・") + "我的皮膚（自己放的 PNG）▶"), b -> {
                    localSkinPage = true; localSkins = LocalSkins.list(); rebuildWidgets();
                }).bounds(x, y, w, h).build());
        y += h + g;
        label1 = "內建外觀（點一個就好）"; label1Y = y; label2 = ""; y += 11;
        int colW = (w - 18) / 4;
        int count = Math.min(SKIN_NAMES.length, NpcSpawner.SKIN_COUNT);
        for (int i = 0; i < count; i++) {
            final int idx = i;
            int bx = x + (i % 4) * (colW + 6);
            int by = y + (i / 4) * (h + g);
            addRenderableWidget(UiButton.of(Component.literal(
                            (idx == skinId && localSkin.isEmpty() ? "✔ " : "") + SKIN_NAMES[idx]), b -> {
                        skinId = idx; localSkin = "";
                        skinPage = false;
                        statusLine = "外觀選好了：" + SKIN_NAMES[idx] + "。";
                        rebuildWidgets();
                    }).bounds(bx, by, colW, h).build());
        }
        y += 8 * (h + g) - g + g;
        addRenderableWidget(armButton(x, y, w, h));
        y += h + g;
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡（不改外觀）"), b -> {
                    skinPage = false; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    private Button armButton(int x, int y, int w, int h) {
        return UiButton.of(Component.literal(
                        "手臂粗細：" + (slimSkin ? "細手臂 Slim（3px）" : "粗手臂 Classic（4px）") + "（點我切換）"), b -> {
                    slimSkin = !slimSkin;
                    statusLine = "手臂改成" + (slimSkin ? "細手臂 Slim" : "粗手臂 Classic") + "。";
                    rebuildWidgets();
                }).bounds(x, y, w, h).build();
    }

    /** 我的皮膚：config/mynpc/skins 裡的 PNG，兩欄；壞掉的也列出來並說原因，但不能選。 */
    private void initLocalSkin() {
        int x = layX, w = layContentW, h = layH, g = layGap, y = layContentY, half = (w - 6) / 2;
        List<LocalSkins.Skin> skins = localSkins;
        label1 = skins.isEmpty() ? "資料夾是空的：放 64×64 的 PNG 進去再按重新讀取" : "我的皮膚（共 " + skins.size() + " 張，只有你的電腦看得到圖）";
        label1Y = y; label2 = ""; y += 11;
        for (int i = 0; i < skins.size(); i++) {
            LocalSkins.Skin s = skins.get(i);
            addRenderableWidget(new LocalSkinButton(s, x + (i % 2) * (half + 6), y + (i / 2) * (h + g), half, h));
        }
        y += Math.max(1, (skins.size() + 1) / 2) * (h + g);
        addRenderableWidget(UiButton.of(Component.literal("開啟資料夾"), b -> {
                    LocalSkins.list(); // 確保資料夾存在
                    net.minecraft.Util.getPlatform().openPath(LocalSkins.folder());
                    statusLine = "位置：config/mynpc/skins（在遊戲資料夾裡）";
                }).bounds(x, y, half, h).build());
        addRenderableWidget(UiButton.of(Component.literal("重新讀取"), b -> {
                    LocalSkins.reload(); localSkins = LocalSkins.list();
                    statusLine = "已重新讀取 config/mynpc/skins。";
                    rebuildWidgets();
                }).bounds(x + half + 6, y, w - half - 6, h).build());
        y += h + g;
        addRenderableWidget(armButton(x, y, w, h));
        y += h + g;
        addRenderableWidget(UiButton.of(Component.literal("← 回外觀"), b -> {
                    localSkinPage = false; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    /** 左邊畫臉、右邊檔名；壞檔變灰，滑鼠移上去看原因。 */
    private final class LocalSkinButton extends UiButton {
        private final LocalSkins.Skin skin;
        LocalSkinButton(LocalSkins.Skin skin, int x, int y, int w, int h) {
            super(x, y, w, h, Component.literal((skin.texture() == null ? "⚠ " : skin.name().equals(localSkin) ? "✔ " : "")
                    + CreateNpcScreen.this.font.plainSubstrByWidth(skin.name(), w - 2 * h - 14)), b -> {
                localSkin = skin.name();
                localSkinPage = false; skinPage = false;
                statusLine = "外觀選好了：" + skin.name() + "。沒有這個檔案的玩家會看到「" + SKIN_NAMES[skinId] + "」。";
                rebuildWidgets();
            }, null);
            this.skin = skin;
            active = skin.texture() != null;
            setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                    active ? skin.name() : skin.name() + "\n" + skin.problem())));
        }
        @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float pt) {
            super.renderWidget(g, mouseX, mouseY, pt);
            if (skin.texture() == null) return;
            int s = getHeight() - 6;
            g.blit(skin.texture(), getX() + 3, getY() + 3, s, s, 8, 8, 8, 8, 64, 64);
            g.blit(skin.texture(), getX() + 3, getY() + 3, s, s, 40, 8, 8, 8, 64, 64);
        }
    }

    /**
     * 行為頁：上半行為模塊多選（8 個，2 欄×4 列，每個都有實際效果），
     * 下半預設行為單選（依職業/作息/跟隨/巡邏/守點/回家/遊走，3 欄×3 列）。
     * 沒碰過模塊不送欄位，Server 依個性/弱點/職業自動推導。
     */
    private void initBehavior() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = modulesTouched ? "行為模塊（手選為準，點選開關）"
                : "行為模塊（✔＝依個性/弱點/職業自動推導，點一下改手選）";
        label1Y = y; y += 11;
        java.util.List<BehaviorModules.Module> mods = new ArrayList<>(BehaviorModules.ALL.values());
        int colW = (w - 6) / 2;
        for (int i = 0; i < mods.size(); i++) {
            BehaviorModules.Module m = mods.get(i);
            addRenderableWidget(UiButton.of(Component.literal(
                            (effectiveModules().contains(m.id()) ? "✔ " : "") + m.name()), b -> {
                        if (!modulesTouched) { // 第一次手選：先以自動結果為底再開關，不默默丟掉其他自動模塊
                            selectedModules.clear();
                            selectedModules.addAll(autoModules());
                            modulesTouched = true;
                        }
                        if (!selectedModules.remove(m.id())) selectedModules.add(m.id());
                        statusLine = m.name() + "：" + m.mechanism() + "。" + profileLine();
                        rebuildWidgets();
                    }).bounds(x + (i % 2) * (colW + 6), y + (i / 2) * (h + g), colW, h).build());
        }
        y += 4 * (h + g) - g + g;
        label2 = "平常沒事時做什麼（預設行為）"; label2Y = y; y += 11;
        String[][] behaviors = {{"", "依職業"}, {"SCHEDULE", "作息生活"}, {"FOLLOW", "跟隨我"},
                {"PATROL", "巡邏"}, {"STAY", "守點"}, {"HOME", "待在家"},
                {"WANDER", "到處遊走"}};
        int bColW = (w - 12) / 3;
        for (int i = 0; i < behaviors.length; i++) {
            String bid = behaviors[i][0];
            String bname = behaviors[i][1];
            addRenderableWidget(UiButton.of(Component.literal(
                            (bid.equals(selectedBehavior) ? "✔ " : "") + behaviors[i][1]), b -> {
                        selectedBehavior = bid;
                        statusLine = bid.isEmpty() ? "預設行為跟職業走。"
                                : "預設行為：" + bname + "。";
                        rebuildWidgets();
                    }).bounds(x + (i % 3) * (bColW + 6), y + (i / 3) * (h + g), bColW, h).build());
        }
        y += 3 * (h + g) - g + g;
        int halfB = (w - 6) / 2;
        Button autoBtn = UiButton.of(Component.literal("↺ 改回自動推導"), b -> {
                    modulesTouched = false; selectedModules.clear();
                    statusLine = "已改回自動推導。" + profileLine();
                    rebuildWidgets();
                }).bounds(x, y, halfB, h).build();
        autoBtn.active = modulesTouched;
        addRenderableWidget(autoBtn);
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡"), b -> {
                    behaviorPage = false; rebuildWidgets();
                }).bounds(x + halfB + 6, y, w - halfB - 6, h).build());
    }

    /** 自動推導預覽：與 Server 同規則（職業脾氣/特質/弱點等級2/守衛），只顯示不寫入。 */
    private Set<String> autoModules() {
        String prof = professions.get(professionIdx)[0];
        return BehaviorModules.defaults(previewTemperament(), new ArrayList<>(selectedTraits),
                prof.equals("guard") ? "守衛" : "",
                selectedWeaknesses.contains("dark") ? 2 : 0,
                selectedWeaknesses.contains("thunder") ? 2 : 0, 0);
    }

    /** 編輯時用他真正的脾氣；新建或改了職業就用內建職業的預設。 */
    private int previewTemperament() {
        String prof = professions.get(professionIdx)[0];
        if (savedTemperament >= 0 && prof.equals(savedProfession)) return savedTemperament;
        return switch (prof) {
            case "blacksmith", "mercenary" -> 3;
            case "guard", "merchant", "herbalist", "priest", "wanderer" -> 1;
            default -> 2;
        };
    }

    /** 「照目前的特質和模塊，他遇到事會怎麼做」，與 Server 同一套換算。 */
    private String profileLine() {
        String[] prof = professions.get(professionIdx);
        boolean fighter = effectiveModules().contains("guard_post")
                || (savedTemperament >= 0 && prof[0].equals(savedProfession) ? savedCanFight
                        : com.example.mynpc.core.PlaceModel.canFightProfession(prof[0], prof[1], null));
        return "他會：" + com.example.mynpc.core.BehaviorProfile
                .resolve(previewTemperament(), new ArrayList<>(selectedTraits), fighter)
                .playerSummary(effectiveModules());
    }

    private Set<String> effectiveModules() {
        return modulesTouched ? selectedModules : autoModules();
    }

    private Component behaviorLabel() {
        String shown = modulesTouched
                ? BehaviorModules.names(selectedModules)
                : "自動（" + BehaviorModules.names(autoModules()) + "）";
        return Component.literal("平常會：" + shown + " ▼");
    }

    private Component scheduleLabel() {
        String shown = switch (schedulePreset) {
            case "early" -> "早起店家"; case "nightowl" -> "夜貓子"; case "guard" -> "守夜";
            case "custom" -> workStartHour + "～" + workEndHour + " 點・" + sleepStartHour + " 點睡";
            default -> "依職業";
        };
        return Component.literal("班表：" + shown + " ▼");
    }
    private Component tradeLabel() {
        String shown = switch (tradePreset) {
            case "none" -> "不賣東西"; case "food" -> "食物攤"; case "grocery" -> "雜貨";
            case "smith" -> "鐵匠";
            case "custom" -> selectedTradeItems.isEmpty() ? "自訂（未選）"
                    : "自訂 " + selectedTradeItems.size() + " 種";
            default -> "依職業";
        };
        return Component.literal("賣什麼：" + shown + " ▼");
    }

    /** 互動預設（依職業）：與 Server 職業套餐一致，沒碰過選單就照這個。 */
    private boolean[] interactionDefaults() {
        String prof = professions.get(professionIdx)[0];
        boolean trade = switch (prof) {
            case "villager", "merchant", "blacksmith", "herbalist", "fortuneteller" -> true;
            default -> false;
        };
        boolean hire = switch (prof) {
            case "mercenary", "guard", "herbalist" -> true;
            default -> false;
        };
        return new boolean[]{trade, hire, false, "priest".equals(prof)};
    }
    private boolean[] effectiveInteractions() {
        return interactionsTouched
                ? new boolean[]{selTrade, selHire, selQuest, selRevive}
                : interactionDefaults();
    }
    private Component interactionLabel() {
        boolean[] e = effectiveInteractions();
        java.util.List<String> on = new ArrayList<>();
        if (e[0]) on.add("交易");
        if (e[1]) on.add("僱傭");
        if (e[2]) on.add("任務");
        if (e[3]) on.add("復活");
        return Component.literal("能找他做什麼（可多選）：" + (on.isEmpty() ? "只有聊天" : String.join("＋", on))
                + "｜血量 " + maxHealth + " ▼");
    }

    /**
     * 1.15 互動頁：交易/僱傭/任務/復活四個開關可同時開（身分自己配，不綁職業），
     * 下面血量預設鈕＋滑桿（1~200，Server 再夾限；改上限不回滿）。
     */
    private void initInteraction() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = interactionsTouched ? "玩家能怎麼跟他互動（可多選，同時開）"
                : "玩家能怎麼跟他互動（✔＝依職業預設，點一下改自己選）";
        label1Y = y; y += 11;
        String[][] opts = {{"🛒 交易（賣東西）", "開了沒交易表會先給食物攤，賣什麼去交易頁改"},
                {"⚔ 僱傭（付綠寶石跟隨護衛）", "開了沒價格會先定 5 綠寶石/30 分鐘"},
                {"📋 任務（接委託交付）", "開了沒任務池會先給一個通用委託"},
                {"🕯 復活別人（牧師能力）", "誰都能開，不必是牧師職業"}};
        boolean[] eff = effectiveInteractions();
        int colW = (w - 6) / 2;
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            addRenderableWidget(UiButton.of(Component.literal(
                            (eff[idx] ? "✔ " : "") + opts[idx][0]), b -> {
                        if (!interactionsTouched) {
                            boolean[] d = interactionDefaults();
                            selTrade = d[0]; selHire = d[1]; selQuest = d[2]; selRevive = d[3];
                            interactionsTouched = true;
                        }
                        switch (idx) {
                            case 0 -> selTrade = !selTrade;
                            case 1 -> selHire = !selHire;
                            case 2 -> selQuest = !selQuest;
                            default -> selRevive = !selRevive;
                        }
                        statusLine = opts[idx][1] + "。";
                        rebuildWidgets();
                    }).bounds(x + (i % 2) * (colW + 6), y + (i / 2) * (h + g), colW, h).build());
        }
        y += 2 * (h + g) - g + g;
        label2 = "血量上限（20＝10 顆心；改上限不會回滿，成長另外加）"; label2Y = y; y += 11;
        int[] presets = {10, 20, 40, 80};
        int presetW = (w - 18) / 4;
        for (int i = 0; i < presets.length; i++) {
            int v = presets[i];
            addRenderableWidget(UiButton.of(Component.literal(
                            (maxHealth == v ? "✔ " : "") + v), b -> {
                        maxHealth = v;
                        statusLine = "血量上限 " + v + "（" + (v / 2) + " 顆心）。";
                        rebuildWidgets();
                    }).bounds(x + i * (presetW + 6), y, presetW, h).build());
        }
        y += h + g;
        addRenderableWidget(new AbstractSliderButton(x, y, w, h,
                Component.literal("血量：" + maxHealth + "（拖動調整 1~200）"), (maxHealth - 1) / 199.0) {
            @Override protected void updateMessage() {
                setMessage(Component.literal("血量：" + (1 + Math.round(this.value * 199)) + "（拖動調整 1~200）"));
            }
            @Override protected void applyValue() {
                maxHealth = 1 + (int) Math.round(this.value * 199);
            }
        });
        y += h + g;
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡"), b -> {
                    interactionPage = false; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    private Component relationLabel() {
        List<String> known = new ArrayList<>();
        for (RelationRow r : relationRows) if (r.known()) known.add(r.name + "・" + r.kindLabel());
        String shown = known.isEmpty() ? "還沒有（設了才聽得到彼此的八卦）"
                : known.size() <= 2 ? String.join("、", known)
                : known.get(0) + "、" + known.get(1) + " 等 " + known.size() + " 人";
        return Component.literal("他認識誰：" + shown + " ▼");
    }

    /** 關係頁：一列一位 NPC，點了選關係。已有關係的在最前面，其餘由近到遠（Server 排好）。 */
    private void initRelation() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = relationRows.isEmpty() ? "現在沒有別的 NPC。先創好別人，再 Shift+右鍵他回來設。"
                : relationRows.size() >= RelationKinds.MAX_LISTED
                        ? "他認識誰？只列最近的 " + RelationKinds.MAX_LISTED + " 位"
                        : "他認識誰？認識了才聽得到彼此的八卦";
        label1Y = y; y += 11;
        for (RelationRow r : relationRows) {
            addRenderableWidget(UiButton.of(Component.literal((r.known() ? "✔ " : "") + r.name
                            + "（" + r.detail + "）：" + r.kindLabel() + " ▼"), b -> {
                        relationTarget = r; statusLine = ""; rebuildWidgets();
                    }).bounds(x, y, w, h).build());
            y += h + g;
        }
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡"), b -> {
                    relationPage = false; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    /** 選關係種類（9 種一次攤開）；選完回名單，存檔才真的生效。 */
    private void initRelationKind() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        RelationRow row = relationTarget;
        label1 = "「" + row.name + "」是他的誰？（現在：" + row.kindLabel() + "）"; label1Y = y; y += 11;
        int colW = (w - 12) / 3, i = 0;
        for (RelationKinds.Kind k : RelationKinds.ALL.values()) {
            addRenderableWidget(UiButton.of(Component.literal(
                            (k.id().equals(row.kind) ? "✔ " : "") + k.label()), b -> {
                        row.kind = k.id();
                        relationTarget = null;
                        statusLine = row.name + "＝" + k.label() + "：" + k.effect() + "。";
                        rebuildWidgets();
                    }).bounds(x + (i % 3) * (colW + 6), y + (i / 3) * (h + g), colW, h).build());
            i++;
        }
        y += 3 * (h + g);
        addRenderableWidget(UiButton.of(Component.literal("← 回名單（不改）"), b -> {
                    relationTarget = null; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    /** 作息頁：預設選單＋三個小時滑桿自訂（上班/下班/睡覺）。 */
    private void initSchedule() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = "作息（幾點上班下班睡覺，打烊跟著變）"; label1Y = y; label2 = "";
        // alpha1.6：三段任一段不到 1 小時，Server 會自動挪並通知，先在畫面講明
        if (Math.floorMod(workEndHour - workStartHour, 24) < 1
                || Math.floorMod(sleepStartHour - workEndHour, 24) < 1
                || Math.floorMod(workStartHour - sleepStartHour, 24) < 1) {
            statusLine = "提醒：工作/休息/睡覺每段至少 1 小時，儲存時會自動調整並告訴你。";
        }
        y += 11;
        String[][] presets = {{"profession","依職業"},{"early","早起店家 6-18"},
                {"nightowl","夜貓子 12-2"},{"guard","守夜 18-6"},{"custom","自訂小時"}};
        int colW = (w - 12) / 3;
        for (int i = 0; i < presets.length; i++) {
            String pid = presets[i][0];
            addRenderableWidget(UiButton.of(Component.literal(
                            (pid.equals(schedulePreset) ? "✔ " : "") + presets[i][1]), b -> {
                        schedulePreset = pid; scheduleTouched = true;
                        if (pid.equals("early")) { workStartHour = 6; workEndHour = 18; sleepStartHour = 22; }
                        if (pid.equals("nightowl")) { workStartHour = 12; workEndHour = 2; sleepStartHour = 4; }
                        if (pid.equals("guard")) { workStartHour = 18; workEndHour = 6; sleepStartHour = 8; }
                        rebuildWidgets();
                    }).bounds(x + (i % 3) * (colW + 6), y + (i / 3) * (h + g), colW, h).build());
        }
        y += 2 * (h + g) - g + g;
        y = hourSlider(x, y, w, h, "上班", workStartHour, v -> workStartHour = v);
        y += g;
        y = hourSlider(x, y, w, h, "下班", workEndHour, v -> workEndHour = v);
        y += g;
        y = hourSlider(x, y, w, h, "睡覺", sleepStartHour, v -> sleepStartHour = v);
        y += g;
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡"), b -> {
                    schedulePage = false; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }
    private int hourSlider(int x, int y, int w, int h, String name, int value,
                           java.util.function.IntConsumer set) {
        addRenderableWidget(new AbstractSliderButton(x, y, w, h,
                Component.literal(name + "：" + value + " 點（拖動調整）"), value / 23.0) {
            @Override protected void updateMessage() {
                setMessage(Component.literal(name + "：" + Math.round(this.value * 23) + " 點（拖動調整）"));
            }
            @Override protected void applyValue() {
                set.accept((int) Math.round(this.value * 23));
                schedulePreset = "custom"; scheduleTouched = true;
            }
        });
        return y + h;
    }

    /** 主手物品完整 id（他牌模組也行）；空手回 ""。 */
    private String handItemId() {
        try {
            if (this.minecraft == null || this.minecraft.player == null) return "";
            var stack = this.minecraft.player.getMainHandItem();
            if (stack == null || stack.isEmpty()) return "";
            var key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            return key == null ? "" : key.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 交易頁：預設選單＋自選物品多選＋手持上架＋價格/數量滑桿。 */
    private void initTrade() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = "交易（賣什麼、幾顆綠寶石；要不要賣在互動頁開關）"; label1Y = y; label2 = ""; y += 11;
        String[][] presets = {{"profession","依職業"},{"none","不賣東西"},{"food","食物攤"},
                {"grocery","雜貨"},{"smith","鐵匠"},{"custom","自訂物品"}};
        int colW = (w - 12) / 3;
        for (int i = 0; i < presets.length; i++) {
            String pid = presets[i][0];
            addRenderableWidget(UiButton.of(Component.literal(
                            (pid.equals(tradePreset) ? "✔ " : "") + presets[i][1]), b -> {
                        tradePreset = pid; tradeTouched = true; rebuildWidgets();
                    }).bounds(x + (i % 3) * (colW + 6), y + (i / 3) * (h + g), colW, h).build());
        }
        y += 2 * (h + g) - g + g;
        label2 = "自訂要賣的東西（點選，價格數量用下面滑桿）"; label2Y = y; y += 11;
        int itemW = (w - 18) / 4;
        for (int i = 0; i < TRADE_ITEMS.length; i++) {
            String iid = TRADE_ITEMS[i][0];
            addRenderableWidget(UiButton.of(Component.literal(
                            (selectedTradeItems.contains(iid) ? "✔ " : "") + TRADE_ITEMS[i][1]), b -> {
                        if (!selectedTradeItems.remove(iid)) selectedTradeItems.add(iid);
                        tradePreset = "custom"; tradeTouched = true; rebuildWidgets();
                    }).bounds(x + (i % 4) * (itemW + 6), y + (i / 4) * (h + g), itemW, h).build());
        }
        y += 4 * (h + g) - g + g;
        // Slice 0 手持上架：拿著任何模組的物品按這顆就加入自訂交易表（Server 再驗註冊表+黑名單）
        String handId = handItemId();
        addRenderableWidget(UiButton.of(Component.literal(
                        handId.isEmpty() ? "✋ 手持上架（先把要賣的東西拿在手上）"
                                : (selectedTradeItems.contains(handId) ? "✔ 已上架 " : "✋ 手持上架 ")
                                        + handId), b -> {
                    String id = handItemId();
                    if (id.isEmpty()) {
                        statusLine = "手上沒拿東西。把要賣的物品拿在手上再按。";
                    } else if (handheldPicked && id.equals(handheldPickedId)) {
                        handheldPicked = false; handheldPickedId = "";
                        selectedTradeItems.remove(id);
                        statusLine = "已取消手持上架：" + id;
                    } else {
                        handheldPicked = true; handheldPickedId = id;
                        selectedTradeItems.add(id);
                        statusLine = "已加入交易表：" + id + "（存檔時以手上物品為準，價格數量用下面滑桿）";
                    }
                    tradePreset = "custom"; tradeTouched = true; rebuildWidgets();
                }).bounds(x, y, w, h).build());
        y += h + g;
        addRenderableWidget(new AbstractSliderButton(x, y, w, h,
                Component.literal("價格：" + tradePrice + " 綠寶石（拖動調整）"), (tradePrice - 1) / 7.0) {
            @Override protected void updateMessage() {
                setMessage(Component.literal("價格：" + (1 + Math.round(this.value * 7)) + " 綠寶石（拖動調整）"));
            }
            @Override protected void applyValue() {
                tradePrice = 1 + (int) Math.round(this.value * 7);
                tradePreset = "custom"; tradeTouched = true;
            }
        });
        y += h + g;
        addRenderableWidget(new AbstractSliderButton(x, y, w, h,
                Component.literal("每次給：" + tradeCount + " 個（拖動調整）"), (tradeCount - 1) / 15.0) {
            @Override protected void updateMessage() {
                setMessage(Component.literal("每次給：" + (1 + Math.round(this.value * 15)) + " 個（拖動調整）"));
            }
            @Override protected void applyValue() {
                tradeCount = 1 + (int) Math.round(this.value * 15);
                tradePreset = "custom"; tradeTouched = true;
            }
        });
        y += h + g;
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡"), b -> {
                    tradePage = false; rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    /**
     * 勢力列表頁：既有 7 勢力＋「✏ 自訂…」共 8 格（2 欄 × 4 列）。
     * 點既有勢力直接套用回進階頁；點自訂展開輸入框，打好按「用這個勢力」
     * 才套用（草稿與已套用分開，返回不改原本選擇）。
     */
    private void initFaction() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = "選勢力（點一個就好，也可以自訂）"; label1Y = y; label2 = ""; y += 11;
        int colW = (w - 6) / 2;
        for (int i = 0; i < FACTION_IDS.length; i++) {
            final int idx = i;
            int bx = x + (i % 2) * (colW + 6);
            int by = y + (i / 2) * (h + g);
            addRenderableWidget(UiButton.of(Component.literal(
                            (!customFaction && idx == factionIdx ? "✔ " : "")
                                    + Factions.name(FACTION_IDS[idx])), b -> {
                        factionIdx = idx;
                        customFaction = false;
                        factionCustomEditing = false;
                        factionPage = false;
                        statusLine = "勢力選好了：" + Factions.name(FACTION_IDS[idx]) + "。";
                        rebuildWidgets();
                    }).bounds(bx, by, colW, h).build());
        }
        int customIdx = FACTION_IDS.length; // 第 8 格
        addRenderableWidget(UiButton.of(Component.literal(
                        (customFaction ? "✔ " : "") + "✏ 自訂勢力…"), b -> {
                    saveBoxes();
                    if (customFaction && !factionCustomEditing) {
                        customFactionDraft = customFactionName;
                    }
                    factionCustomEditing = true;
                    statusLine = "打一個新勢力名字，例如：鯨魚幫。";
                    rebuildWidgets();
                }).bounds(x + (customIdx % 2) * (colW + 6), y + (customIdx / 2) * (h + g),
                        colW, h).build());
        y += 4 * (h + g) - g + g;
        if (factionCustomEditing) {
            factionBox = new EditBox(font, x, y, w - 116, h, Component.literal("自訂勢力名"));
            factionBox.setMaxLength(16);
            factionBox.setHint(Component.literal("新勢力名字（最多 16 字）"));
            factionBox.setValue(customFactionDraft);
            addRenderableWidget(factionBox);
            addRenderableWidget(UiButton.of(Component.literal("用這個勢力"), b -> {
                        saveBoxes();
                        if (applyCustomFactionDraft()) {
                            factionPage = false;
                            factionCustomEditing = false;
                        }
                        rebuildWidgets();
                    }).bounds(x + w - 110, y, 110, h).build());
            setInitialFocus(factionBox);
            y += h + g;
        }
        addRenderableWidget(UiButton.of(Component.literal("← 回進階設定（不改勢力）"), b -> {
                    saveBoxes();
                    factionCustomEditing = false;
                    factionPage = false;
                    rebuildWidgets();
                }).bounds(x, y, w, h).build());
    }

    /** 把自訂勢力草稿套用為目前選擇；空白回 false 並提示（不動原本選擇）。 */
    private boolean applyCustomFactionDraft() {
        String clean = customFactionDraft == null ? ""
                : customFactionDraft.strip().replace("|", "").strip();
        if (clean.isBlank()) {
            statusLine = "勢力名字不能空，先打一個名字，或選上面的現成勢力。";
            return false;
        }
        customFaction = true;
        customFactionName = clean;
        customFactionDraft = clean;
        statusLine = "勢力選好了：" + clean + "（自訂）。";
        return true;
    }

    private void initAdvanced() {
        int x = layX, w = layContentW, h = layH, g = layGap;
        int y = layContentY;
        label1 = "特質（最多 4 個，每個都會影響他的行為）"; label1Y = y; y += 11;
        List<Traits.Trait> all = new ArrayList<>(Traits.ALL.values());
        int colW = (w - 18) / 4;
        for (int i = 0; i < all.size(); i++) {
            Traits.Trait t = all.get(i);
            int bx = x + (i % 4) * (colW + 6);
            int by = y + (i / 4) * (h + g);
            addRenderableWidget(UiButton.of(traitLabel(t), b -> {
                        if (selectedTraits.contains(t.id())) {
                            selectedTraits.remove(t.id());
                        } else if (selectedTraits.contains(t.opposite())) {
                            statusLine = "「" + t.name() + "」和已選的「"
                                    + Traits.ALL.get(t.opposite()).name() + "」互相矛盾，先取消那個。";
                        } else if (selectedTraits.size() >= 4) {
                            statusLine = "特質最多選 4 個，太多就沒個性了。";
                        } else {
                            selectedTraits.add(t.id());
                            statusLine = "";
                        }
                        rebuildWidgets();
                    }).bounds(bx, by, colW, h).build());
        }
        y += 4 * (h + g) - g + g;
        addRenderableWidget(new AbstractSliderButton(x, y, w, h,
                patienceLabel(), (patience - 20) / 80.0) {
            @Override protected void updateMessage() { setMessage(patienceLabel()); }
            @Override protected void applyValue() {
                patience = 20 + (int) Math.round(this.value * 80);
            }
        });
        y += h + g;
        label2 = "秘密（好感夠高他才會說）"; label2Y = y; y += 11;
        secretBox = new EditBox(font, x, y, w, h, Component.literal("秘密"));
        secretBox.setMaxLength(60);
        secretBox.setHint(Component.literal("他不想說的事（可留空），例如：為什麼離開王都"));
        secretBox.setValue(secretTopic);
        addRenderableWidget(secretBox);
        y += h + g;
        addRenderableWidget(UiButton.of(worldLabel(), b -> {
                    int now = 0;
                    for (int i = 0; i < worldRows.size(); i++) if (worldRows.get(i)[0].equals(worldId)) now = i;
                    worldId = worldRows.get((now + 1) % worldRows.size())[0];
                    b.setMessage(worldLabel());
                }).tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                        "他活在哪個世界：聊天時會照這個世界的背景說話"))).bounds(x, y, w, h).build());
        y += h + g;
        int half = (w - 6) / 2;
        // 勢力：點開列表選（既有 7 個＋自訂輸入），不再循環點
        addRenderableWidget(UiButton.of(factionLabel(), b -> {
                    saveBoxes(); factionPage = true; rebuildWidgets();
                }).bounds(x, y, half, h).build());
        addRenderableWidget(UiButton.of(Component.literal("← 回人卡"), b -> {
                    saveBoxes(); advancedPage = false; rebuildWidgets();
                }).bounds(x + half + 6, y, w - half - 6, h).build());
    }

    private Component skinLabel() {
        return Component.literal("外觀：" + (localSkin.isEmpty() ? SKIN_NAMES[skinId] : localSkin) + (slimSkin ? "・細手臂" : "・粗手臂") + " ▼");
    }

    private Component professionLabel() {
        return Component.literal("工作範本：" + professions.get(professionIdx)[1] + " ▼");
    }

    private Component factionLabel() {
        String shown = customFaction && !customFactionName.isBlank()
                ? customFactionName : Factions.name(FACTION_IDS[factionIdx]);
        return Component.literal("勢力：" + shown + " ▼");
    }

    private Component traitLabel(Traits.Trait t) {
        return Component.literal((selectedTraits.contains(t.id()) ? "✔ " : "") + t.name());
    }

    private Component patienceLabel() {
        String desc = patience < 40 ? "脾氣急" : patience < 70 ? "普通" : "很有耐心";
        return Component.literal("耐心：" + patience + "（" + desc + "，拖動調整）");
    }

    private void askAi() {
        saveBoxes();
        if (name.isBlank() && persona.isBlank()) {
            statusLine = "先寫一點東西：至少填名字，或寫一句他是怎樣的人。";
            return;
        }
        backupPersona = persona;
        backupTopic = secretTopic;
        backupEvade = secretEvade;
        aiWaiting = true;
        aiWaitTicks = 0;
        statusLine = "AI 正在幫你完善，幾秒就好…";
        JsonObject draft = new JsonObject();
        draft.addProperty("name", name);
        draft.addProperty("profession", professions.get(professionIdx)[1]);
        draft.addProperty("persona", persona);
        draft.addProperty("secretTopic", secretTopic);
        PacketDistributor.sendToServer(
                new com.example.mynpc.platform.network.PersonaPayloads.Request(draft.toString()));
        rebuildWidgets();
    }

    /** Server 回填（畫面已關會被 handler 丟棄）。 */
    public void applyRefined(String resultJson, boolean ok) {
        aiWaiting = false;
        try {
            JsonObject o = JsonParser.parseString(resultJson).getAsJsonObject();
            if (!ok) {
                statusLine = o.has("error") ? o.get("error").getAsString() : "AI 完善失敗，再試一次。";
                backupPersona = null;
            } else {
                if (o.has("persona")) persona = o.get("persona").getAsString();
                if (o.has("secretTopic")) secretTopic = o.get("secretTopic").getAsString();
                if (o.has("secretEvade")) secretEvade = o.get("secretEvade").getAsString();
                if (o.has("suggestedPatience")) {
                    patience = Math.max(20, Math.min(100, o.get("suggestedPatience").getAsInt()));
                }
                if (o.has("traits") && o.get("traits").isJsonArray()) {
                    selectedTraits.clear();
                    for (var el : o.getAsJsonArray("traits")) {
                        if (el.isJsonPrimitive()) selectedTraits.add(el.getAsString());
                    }
                }
                statusLine = "AI 完善好了，看一下，不喜歡按「還原我的原稿」。";
            }
        } catch (Exception e) {
            statusLine = "AI 回的格式怪怪的，再按一次。你的草稿還在。";
            backupPersona = null;
        }
        // font 未就緒（init 前）只存資料，init() 會依欄位建 widget（同 GodScreen P0）
        if (font != null) {
            suppressNextSaveBoxes = true; // 舊 personaBox 是完善前文字，不可覆寫 AI 結果
            rebuildWidgets();
        }
    }

    private String extraJson() {
        JsonObject o = new JsonObject();
        o.addProperty("professionId", professions.get(professionIdx)[0]);
        o.addProperty("skinModel", slimSkin ? "slim" : "classic");
        o.addProperty("localSkin", localSkin);
        JsonArray arr = new JsonArray();
        selectedTraits.forEach(arr::add);
        o.add("traits", arr);
        o.addProperty("patience", patience);
        if (!worldId.equals(initialWorldId)) o.addProperty("worldId", worldId);
        o.addProperty("secretTopic", secretTopic);
        o.addProperty("secretEvade", secretEvade);
        // 自訂勢力沿用既有 factionId 字串欄位，custom: 前綴與既有 id 區隔
        o.addProperty("weaknesses", String.join(",", selectedWeaknesses));
        o.addProperty("factionId", customFaction && !customFactionName.isBlank()
                ? "custom:" + customFactionName : FACTION_IDS[factionIdx]);
        if (modulesTouched) o.addProperty("behaviorModules", String.join(",", selectedModules));
        else if (modulesWereManual) o.addProperty("behaviorModules", "PROFESSION"); // 按了改回自動推導
        // 行為/作息/交易：碰過才送。沒碰就不送，伺服器才不會把庫存、貨幣、家的位置重設
        if (!selectedBehavior.equals(initialBehavior))
            o.addProperty("behavior", selectedBehavior.isBlank() ? "PROFESSION" : selectedBehavior);
        if (scheduleTouched) {
            JsonObject sc = new JsonObject();
            sc.addProperty("preset", schedulePreset);
            sc.addProperty("workStart", workStartHour);
            sc.addProperty("workEnd", workEndHour);
            sc.addProperty("sleepStart", sleepStartHour);
            o.add("schedule", sc);
        }
        if (tradeTouched) {
            JsonObject tr = new JsonObject();
            tr.addProperty("preset", tradePreset);
            JsonArray custom = new JsonArray();
            for (String item : selectedTradeItems) {
                if (handheldPicked && item.equals(handheldPickedId)) continue;
                JsonObject c = new JsonObject();
                c.addProperty("sell", item);
                c.addProperty("price", tradePrice);
                c.addProperty("count", tradeCount);
                custom.add(c);
            }
            tr.add("custom", custom);
            if (handheldPicked) {
                // 只送旗標＋價格數量，不送 id：Server 自己讀主手，防偽造
                JsonObject hh = new JsonObject();
                hh.addProperty("price", tradePrice);
                hh.addProperty("count", tradeCount);
                tr.add("handheld", hh);
            }
            o.add("trades", tr);
        }
        // 1.15 互動多選＋血量永遠送目前有效值（沒碰過=職業預設，Server 照單套）
        boolean[] eff = effectiveInteractions();
        JsonObject inter = new JsonObject();
        inter.addProperty("trade", eff[0]);
        inter.addProperty("hire", eff[1]);
        inter.addProperty("quest", eff[2]);
        inter.addProperty("revive", eff[3]);
        o.add("interactions", inter);
        o.addProperty("maxHealth", maxHealth);
        JsonObject rel = new JsonObject(); // 只送改過的人
        for (RelationRow r : relationRows) if (!r.kind.equals(r.original)) rel.addProperty(r.uuid, r.kind);
        if (rel.size() > 0) o.add("relations", rel);
        return o.toString();
    }

    private void confirm() {
        saveBoxes();
        // 在勢力頁打了自訂名就直接按創建：先套用草稿，不要默默丟掉
        if (factionPage && factionCustomEditing
                && customFactionDraft != null && !customFactionDraft.isBlank()) {
            applyCustomFactionDraft();
        }
        if (name.isBlank()) {
            statusLine = "名字不能空，先幫他取個名字。";
            advancedPage = false; professionPage = false;
            skinPage = false; factionPage = false; factionCustomEditing = false; behaviorPage = false;
            schedulePage = false; tradePage = false; interactionPage = false; equipmentPage = false;
            relationPage = false; relationTarget = null;
            rebuildWidgets();
            return;
        }
        if (editUuid == null) {
            PacketDistributor.sendToServer(new CreateNpcPayload(name.strip(), persona.strip(),
                    skinId, extraJson()));
        } else {
            PacketDistributor.sendToServer(new com.example.mynpc.platform.network.EditNpcPayload(
                    editUuid, name.strip(), persona.strip(), skinId, extraJson()));
        }
        onClose();
    }

    private void updateConfirmState() {
        if (confirmButton != null) {
            String current = nameBox != null ? nameBox.getValue() : name;
            confirmButton.active = !current.isBlank();
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) { // Esc 退一層：子頁回基本/進階，基本頁才關閉
            if (factionPage && factionCustomEditing) {
                saveBoxes(); factionCustomEditing = false; rebuildWidgets(); return true;
            }
            if (factionPage) {
                saveBoxes(); factionPage = false; rebuildWidgets(); return true;
            }
            if (relationPage && relationTarget != null) {
                relationTarget = null; rebuildWidgets(); return true;
            }
            if (skinPage || professionPage || behaviorPage || schedulePage || tradePage
                    || interactionPage || equipmentPage || relationPage || advancedPage) {
                saveBoxes();
                skinPage = professionPage = behaviorPage = schedulePage = tradePage
                        = interactionPage = equipmentPage = relationPage = advancedPage = false;
                rebuildWidgets(); return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void tick() {
        super.tick();
        updateConfirmState();
        if (aiWaiting && ++aiWaitTicks > 20 * 40) {
            aiWaiting = false;
            statusLine = "等太久了，AI 可能忙。你的草稿還在，再按一次試試。";
            rebuildWidgets();
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.renderBackground(g, mouseX, mouseY, pt);
        int panelW = Math.min(360, Math.max(160, this.width - 16)); // 與 computeLayout 同公式
        UiComponents.panel(g, this.width / 2 - panelW / 2, layPanelTop, panelW, layPanelBottom - layPanelTop, 0);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        computeLayout();
        int cx = this.width / 2;
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, skinPage ? localSkinPage ? "我的皮膚" : "選外觀" : professionPage ? "選職業"
                : factionPage ? "選勢力" : behaviorPage ? "行為模塊"
                : schedulePage ? "作息" : tradePage ? "交易" : interactionPage ? "互動與血量"
                : equipmentPage ? "裝備" : relationPage ? "他認識誰" : advancedPage ? "進階設定" : title.getString(),
                cx, layTitleY, 0xFFFFFF);
        if (!label1.isBlank() && label1Y - scrollOffset >= layContentY - 2
                && label1Y - scrollOffset + 9 <= layViewportBottom + 2)
            g.drawString(font, font.plainSubstrByWidth(label1, layContentW),
                    layX, label1Y - scrollOffset, 0xA0A0A0);
        if (!label2.isBlank() && label2Y - scrollOffset >= layContentY - 2
                && label2Y - scrollOffset + 9 <= layViewportBottom + 2)
            g.drawString(font, font.plainSubstrByWidth(label2, layContentW),
                    layX, label2Y - scrollOffset, 0xA0A0A0);
        if (!label3.isBlank() && label3Y - scrollOffset >= layContentY - 2
                && label3Y - scrollOffset + 9 <= layViewportBottom + 2)
            g.drawString(font, font.plainSubstrByWidth(label3, layContentW),
                    layX, label3Y - scrollOffset, 0xA0A0A0);
        if (layMaxScroll > 0) { // 捲軸＋提示，小視窗也找得到下面的設定
            int trackX = layX + layContentW + 4;
            int trackH = layViewportBottom - layContentY;
            int thumbH = Math.max(14, trackH * trackH / Math.max(1, contentHeight()));
            int thumbY = layContentY + (trackH - thumbH) * scrollOffset / layMaxScroll;
            g.fill(trackX, layContentY, trackX + 3, layViewportBottom, 0x40FFFFFF);
            g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, 0xC0FFD75E);
            String hint = "↕ 滾輪捲動";
            g.drawString(font, hint, layX + layContentW - font.width(hint), layTitleY, 0xFFD75E);
        }
        if (!statusLine.isBlank()) {
            // 狀態行最多兩行、寬度夾在面板內，不壓到底部按鈕
            String rest = statusLine;
            int y = layStatusY;
            for (int i = 0; i < 2 && !rest.isEmpty(); i++) {
                String part = font.plainSubstrByWidth(rest, layContentW);
                if (part.isEmpty()) part = rest.substring(0, 1);
                rest = rest.substring(part.length());
                if (i == 1 && !rest.isEmpty()) part = part + "…";
                g.drawCenteredString(font, part, cx, y, 0xFFD75E);
                y += 11;
            }
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
