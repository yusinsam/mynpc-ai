package com.example.mynpc.platform.client;

import com.example.mynpc.core.MemberRowLayout;
import com.example.mynpc.core.PlaceModel;
import com.example.mynpc.core.RoleArchetype;
import com.example.mynpc.core.TradeCsvPolicy;
import com.example.mynpc.platform.network.PlacePayloads;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

/** Slice 1 認領建築＋四張積木空白精靈（beta，真人 GUI 未驗）。
 * 流程：掃描勾槽位套用 -> 精靈4步（身分/積木/細項/生成）。空白優先，預設折疊為參考。 */
public class PlaceScreen extends Screen {
    private int minX, minY, minZ, maxX, maxY, maxZ;
    private boolean manageMode = false, confirmDelete = false, liveAtWork = false;
    private PlaceModel.SleepMode bindSleep = PlaceModel.SleepMode.HOME;
    private int bindHomeIdx = 0;
    // alpha1.8 共用下拉/捲動元件（全不透明、向上翻轉、Esc 先關、點外吃掉）
    private final UiComponents.Dropdown dropdown = new UiComponents.Dropdown();
    private final UiComponents.ScrollList memberScroll = new UiComponents.ScrollList();
    private final UiComponents.ScrollList posScroll = new UiComponents.ScrollList();
    // 成員表/自訂職位清單幾何（render 畫捲軸、mouseScrolled 判範圍共用）
    private int memberListX, memberListY, memberListW, memberListH, memberTotal, memberVis;
    private int posListX, posListY, posListW, posListH, posTotal, posVis;
    private String renameDraft = "", renameDraftPlaceId = null;
    private int createReturnStep = 5; // 做新居民 Esc/上一步回哪（5 店面存好 / 8 管理頁）
    private int lastStep = -1;
    private int lastW = -1, lastH = -1;
    private boolean bindPrefillPending = false;
    // alpha1.15.1 成員列左側自繪三行（Button 不換行，長字置中會被切掉）
    private record MemberRow(int x, int y, int w, int h, String l1, String l2, String l3, boolean broken) {}
    private final List<MemberRow> memberRows = new ArrayList<>();
    private final List<JsonObject> memberRowData = new ArrayList<>();
    private final com.example.mynpc.core.DutyTabs duties = new com.example.mynpc.core.DutyTabs();
    private String dutyName = "";
    private int dutyRefresh = 0;
    private record TextLine(net.minecraft.util.FormattedCharSequence text, int x, int y, int color) {}
    private final List<TextLine> dutyLines = new ArrayList<>();
    private int step = 0; // 0認領 1身分 2積木 3細項 4生成
    private String status = "正在找床、櫃台、工作台…";
    private String overlapId = "", overlapName = ""; // 圈到的範圍碰到哪間已存的店
    private boolean updateOverlap = false;
    private String placeId = "", placeName = "我的建築";
    private boolean placeHasCounter = false;
    private final List<JsonObject> candidates = new ArrayList<>();
    private final List<Boolean> checked = new ArrayList<>();
    private int scroll = 0;
    private EditBox nameBox, personaBox, tradeCsvBox, currencyBox, priceBox;
    private String tradeCsv = "", currency = RoleArchetype.DEFAULT_CURRENCY, appendPrice = "1";
    private String npcName = "", persona = "";
    private int skinId = 0;
    private final EnumSet<RoleArchetype.Card> cards = EnumSet.of(RoleArchetype.Card.COUNTER,
            RoleArchetype.Card.NIGHT_REST);
    private RoleArchetype.DangerMode danger = RoleArchetype.DangerMode.FLEE;
    private boolean freeAi = true;
    private boolean showPresets = false;
    private final List<RoleArchetype.Archetype> archetypes = new ArrayList<>(); // Server 上存過的居民範本
    // 綁定已有 NPC（step 6）：選人＋選店＋選分工
    private final List<JsonObject> bindPlaces = new ArrayList<>();
    private final List<JsonObject> bindNpcs = new ArrayList<>();
    private int bindNpcIdx = 0, bindPlaceIdx = 0;
    private PlaceModel.Role bindRole = PlaceModel.Role.CLERK;
    private String bindCustomRole = "";
    private EditBox customRoleBox;
    private int bindRoleIdx = 1; // 0-3 預設職位，4+ 自訂職位
    private boolean bindPlaceLocked = false; // 從店面管理進派人頁：店家鎖定不重選
    private String newPosName = "";
    private PlaceModel.Duty newPosDuty = PlaceModel.Duty.WORK;
    private EditBox posNameBox;
    private String selectedPosName = "";
    /** 某店的自訂職位清單（server bindableJson 帶來的）。 */
    private List<JsonObject> positionsOf(JsonObject pl) {
        List<JsonObject> out = new ArrayList<>();
        if (pl != null && pl.has("positions"))
            pl.getAsJsonArray("positions").forEach(e -> out.add(e.getAsJsonObject()));
        return out;
    }
    private JsonObject currentBindPlace() {
        return bindPlaces.isEmpty() ? null
                : bindPlaces.get(Math.min(bindPlaceIdx, bindPlaces.size() - 1));
    }
    private String spawnToken = java.util.UUID.randomUUID().toString();
    private boolean spawnSent = false;
    private long spawnSentAt = 0;

    public PlaceScreen(PlacePayloads.Open o) {
        super(Component.translatable("screen.mynpc.place.title"));
        minX = o.minX(); minY = o.minY(); minZ = o.minZ();
        maxX = o.maxX(); maxY = o.maxY(); maxZ = o.maxZ();
    }
    /** alpha1.3「我的場所」：已儲存列表直接開管理，不用重圈建築。 */
    public PlaceScreen(String bindableJson) {
        super(Component.translatable("screen.mynpc.place.title"));
        manageMode = true; step = 7;
        status = "點一間店就能派人、改名或刪除，不用重圈";
        parseBindable(bindableJson);
    }
    /** alpha1.8 點站位完成後 Server 快照自動回原場所頁（成員表）。 */
    public static PlaceScreen openPlace(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            PlaceScreen screen = new PlaceScreen(o.get("snapshot").toString());
            String pid = o.has("placeId") ? o.get("placeId").getAsString() : "";
            for (int i = 0; i < screen.bindPlaces.size(); i++)
                if (screen.bindPlaces.get(i).get("id").getAsString().equals(pid)) {
                    screen.bindPlaceIdx = i;
                    screen.selectPlace(screen.bindPlaces.get(i));
                    break;
                }
            screen.step = 8;
            screen.status = o.has("status") ? o.get("status").getAsString() : "站位已更新";
            return screen;
        } catch (Exception e) {
            return new PlaceScreen("{}");
        }
    }
    private void parseBindable(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            bindPlaces.clear(); bindNpcs.clear();
            if (o.has("places")) o.getAsJsonArray("places").forEach(e -> bindPlaces.add(e.getAsJsonObject()));
            if (o.has("npcs")) o.getAsJsonArray("npcs").forEach(e -> bindNpcs.add(e.getAsJsonObject()));
            for (int i = 0; i < bindPlaces.size(); i++)
                if (bindPlaces.get(i).get("id").getAsString().equals(placeId)) bindPlaceIdx = i;
            bindNpcIdx = Math.min(bindNpcIdx, Math.max(0, bindNpcs.size() - 1));
        } catch (Exception ignored) { }
    }
    private void selectPlace(JsonObject pl) {
        placeId = pl.get("id").getAsString();
        placeName = pl.get("name").getAsString();
        placeHasCounter = pl.has("hasCounter") && pl.get("hasCounter").getAsBoolean();
        if (pl.has("minX")) {
            minX = pl.get("minX").getAsInt(); minY = pl.get("minY").getAsInt();
            minZ = pl.get("minZ").getAsInt(); maxX = pl.get("maxX").getAsInt();
            maxY = pl.get("maxY").getAsInt(); maxZ = pl.get("maxZ").getAsInt();
        }
        confirmDelete = false;
    }
    private int pw() { return Math.min(430, width - 16); }
    private int rowH() {
        // step2 矮視窗（Scale4）壓縮列高，內容不壓到底部摘要/警告/按鈕區
        if (step == 2 && height < 340) return 14;
        return height >= 340 ? 20 : height >= 240 ? 17 : 14;
    }
    private int visibleRows() { return Math.max(3, Math.min(10, (height - 182) / (rowH() + 2))); }

    @Override protected void init() {
        if (step != lastStep) { dropdown.close(); lastStep = step; } // 換步關下拉，不殘留
        if (width != lastW || height != lastH) { // resize 後下拉座標失效，關掉重開
            dropdown.close(); lastW = width; lastH = height;
        }
        clearWidgets();
        memberRows.clear(); memberRowData.clear(); dutyLines.clear();
        int cx = width / 2, x = cx - pw() / 2 + 10, w = pw() - 20, y = 34;
        if (step == 0) {
            nameBox = new EditBox(font, x, y, w - 110, rowH(), Component.literal("場所名字"));
            nameBox.setValue(placeName); nameBox.setMaxLength(32);
            nameBox.setResponder(v -> placeName = v); // 即時存，init 重建不洗掉
            addRenderableWidget(nameBox);
            addRenderableWidget(UiButton.of(Component.translatable("screen.mynpc.place.scan"), b -> {
                placeName = nameBox.getValue();
                send("scan", boundsJson());
                status = "掃描中…";
            }).bounds(x + w - 104, y, 104, rowH()).build());
            y += rowH() + 6;
            // 手動槽位：站在想要的位置按，空建築（掃不到家具）也能綁櫃台/崗位
            addRenderableWidget(UiButton.of(Component.literal("我站的位置就是櫃台"),
                    b -> addManualCandidate("COUNTER", "手動櫃台（我站的位置）"))
                    .bounds(x, y, w / 2 - 4, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("我站的位置就是崗位"),
                    b -> addManualCandidate("POST", "手動崗位（我站的位置）"))
                    .bounds(x + w / 2, y, w / 2, rowH()).build());
            y += rowH() + 6;
            if (!overlapId.isEmpty()) {
                addRenderableWidget(UiButton.of(Component.literal(font.plainSubstrByWidth((updateOverlap ? "☑ " : "☐ ")
                        + "更新已存的「" + overlapName + "」（人和站位留著；不勾＝另外存一間）", w - 8)), b -> {
                    updateOverlap = !updateOverlap;
                    if (updateOverlap) placeName = overlapName;
                    init();
                }).bounds(x, y, w, rowH()).kind(updateOverlap ? UiButton.Kind.SELECTED : null).build());
                y += rowH() + 6;
            }
            int vis = Math.max(2, visibleRows() - (overlapId.isEmpty() ? 0 : 1));
            for (int i = scroll; i < Math.min(candidates.size(), scroll + vis); i++) {
                final int idx = i;
                JsonObject c = candidates.get(i);
                String label = (checked.get(i) ? "☑ " : "☐ ") + slotLabel(c.get("type").getAsString())
                        + "：" + c.get("label").getAsString() + "（" + slotExplain(c.get("type").getAsString()) + "）";
                addRenderableWidget(UiButton.of(Component.literal(label), b -> {
                    checked.set(idx, !checked.get(idx)); init();
                }).bounds(x, y, w, rowH()).build());
                y += rowH() + 2;
            }
            addRenderableWidget(UiButton.of(Component.translatable("screen.mynpc.place.apply"), b -> {
                placeName = nameBox.getValue();
                JsonObject o = boundsJson();
                o.addProperty("name", placeName);
                if (updateOverlap) o.addProperty("id", overlapId);
                JsonArray slots = new JsonArray();
                for (int i = 0; i < candidates.size(); i++) if (checked.get(i)) slots.add(candidates.get(i));
                // POST 手動：沒勾任何槽位也能認領空建築
                o.add("slots", slots);
                send("apply_place", o);
                status = "認領中…";
            }).bounds(x, height - 52, w - 110, rowH()).kind(UiButton.Kind.PRIMARY).build());
            addRenderableWidget(UiButton.of(Component.literal("← 回去調範圍"), b -> onClose())
                    .bounds(x + w - 104, height - 52, 104, rowH()).build());
        } else if (step == 1) {
            String[] skeletons = {"普通居民", "店主（賣東西）", "工匠（做事）"};
            for (int i = 0; i < skeletons.length; i++) {
                final int idx = i;
                addRenderableWidget(UiButton.of(Component.literal(skeletons[i]), b -> {
                    cards.clear();
                    if (idx == 1) cards.addAll(EnumSet.of(RoleArchetype.Card.COUNTER));
                    if (idx == 2) cards.addAll(EnumSet.of(RoleArchetype.Card.WORK_SPOT));
                    status = "選好了，下面取名字、寫一句他是誰";
                }).bounds(x + i * (w / 3), y, w / 3 - 4, rowH()).build());
            }
            y += rowH() + 6;
            nameBox = new EditBox(font, x, y, w, rowH(), Component.literal("居民名字"));
            nameBox.setValue(npcName); nameBox.setMaxLength(32); nameBox.setHint(Component.literal("他的名字，例：阿明（必填）"));
            nameBox.setResponder(v -> npcName = v);
            addRenderableWidget(nameBox); y += rowH() + 6;
            personaBox = new EditBox(font, x, y, w, rowH(), Component.literal("一句人設"));
            personaBox.setValue(persona); personaBox.setMaxLength(200);
            personaBox.setHint(Component.literal("一句話介紹他，例：賣麵包的老闆，講話很直（可空白）"));
            personaBox.setResponder(v -> persona = v);
            addRenderableWidget(personaBox); y += rowH() + 6;
            List<String> skinOpts = new ArrayList<>();
            for (int i = 1; i <= 31; i++) skinOpts.add("長相第 " + i + " 種");
            addDropdown("skin", x, y, w / 2 - 4, "長相第 " + (skinId + 1) + " 種",
                    skinOpts, skinId, i -> { skinId = i; saveIdentity(); });
            addRenderableWidget(UiButton.of(Component.literal(showPresets ? "收起範例說明" : "看看範例（不用也可以）"), b -> {
                showPresets = !showPresets; saveIdentity(); init();
                if (showPresets) send("list_archetypes", new JsonObject());
            }).bounds(x + w / 2, y, w / 2, rowH()).build());
            if (showPresets && !archetypes.isEmpty()) {
                y += rowH() + 6;
                addDropdown("archetype", x, y, w, "照著做一個：選一位",
                        archetypes.stream().map(a -> font.plainSubstrByWidth(RoleArchetype.summary(a), w - 24)).toList(), -1,
                        i -> useArchetype(archetypes.get(i)));
            }
            navButtons(x, w, () -> { saveIdentity(); if (npcName.isBlank()) { status = "還沒取名字，先在上面打他的名字"; return false; } return true; });
        } else if (step == 2) {
            for (RoleArchetype.Card c : RoleArchetype.Card.values()) {
                addRenderableWidget(UiButton.of(Component.literal(
                        (cards.contains(c) ? "☑ " : "☐ ") + RoleArchetype.cardLabel(c) + " — " + RoleArchetype.cardDescription(c)), b -> {
                    if (!cards.remove(c)) cards.add(c);
                    init();
                }).bounds(x, y, w, rowH()).build());
                y += rowH() + 4;
            }
            if (cards.contains(RoleArchetype.Card.DANGER)) {
                addDropdown("danger", x, y, w,
                        "有危險時：" + RoleArchetype.dangerDescription(danger),
                        Arrays.stream(RoleArchetype.DangerMode.values())
                                .map(RoleArchetype::dangerDescription).toList(),
                        danger.ordinal(),
                        i -> danger = RoleArchetype.DangerMode.values()[i]);
                y += rowH() + 4;
            }
            addRenderableWidget(UiButton.of(Component.literal(
                    (freeAi ? "☑ " : "☐ ") + "可以跟他自由聊天（沒填 AI 金鑰就用簡單回話）"), b -> {
                freeAi = !freeAi; init();
            }).bounds(x, y, w, rowH()).build());
            y += rowH() + 4;
            addRenderableWidget(UiButton.of(Component.literal(
                    (liveAtWork ? "☑ 住店裡（睡商店的床）" : "☐ 住店裡（睡覺地點獨立選：不勾預設回自己家睡）")), b -> {
                liveAtWork = !liveAtWork; init();
            }).bounds(x, y, w, rowH()).build());
            navButtons(x, w, () -> true);
        } else if (step == 3) {
            if (cards.contains(RoleArchetype.Card.COUNTER)) {
                if (tradeCsv.isBlank()) tradeCsv = heldItemId() + ":1:1";
                // 多筆交易 CSV：namespace:item:價格:數量，逗號分隔（TradeCsvPolicy 格式）
                tradeCsvBox = new EditBox(font, x, y, w, rowH(), Component.literal("賣什麼：一行寫完，例 麵包賣1顆綠寶石"));
                tradeCsvBox.setValue(tradeCsv); tradeCsvBox.setMaxLength(512);
                tradeCsvBox.setHint(Component.literal("例：minecraft:bread:1:1 是麵包1個賣1顆綠寶石"));
                tradeCsvBox.setResponder(s -> tradeCsv = s);
                addRenderableWidget(tradeCsvBox);
                y += rowH() + 6;
                currencyBox = new EditBox(font, x, y, w - 190, rowH(), Component.literal("收什麼錢"));
                currencyBox.setValue(currency); currencyBox.setMaxLength(80);
                currencyBox.setHint(Component.literal("收什麼錢，預設綠寶石 minecraft:emerald"));
                currencyBox.setResponder(s -> currency = s);
                addRenderableWidget(currencyBox);
                priceBox = new EditBox(font, x + w - 184, y, 54, rowH(), Component.literal("賣幾顆"));
                priceBox.setValue(appendPrice);
                priceBox.setResponder(s -> appendPrice = s);
                addRenderableWidget(priceBox);
                // 手持加入：把手持物品以目前價格 append 進 CSV，不覆蓋既有筆數
                addRenderableWidget(UiButton.of(Component.literal("把手上的東西加進來賣"), b -> {
                    String held = heldItemIdOrNull();
                    if (held == null) { status = "手上沒拿東西：先拿著想賣的東西，再按這顆"; init(); return; }
                    int price = 1;
                    try { price = Math.max(1, Math.min(64,
                            Integer.parseInt(priceBox.getValue().strip()))); }
                    catch (Exception ignored) { }
                    String entry = held + ":" + price + ":1";
                    String cur = tradeCsvBox.getValue().strip();
                    tradeCsv = cur.isEmpty() ? entry
                            : cur.endsWith(",") ? cur + entry : cur + "," + entry;
                    status = "加好了，現在會賣：" + entry;
                    init();
                }).bounds(x + w - 124, y, 124, rowH()).build());
                y += rowH() + 8;
            }
            if (cards.isEmpty()) status = "什麼都沒勾也可以，他就是個普通居民，之後再改";
            navButtons(x, w, this::validateTrades);
        } else if (step == 7) {
            // 我的場所列表：名稱＋綁定人數，點選直接管理
            if (bindPlaces.isEmpty())
                status = "還沒有店面。按 N 拿「認領魔杖」，對著房子按兩次右鍵就能存一間";
            int vis = visibleRows() + 2;
            for (int i = scroll; i < Math.min(bindPlaces.size(), scroll + vis); i++) {
                JsonObject pl = bindPlaces.get(i);
                final int idx = i;
                addRenderableWidget(UiButton.of(Component.literal(
                        "🏪 " + pl.get("name").getAsString() + "（已有 "
                        + pl.get("residents").getAsInt() + " 人）點我管理"), b -> {
                    bindPlaceIdx = idx; selectPlace(bindPlaces.get(idx));
                    step = 8; status = bindPlaces.get(idx).get("residents").getAsInt() == 0
                            ? "這間店還沒人，下一步：1 派人或做新居民 2 點站位 3 派人時選晚上睡哪"
                            : "管理「" + placeName + "」：1 派人或做新居民 2 點站位 3 晚上睡哪在派人頁選";
                    init();
                }).bounds(x, y, w, rowH()).build());
                y += rowH() + 2;
            }
            addRenderableWidget(UiButton.of(Component.literal("關閉"), b -> onClose())
                    .bounds(x + w - 104, height - 52, 104, rowH()).build());
        } else if (step == 10) {
            initDuties(x, y, w);
        } else if (step == 8) {
            // alpha1.8 場所單頁成員表：範圍→派人與站位→儲存，一人一列
            if (!placeId.equals(renameDraftPlaceId)) {
                renameDraft = placeName; renameDraftPlaceId = placeId;
            }
            nameBox = new EditBox(font, x, y, w - 110, rowH(), Component.literal("場所名字"));
            nameBox.setValue(renameDraft); nameBox.setMaxLength(32);
            nameBox.setResponder(v -> renameDraft = v); // 草稿即時存，init 不洗掉
            addRenderableWidget(nameBox);
            addRenderableWidget(UiButton.of(Component.literal("改名"), b -> {
                JsonObject o = new JsonObject();
                o.addProperty("placeId", placeId);
                o.addProperty("name", renameDraft.strip());
                send("rename_place", o); status = "改名中…";
            }).bounds(x + w - 104, y, 104, rowH()).build());
            y += rowH() + 4;
            int actionW = (w - 8) / 3;
            addRenderableWidget(UiButton.of(Component.literal("派已有的人"), b -> {
                step = 6; bindPlaceLocked = true; bindPrefillPending = true;
                for (int i = 0; i < bindPlaces.size(); i++)
                    if (bindPlaces.get(i).get("id").getAsString().equals(placeId)) bindPlaceIdx = i;
                status = "場所已鎖定「" + placeName + "」，只選人與職位";
                send("list_bindable", new JsonObject()); init();
            }).bounds(x, y, actionW, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("做新居民"), b -> {
                step = 1; createReturnStep = 8; status = "先寫他是誰"; init();
            }).bounds(x + actionW + 4, y, actionW, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("自訂職位"), b -> {
                step = 9; status = "填職位名稱、選他做什麼，成員表與派人下拉同步"; init();
            }).bounds(x + 2 * (actionW + 4), y, w - 2 * (actionW + 4), rowH()).build());
            y += rowH() + 6;
            JsonObject current = currentBindPlace();
            List<JsonObject> members = new ArrayList<>();
            if (current != null && current.has("members"))
                current.getAsJsonArray("members").forEach(e -> members.add(e.getAsJsonObject()));
            memberVis = Math.max(1, Math.min(5, (height - y - 132) / (rowH() * 2 + 4)));
            memberScroll.clamp(members.size(), memberVis);
            memberListX = x; memberListY = y; memberListW = w;
            memberListH = memberVis * (rowH() * 2 + 4); memberTotal = members.size();
            if (members.isEmpty()) {
                addRenderableWidget(UiButton.of(Component.literal(
                        "還沒人：按上面「派已有的人」或「做新居民」，再點他的站位"), b -> { })
                        .bounds(x, y, w, rowH()).build());
                y += rowH() + 4;
            }
            for (int i = memberScroll.offset;
                    i < Math.min(members.size(), memberScroll.offset + memberVis); i++) {
                JsonObject m = members.get(i);
                String title = m.has("jobTitle") ? m.get("jobTitle").getAsString() : "";
                String line = m.get("name").getAsString()
                        + (title.isBlank() ? "" : "・" + title)
                        + "｜優先" + (m.has("priority") ? m.get("priority").getAsInt() : 0);
                String line2 = (m.has("dutyLabel") ? m.get("dutyLabel").getAsString() : "")
                        + "｜" + (m.has("schedule") ? m.get("schedule").getAsString() : "");
                String line3 = (m.has("binding") ? m.get("binding").getAsString() : "站位未指定")
                        + "｜" + (m.has("homeLabel") ? m.get("homeLabel").getAsString() : "住家：無");
                var ml = MemberRowLayout.compute(w);
                memberRows.add(new MemberRow(x, y, ml.textW(), rowH() * 2, line, line2, line3,
                        m.has("broken") && m.get("broken").getAsBoolean()));
                memberRowData.add(m);
                final JsonObject fm = m;
                addRenderableWidget(UiButton.of(Component.literal("📍 點站位"), b -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("placeId", placeId);
                    o.addProperty("role", fm.has("role") && !fm.get("role").getAsString().isBlank()
                            ? fm.get("role").getAsString() : "CLERK");
                    o.addProperty("customRole", fm.has("customRole")
                            ? fm.get("customRole").getAsString() : "");
                    o.addProperty("npcUuid", fm.get("uuid").getAsString());
                    send("stand_mode", o);
                    onClose(); // 選單暫隱，點完 Server 自動彈回本頁
                }).bounds(x + ml.standX(), y, ml.standW(), rowH() * 2).build());
                addRenderableWidget(UiButton.of(Component.literal("改派"), b -> {
                    step = 6; bindPlaceLocked = true;
                    prefillFromMember(fm); // 職位/自訂名/睡覺/住家預填現值，不用重選
                    for (int j = 0; j < bindNpcs.size(); j++)
                        if (bindNpcs.get(j).get("uuid").getAsString()
                                .equals(fm.get("uuid").getAsString())) bindNpcIdx = j;
                    status = "改派「" + fm.get("name").getAsString() + "」：職位、勤務、住家在這裡改";
                    init();
                }).bounds(x + ml.reassignX(), y, ml.reassignW(), rowH() * 2).build());
                addRenderableWidget(UiButton.of(Component.literal("離店"), b -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("npcUuid", fm.get("uuid").getAsString());
                    send("unbind_npc", o); status = "解綁中…";
                }).bounds(x + ml.leaveX(), y, ml.leaveW(), rowH() * 2).build());
                y += rowH() * 2 + 4;
            }
            addRenderableWidget(UiButton.of(Component.literal(confirmDelete
                    ? "確定刪除「" + placeName + "」？人還在，再按一次"
                    : "刪除這個場所"), b -> {
                if (!confirmDelete) { confirmDelete = true; status = "再按一次才真的刪，人會離店但不會消失"; init(); return; }
                JsonObject o = new JsonObject();
                o.addProperty("placeId", placeId);
                send("delete_place", o); status = "刪除中…";
            }).bounds(x, height - 96, w, rowH()).build()); // alpha5.1: 上移避開 height-68 狀態字
            addRenderableWidget(UiButton.of(Component.literal("回場所列表"), b -> {
                step = 7; confirmDelete = false;
                send("list_places", new JsonObject()); init();
            }).bounds(x, height - 52, 120, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("儲存完成（關閉）"), b -> onClose())
                    .bounds(x + w - 140, height - 52, 140, rowH()).build());
        } else if (step == 9) {
            // 新增自訂職位＋既有職位點站位
            posNameBox = new EditBox(font, x, y, w, rowH(), Component.literal("職位名稱"));
            posNameBox.setValue(newPosName); posNameBox.setMaxLength(16);
            posNameBox.setHint(Component.literal("職位名稱，例：廚師、保全、接待、鐵匠學徒"));
            posNameBox.setResponder(v -> newPosName = v);
            addRenderableWidget(posNameBox);
            y += rowH() + 6;
            addDropdown("duty", x, y, w, "他做什麼：" + PlaceModel.dutyLabel(newPosDuty),
                    Arrays.stream(PlaceModel.Duty.values()).map(PlaceModel::dutyLabel).toList(),
                    newPosDuty.ordinal(), i -> newPosDuty = PlaceModel.Duty.values()[i]);
            y += rowH() + 6;
            addRenderableWidget(UiButton.of(Component.literal("加這個職位到「" + placeName + "」"), b -> {
                if (newPosName.isBlank()) { status = "先填職位名稱，例：廚師"; init(); return; }
                JsonObject o = new JsonObject();
                o.addProperty("placeId", placeId);
                o.addProperty("name", newPosName.strip());
                o.addProperty("duty", newPosDuty.name());
                send("add_position", o); status = "新增職位中…";
            }).bounds(x, y, w, rowH()).build());
            y += rowH() + 8;
            var poss = positionsOf(currentBindPlace());
            if (poss.isEmpty()) {
                addRenderableWidget(UiButton.of(Component.literal(
                        "還沒有自訂職位：上面填名稱按加，派人時就會出現在職位下拉"), b -> { })
                        .bounds(x, y, w, rowH()).build());
                y += rowH() + 4;
            }
            int posBottom = selectedPosName.isBlank() ? height - 82 : height - 110; // 選取時下方改名/刪除鈕在 height-96
            posVis = Math.max(1, (posBottom - y) / (rowH() + 4));
            posScroll.clamp(poss.size(), posVis);
            posListX = x; posListY = y; posListW = w;
            posListH = posVis * (rowH() + 4); posTotal = poss.size();
            for (int pi = posScroll.offset;
                    pi < Math.min(poss.size(), posScroll.offset + posVis); pi++) {
                JsonObject po = poss.get(pi);
                String pname = po.get("name").getAsString();
                PlaceModel.Duty duty;
                try { duty = PlaceModel.Duty.valueOf(po.get("duty").getAsString()); }
                catch (Exception e) { duty = PlaceModel.Duty.FREE; }
                final PlaceModel.Duty fd = duty;
                addRenderableWidget(UiButton.of(Component.literal(
                        (pname.equals(selectedPosName) ? "✔ " : "") + pname
                                + "（" + PlaceModel.dutyLabel(duty) + "）點我選取改名/刪除"), b -> {
                    selectedPosName = pname; newPosName = pname; init();
                }).bounds(x, y, w - 110, rowH()).build());
                addRenderableWidget(UiButton.of(Component.literal("📍 點站位"), b -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("placeId", placeId);
                    o.addProperty("role", PlaceModel.dutyRole(fd).name());
                    o.addProperty("customRole", pname);
                    send("stand_mode", o);
                    status = "拿魔杖點地面，指定「" + pname + "」站位";
                    onClose();
                }).bounds(x + w - 104, y, 104, rowH()).build());
                y += rowH() + 4;
            }
            if (!selectedPosName.isBlank()) {
                addRenderableWidget(UiButton.of(Component.literal(
                        "把「" + selectedPosName + "」改名成上面填的"), b -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("placeId", placeId);
                    o.addProperty("name", selectedPosName);
                    o.addProperty("newName", newPosName.strip());
                    send("rename_position", o); selectedPosName = newPosName.strip();
                    status = "改名中…派人下拉與點站位清單會一起更新";
                }).bounds(x, height - 96, w / 2 - 4, rowH()).build());
                addRenderableWidget(UiButton.of(Component.literal(
                        "刪除職位「" + selectedPosName + "」"), b -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("placeId", placeId);
                    o.addProperty("name", selectedPosName);
                    send("delete_position", o); selectedPosName = "";
                    status = "刪除中…兩邊清單一起更新，人還在";
                }).bounds(x + w / 2, height - 96, w / 2, rowH()).build());
            }
            addRenderableWidget(UiButton.of(Component.literal("回管理頁"), b -> { step = 8; init(); })
                    .bounds(x, height - 52, 120, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("關閉"), b -> onClose())
                    .bounds(x + w - 104, height - 52, 104, rowH()).build());
        } else if (step == 5) {
            // 店面已獨立儲存：可先離開、派已有 NPC、或做新居民（多 NPC 共用同店）
            addRenderableWidget(UiButton.of(Component.literal("先儲存店面就好，之後再派人（關閉）"),
                    b -> onClose()).bounds(x, y, w, rowH()).build());
            y += rowH() + 6;
            addRenderableWidget(UiButton.of(Component.literal("派已有的人來上班"), b -> {
                step = 6; bindPlaceLocked = false; bindPrefillPending = true;
                status = "選一位已有的人、選店、選職位，按派他來";
                send("list_bindable", new JsonObject()); init();
            }).bounds(x, y, w, rowH()).build());
            y += rowH() + 6;
            addRenderableWidget(UiButton.of(Component.literal("做一位新居民住進來"), b -> {
                step = 1; createReturnStep = 5; status = "先寫他是誰"; init();
            }).bounds(x, y, w, rowH()).build());
        } else if (step == 6) {
            if (bindPrefillPending && !bindNpcs.isEmpty()) {
                bindPrefillPending = false;
                bindNpcIdx = Math.max(0, Math.min(bindNpcIdx, bindNpcs.size() - 1));
                prefillFromMember(bindNpcs.get(bindNpcIdx));
            }
            if (bindNpcs.isEmpty()) {
                addRenderableWidget(UiButton.of(Component.literal(
                        "附近沒有已載入的 NPC（走近一點再開）"), b -> { })
                        .bounds(x, y, w, rowH()).build());
            } else {
                bindNpcIdx = Math.min(bindNpcIdx, bindNpcs.size() - 1);
                boolean nightWatch = bindRole == PlaceModel.Role.NIGHT_WATCH;
                var npcDisabled = new java.util.HashSet<Integer>();
                var npcOpts = new ArrayList<String>();
                for (int i = 0; i < bindNpcs.size(); i++) {
                    var n = bindNpcs.get(i);
                    boolean fight = n.has("canFight") && n.get("canFight").getAsBoolean();
                    String prof = n.has("profession") ? n.get("profession").getAsString() : "";
                    String label = n.get("name").getAsString()
                            + (prof.isBlank() ? "" : "・" + prof)
                            + (fight ? " ⚔戰鬥" : "")
                            + (n.get("placeId").getAsString().isBlank()
                                ? "（還沒派店）" : "（已在別間店，派來會換店）");
                    if (nightWatch && !fight) {
                        label += "（不能當夜哨：非戰鬥職業）";
                        npcDisabled.add(i);
                    }
                    npcOpts.add(label);
                }
                addDropdown("npc", x, y, w,
                        "人：" + bindNpcs.get(bindNpcIdx).get("name").getAsString()
                                + (nightWatch ? "（夜哨只派 ⚔戰鬥 的人）" : ""),
                        npcOpts, bindNpcIdx, i -> {
                            bindNpcIdx = i;
                            prefillFromMember(bindNpcs.get(i));
                        }, npcDisabled);
            }
            y += rowH() + 6;
            if (bindPlaces.isEmpty()) {
                addRenderableWidget(UiButton.of(Component.literal("還沒有存好的店面"), b -> { })
                        .bounds(x, y, w, rowH()).build());
            } else if (bindPlaceLocked) {
                for (int i = 0; i < bindPlaces.size(); i++)
                    if (bindPlaces.get(i).get("id").getAsString().equals(placeId)) bindPlaceIdx = i;
                var lockedBtn = UiButton.of(Component.literal(
                        "店：" + placeName + "（已鎖定，就是你剛管理的這間，不用再選）"), b -> { })
                        .bounds(x, y, w, rowH()).build();
                lockedBtn.active = false;
                addRenderableWidget(lockedBtn);
            } else {
                bindPlaceIdx = Math.min(bindPlaceIdx, bindPlaces.size() - 1);
                addDropdown("place", x, y, w,
                        "店：" + bindPlaces.get(bindPlaceIdx).get("name").getAsString(),
                        bindPlaces.stream().map(pl -> pl.get("name").getAsString()
                                + "（已有 " + pl.get("residents").getAsInt() + " 人）").toList(),
                        bindPlaceIdx, i -> { bindPlaceIdx = i; syncRoleIdxToPlace(); });
            }
            y += rowH() + 6;
            var rolePoss = positionsOf(currentBindPlace());
            var roleOpts = new ArrayList<String>();
            Arrays.stream(PlaceModel.Role.values()).map(PlaceModel::roleLabel).forEach(roleOpts::add);
            rolePoss.forEach(po -> {
                PlaceModel.Duty d;
                try { d = PlaceModel.Duty.valueOf(po.get("duty").getAsString()); }
                catch (Exception e) { d = PlaceModel.Duty.FREE; }
                roleOpts.add(po.get("name").getAsString() + "（自訂・" + PlaceModel.dutyLabel(d) + "）");
            });
            bindRoleIdx = Math.max(0, Math.min(bindRoleIdx, roleOpts.size() - 1));
            addDropdown("role", x, y, w, "職位：" + roleOpts.get(bindRoleIdx),
                    roleOpts, bindRoleIdx, i -> {
                        bindRoleIdx = i;
                        if (i < 4) { bindRole = PlaceModel.Role.values()[i]; bindCustomRole = ""; }
                        else {
                            JsonObject po = rolePoss.get(i - 4);
                            PlaceModel.Duty d;
                            try { d = PlaceModel.Duty.valueOf(po.get("duty").getAsString()); }
                            catch (Exception e) { d = PlaceModel.Duty.FREE; }
                            bindRole = PlaceModel.dutyRole(d);
                            bindCustomRole = po.get("name").getAsString();
                        }
                    });
            y += rowH() + 6;
            customRoleBox = new EditBox(font, x, y, w, rowH(), Component.literal("自訂職位名"));
            customRoleBox.setValue(bindCustomRole); customRoleBox.setMaxLength(16);
            customRoleBox.setHint(Component.literal("自訂職位名（可空白，例：廚師/保全/接待，顯示用）"));
            customRoleBox.setResponder(v -> bindCustomRole = v);
            addRenderableWidget(customRoleBox);
            y += rowH() + 6;
            if (!PlaceModel.needsSleepMenu(bindRole)) {
                // 夜哨晚上站崗不睡：不顯示晚上睡哪/住家選單
                addRenderableWidget(UiButton.of(Component.literal(
                        "夜哨晚上站崗不睡、白天休息（不用選睡覺地方）"), b -> { })
                        .bounds(x, y, w, rowH()).build());
                y += rowH() + 6;
            } else {
                addDropdown("sleep", x, y, w, "晚上睡哪：" + PlaceModel.sleepLabel(bindSleep),
                        Arrays.stream(PlaceModel.SleepMode.values()).map(PlaceModel::sleepLabel).toList(),
                        bindSleep.ordinal(), i -> bindSleep = PlaceModel.SleepMode.values()[i]);
                y += rowH() + 6;
                if (bindSleep == PlaceModel.SleepMode.HOME) {
                    // 住家不一定要建築：第一項「無」=不指定，晚上就近休息（預設）
                    bindHomeIdx = Math.max(0, Math.min(bindHomeIdx, bindPlaces.size()));
                    var homeOpts = new java.util.ArrayList<String>();
                    homeOpts.add("無（不指定住家，晚上就近休息）");
                    bindPlaces.forEach(pl -> homeOpts.add(pl.get("name").getAsString()));
                    addDropdown("home", x, y, w,
                            bindHomeIdx == 0 ? "住家：無（不指定，晚上就近休息）"
                                    : "住家：" + bindPlaces.get(bindHomeIdx - 1).get("name").getAsString()
                                            + "（晚上回這裡睡）",
                            homeOpts, bindHomeIdx, i -> bindHomeIdx = i);
                    y += rowH() + 6;
                }
            }
            y += 2;
            addRenderableWidget(UiButton.of(Component.literal("派他來這間店上班"), b -> {
                if (bindNpcs.isEmpty() || bindPlaces.isEmpty()) {
                    status = "還沒選好人或店"; init(); return;
                }
                if (bindRole == PlaceModel.Role.NIGHT_WATCH
                        && !(bindNpcs.get(bindNpcIdx).has("canFight")
                             && bindNpcs.get(bindNpcIdx).get("canFight").getAsBoolean())) {
                    status = PlaceModel.NIGHT_WATCH_REJECT; init(); return;
                }
                JsonObject o = new JsonObject();
                o.addProperty("npcUuid", bindNpcs.get(bindNpcIdx).get("uuid").getAsString());
                o.addProperty("placeId", bindPlaces.get(bindPlaceIdx).get("id").getAsString());
                o.addProperty("role", bindRole.name());
                o.addProperty("customRole", bindCustomRole.strip());
                if (PlaceModel.needsSleepMenu(bindRole)) {
                    boolean noHome = bindSleep == PlaceModel.SleepMode.NONE
                            || (bindSleep == PlaceModel.SleepMode.HOME && bindHomeIdx == 0);
                    o.addProperty("sleepMode", noHome ? "NONE" : bindSleep.name());
                    if (noHome) o.addProperty("homePlaceId", PlaceModel.NO_HOME);
                    else if (bindSleep == PlaceModel.SleepMode.HOME)
                        o.addProperty("homePlaceId", bindPlaces.get(
                                Math.min(bindHomeIdx - 1, bindPlaces.size() - 1)).get("id").getAsString());
                }
                send("bind_npc", o); status = "派人中…";
            }).bounds(x, y, w / 2 - 4, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("讓他離開店（解綁）"), b -> {
                if (bindNpcs.isEmpty()) { status = "還沒選人"; init(); return; }
                JsonObject o = new JsonObject();
                o.addProperty("npcUuid", bindNpcs.get(bindNpcIdx).get("uuid").getAsString());
                send("unbind_npc", o); status = "解綁中…";
            }).bounds(x + w / 2, y, w / 2, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("回上一步"), b -> { step = manageMode ? 8 : 5; init(); })
                    .bounds(x, height - 52, 120, rowH()).build());
            addRenderableWidget(UiButton.of(Component.literal("關閉"), b -> onClose())
                    .bounds(x + w - 104, height - 52, 104, rowH()).build());
        } else {
            var spawnBtn = UiButton.of(Component.translatable("screen.mynpc.place.spawn"), b -> {
                if (spawnSent) return; // 防連點：送出後禁用，server token 再擋一層
                spawnSent = true;
                spawnSentAt = System.currentTimeMillis();
                b.active = false;
                JsonObject o = new JsonObject();
                o.addProperty("placeId", placeId);
                o.addProperty("token", spawnToken);
                o.addProperty("liveAtWork", liveAtWork);
                o.add("archetype", JsonParser.parseString(RoleArchetype.toJson(archetype())));
                send("spawn_resident", o);
                status = "生成中…完成會自動關閉";
            }).bounds(x, height - 52, w - 110, rowH()).build();
            spawnBtn.active = !spawnSent;
            addRenderableWidget(spawnBtn);
            addRenderableWidget(UiButton.of(Component.literal("上一步"), b -> { step--; init(); })
                    .bounds(x + w - 104, height - 52, 104, rowH()).build());
        }
    }
    /** 以玩家目前座標加手動 candidate（manual 標記、預設勾、穩定 id）。
     * 站位不在圈選範圍內直接擋下講明，不讓 server 靜默丟掉。 */
    private void addManualCandidate(String type, String label) {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        int px = mc.player.blockPosition().getX();
        int py = mc.player.blockPosition().getY();
        int pz = mc.player.blockPosition().getZ();
        if (px < minX || px > maxX || py < minY || py > maxY || pz < minZ || pz > maxZ) {
            status = "你的站位不在圈選範圍內，站進建築裡再按";
            init();
            return;
        }
        for (int i = 0; i < candidates.size(); i++) {
            JsonObject c = candidates.get(i);
            if (type.equals(c.get("type").getAsString())
                    && c.get("x").getAsInt() == px && c.get("y").getAsInt() == py
                    && c.get("z").getAsInt() == pz) {
                checked.set(i, true);
                status = "這裡已經有" + label + "了，已幫你勾上";
                init();
                return;
            }
        }
        JsonObject c = new JsonObject();
        c.addProperty("id", PlaceModel.sanitizeId("manual_" + type.toLowerCase(Locale.ROOT)
                + "_" + px + "_" + py + "_" + pz));
        c.addProperty("type", type);
        c.addProperty("x", px); c.addProperty("y", py); c.addProperty("z", pz);
        c.addProperty("label", label);
        c.addProperty("checked", true);
        c.addProperty("manual", true);
        candidates.add(0, c);
        checked.add(0, true);
        scroll = 0;
        status = label + "加好了 @" + px + "," + py + "," + pz + "（重掃不會被洗掉）";
        init();
    }
    /** 改派預填：用 memberJson 現值填職位/自訂名/睡覺/住家，改哪項動哪項。 */
    private void prefillFromMember(JsonObject m) {
        if (m == null) return;
        try { bindRole = PlaceModel.Role.valueOf(
                m.has("role") ? m.get("role").getAsString() : "CLERK"); }
        catch (Exception e) { bindRole = PlaceModel.Role.CLERK; }
        bindCustomRole = m.has("customRole") ? m.get("customRole").getAsString() : "";
        String sm = m.has("sleepMode") ? m.get("sleepMode").getAsString() : "";
        String homeId = m.has("homePlaceId") ? m.get("homePlaceId").getAsString() : "";
        bindHomeIdx = 0;
        for (int i = 0; i < bindPlaces.size(); i++)
            if (bindPlaces.get(i).get("id").getAsString().equals(homeId)) bindHomeIdx = i + 1;
        bindSleep = switch (sm) {
            case "WORK" -> PlaceModel.SleepMode.WORK;
            case "HOME" -> bindHomeIdx > 0
                    ? PlaceModel.SleepMode.HOME : PlaceModel.SleepMode.NONE;
            default -> PlaceModel.SleepMode.NONE;
        };
        syncRoleIdxToPlace();
    }
    /** 自訂職位名對到目前店的職位清單 index；對不到退回預設職位 index。 */
    private void syncRoleIdxToPlace() {
        bindRoleIdx = bindRole.ordinal();
        if (!bindCustomRole.isBlank()) {
            var poss = positionsOf(currentBindPlace());
            for (int i = 0; i < poss.size(); i++)
                if (poss.get(i).get("name").getAsString().equals(bindCustomRole)) {
                    bindRoleIdx = 4 + i;
                    break;
                }
        }
    }
    /** 下拉選單：共用 UiComponents.Dropdown，超過 3 項不循環按。 */
    private void addDropdown(String key, int x, int y, int w, String label,
                             List<String> options, int selected,
                             java.util.function.IntConsumer pick) {
        addDropdown(key, x, y, w, label, options, selected, pick, java.util.Set.of());
    }
    private void addDropdown(String key, int x, int y, int w, String label,
                             List<String> options, int selected,
                             java.util.function.IntConsumer pick,
                             java.util.Set<Integer> disabled) {
        addRenderableWidget(UiButton.of(Component.literal(label + " ▼"), b -> {
            dropdown.toggle(key, x, y, w, rowH(), height, options, selected, pick, disabled);
            init();
        }).bounds(x, y, w, rowH()).build());
        if (key.equals(dropdown.key)) {
            int vis = Math.min(dropdown.visible, options.size());
            for (int i = 0; i < vis; i++) {
                final int idx = dropdown.scroll + i;
                if (idx >= options.size()) break;
                var optBtn = UiButton.of(Component.literal(
                        (idx == selected ? "✔ " : "   ") + options.get(idx)), b -> {
                    dropdown.close(); pick.accept(idx); init();
                }).bounds(x, dropdown.y + i * (rowH() + 1), w, rowH()).build();
                if (disabled.contains(idx)) optBtn.active = false; // 灰化不可選（如非戰鬥派夜哨）
                addRenderableWidget(optBtn);
            }
        }
    }
    private void navButtons(int x, int w, java.util.function.BooleanSupplier ok) {
        if (step > 1) addRenderableWidget(UiButton.of(Component.literal("上一步"), b -> { step--; init(); })
                .bounds(x, height - 52, 100, rowH()).build());
        addRenderableWidget(UiButton.of(Component.literal("下一步"), b -> {
            if (ok.getAsBoolean()) { step++; init(); } else init();
        }).bounds(x + w - 104, height - 52, 104, rowH()).build());
    }
    /** 把範本填進精靈各步，玩家可以再改。 */
    private void useArchetype(RoleArchetype.Archetype a) {
        npcName = a.name(); persona = a.persona().substring(0, Math.min(200, a.persona().length())); skinId = a.skinId();
        cards.clear(); cards.addAll(a.cards());
        danger = a.dangerMode(); freeAi = a.freeAiChat();
        List<String> csv = new ArrayList<>();
        for (RoleArchetype.Trade t : a.trades()) csv.add(t.itemId() + ":" + t.price() + ":" + t.count());
        tradeCsv = String.join(",", csv);
        if (!a.trades().isEmpty()) currency = a.trades().get(0).currency();
        nameBox = null; personaBox = null; // 舊輸入框的字不可以蓋回來
        status = "已套用「" + a.name() + "」，可以改名字，再按下一步";
    }
    private void saveIdentity() {
        if (nameBox != null) npcName = nameBox.getValue().strip();
        if (personaBox != null) persona = personaBox.getValue().strip();
    }
    /** 第 3 步下一步前驗證：CSV 有拒收筆或貨幣格式壞就擋下講明，不靜默吞。 */
    private boolean validateTrades() {
        if (!cards.contains(RoleArchetype.Card.COUNTER)) return true;
        if (RoleArchetype.sanitizeCurrency(currency) == null) {
            status = "「收什麼錢」寫法不對，例：minecraft:emerald（綠寶石）";
            return false;
        }
        var parsed = TradeCsvPolicy.parse(tradeCsv, PlaceScreen::maxStackOf);
        if (!parsed.rejected().isEmpty()) {
            status = "賣的東西有一筆寫錯：" + parsed.rejected().get(0);
            return false;
        }
        String cur = RoleArchetype.sanitizeCurrency(currency);
        if (parsed.entries().stream().anyMatch(e -> e.item().equals(cur))) {
            status = "收的錢不能跟賣的東西一樣，不然會變成自己買自己";
            return false;
        }
        if (parsed.entries().isEmpty()) {
            status = "還沒寫要賣什麼：寫一筆，或拿著東西按「把手上的東西加進來賣」";
            return false;
        }
        if (!parsed.warnings().isEmpty()) status = parsed.warnings().get(0);
        return true;
    }
    private static int maxStackOf(String itemId) {
        var rl = net.minecraft.resources.ResourceLocation.tryParse(itemId);
        if (rl == null || !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl))
            return -1;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.get(rl)
                .getDefaultInstance().getMaxStackSize();
    }
    private String heldItemIdOrNull() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getMainHandItem().isEmpty()) return null;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getKey(mc.player.getMainHandItem().getItem()).toString();
    }
    private String heldItemId() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getMainHandItem().isEmpty()) return "minecraft:bread";
        return net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getKey(mc.player.getMainHandItem().getItem()).toString();
    }
    private RoleArchetype.Archetype archetype() {
        List<RoleArchetype.Trade> trades = new ArrayList<>();
        if (cards.contains(RoleArchetype.Card.COUNTER)) {
            String cur = RoleArchetype.sanitizeCurrency(currency);
            if (cur == null) cur = RoleArchetype.DEFAULT_CURRENCY;
            var parsed = TradeCsvPolicy.parse(tradeCsv, PlaceScreen::maxStackOf);
            for (var e : parsed.entries())
                trades.add(new RoleArchetype.Trade(e.item(), e.price(), e.count(), cur));
            if (trades.isEmpty())
                trades.add(new RoleArchetype.Trade("minecraft:bread", 1, 1, cur));
        }
        String id = PlaceModel.sanitizeId(npcName);
        if (id.isBlank()) id = "resident_" + Math.abs(npcName.hashCode() % 100000);
        return RoleArchetype.sanitize(new RoleArchetype.Archetype(id, npcName, persona, skinId,
                cards, danger, freeAi, trades, ""));
    }
    private JsonObject boundsJson() {
        JsonObject o = new JsonObject();
        o.addProperty("minX", minX); o.addProperty("minY", minY); o.addProperty("minZ", minZ);
        o.addProperty("maxX", maxX); o.addProperty("maxY", maxY); o.addProperty("maxZ", maxZ);
        return o;
    }
    /** 一個人的所有職責分四頁看；這裡只看不改，要改回成員表按「改派」或「點站位」。 */
    private void initDuties(int x, int y, int w) {
        JsonObject place = currentBindPlace(), me = null;
        if (place != null && place.has("members")) for (JsonElement e : place.getAsJsonArray("members"))
            if (e.getAsJsonObject().get("uuid").getAsString().equals(duties.npc())) me = e.getAsJsonObject();
        if (me == null) { // 看到一半被離店或刪除
            status = "「" + dutyName + "」已經不在這間店了";
            step = 8; init(); return;
        }
        duties.show(duties.npc(), me.get("role").getAsString());
        dutyName = me.get("name").getAsString();
        var tabs = com.example.mynpc.core.DutyTabs.Tab.values();
        int tw = (w - 4 * (tabs.length - 1)) / tabs.length;
        JsonObject all = me.has("duties") ? me.getAsJsonObject("duties") : new JsonObject();
        for (int i = 0; i < tabs.length; i++) {
            var tab = tabs[i];
            boolean bad = all.has(tab.name()) && all.getAsJsonArray(tab.name()).toString().contains("\"!");
            addRenderableWidget(UiButton.of(Component.literal((tab == duties.tab() ? "▶ " : "") + tab.label + (bad ? " ⚠" : "")),
                    b -> { duties.pick(tab); init(); }).bounds(x + i * (tw + 4), y, tw, rowH()).build());
        }
        y += rowH() + 10;
        if (all.has(duties.tab().name())) for (JsonElement e : all.getAsJsonArray(duties.tab().name())) {
            String text = e.getAsString();
            boolean bad = text.startsWith("!");
            for (var part : font.split(Component.literal(bad ? text.substring(1) : text), w)) {
                dutyLines.add(new TextLine(part, x, y, bad ? 0xFFAA55 : 0xE0E0E0));
                y += 11;
            }
            y += 4;
        }
        addRenderableWidget(UiButton.of(Component.literal("← 回成員表"), b -> { step = 8; init(); })
                .bounds(x, height - 52, 120, rowH()).build());
    }
    private void send(String action, JsonObject o) {
        PacketDistributor.sendToServer(new PlacePayloads.Action(action, o.toString()));
    }
    private static String slotExplain(String type) {
        return switch (type) {
            case "COUNTER" -> "店主站它旁邊賣東西，不會站上去";
            case "WORK_SPOT" -> "工匠站它旁邊做事";
            case "BED" -> "晚上睡這張床";
            default -> "夜哨站這裡守夜";
        };
    }
    private static String slotLabel(String type) {
        return switch (type) {
            case "COUNTER" -> "櫃台"; case "WORK_SPOT" -> "工位";
            case "BED" -> "床"; default -> "崗位";
        };
    }
    public void applyResult(PlacePayloads.Result r) {
        dropdown.close(); // 資料刷新後舊下拉選項可能失效，一律關
        switch (r.kind()) {
            case "scan" -> {
                // 相容新舊格式：新 {candidates:[],skipped:n}，舊純陣列
                JsonElement root = JsonParser.parseString(r.json());
                JsonArray arr;
                int skipped = 0;
                if (root.isJsonObject()) {
                    JsonObject o = root.getAsJsonObject();
                    arr = o.has("candidates") && o.get("candidates").isJsonArray()
                            ? o.getAsJsonArray("candidates") : new JsonArray();
                    if (o.has("skipped")) skipped = o.get("skipped").getAsInt();
                } else {
                    arr = root.getAsJsonArray();
                }
                // 重掃不洗掉手動加的 candidate（server 合併是第二道防線）
                List<JsonObject> manual = new ArrayList<>();
                List<Boolean> manualChecked = new ArrayList<>();
                for (int i = 0; i < candidates.size(); i++)
                    if (candidates.get(i).has("manual")
                            && candidates.get(i).get("manual").getAsBoolean()) {
                        manual.add(candidates.get(i));
                        manualChecked.add(checked.get(i));
                    }
                candidates.clear(); checked.clear(); scroll = 0;
                candidates.addAll(manual); checked.addAll(manualChecked);
                arr.forEach(e -> {
                    JsonObject c = e.getAsJsonObject();
                    boolean dup = candidates.stream().anyMatch(m ->
                            m.get("type").getAsString().equals(c.get("type").getAsString())
                            && m.get("x").getAsInt() == c.get("x").getAsInt()
                            && m.get("y").getAsInt() == c.get("y").getAsInt()
                            && m.get("z").getAsInt() == c.get("z").getAsInt());
                    if (!dup) {
                        candidates.add(c);
                        checked.add(c.has("checked") && c.get("checked").getAsBoolean());
                    }
                });
                JsonObject extra = root.isJsonObject() ? root.getAsJsonObject() : new JsonObject();
                if (extra.has("overlapId") && !overlapId.equals(extra.get("overlapId").getAsString())) {
                    overlapId = extra.get("overlapId").getAsString();
                    overlapName = extra.get("overlapName").getAsString();
                    updateOverlap = true; // 重圈同一間店，通常就是要改它的範圍
                    placeName = overlapName;
                } else if (extra.has("suggest") && overlapId.isEmpty() && "我的建築".equals(placeName))
                    placeName = extra.get("suggest").getAsString();
                String found = extra.has("summary") ? extra.get("summary").getAsString() : candidates.size() + " 個位置";
                String base = candidates.isEmpty() ? "裡面沒有床、櫃台、工作台，空房子也能先存"
                        : "找到 " + found + "。取個名字就能存，位置之後也能改";
                status = skipped > 0
                        ? base + "；有 " + skipped + " 格太遠沒掃到，走近一點再掃一次"
                        : base;
                init();
            }
            case "place" -> {
                JsonObject o = JsonParser.parseString(r.json()).getAsJsonObject();
                placeId = o.get("id").getAsString();
                placeName = o.get("name").getAsString();
                placeHasCounter = false;
                if (o.has("slots")) for (JsonElement e : o.getAsJsonArray("slots"))
                    if ("COUNTER".equals(e.getAsJsonObject().get("type").getAsString())) placeHasCounter = true;
                step = 5; status = "店面存好了：" + placeName + "。可以先離開，之後再派人來";
                init();
            }
            case "archetypes" -> {
                archetypes.clear();
                for (JsonElement e : JsonParser.parseString(r.json()).getAsJsonArray()) {
                    RoleArchetype.Archetype a = RoleArchetype.fromJson(e.toString());
                    if (a != null) archetypes.add(a);
                }
                saveIdentity();
                status = archetypes.isEmpty() ? "還沒有存過的居民；做過一位之後這裡就會有"
                        : "選一位，他的個性和賣的東西會幫你填好，再改名字就行";
                init();
            }
            case "spawned" -> {
                status = r.json() + " 住進來了";
                onClose(); // 生成成功自動關頁，不用 Esc
            }
            case "bound" -> { status = r.json(); init(); }
            case "bindable", "my_places" -> {
                parseBindable(r.json());
                // 管理頁改名後同步顯示名
                if (step == 8 || step == 9 || step == 10) bindPlaces.stream()
                        .filter(pl -> pl.get("id").getAsString().equals(placeId))
                        .findFirst().ifPresent(this::selectPlace);
                if (step == 6 || step == 7 || step == 8 || step == 9 || step == 10) init();
            }
            case "deleted" -> {
                status = r.json(); placeId = ""; confirmDelete = false; step = 7; init();
            }
            case "error" -> {
                status = r.json();
                // 被拒一律恢復生成鈕並換新 token（舊 token 可能已被 server 領走，
                // 不換會永遠「已經生成過」）；使用者修正後可再按一次
                spawnSent = false;
                spawnToken = java.util.UUID.randomUUID().toString();
                init();
            }
            default -> { }
        }
    }
    @Override public void tick() {
        super.tick();
        if (step == 10 && ++dutyRefresh % 60 == 0) send("list_places", new JsonObject()); // 別人改派時也會更新
        if (spawnSent && System.currentTimeMillis() - spawnSentAt > 10_000) {
            spawnSent = false; // server 沒回應也恢復，不讓按鈕死掉
            spawnToken = java.util.UUID.randomUUID().toString();
            status = "等太久沒回應，生成鈕已恢復，再按一次試試";
            init();
        }
    }
    private boolean inRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
    @Override public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (dropdown.open()) {
            if (dropdown.contains(mx, my, rowH())) {
                if (dropdown.scrollBy(sy < 0 ? 1 : -1)) init();
            }
            return true; // 下拉開著時滾輪不穿透底下清單
        }
        int cx = width / 2, px = cx - pw() / 2;
        if (step == 8 && inRect(mx, my, memberListX, memberListY, memberListW, memberListH)) {
            if (memberScroll.scrollBy(sy < 0 ? 1 : -1, memberTotal, memberVis)) init();
            return true;
        }
        if (step == 9 && inRect(mx, my, posListX, posListY, posListW, posListH)) {
            if (posScroll.scrollBy(sy < 0 ? 1 : -1, posTotal, posVis)) init();
            return true;
        }
        if ((step == 7 || step == 0) && inRect(mx, my, px, 34, pw(), height - 86)) {
            int total = step == 7 ? bindPlaces.size() : candidates.size();
            int vis = step == 7 ? visibleRows() + 2 : visibleRows();
            if (total > vis) {
                scroll = Math.max(0, Math.min(total - vis, scroll + (sy < 0 ? 1 : -1)));
                init();
                return true;
            }
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }
    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (dropdown.open()) {
            if (!dropdown.contains(mx, my, rowH())) {
                dropdown.close(); init(); return true; // 點外關閉並吃掉，不穿透底下按鈕
            }
            // 選項鈕在 widget 序中不是最後，底下按鈕會搶點擊：自己派送並吃掉
            int idx = button == 0 ? dropdown.indexAt(mx, my, rowH()) : -1;
            if (idx >= 0) {
                var pick = dropdown.pick;
                dropdown.close(); pick.accept(idx); init();
            }
            return true; // disabled/縫隙/邊框也吃掉，不穿透
        }
        if (step == 8 && button == 0) for (int i = 0; i < memberRows.size() && i < memberRowData.size(); i++) {
            MemberRow r = memberRows.get(i);
            if (!inRect(mx, my, r.x(), r.y(), r.w(), r.h())) continue;
            JsonObject m = memberRowData.get(i);
            duties.show(m.get("uuid").getAsString(), m.get("role").getAsString());
            step = 10; status = "這裡只看狀態；要改，回成員表按「改派」或「點站位」"; init();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }
    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            if (dropdown.open()) { dropdown.close(); init(); return true; }
            // Esc 退一層，不直接整頁關掉
            int back = switch (step) {
                case 1 -> createReturnStep;
                case 2 -> 1;
                case 3 -> 2;
                case 4 -> 3;
                case 6 -> bindPlaceLocked ? 8 : 5;
                case 8 -> confirmDelete ? 8 : 7;
                case 9, 10 -> 8;
                default -> -1;
            };
            if (step == 8 && confirmDelete) { confirmDelete = false; init(); return true; }
            if (back >= 0) { step = back; init(); return true; }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.renderBackground(g, mouseX, mouseY, pt);
        UiComponents.panel(g, width / 2 - pw() / 2, 8, pw(), height - 16, 22);
    }
    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        int cx = width / 2, x = cx - pw() / 2;
        super.render(g, mouseX, mouseY, pt);
        for (MemberRow r : memberRows) {
            g.fill(r.x(), r.y(), r.x() + r.w(), r.y() + r.h(), 0xE0202020);
            g.renderOutline(r.x(), r.y(), r.w(), r.h(), 0xFF808080);
            int tw = r.w() - 8, sp = r.h() >= 36 ? 10 : 9, ty = r.y() + Math.max(0, (r.h() - sp * 2 - 9) / 2);
            g.drawString(font, font.plainSubstrByWidth(r.l1(), tw), r.x() + 4, ty, 0xFFFFFF);
            g.drawString(font, font.plainSubstrByWidth(r.l2(), tw), r.x() + 4, ty + sp, 0xD0D0D0);
            g.drawString(font, font.plainSubstrByWidth(r.l3(), tw), r.x() + 4, ty + sp * 2, r.broken() ? 0xFFAA55 : 0xA0A0A0);
        }
        for (TextLine t : dutyLines) g.drawString(font, t.text(), t.x(), t.y(), t.color());
        dropdown.render(g, font, mouseX, mouseY, rowH());
        if (!dropdown.open()) for (MemberRow r : memberRows) // 窄視窗會截字，指著那列就看得到全文
            if (inRect(mouseX, mouseY, r.x(), r.y(), r.w(), r.h()))
                g.renderComponentTooltip(font, List.of(Component.literal(r.l1()), Component.literal(r.l2()),
                        Component.literal(r.l3()), Component.literal("§7點一下看他的各項職責")), mouseX, mouseY);
        String title = switch (step) {
            case 0 -> "認領這棟　" + com.example.mynpc.core.ClaimBox.of(minX, minY, minZ, maxX, maxY, maxZ).size();
            case 1 -> "做新居民 1/4：他是誰";
            case 2 -> "做新居民 2/4：他每天做什麼（可多勾）";
            case 3 -> "做新居民 3/4：賣什麼、收什麼錢";
            case 5 -> "店面存好了，接下來呢？";
            case 6 -> "派已有的人來這間店上班";
            case 7 -> "我的場所（已儲存，不用重圈）";
            case 8 -> "場所：" + placeName + "｜①範圍 ②派人與站位 ③儲存";
            case 9 -> "自訂職位：" + placeName;
            case 10 -> dutyName + "的職責";
            case 4 -> "做新居民 4/4：確認後他就住進來";
            default -> "場所";
        };
        g.drawCenteredString(font, font.plainSubstrByWidth(title + "（beta）", pw() - 20),
                cx, 15, 0xFFFFFF);
        if (step == 8 && memberTotal > memberVis) {
            memberScroll.renderScrollbar(g, memberListX + memberListW + 3,
                    memberListY, memberListY + memberListH, memberTotal, memberVis);
            g.drawString(font, "成員表可滾輪捲動（" + (memberScroll.offset + 1) + "-"
                    + Math.min(memberTotal, memberScroll.offset + memberVis)
                    + "/" + memberTotal + "）", x + 10, height - 110, 0xA0A0A0);
        }
        if (step == 9 && posTotal > posVis) {
            posScroll.renderScrollbar(g, posListX + posListW + 3,
                    posListY, posListY + posListH, posTotal, posVis);
        }
        if (step == 7 && bindPlaces.isEmpty()) // 空名單：說明放正中央，不要留一大片空白配一行小字
            g.drawCenteredString(font, font.plainSubstrByWidth(status, pw() - 20), cx, height / 2 - 14, 0xFFD75E);
        else g.drawString(font, font.plainSubstrByWidth(status, pw() - 20), x + 10, height - 68, 0xFFD75E);
        if (step >= 2 && step <= 4) { // 摘要/警告只在做新居民步驟畫，不壓管理頁按鈕
            var arch = archetype();
            if (arch != null) {
                g.drawString(font, font.plainSubstrByWidth(RoleArchetype.summary(arch), pw() - 20),
                        x + 10, height - 82, 0xA0FFA0);
                if (RoleArchetype.needsCounterWarning(arch, placeHasCounter))
                    g.drawString(font, font.plainSubstrByWidth(
                            "提醒：這間店還沒有櫃台，他沒地方站著賣，先回去掃描勾櫃台", pw() - 20),
                            x + 10, height - 96, 0xFFFF55);
            }
        }
        if (step == 3 && cards.contains(RoleArchetype.Card.COUNTER)) {
            g.drawString(font, "寫法：東西:賣幾顆錢:一次給幾個，多樣用逗號分開", x + 10, height - 110, 0xA0A0A0);
            g.drawString(font, "例 minecraft:cake:3:1 = 蛋糕1個賣3顆綠寶石", x + 10, height - 122, 0xA0A0A0);
        }
        if (step == 1 && showPresets)
            g.drawString(font, "範例只決定工作，睡覺另外選；不用範例自己勾也可以", x + 10, height - 82, 0xA0A0A0);
    }
    @Override public boolean isPauseScreen() { return false; }
}
