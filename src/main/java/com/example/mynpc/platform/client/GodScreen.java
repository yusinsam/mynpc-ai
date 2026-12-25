package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.network.GodPayloads;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 上帝視角。1.16.4（真機回報「圖很亂、總覽壓縮到空間」）：
 * 五分頁 總覽/詳情/關係圖/年表/法則，一個分頁做一件事，預設開詳情。
 * 總覽（摘要＋關係排行）獨立分頁，不再擠在關係圖旁邊的右欄/抽屜。
 * 關係圖改地圖式：節點固定間隔不依視窗壓縮、全部邊一次畫（拿掉圖分頁），
 * 拖拉平移、滾輪以滑鼠為錨點縮放（0.4–1.6）、相機夾邊界、scissor 裁切，
 * 點擊與拖拉用位移門檻 <4px 區分，切換中心 NPC 視角歸零，可重置視角。
 * 兩段式拉取、seq＋uuid 防舊快照、法則 Server 確認才翻轉（同 1.6）。
 * 真人 GUI 拖拉手感未驗證，屬 beta。
 * 1.16.5（真機回報）：選中邊明細欄改不透明實心底＋邊框（舊半透明底
 * 讓圖上名字分數透出來疊字看不清），加「關閉」鈕；再點同一分數或
 * 點圖區空白處也可關。拖拉/縮放邏輯不動（真機已通過）。
 * 1.16.6（組長 P0）：切分頁清暫存命中區＋總覽點擊 activeTab 守門，
 * 修總覽舊排行列攔走關係圖明細欄點擊；Esc 第 1 次只關明細欄。
 */
public class GodScreen extends Screen {
    private static final String[] TABS = {"總覽", "詳情", "關係圖", "歷史年表", "世界法則", "組織樹"};
    private static final String[] TABS_SHORT = {"總覽", "詳情", "關係", "年表", "法則", "組織"};
    private static final int TAB_SUMMARY = 0;
    private static final int TAB_DETAIL = 1;
    private static final int TAB_GRAPH = 2;
    private static final int TAB_HISTORY = 3;
    private static final int TAB_RULES = 4;
    private static final int TAB_ORG = 5; // 權力閉環：組織樹＋上帝下令
    private static final int ROW_H = 26;
    private JsonObject data = new JsonObject();
    private int tab = TAB_DETAIL; // 預設開詳情
    private int page = 0;
    private int seq = 1;
    private int appliedSeq = 0;
    private String selected = "";
    private String center = "";
    private int selectedEdge = -1;
    private String selectedEdgeKey = ""; // toUuid|type：快照刷新後用 key 重對 index，不殘留舊 index
    private int summaryContentH = 0, summaryMaxScroll = 0;
    private int histVisible = 1, histMaxScroll = 0;
    private int detailPanelScroll = 0; // 明細欄內捲動（長因子清單不溢出）
    private int detailContentH = 0;
    private int listScroll = 0;
    private int detailScroll = 0;
    private int factorScroll = 0;
    private int histScroll = 0;
    private boolean aliveOnly = false;
    private String searchText = "";
    private EditBox searchBox;
    // 1.13.3 P0：建構子 applySnapshot 時 font/width/height 未就緒，先存資料 init 後才 rebuild
    private boolean widgetsReady = false;
    private final List<int[]> rowBoxes = new ArrayList<>();
    private final List<int[]> nodeBoxes = new ArrayList<>();
    private final List<int[]> capsuleBoxes = new ArrayList<>();
    private final List<int[]> rankBoxes = new ArrayList<>();
    // 組織樹：可點列（組織/小隊）命中區＋目前下令對象（squadId 空=全組織）
    private final List<int[]> orgBoxes = new ArrayList<>();
    private final List<String[]> orgBoxTargets = new ArrayList<>(); // {orgId,squadId,label}
    private int orgScroll = 0, orgContentH = 0;
    private String orgTargetOrg = "", orgTargetSquad = "", orgTargetLabel = "";
    // 1.16.4 關係圖相機（地圖式平移/縮放）
    private double panX = 0;
    private double panY = 0;
    private double zoom = 1.0;
    private double graphExtent = 200; // 內容半徑（世界座標），render 時更新供夾邊界
    private boolean graphDragging = false;
    private double dragStartX = 0;
    private double dragStartY = 0;
    private double dragLastX = 0;
    private double dragLastY = 0;
    private String lastGraphCenter = "";

    public GodScreen(String json) {
        super(Component.literal("上帝視角"));
        applySnapshot(json);
    }

    public void applySnapshot(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            int s = obj.has("seq") ? obj.get("seq").getAsInt() : 0;
            if (s < appliedSeq) return;
            appliedSeq = s;
            seq = Math.max(seq, s);
            for (String key : obj.keySet()) data.add(key, obj.get(key));
            if (obj.has("page")) page = obj.get("page").getAsInt();
            if (data.has("detail")) selected = str(data.getAsJsonObject("detail"), "uuid");
            if (data.has("graph")) center = str(data.getAsJsonObject("graph"), "centerUuid");
            if (selected.isBlank() && data.has("rows")) {
                for (JsonElement e : data.getAsJsonArray("rows")) {
                    JsonObject r = e.getAsJsonObject();
                    if (r.get("alive").getAsBoolean()) { selected = str(r, "uuid"); center = selected; break; }
                }
            }
            if (selectedEdge >= 0 && data.has("graph")) {
                // 邊清單可能重排/縮短：用 key 重找，找不到就關明細欄，不指到別條邊
                JsonArray edges = data.getAsJsonObject("graph").getAsJsonArray("edges");
                int found = -1;
                for (int i = 0; i < edges.size(); i++) {
                    JsonObject e = edges.get(i).getAsJsonObject();
                    if ((str(e, "toUuid") + "|" + str(e, "type")).equals(selectedEdgeKey)) {
                        found = i; break;
                    }
                }
                selectedEdge = found;
                if (found < 0) detailPanelScroll = 0;
            }
            if (!center.equals(lastGraphCenter)) { // 切換中心 NPC：視角歸零＋關明細欄
                lastGraphCenter = center;
                selectedEdge = -1;
                resetGraphView();
            }
            if (widgetsReady && font != null) rebuildWidgets();
        } catch (Exception ignored) {
        }
    }

    private void setSelectedEdge(int idx) {
        selectedEdge = idx;
        detailPanelScroll = 0;
        if (idx >= 0 && data.has("graph")) {
            JsonArray edges = data.getAsJsonObject("graph").getAsJsonArray("edges");
            if (idx < edges.size()) {
                JsonObject e = edges.get(idx).getAsJsonObject();
                selectedEdgeKey = str(e, "toUuid") + "|" + str(e, "type");
            }
        }
    }
    private void resetGraphView() {
        panX = 0;
        panY = 0;
        zoom = 1.0;
    }

    private int tickCount = 0, searchDelay = 0;

    @Override
    public void tick() {
        super.tick();
        if (searchDelay > 0 && --searchDelay == 0) { page = 0; request(0); } // 停手才送，搜全部的人不只這一頁
        if (!selected.isBlank() && !data.has("detail") && ++tickCount % 20 == 0) request(1);
    }

    private void request(int kind) {
        seq++;
        PacketDistributor.sendToServer(new GodPayloads.Request(kind, page, selected, center, searchText, seq));
    }

    private void action(String action, String uuid, String value) {
        seq++;
        PacketDistributor.sendToServer(new GodPayloads.Action(action, uuid, value, seq));
        if (!searchText.isBlank()) searchDelay = 8; // 操作後伺服器回的是第一頁，搜尋中要再查一次
    }

    // ---- 幾何：左清單＋主欄（總覽不再佔右欄壓縮關係圖）----
    private boolean narrow() { return width < 600; }
    private int leftW() { return narrow() ? Math.max(96, Math.min(150, width * 32 / 100)) : width * 24 / 100; }
    private int centerX() { return leftW() + 6; }
    private int centerW() { return Math.max(80, width - centerX() - 6); }
    private int graphTop() { return 62; }
    private int graphBottom() { return height - 30; }
    private static String behaviorZh(String b) {
        return switch (b) {
            case "FOLLOW" -> "跟隨";
            case "STAY" -> "守點";
            case "PATROL" -> "巡邏";
            case "WANDER" -> "閒晃";
            case "HOME" -> "待在家";
            case "SCHEDULE" -> "照作息";
            default -> "自由活動";
        };
    }
    private static String dimZh(String d) {
        return switch (d) {
            case "overworld" -> "主世界";
            case "the_nether" -> "地獄";
            case "the_end" -> "終界";
            default -> d;
        };
    }
    /** 標籤只顯示名字本體（去掉「阿嬤商人・」這類前綴）。 */
    private static String shortName(String name) {
        int i = name == null ? -1 : name.lastIndexOf('・');
        return i >= 0 && i + 1 < name.length() ? name.substring(i + 1) : (name == null ? "" : name);
    }

    @Override
    protected void init() {
        if (font == null) return;
        clearWidgets();
        widgetsReady = true;
        int lw = leftW();
        searchBox = new EditBox(font, 6, 30, lw - 12, 18, Component.literal("搜尋"));
        searchBox.setHint(Component.literal("搜尋名字/職業…"));
        searchBox.setMaxLength(32);
        searchBox.setValue(searchText);
        searchBox.setResponder(v -> { searchText = v; listScroll = 0; searchDelay = 8; });
        addRenderableWidget(searchBox);
        // 五頁籤（主欄頂）＋重新整理/關閉（右上）；窄視窗頁籤用短名不溢出
        boolean tiny = width < 400; // GUI 4 倍：八顆鈕擠一排，縮到剛好放兩個字
        int btnW = tiny ? 24 : narrow() ? 40 : 56, gap = tiny ? 2 : 4;
        int tabAreaW = Math.max(100, centerW() - (btnW * 2 + 3 * gap));
        int tabW = Math.max(24, (tabAreaW - 5 * gap) / TABS.length);
        for (int i = 0; i < TABS.length; i++) {
            final int t = i;
            String label = tabW < 52 ? TABS_SHORT[i] : TABS[i];
            addRenderableWidget(UiButton.of(Component.literal(label), b -> {
                        switchTab(t);
                        if (t == TAB_HISTORY) request(2);
                        if (t == TAB_ORG) request(0); // 組織樹跟輕量快照一起刷新
                        rebuildWidgets();
                    }).bounds(centerX() + i * (tabW + gap), 6, tabW, 18)
                    .kind(t == tab ? UiButton.Kind.SELECTED : UiButton.Kind.NORMAL).build());
        }
        int btnX = width - btnW * 2 - 6 - gap;
        addRenderableWidget(UiButton.of(Component.literal(narrow() ? "整理" : "重新整理"),
                b -> { selectedEdge = -1; request(0); request(1); })
                .bounds(btnX, 6, btnW, 18).build());
        addRenderableWidget(UiButton.of(Component.literal("關閉"), b -> onClose())
                .bounds(btnX + btnW + gap, 6, btnW, 18).build());
        addRenderableWidget(UiButton.of(Component.literal(aliveOnly ? "只看存活：開" : "只看存活：關"),
                b -> { aliveOnly = !aliveOnly; listScroll = 0; rebuildWidgets(); })
                .bounds(6, height - 44, lw - 12, 18).build());
        addRenderableWidget(UiButton.of(Component.literal("上一頁"),
                b -> { if (page > 0) { page--; request(0); } })
                .bounds(6, height - 24, (lw - 16) / 2, 18).build()).active = page > 0;
        addRenderableWidget(UiButton.of(Component.literal("下一頁"),
                b -> { page++; request(0); })
                .bounds(10 + (lw - 16) / 2, height - 24, (lw - 16) / 2, 18).build())
                .active = page + 1 < (data.has("pages") ? data.get("pages").getAsInt() : 1);
        if ((tab == TAB_DETAIL || tab == TAB_GRAPH || tab == TAB_SUMMARY) && data.has("detail")) {
            String uuid = str(data.getAsJsonObject("detail"), "uuid");
            int by = height - 24;
            addRenderableWidget(UiButton.of(Component.literal("傳送"),
                    b -> action("teleport", uuid, "")).bounds(centerX(), by, 52, 18).build());
            addRenderableWidget(UiButton.of(Component.literal("編輯"),
                    b -> action("edit", uuid, "")).bounds(centerX() + 56, by, 52, 18).build());
            if (tab == TAB_GRAPH) addRenderableWidget(UiButton.of(Component.literal("重置視角"),
                    b -> resetGraphView())
                    .bounds(centerX() + centerW() - 76, by, 76, 18).build());
        }
        if (tab == TAB_ORG) {
            // 上帝下令三鈕：召集=跟隨我、待命=原地、巡邏；對象先點組織/小隊列選
            int by = height - 24, bw = 64;
            String[][] orders = {{"召集", "FOLLOW"}, {"待命", "STAY"}, {"巡邏", "PATROL"}};
            for (int i = 0; i < orders.length; i++) {
                String order = orders[i][1];
                addRenderableWidget(UiButton.of(Component.literal(orders[i][0]),
                        b -> { if (!orgTargetOrg.isBlank())
                            action("orgOrder", "", orgTargetOrg + "|" + orgTargetSquad + "|" + order); })
                        .bounds(centerX() + i * (bw + 4), by, bw, 18).build());
            }
        }
        if (tab == TAB_RULES && data.has("rules")) {
            JsonArray rules = data.getAsJsonArray("rules");
            int bw = Math.min(220, (centerW() - 12) / 2); // 兩欄：法則變多，單欄在 GUI 3/4 會掉出畫面
            int ruleStep = Math.max(18, Math.min(26, (height - 90) / Math.max(1, (rules.size() + 1) / 2)));
            for (int i = 0; i < rules.size(); i++) {
                JsonObject r = rules.get(i).getAsJsonObject();
                String name = str(r, "name");
                boolean on = r.get("on").getAsBoolean();
                addRenderableWidget(UiButton.of(
                        Component.literal(str(r, "label") + "：" + (on ? "開" : "關")),
                        b -> action("rule", "", name))
                        .bounds(centerX() + (i % 2) * (bw + 4), 62 + (i / 2) * ruleStep, bw, ruleStep - 4)
                        .kind(on ? UiButton.Kind.PRIMARY : UiButton.Kind.QUIET).build()); // 綠＝開、灰＝關
            }
        }
    }

    @Override public void onClose() { selectedEdge = -1; action("close", "", ""); super.onClose(); }

    /**
     * 1.16.6 P0-1：切分頁清所有暫存命中區。舊版 rankBoxes 只在 renderSummaryTab
     * 開頭 clear，先去總覽再切關係圖，舊排行列座標殘留且 mouseClicked 排在
     * 明細欄判斷之前，點明細欄被舊排行列攔走（關不掉/跳去別條）。
     */
    private void switchTab(int t) {
        tab = t;
        selectedEdge = -1; // 切分頁清明細欄，不殘留到別頁
        detailPanelScroll = 0;
        rankBoxes.clear();
        orgBoxes.clear();
        orgBoxTargets.clear();
        nodeBoxes.clear();
        capsuleBoxes.clear();
        graphDragging = false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // 1.16.6 P0-2：Esc 第 1 次只關明細欄（吃掉事件，不交原版關畫面），
        // 第 2 次才退介面。舊版清欄後仍 super，整頁一起關。
        if (keyCode == 256 && detailPanelVisible()) {
            selectedEdge = -1;
            detailPanelScroll = 0;
            setFocused(null); // 清殘留焦點，避免搜尋框還吃鍵盤
            return true;
        }
        if (keyCode == 256 && tab == TAB_SUMMARY && selectedEdge >= 0) {
            selectedEdge = -1; // 總覽 Esc 先取消選取，再按才關畫面
            setFocused(null);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
    @Override public boolean isPauseScreen() { return false; }

    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.renderBackground(g, mouseX, mouseY, pt);
        g.fill(0, 0, leftW(), height, 0xF01B1F25);
        g.fill(leftW(), 0, width, height, 0xE812151A);
        g.fill(leftW(), 0, leftW() + 1, height, 0xFF454E5A);
        g.fill(leftW() + 1, 27, width, 28, 0xFF454E5A); // 分頁列下緣
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        int lw = leftW();
        super.render(g, mouseX, mouseY, partial);
        g.drawString(font, trunc("上帝視角", lw - 14), 8, 6, 0xFFFFCC44);
        // 1.16.4 版本標示（讀 mods.toml，不寫死）；夾在左欄內不壓頁籤
        g.drawString(font, trunc("MyNPC v" + MyNpcMod.VERSION + " beta", lw - 14),
                8, 18, 0xFFAAAAAA);
        renderList(g, mouseX, mouseY);
        switch (tab) {
            case TAB_SUMMARY -> renderSummaryTab(g, mouseX, mouseY);
            case TAB_DETAIL -> renderDetail(g);
            case TAB_GRAPH -> renderGraphPage(g, mouseX, mouseY);
            case TAB_HISTORY -> renderHistory(g);
            case TAB_RULES -> renderRules(g);
            case TAB_ORG -> renderOrgTab(g, mouseX, mouseY);
            default -> { }
        }
    }

    private List<JsonObject> visibleRows() {
        List<JsonObject> out = new ArrayList<>();
        if (!data.has("rows")) return out;
        String q = searchText == null ? "" : searchText.strip().toLowerCase();
        for (JsonElement e : data.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            if (aliveOnly && !r.get("alive").getAsBoolean()) continue;
            if (!q.isEmpty() && !str(r, "name").toLowerCase().contains(q)
                    && !str(r, "profession").toLowerCase().contains(q)) continue;
            out.add(r);
        }
        return out;
    }

    private void renderList(GuiGraphics g, int mouseX, int mouseY) {
        rowBoxes.clear();
        int lw = leftW();
        int total = data.has("total") ? data.get("total").getAsInt() : 0;
        int pages = data.has("pages") ? data.get("pages").getAsInt() : 1;
        List<JsonObject> rows = visibleRows();
        g.drawString(font, trunc("共 " + total + " 人 " + (page + 1) + "/" + pages + " 頁"
                + (searchText.isBlank() ? "" : "（符合 " + rows.size() + "）"), lw - 14),
                8, 54, 0xFFFFAA);
        int listTop = 68;
        int listBottom = height - 62; // 留提示行，不壓「只看存活」鈕
        int maxRows = Math.max(1, (listBottom - listTop) / ROW_H);
        listScroll = Math.max(0, Math.min(Math.max(0, rows.size() - maxRows), listScroll));
        g.enableScissor(2, listTop - 2, lw - 2, listBottom);
        for (int vi = 0; vi < maxRows && listScroll + vi < rows.size(); vi++) {
            int i = listScroll + vi;
            int y = listTop + vi * ROW_H;
            JsonObject r = rows.get(i);
            boolean alive = r.get("alive").getAsBoolean();
            boolean sel = str(r, "uuid").equals(selected);
            if (sel) g.fill(4, y, lw - 4, y + ROW_H - 2, 0x804466AA);
            else if (mouseX >= 4 && mouseX < lw - 4 && mouseY >= y && mouseY < y + ROW_H - 2)
                g.fill(4, y, lw - 4, y + ROW_H - 2, 0x40FFFFFF);
            g.drawString(font, trunc(str(r, "name"), lw - 16), 8, y + 2,
                    alive ? 0xFFFFFF : 0x777777);
            g.drawString(font, trunc(str(r, "profession") + " " + emotionZh(str(r, "emotion"))
                    + " 耐心" + r.get("patience").getAsInt() + "/" + r.get("patienceMax").getAsInt()
                    + (alive ? "" : " 已離開"), lw - 16), 8, y + 13, 0xAAAAAA);
            rowBoxes.add(new int[]{4, y, lw - 8, ROW_H - 2, i});
        }
        g.disableScissor();
        if (rows.isEmpty()) g.drawString(font,
                searchText.isBlank() ? "還沒有 NPC" : "找不到符合的 NPC", 8, listTop + 4, 0xAAAAAA);
        if (rows.size() > maxRows) {
            drawScrollbar(g, lw - 7, listTop, listBottom, rows.size(), maxRows, listScroll);
            g.drawString(font, trunc(
                    "滾輪捲動 " + (listScroll + 1) + "-"
                            + Math.min(rows.size(), listScroll + maxRows)
                            + "/" + rows.size(), lw - 14),
                    8, listBottom + 3, 0x777777);
        }
    }

    /** 1.16.4 總覽獨立分頁：摘要＋關係排行（可點看理由）整欄，不壓縮關係圖。 */
    private void renderSummaryTab(GuiGraphics g, int mouseX, int mouseY) {
        rankBoxes.clear();
        int px = centerX();
        int pw = centerW() - 4;
        int pBottom = height - 30;
        summaryMaxScroll = Math.max(0,
                (summaryContentH - (pBottom - 34) + 11) / 12);
        factorScroll = Math.max(0, Math.min(summaryMaxScroll, factorScroll));
        g.enableScissor(px, 30, px + pw, pBottom);
        int y = 34 - factorScroll * 12;
        int total = data.has("total") ? data.get("total").getAsInt() : 0;
        long day = data.has("day") ? data.get("day").getAsLong() : 0;
        g.drawString(font, trunc("總覽：第 " + day + " 天・共 " + total + " 個 NPC", pw),
                px, y, 0xFFFFAA);
        y += 16;
        if (data.has("detail")) {
            JsonObject d = data.getAsJsonObject("detail");
            for (String line : new String[]{
                    "目前選：" + str(d, "name") + "（" + str(d, "profession") + "）",
                    "情緒 " + emotionZh(str(d, "emotion")) + "・耐心 "
                            + d.get("patience").getAsInt() + "/" + d.get("patienceMax").getAsInt()
                            + "・對你好感 " + d.get("affinity").getAsInt(),
                    "關係邊 " + (d.has("edgeCount") ? d.get("edgeCount").getAsInt() : 0) + " 條"}) {
                g.drawString(font, trunc(line, pw), px, y, 0xFFFFFF); y += 13;
            }
            if (!str(d, "pinned").isBlank()) {
                for (String w : wrap("釘選記憶：" + str(d, "pinned"), pw)) {
                    g.drawString(font, w, px, y, 0xBBBBBB); y += 12;
                }
            }
        } else {
            g.drawString(font, "點左邊清單選一隻 NPC", px, y, 0xAAAAAA); y += 13;
        }
        y += 6;
        if (data.has("graph")) {
            JsonArray edges = data.getAsJsonObject("graph").getAsJsonArray("edges");
            g.drawString(font, "關係排行（點一條看理由）：", px, y, 0xFFFFAA); y += 15;
            if (edges.isEmpty()) {
                g.drawString(font, "還沒有關係邊", px, y, 0xAAAAAA); y += 13;
            }
            for (int idx : rankedEdges(edges)) {
                JsonObject e = edges.get(idx).getAsJsonObject();
                int aff = e.get("affinity").getAsInt();
                if (y >= 30 && y < pBottom) {
                    if (idx == selectedEdge) g.fill(px - 2, y - 1, px + pw, y + 11, 0x604466AA);
                    else if (mouseX >= px && mouseX < px + pw && mouseY >= y - 1 && mouseY < y + 11)
                        g.fill(px - 2, y - 1, px + pw, y + 11, 0x40FFFFFF);
                    g.drawString(font, trunc((aff >= 0 ? "+" : "") + aff + " "
                                    + str(e, "toName") + "（" + str(e, "type") + "）", pw),
                            px, y, aff >= 25 ? 0x88FF88 : aff <= -25 ? 0xFF8888 : 0xDDDDDD);
                    rankBoxes.add(new int[]{px, y - 1, pw, 12, idx});
                }
                y += 13;
            }
            y += 6;
            y = renderSelectedEdgeFactors(g, px, y, pw);
        }
        summaryContentH = y + factorScroll * 12 - 34;
        g.disableScissor();
        if (summaryContentH > pBottom - 34)
            drawScrollbar(g, px + pw - 4, 34, pBottom,
                    Math.max(1, summaryContentH / 12),
                    Math.max(1, (pBottom - 34) / 12), factorScroll);
    }
    private void drawScrollbar(GuiGraphics g, int x, int top, int bottom,
                               int total, int visible, int offset) {
        if (total <= visible || bottom <= top) return;
        int track = bottom - top;
        int thumb = Math.max(14, track * visible / Math.max(1, total));
        int max = Math.max(1, total - visible);
        int ty = top + (track - thumb) * Math.max(0, Math.min(max, offset)) / max;
        g.fill(x, top, x + 4, bottom, 0x50FFFFFF);
        g.fill(x, ty, x + 4, ty + thumb, 0xFFFFD75E);
    }

    /** 選中邊的雙向因子（總覽分頁與關係圖覆蓋框共用）。回傳結束 y。 */
    private int renderSelectedEdgeFactors(GuiGraphics g, int px, int y, int wrapW) {
        if (selectedEdge < 0 || !data.has("graph")) return y;
        JsonObject graph = data.getAsJsonObject("graph");
        JsonArray edges = graph.getAsJsonArray("edges");
        if (selectedEdge >= edges.size()) return y;
        JsonObject e = edges.get(selectedEdge).getAsJsonObject();
        y = factorBlock(g, px, y, str(graph, "centerName") + " → " + str(e, "toName")
                + "（" + str(e, "type") + "）合計 " + e.get("affinity").getAsInt(),
                e.getAsJsonArray("factors"), wrapW);
        if (!str(e, "note").isBlank()) {
            for (String w : wrap("備註：" + str(e, "note"), wrapW)) {
                g.drawString(font, w, px, y, 0xBBBBBB); y += 12;
            }
        }
        y += 6;
        if (e.has("hasReverse") && e.get("hasReverse").getAsBoolean()) {
            y = factorBlock(g, px, y, str(e, "toName") + " → " + str(graph, "centerName")
                    + " 合計 " + e.get("reverseAffinity").getAsInt(),
                    e.getAsJsonArray("reverseFactors"), wrapW);
        } else {
            g.drawString(font, trunc(str(e, "toName") + " → 中心：無紀錄", wrapW), px, y, 0xAAAAAA);
            y += 12;
        }
        return y;
    }

    private void renderDetail(GuiGraphics g) {
        int rx = centerX();
        if (!data.has("detail")) { g.drawString(font, "載入詳情中…", rx, 40, 0xFFFFFF); return; }
        JsonObject d = data.getAsJsonObject("detail");
        boolean loaded = d.has("loaded") && d.get("loaded").getAsBoolean();
        List<String> lines = new ArrayList<>();
        lines.add(str(d, "name") + "（" + str(d, "profession") + "）"
                + (d.get("alive").getAsBoolean() ? "" : " 已離開")
                + (loaded ? "" : " [未載入區塊，僅顯示快照]"));
        lines.add("情緒 " + emotionZh(str(d, "emotion")) + d.get("emotionIntensity").getAsInt()
                + " 耐心 " + d.get("patience").getAsInt() + "/" + d.get("patienceMax").getAsInt()
                + " 對你好感 " + d.get("affinity").getAsInt() + " 行為 " + behaviorZh(str(d, "behavior"))
                + (d.has("health") ? " 血量 " + d.get("health").getAsInt() + "/" + d.get("maxHealth").getAsInt() : ""));
        lines.add("特質 " + str(d, "traits") + " 位置 " + dimZh(str(d, "dimension"))
                + " (" + d.get("x").getAsInt() + "," + d.get("y").getAsInt() + "," + d.get("z").getAsInt() + ")");
        if (!str(d, "persona").isBlank()) lines.add("人設：" + str(d, "persona"));
        if (!str(d, "memory").isBlank()) lines.add("記憶：" + str(d, "memory"));
        int bottom = height - 42; // 留捲動提示行，不壓傳送/編輯鈕
        List<String> wrapped = new ArrayList<>();
        for (String line : lines) wrapped.addAll(wrap(line, centerW() - 4));
        int visible = Math.max(1, (bottom - 34) / 12);
        detailScroll = Math.max(0, Math.min(Math.max(0, wrapped.size() - visible), detailScroll));
        int y = 34;
        for (int i = detailScroll; i < Math.min(wrapped.size(), detailScroll + visible); i++) {
            g.drawString(font, wrapped.get(i), rx, y, 0xFFFFFF); y += 12;
        }
        if (wrapped.size() > visible) {
            drawScrollbar(g, rx + centerW() - 8, 34, bottom,
                    wrapped.size(), visible, detailScroll);
            g.drawString(font, "（詳情滾輪捲動 " + (detailScroll + 1) + "/"
                    + wrapped.size() + " 行）", rx, bottom + 2, 0x888888);
        }
    }

    /**
     * 權力閉環組織樹分頁：組織（勢力分佈）→小隊（現行命令）→階級層→成員（階級/勢力/狀態）。
     * 點組織列=下令對象全組織，點小隊列=只該隊；底部三鈕召集/待命/巡邏走 orgOrder。
     * 只顯示已載入區塊成員（Server 快照範圍），空組織也列出不消失。
     */
    private void renderOrgTab(GuiGraphics g, int mouseX, int mouseY) {
        orgBoxes.clear();
        orgBoxTargets.clear();
        int px = centerX();
        int pw = centerW() - 4;
        int tw = pw - 10; // alpha5.1: 預留捲軸寬(px+pw-4)＋間隙，文字不被捲軸切
        int top = 34, bottom = height - 48; // 留下令對象行＋三鈕
        g.drawString(font, trunc("組織樹（點組織/小隊選下令對象，滾輪捲動）", pw), px, top, 0xFFFFAA);
        if (!data.has("orgTree")) {
            g.drawString(font, "載入組織樹中…（按重新整理）", px, top + 16, 0xAAAAAA);
            return;
        }
        JsonArray orgs = data.getAsJsonObject("orgTree").getAsJsonArray("orgs");
        if (orgs.isEmpty()) {
            g.drawString(font, trunc("還沒有組織。到「組織兵團」批次造兵，就會出現在這裡。", pw),
                    px, top + 16, 0xAAAAAA);
        }
        int viewH = Math.max(24, bottom - (top + 16));
        int maxScroll = Math.max(0, (orgContentH - viewH + 11) / 12);
        orgScroll = Math.max(0, Math.min(maxScroll, orgScroll));
        g.enableScissor(px, top + 14, px + pw, bottom);
        int y = top + 16 - orgScroll * 12;
        for (JsonElement oe : orgs) {
            JsonObject o = oe.getAsJsonObject();
            String orgId = str(o, "id");
            StringBuilder factions = new StringBuilder();
            for (JsonElement fe : o.getAsJsonArray("factions")) {
                JsonObject f = fe.getAsJsonObject();
                if (!factions.isEmpty()) factions.append("、");
                factions.append(str(f, "name")).append("×").append(f.get("count").getAsInt());
            }
            boolean orgSel = orgId.equals(orgTargetOrg) && orgTargetSquad.isBlank();
            y = orgRow(g, px, y, tw, top + 14, bottom,
                    "🏰 " + str(o, "name") + "（" + o.get("memberCount").getAsInt() + " 人"
                            + (factions.isEmpty() ? "" : "・勢力：" + factions) + "）",
                    orgSel ? 0xFFFFCC44 : 0xFFFFFF, mouseX, mouseY,
                    new String[]{orgId, "", "整個組織「" + str(o, "name") + "」"});
            for (JsonElement se : o.getAsJsonArray("squads")) {
                JsonObject sq = se.getAsJsonObject();
                boolean sqSel = orgId.equals(orgTargetOrg) && str(sq, "id").equals(orgTargetSquad);
                y = orgRow(g, px + 12, y, tw - 12, top + 14, bottom,
                        "⚔ " + str(sq, "name") + "（" + sq.get("memberCount").getAsInt()
                                + " 人・命令：" + str(sq, "orderLabel") + "）",
                        sqSel ? 0xFFFFCC44 : 0xFFCCDDFF, mouseX, mouseY,
                        new String[]{orgId, str(sq, "id"),
                                "小隊「" + str(o, "name") + "／" + str(sq, "name") + "」"});
                y = renderOrgTiers(g, px + 24, y, tw - 24, sq.getAsJsonArray("tiers"));
            }
            JsonArray unassigned = o.getAsJsonArray("unassigned");
            if (!unassigned.isEmpty()) {
                g.drawString(font, trunc("未編隊：", tw - 12), px + 12, y, 0xFFAAAAAA);
                y += 12;
                y = renderOrgTiers(g, px + 24, y, tw - 24, unassigned);
            }
            y += 6;
        }
        orgContentH = y + orgScroll * 12 - (top + 16);
        g.disableScissor();
        if (orgContentH > viewH)
            drawScrollbar(g, px + pw - 4, top + 16, bottom,
                    Math.max(1, orgContentH / 12), Math.max(1, viewH / 12), orgScroll);
        g.drawString(font, trunc(orgTargetOrg.isBlank()
                        ? "下令對象：未選（先點上面的組織或小隊）"
                        : "下令對象：" + orgTargetLabel + " → 按下方召集/待命/巡邏", pw),
                px, bottom + 4, orgTargetOrg.isBlank() ? 0xFFAAAAAA : 0xFFFFCC44);
    }

    /** 組織/小隊可點列：選中高亮、hover 微亮，命中區只給可見列（scissor 外不給）。 */
    private int orgRow(GuiGraphics g, int x, int y, int w, int clipTop, int clipBottom,
                       String label, int color, int mouseX, int mouseY, String[] target) {
        if (y >= clipTop && y + 12 <= clipBottom) {
            boolean sel = target[0].equals(orgTargetOrg) && target[1].equals(orgTargetSquad)
                    && !orgTargetOrg.isBlank();
            if (sel) g.fill(x - 2, y - 1, x + w, y + 11, 0x604466AA);
            else if (mouseX >= x && mouseX < x + w && mouseY >= y - 1 && mouseY < y + 11)
                g.fill(x - 2, y - 1, x + w, y + 11, 0x40FFFFFF);
            orgBoxes.add(new int[]{x, y - 1, w, 12});
            orgBoxTargets.add(target);
        }
        g.drawString(font, trunc(label, w), x, y, color);
        return y + 13;
    }

    private int renderOrgTiers(GuiGraphics g, int x, int y, int w, JsonArray tiers) {
        for (JsonElement te : tiers) {
            JsonObject t = te.getAsJsonObject();
            g.drawString(font, trunc("【" + str(t, "label") + "】", w), x, y, 0xFF88CC88);
            y += 12;
            for (JsonElement me : t.getAsJsonArray("members")) {
                JsonObject m = me.getAsJsonObject();
                String title = str(m, "title");
                g.drawString(font, trunc("・" + str(m, "name")
                                + (title.isBlank() ? "" : "（" + title + "）")
                                + " 階級" + m.get("rank").getAsInt()
                                + "・" + str(m, "faction") + "・" + str(m, "state"), w - 12),
                        x + 12, y, 0xFFDDDDDD);
                y += 12;
            }
        }
        return y;
    }

    private void renderRules(GuiGraphics g) {
        int rx = centerX();
        g.drawString(font, trunc("世界法則（綠色＝開，點一下切換）", centerW()),
                rx, 36, 0xFFFFAA);
        int y = 50;
        for (String w : wrap("關掉會影響全世界的 NPC，馬上存檔。", centerW() - 4)) {
            g.drawString(font, w, rx, y, 0xAAAAAA); y += 12;
        }
    }

    /** 邊依 |好感| 排序的索引（內圈最強、外圈其餘；保留原索引供選邊）。 */
    private List<Integer> rankedEdges(JsonArray edges) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < edges.size(); i++) idx.add(i);
        idx.sort(Comparator.comparingInt(
                (Integer i) -> -Math.abs(edges.get(i).getAsJsonObject().get("affinity").getAsInt())));
        return idx;
    }

    /**
     * 1.16.4 關係圖地圖式：固定間隔（內圈半徑 95、外圈 180、第三圈 265 世界座標），
     * 不依視窗大小壓縮；全部邊一次畫，拖拉平移、滾輪縮放看全圖。
     */
    private void renderGraphPage(GuiGraphics g, int mouseX, int mouseY) {
        nodeBoxes.clear(); capsuleBoxes.clear();
        int rx = centerX();
        if (!data.has("graph")) { g.drawString(font, "載入關係圖中…", rx, 40, 0xFFFFFF); return; }
        JsonObject graph = data.getAsJsonObject("graph");
        JsonArray edges = graph.getAsJsonArray("edges");
        g.drawString(font, trunc(str(graph, "centerName")
                        + " 眼中的大家（拖拉移動、滾輪縮放、點名字換中心、點分數看理由）共 "
                        + edges.size() + " 條", centerW() - 4),
                rx, 36, 0xFFFFAA);
        g.drawString(font, trunc("縮放 " + Math.round(zoom * 100) + "%（點分數看明細，再點一次或點空白關閉）",
                centerW() - 4), rx, 48, 0x888888);
        int areaX = rx, areaW = centerW() - 4;
        int areaY = graphTop(), areaH = Math.max(40, graphBottom() - areaY);
        clampPan(areaW, areaH);
        int cx = areaX + areaW / 2;
        int cy = areaY + areaH / 2;
        List<Integer> ranked = rankedEdges(edges);
        // 固定間隔三圈：內 8、中 16、外其餘；半徑固定不壓縮
        record Node(int edgeIdx, double wx, double wy, double ang, boolean inner) { }
        List<Node> nodes = new ArrayList<>();
        int[] ringCap = {8, 16, Integer.MAX_VALUE};
        double[] ringR = {95, 180, 265};
        int pos = 0;
        double extent = 120;
        for (int ring = 0; ring < 3 && pos < ranked.size(); ring++) {
            int ringCount = Math.min(ringCap[ring], ranked.size() - pos);
            extent = Math.max(extent, ringR[ring] + 60);
            for (int k = 0; k < ringCount; k++) {
                double ang = 2 * Math.PI * k / Math.max(1, ringCount)
                        - Math.PI / 2 + ring * 0.35;
                nodes.add(new Node(ranked.get(pos + k),
                        ringR[ring] * Math.cos(ang), ringR[ring] * Math.sin(ang) * 0.82,
                        ang, ring == 0));
            }
            pos += ringCount;
        }
        graphExtent = extent;
        clampPan(areaW, areaH);
        // 世界→螢幕
        java.util.function.Function<double[], int[]> toScreen = w -> new int[]{
                cx + (int) Math.round(panX + w[0] * zoom),
                cy + (int) Math.round(panY + w[1] * zoom)};
        int[] centerScr = toScreen.apply(new double[]{0, 0});
        // 標籤（名字＋分數）初始位置＋靜態排斥（螢幕座標，scissor 裁切不夾回圖區）
        List<int[]> labels = new ArrayList<>();
        List<String> labelTexts = new ArrayList<>();
        for (Node n : nodes) {
            JsonObject e = edges.get(n.edgeIdx()).getAsJsonObject();
            int aff = e.get("affinity").getAsInt();
            String label = trunc(shortName(str(e, "toName")), 54)
                    + " " + (aff >= 0 ? "+" : "") + aff;
            labelTexts.add(label);
            int lw2 = font.width(label);
            int[] scr = toScreen.apply(new double[]{n.wx(), n.wy()});
            double cos = Math.cos(n.ang()), sin = Math.sin(n.ang());
            int lx, ly;
            if (cos > 0.45) { lx = scr[0] + 8; ly = scr[1] - 4; }
            else if (cos < -0.45) { lx = scr[0] - 8 - lw2; ly = scr[1] - 4; }
            else if (sin < 0) { lx = scr[0] - lw2 / 2; ly = scr[1] - 16; }
            else { lx = scr[0] - lw2 / 2; ly = scr[1] + 8; }
            labels.add(new int[]{lx, ly, lw2});
        }
        repelLabels(labels);
        g.enableScissor(areaX, areaY, areaX + areaW, areaY + areaH);
        g.fill(areaX, areaY, areaX + areaW, areaY + areaH, 0x40000000);
        for (int k = 0; k < nodes.size(); k++) {
            Node n = nodes.get(k);
            JsonObject e = edges.get(n.edgeIdx()).getAsJsonObject();
            int aff = e.get("affinity").getAsInt();
            int color = e.get("gone").getAsBoolean() ? 0xFF555555
                    : aff >= 25 ? 0xFF44CC44 : aff <= -25 ? 0xFFCC4444 : 0xFF999999;
            int[] scr = toScreen.apply(new double[]{n.wx(), n.wy()});
            drawLine(g, centerScr[0], centerScr[1], scr[0], scr[1], color,
                    1 + Math.min(3, Math.abs(aff) / 25));
            // 分數膠囊在連線中點（可點看理由）；名字標籤也已含分數
            int mx = (centerScr[0] + scr[0]) / 2;
            int my = (centerScr[1] + scr[1]) / 2;
            String score = String.valueOf(aff);
            int cw = font.width(score) + 8;
            if (n.inner() || Math.abs(aff) >= 25 || n.edgeIdx() == selectedEdge) {
                g.fill(mx - cw / 2, my - 6, mx + cw / 2, my + 6, aff >= 0 ? 0xFF2E6B2E : 0xFF7A2E2E);
                if (n.edgeIdx() == selectedEdge) g.fill(mx - cw / 2, my - 8, mx + cw / 2, my - 6, 0xFFFFFF44);
                g.drawString(font, score, mx - font.width(score) / 2, my - 4, 0xFFFFFF);
                // 只給畫出來的膠囊命中區，隱形膠囊不可點
                capsuleBoxes.add(new int[]{mx - cw / 2, my - 7, cw, 14, n.edgeIdx()});
            }
            g.fill(scr[0] - 4, scr[1] - 4, scr[0] + 5, scr[1] + 5, color);
            int[] lb = labels.get(k);
            g.fill(lb[0] - 2, lb[1] - 1, lb[0] + lb[2] + 2, lb[1] + 10, 0x90000000);
            g.drawString(font, labelTexts.get(k), lb[0], lb[1],
                    e.get("gone").getAsBoolean() ? 0x777777 : 0xFFFFFF);
            int nx1 = Math.min(scr[0] - 10, lb[0] - 2);
            int ny1 = Math.min(scr[1] - 10, lb[1] - 1);
            int nx2 = Math.max(scr[0] + 10, lb[0] + lb[2] + 2);
            int ny2 = Math.max(scr[1] + 10, lb[1] + 10);
            nodeBoxes.add(new int[]{nx1, ny1, nx2 - nx1, ny2 - ny1, n.edgeIdx()});
        }
        g.fill(centerScr[0] - 6, centerScr[1] - 6, centerScr[0] + 7, centerScr[1] + 7, 0xFFFFCC44);
        String cname = trunc(str(graph, "centerName"), 90);
        int cwx = font.width(cname);
        g.fill(centerScr[0] - cwx / 2 - 2, centerScr[1] - 22,
                centerScr[0] + cwx / 2 + 2, centerScr[1] - 10, 0xC0000000);
        g.drawString(font, cname, centerScr[0] - cwx / 2, centerScr[1] - 20, 0xFFFFCC44);
        if (edges.isEmpty()) g.drawString(font, "這隻還沒有關係邊",
                centerScr[0] - 40, centerScr[1] + 26, 0xAAAAAA);
        g.disableScissor();
        // 選中邊明細欄（圖區左下覆蓋框）：1.16.5 不透明實心底＋邊框，
        // 圖內容不再透出來疊字；右上「關閉」鈕（自繪在最上層，widget 會被覆蓋框蓋住）。
        // 欄底在 graphBottom 之上，不擋傳送/編輯/重置視角按鈕。
        if (selectedEdge >= 0 && selectedEdge < edges.size() && detailPanelVisible()) {
            // 明細欄 z-order 最高：先 flush 圖層，再整欄抬 z 繪製，
            // 否則圖上文字（z 較高）會浮到明細欄底之上疊字
            g.flush();
            g.pose().pushPose();
            g.pose().translate(0, 0, 200);
            int boxX = detailBoxX(), boxY = detailBoxY();
            int boxW = detailBoxW(), boxH = detailBoxH();
            g.fill(boxX, boxY, boxX + boxW, boxY + boxH, 0xFF11161C);
            g.fill(boxX, boxY, boxX + boxW, boxY + 1, 0xFF8A93A3);
            g.fill(boxX, boxY + boxH - 1, boxX + boxW, boxY + boxH, 0xFF8A93A3);
            g.fill(boxX, boxY, boxX + 1, boxY + boxH, 0xFF8A93A3);
            g.fill(boxX + boxW - 1, boxY, boxX + boxW, boxY + boxH, 0xFF8A93A3);
            int maxScroll = Math.max(0, detailContentH - (boxH - 12));
            detailPanelScroll = Math.max(0, Math.min(maxScroll, detailPanelScroll));
            g.enableScissor(boxX + 2, boxY + 2, boxX + boxW - 2, boxY + boxH - 2);
            int endY = renderSelectedEdgeFactors(g, boxX + 7,
                    boxY + 6 - detailPanelScroll, boxW - 62);
            detailContentH = endY - (boxY + 6 - detailPanelScroll);
            g.disableScissor();
            if (detailContentH > boxH - 12) {
                String hint = "滾輪捲動";
                g.drawString(font, hint, boxX + boxW - font.width(hint) - 6,
                        boxY + boxH - 12, 0xFF888888);
            }
            int[] cb = detailCloseBox();
            boolean hover = mouseX >= cb[0] && mouseX < cb[0] + cb[2]
                    && mouseY >= cb[1] && mouseY < cb[1] + cb[3];
            g.fill(cb[0], cb[1], cb[0] + cb[2], cb[1] + cb[3], hover ? 0xFF4A5263 : 0xFF2E3542);
            g.fill(cb[0], cb[1], cb[0] + cb[2], cb[1] + 1, 0xFF8A93A3);
            g.fill(cb[0], cb[1] + cb[3] - 1, cb[0] + cb[2], cb[1] + cb[3], 0xFF8A93A3);
            g.fill(cb[0], cb[1], cb[0] + 1, cb[1] + cb[3], 0xFF8A93A3);
            g.fill(cb[0] + cb[2] - 1, cb[1], cb[0] + cb[2], cb[1] + cb[3], 0xFF8A93A3);
            String label = "關閉";
            g.drawString(font, label, cb[0] + (cb[2] - font.width(label)) / 2, cb[1] + 5, 0xFFFFFF);
            g.flush();
            g.pose().popPose();
        }
    }

    // ---- 1.16.5 明細欄幾何（render 與點擊共用，窄視窗夾在圖區內）----
    private int detailBoxW() { return Math.max(90, Math.min(320, centerW() - 4 - 8)); }
    private int detailBoxH() {
        int areaH = Math.max(40, graphBottom() - graphTop());
        return Math.min(160, Math.max(64, areaH - 12));
    }
    private int detailBoxX() { return centerX() + 4; }
    private int detailBoxY() {
        int areaH = Math.max(40, graphBottom() - graphTop());
        return graphTop() + areaH - detailBoxH() - 4;
    }
    private boolean detailPanelVisible() {
        return tab == TAB_GRAPH && selectedEdge >= 0 && detailBoxY() > graphTop() + 4;
    }
    private int[] detailCloseBox() {
        // 命中區 44×18（組長規格至少 16×16）
        return new int[]{detailBoxX() + detailBoxW() - 50, detailBoxY() + 5, 44, 18};
    }
    private boolean inDetailPanel(double x, double y) {
        return detailPanelVisible()
                && x >= detailBoxX() && x < detailBoxX() + detailBoxW()
                && y >= detailBoxY() && y < detailBoxY() + detailBoxH();
    }

    /** 相機夾邊界：內容邊緣＋邊距不離開圖區太遠，拖不丟。 */
    private void clampPan(int areaW, int areaH) {
        double maxPanX = Math.max(0, graphExtent * zoom - areaW / 2.0 + 60);
        double maxPanY = Math.max(0, graphExtent * 0.82 * zoom - areaH / 2.0 + 60);
        panX = Math.max(-maxPanX, Math.min(maxPanX, panX));
        panY = Math.max(-maxPanY, Math.min(maxPanY, panY));
    }

    /** 靜態排斥：固定迭代把重疊標籤推開（同輸入同輸出；不夾回圖區，靠 scissor 裁切）。 */
    private void repelLabels(List<int[]> labels) {
        for (int iter = 0; iter < 60; iter++) {
            boolean moved = false;
            for (int i = 0; i < labels.size(); i++) {
                for (int j = i + 1; j < labels.size(); j++) {
                    int[] a = labels.get(i), b = labels.get(j);
                    int overlapX = Math.min(a[0] + a[2] + 4, b[0] + b[2] + 4) - Math.max(a[0] - 4, b[0] - 4);
                    int overlapY = Math.min(a[1] + 12, b[1] + 12) - Math.max(a[1] - 2, b[1] - 2);
                    if (overlapX <= 0 || overlapY <= 0) continue;
                    moved = true;
                    if (overlapY <= overlapX) {
                        int push = overlapY / 2 + 1;
                        if (a[1] <= b[1]) { a[1] -= push; b[1] += push; }
                        else { a[1] += push; b[1] -= push; }
                    } else {
                        int push = overlapX / 2 + 1;
                        if (a[0] <= b[0]) { a[0] -= push; b[0] += push; }
                        else { a[0] += push; b[0] -= push; }
                    }
                }
            }
            if (!moved) break;
        }
    }

    private int factorBlock(GuiGraphics g, int x, int y, String title, JsonArray factors, int wrapW) {
        for (String w : wrap(title, wrapW)) { g.drawString(font, w, x, y, 0xFFFFAA); y += 12; }
        for (JsonElement fe : factors) {
            JsonObject f = fe.getAsJsonObject();
            int v = f.get("value").getAsInt();
            g.drawString(font, trunc(str(f, "name") + " " + (v >= 0 ? "+" : "") + v
                            + (f.get("live").getAsBoolean() ? "（即時）" : ""), wrapW), x, y,
                    v >= 0 ? 0x88FF88 : 0xFF8888);
            y += 12;
        }
        return y;
    }

    private void renderHistory(GuiGraphics g) {
        int rx = centerX();
        g.drawString(font, "歷史年表（最近 20 條，滾輪捲動）", rx, 36, 0xFFFFAA);
        g.drawString(font, trunc("年表記大事：出生、死亡、復活、關係大變。", centerW() - 4),
                rx, 48, 0xAAAAAA);
        if (!data.has("history")) { g.drawString(font, "載入中…", rx, 64, 0xAAAAAA); return; }
        JsonArray hist = data.getAsJsonArray("history");
        int y = 64;
        int bottom = height - 30;
        histVisible = Math.max(1, (bottom - 8 - y) / 14 + 1);
        histMaxScroll = Math.max(0, hist.size() - histVisible);
        histScroll = Math.max(0, Math.min(histMaxScroll, histScroll));
        g.enableScissor(rx, 60, rx + centerW(), bottom);
        for (int i = hist.size() - 1 - histScroll; i >= 0; i--) {
            JsonObject h = hist.get(i).getAsJsonObject();
            g.drawString(font, trunc("第 " + h.get("day").getAsLong() + " 天｜" + str(h, "text"),
                    centerW() - 8), rx, y, 0xFFFFFF);
            y += 14;
            if (y > bottom - 8) break;
        }
        g.disableScissor();
        if (hist.size() > histVisible)
            drawScrollbar(g, rx + centerW() - 8, 64, bottom,
                    hist.size(), histVisible, histScroll);
        if (hist.isEmpty()) g.drawString(font, "還沒有大事發生", rx, y, 0xAAAAAA);
    }

    private boolean inGraphArea(double mouseX, double mouseY) {
        return tab == TAB_GRAPH && mouseX >= centerX() && mouseX < centerX() + centerW() - 4
                && mouseY >= graphTop() && mouseY < graphBottom();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int dir = scrollY < 0 ? 1 : -1;
        // 滑鼠在明細欄上：滾輪被明細欄消費（捲因子清單），不縮放背後地圖
        if (inDetailPanel(mouseX, mouseY)) {
            int maxScroll = Math.max(0, detailContentH - (detailBoxH() - 12));
            detailPanelScroll = Math.max(0, Math.min(maxScroll, detailPanelScroll + dir * 24));
            return true;
        }
        boolean inCenter = mouseX >= centerX() && mouseY >= 30 && mouseY < height - 30;
        if (mouseX < leftW() && mouseY >= 54 && mouseY < height - 48)
            listScroll = Math.max(0, listScroll + dir);
        else if (inGraphArea(mouseX, mouseY)) {
            // 滾輪縮放以滑鼠為錨點：滑鼠下的世界點不動，夾 0.4–1.6
            int areaW = centerW() - 4;
            int areaH = Math.max(40, graphBottom() - graphTop());
            int cx = centerX() + areaW / 2;
            int cy = graphTop() + areaH / 2;
            double wx = (mouseX - cx - panX) / zoom;
            double wy = (mouseY - cy - panY) / zoom;
            double newZoom = Math.max(0.4, Math.min(1.6, zoom * (scrollY > 0 ? 1.12 : 0.89)));
            panX = mouseX - cx - wx * newZoom;
            panY = mouseY - cy - wy * newZoom;
            zoom = newZoom;
            clampPan(areaW, areaH);
        }
        else if (inCenter && tab == TAB_HISTORY)
            histScroll = Math.max(0, Math.min(histMaxScroll, histScroll + dir));
        else if (inCenter && tab == TAB_DETAIL)
            detailScroll = Math.max(0, detailScroll + dir);
        else if (inCenter && tab == TAB_SUMMARY)
            factorScroll = Math.max(0, Math.min(summaryMaxScroll, factorScroll + dir));
        else if (inCenter && tab == TAB_ORG)
            orgScroll = Math.max(0, orgScroll + dir);
        else return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        List<JsonObject> rows = visibleRows();
        for (int[] box : rowBoxes) {
            if (inBox(mouseX, mouseY, box) && box[4] < rows.size()) {
                selected = str(rows.get(box[4]), "uuid");
                center = selected; selectedEdge = -1; factorScroll = 0;
                lastGraphCenter = center;
                resetGraphView();
                request(1);
                return true;
            }
        }
        // 1.16.6 P0-1：明細欄判斷排最前，欄內點擊一律吃掉；
        // 總覽排行列只在總覽分頁有效（activeTab 守門，舊座標殘留也不攔）
        if (button == 0 && inDetailPanel(mouseX, mouseY)) {
            // 1.16.5 明細欄：點「關閉」鈕關欄；點欄內其他處吞掉，
            // 不觸發欄下方的膠囊/節點，也不開始拖地圖
            if (inBox(mouseX, mouseY, detailCloseBox())) selectedEdge = -1;
            return true;
        }
        if (tab == TAB_SUMMARY) {
            for (int[] box : rankBoxes) {
                if (inBox(mouseX, mouseY, box)) { setSelectedEdge(box[4]); return true; }
            }
        }
        if (tab == TAB_ORG && button == 0) {
            for (int i = 0; i < orgBoxes.size(); i++) {
                if (inBox(mouseX, mouseY, orgBoxes.get(i)) && i < orgBoxTargets.size()) {
                    String[] t = orgBoxTargets.get(i);
                    orgTargetOrg = t[0]; orgTargetSquad = t[1]; orgTargetLabel = t[2];
                    return true;
                }
            }
        }
        if (button == 0 && inGraphArea(mouseX, mouseY)) {
            // 先記拖拉起點；放開時位移 <4px 才算點擊（節點/膠囊），否則是拖地圖
            graphDragging = true;
            dragStartX = dragLastX = mouseX;
            dragStartY = dragLastY = mouseY;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button,
                                double dragX, double dragY) {
        if (graphDragging && button == 0) {
            panX += mouseX - dragLastX;
            panY += mouseY - dragLastY;
            dragLastX = mouseX;
            dragLastY = mouseY;
            clampPan(centerW() - 4, Math.max(40, graphBottom() - graphTop()));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (graphDragging && button == 0) {
            graphDragging = false;
            double moved = Math.hypot(mouseX - dragStartX, mouseY - dragStartY);
            if (moved < 4 && tab == TAB_GRAPH && data.has("graph")) {
                JsonArray edges = data.getAsJsonObject("graph").getAsJsonArray("edges");
                for (int[] box : capsuleBoxes) {
                    if (inBox(mouseX, mouseY, box)) {
                        // 再點同一分數＝關閉明細欄；點別的分數＝換一條看
                        setSelectedEdge(selectedEdge == box[4] ? -1 : box[4]);
                        return true;
                    }
                }
                for (int[] box : nodeBoxes) {
                    if (inBox(mouseX, mouseY, box) && box[4] < edges.size()) {
                        JsonObject e = edges.get(box[4]).getAsJsonObject();
                        if (!str(e, "toUuid").isBlank()) {
                            center = str(e, "toUuid"); selected = center;
                            selectedEdge = -1; factorScroll = 0;
                            lastGraphCenter = center;
                            resetGraphView();
                            request(1);
                        }
                        return true;
                    }
                }
                // 點圖區空白處（沒點到膠囊/節點）＝關閉明細欄；拖拉不關
                if (selectedEdge >= 0 && !inDetailPanel(mouseX, mouseY)) selectedEdge = -1;
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private boolean inBox(double x, double y, int[] b) {
        return x >= b[0] && x <= b[0] + b[2] && y >= b[1] && y <= b[1] + b[3];
    }

    private void drawLine(GuiGraphics g, int x1, int y1, int x2, int y2, int color, int thick) {
        int steps = Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1));
        if (steps == 0) return;
        for (int i = 0; i <= steps; i += 2) {
            int x = x1 + (x2 - x1) * i / steps;
            int y = y1 + (y2 - y1) * i / steps;
            g.fill(x, y, x + thick, y + thick, color);
        }
    }

    private String trunc(String s, int maxWidth) {
        if (font.width(s) <= maxWidth) return s;
        return font.plainSubstrByWidth(s, Math.max(10, maxWidth - 8)) + "…";
    }

    private List<String> wrap(String s, int maxWidth) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isBlank()) return out;
        StringBuilder cur = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (!cur.isEmpty() && font.width(cur.toString() + c) > maxWidth) {
                out.add(cur.toString()); cur = new StringBuilder();
            }
            cur.append(c);
        }
        if (!cur.isEmpty()) out.add(cur.toString());
        return out;
    }

    private static String str(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    private static String emotionZh(String e) {
        return switch (e) {
            case "HAPPY" -> "開心";
            case "IRRITATED" -> "煩躁";
            case "SCARED" -> "害怕";
            case "SAD" -> "難過";
            default -> "平靜";
        };
    }
}
