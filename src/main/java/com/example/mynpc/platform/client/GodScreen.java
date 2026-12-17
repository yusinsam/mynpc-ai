package com.example.mynpc.platform.client;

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
 * 1.8.4 上帝視角重做（組長方案）：
 * 寬版（width>=600）三欄 24% / 48% / 28%——左清單（搜尋＋列高 26）、
 * 中詳情＋關係圖、右資訊欄永遠有內容（沒選邊時顯示總覽＋關係排行，
 * 選邊後顯示雙向因子），不再出現右側一大片空白。
 * 關係圖雙層同心圓，依畫面大小自適應每頁 8/12/18 條（1.16.2 真機回報
 * 「面板還是一坨」：小視窗塞 18 條必重疊，改少條＋短名＋分數只標重點），
 * 標籤靜態排斥（固定迭代推開重疊標籤，確定性、無動畫抖動）。
 * 窄版（width<600，Scale 大）：兩欄——左清單、中圖，右欄改底部抽屜
 * 永遠顯示總覽/因子摘要。
 * 兩段式拉取、seq＋uuid 防舊快照、法則 Server 確認才翻轉（同 1.6）。
 */
public class GodScreen extends Screen {
    private static final String[] TABS = {"詳情", "關係圖", "歷史年表", "世界法則"}; // 1.16.3 分頁：詳情與關係圖分開，不再擠一坨
    private static final int ROW_H = 26;
    private static final int INNER_MAX = 6;
    private static final int OUTER_MAX = 12;
    private JsonObject data = new JsonObject();
    private int tab = 0;
    private int page = 0;
    private int seq = 1;
    private int appliedSeq = 0;
    private String selected = "";
    private String center = "";
    private int selectedEdge = -1;
    private int graphPage = 0;
    private int listScroll = 0;
    private int detailScroll = 0;
    private int factorScroll = 0;
    private int histScroll = 0;
    private boolean aliveOnly = false;
    private String searchText = "";
    private EditBox searchBox;
    // 1.13.3 P0：建構子 applySnapshot 時 Screen.init(mc,w,h) 尚未執行、
    // font/width/height 未就緒，此時 rebuildWidgets 會用 null font 建 EditBox，
    // 之後 setScreen 的 init() 又疊加一組 widget，舊的 null-font EditBox
    // 第一次 render 就 NPE 崩 Client。快照先存資料，init 後才 rebuild。
    private boolean widgetsReady = false;
    private final List<int[]> rowBoxes = new ArrayList<>();
    private final List<int[]> nodeBoxes = new ArrayList<>();
    private final List<int[]> capsuleBoxes = new ArrayList<>();
    private final List<int[]> rankBoxes = new ArrayList<>();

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
            // selected 已不在名冊時接受 Server 回的第一隻，不刪 detail 造成 tick 狂送封包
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
            // 建構子階段只存快照；widget 由 setScreen 後的 init() 依 data 建立
            if (widgetsReady && font != null) rebuildWidgets();
        } catch (Exception ignored) {
        }
    }

    private int tickCount = 0;

    @Override
    public void tick() {
        super.tick();
        if (!selected.isBlank() && !data.has("detail") && ++tickCount % 20 == 0) request(1);
    }

    private void request(int kind) {
        seq++;
        PacketDistributor.sendToServer(new GodPayloads.Request(kind, page, selected, center, seq));
    }

    private void action(String action, String uuid, String value) {
        seq++;
        PacketDistributor.sendToServer(new GodPayloads.Action(action, uuid, value, seq));
    }

    // ---- 三欄幾何：24 / 48 / 28；窄版兩欄＋底部抽屜 ----
    private boolean narrow() { return width < 600; }
    private int leftW() { return narrow() ? Math.max(96, Math.min(150, width * 32 / 100)) : width * 24 / 100; }
    private int centerX() { return leftW() + 6; }
    private int centerW() { return narrow() ? width - centerX() - 6 : width * 48 / 100 - 12; }
    private int rightX() { return narrow() ? centerX() : leftW() + width * 48 / 100 + 6; }
    private int rightW() { return narrow() ? centerW() : width - rightX() - 6; }
    private int drawerH() { return narrow() ? 74 : 0; }
    private int graphTop() { return Math.max(104, Math.min(148, height * 36 / 100)); }
    private int graphBottom() { return height - 30 - drawerH(); }
    private int graphPageSize() {
        if (centerW() < 300 || height < 320) return 8;
        if (centerW() < 400) return 12;
        return INNER_MAX + OUTER_MAX;
    }
    /** 標籤只顯示名字本體（去掉「阿嬤商人・」這類前綴），小圖才塞得下。 */
    private static String shortName(String name) {
        int i = name == null ? -1 : name.lastIndexOf('・');
        return i >= 0 && i + 1 < name.length() ? name.substring(i + 1) : (name == null ? "" : name);
    }

    @Override
    protected void init() {
        if (font == null) return; // 未經 Screen.init(mc,w,h)：不建 widget，等正式 init
        widgetsReady = true;
        int lw = leftW();
        // 左欄搜尋框
        searchBox = new EditBox(font, 6, 30, lw - 12, 18, Component.literal("搜尋"));
        searchBox.setHint(Component.literal("搜尋名字/職業…"));
        searchBox.setMaxLength(32);
        searchBox.setValue(searchText);
        searchBox.setResponder(v -> { searchText = v; listScroll = 0; });
        addRenderableWidget(searchBox);
        // 頁籤（中欄頂）＋重新整理/關閉（右欄頂；窄版擠在主欄右）
        int tabAreaW = narrow() ? centerW() - 96 : centerW();
        int tabW = Math.max(20, (tabAreaW - 12) / 4); // 窄版不壓到重新整理/關閉
        for (int i = 0; i < TABS.length; i++) {
            final int t = i;
            String label = tabW < 44 ? new String[]{"詳情", "關係", "年表", "法則"}[i] : TABS[i];
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                        tab = t;
                        if (t == 2) request(2);
                        rebuildWidgets();
                    }).bounds(centerX() + i * (tabW + 4), 6, tabW, 18).build());
        }
        int btnX = narrow() ? width - 96 : rightX();
        int btnW = narrow() ? 44 : (rightW() - 4) / 2;
        addRenderableWidget(Button.builder(Component.literal("重新整理"),
                b -> { request(0); request(1); }).bounds(btnX, 6, btnW, 18).build());
        addRenderableWidget(Button.builder(Component.literal("關閉"), b -> onClose())
                .bounds(btnX + btnW + 4, 6, btnW, 18).build());
        // 左欄底部
        addRenderableWidget(Button.builder(Component.literal(aliveOnly ? "只看存活：開" : "只看存活：關"),
                b -> { aliveOnly = !aliveOnly; listScroll = 0; rebuildWidgets(); })
                .bounds(6, height - 44, lw - 12, 18).build());
        addRenderableWidget(Button.builder(Component.literal("上一頁"),
                b -> { if (page > 0) { page--; request(0); } })
                .bounds(6, height - 24, (lw - 16) / 2, 18).build());
        addRenderableWidget(Button.builder(Component.literal("下一頁"),
                b -> { page++; request(0); })
                .bounds(10 + (lw - 16) / 2, height - 24, (lw - 16) / 2, 18).build());
        if ((tab == 0 || tab == 1) && data.has("detail")) {
            String uuid = str(data.getAsJsonObject("detail"), "uuid");
            int by = height - 24;
            addRenderableWidget(Button.builder(Component.literal("傳送"),
                    b -> action("teleport", uuid, "")).bounds(centerX(), by, 52, 18).build());
            addRenderableWidget(Button.builder(Component.literal("編輯"),
                    b -> action("edit", uuid, "")).bounds(centerX() + 56, by, 52, 18).build());
            if (tab == 1) addRenderableWidget(Button.builder(Component.literal("< 圖"),
                    b -> { if (graphPage > 0) graphPage--; })
                    .bounds(centerX() + centerW() - 108, by, 52, 18).build());
            if (tab == 1) addRenderableWidget(Button.builder(Component.literal("圖 >"),
                    b -> graphPage++).bounds(centerX() + centerW() - 52, by, 52, 18).build());
        }
        if (tab == 3 && data.has("rules")) {
            JsonArray rules = data.getAsJsonArray("rules");
            int bw = Math.min(200, centerW() - 8);
            int ruleStep = rules.isEmpty() ? 26
                    : Math.max(18, Math.min(26, (height - 66) / rules.size()));
            for (int i = 0; i < rules.size(); i++) {
                JsonObject r = rules.get(i).getAsJsonObject();
                String name = str(r, "name");
                boolean on = r.get("on").getAsBoolean();
                addRenderableWidget(Button.builder(
                        Component.literal(str(r, "label") + "：" + (on ? "開" : "關")),
                        b -> action("rule", "", name))
                        .bounds(centerX(), 58 + i * ruleStep, bw, ruleStep - 4).build());
            }
        }
    }

    @Override public void onClose() { action("close", "", ""); super.onClose(); }
    @Override public boolean isPauseScreen() { return false; }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        int lw = leftW();
        g.fill(0, 0, lw, height, 0xD0181818);
        g.fill(lw, 0, narrow() ? width : rightX() - 6, height, 0xC0101010);
        if (!narrow()) g.fill(rightX() - 6, 0, width, height, 0xD014141C);
        super.render(g, mouseX, mouseY, partial);
        g.drawString(font, "上帝視角", 8, 10, 0xFFFFCC44);
        renderList(g, mouseX, mouseY);
        switch (tab) {
            case 0 -> renderDetail(g);
            case 1 -> renderGraphPage(g);
            case 2 -> renderHistory(g);
            case 3 -> g.drawString(font, trunc("世界法則（Server 確認後才翻轉，立即生效並存檔）",
                    centerW()), centerX(), 36, 0xFFFFAA);
            default -> { }
        }
        renderRightPanel(g, mouseX, mouseY);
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
        g.drawString(font, trunc("共 " + total + " 隻 " + (page + 1) + "/" + pages + " 頁"
                + (searchText.isBlank() ? "" : "（符合 " + rows.size() + "）"), lw - 14),
                8, 54, 0xFFFFAA);
        int listTop = 68;
        int listBottom = height - 48;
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
        if (rows.size() > maxRows) g.drawString(font,
                "滾輪捲動 " + (listScroll + 1) + "-" + Math.min(rows.size(), listScroll + maxRows)
                        + "/" + rows.size(), 8, listBottom - 1, 0x777777);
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
                + " 對你好感 " + d.get("affinity").getAsInt() + " 行為 " + str(d, "behavior")
                + (d.has("health") ? " 血量 " + d.get("health").getAsInt() + "/" + d.get("maxHealth").getAsInt() : ""));
        lines.add("特質 " + str(d, "traits") + " 位置 " + str(d, "dimension")
                + " (" + d.get("x").getAsInt() + "," + d.get("y").getAsInt() + "," + d.get("z").getAsInt() + ")");
        if (!str(d, "persona").isBlank()) lines.add("人設：" + str(d, "persona"));
        if (!str(d, "memory").isBlank()) lines.add("記憶：" + str(d, "memory"));
        int bottom = height - 30 - drawerH();
        List<String> wrapped = new ArrayList<>();
        for (String line : lines) wrapped.addAll(wrap(line, centerW() - 4));
        int visible = Math.max(1, (bottom - 34) / 12);
        detailScroll = Math.max(0, Math.min(Math.max(0, wrapped.size() - visible), detailScroll));
        int y = 34;
        for (int i = detailScroll; i < Math.min(wrapped.size(), detailScroll + visible); i++) {
            g.drawString(font, wrapped.get(i), rx, y, 0xFFFFFF); y += 12;
        }
        if (wrapped.size() > visible) {
            g.drawString(font, "（詳情滾輪捲動 " + (detailScroll + 1) + "/"
                    + wrapped.size() + " 行）", rx, bottom - 2, 0x888888);
        }
    }

    /** 1.16.3 關係圖獨立分頁：整欄都是圖，不跟詳情文字搶空間。 */
    private void renderGraphPage(GuiGraphics g) {
        int rx = centerX();
        if (!data.has("graph")) { g.drawString(font, "載入關係圖中…", rx, 40, 0xFFFFFF); return; }
        renderGraph(g, rx, 48);
    }

    /** 邊依 |好感| 排序的索引（內圈最強、外圈其餘；保留原索引供選邊）。 */
    private List<Integer> rankedEdges(JsonArray edges) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < edges.size(); i++) idx.add(i);
        idx.sort(Comparator.comparingInt(
                (Integer i) -> -Math.abs(edges.get(i).getAsJsonObject().get("affinity").getAsInt())));
        return idx;
    }

    private void renderGraph(GuiGraphics g, int rx, int top) {
        nodeBoxes.clear(); capsuleBoxes.clear();
        if (!data.has("graph")) return;
        JsonObject graph = data.getAsJsonObject("graph");
        JsonArray edges = graph.getAsJsonArray("edges");
        int pageSize = graphPageSize();
        int graphPages = Math.max(1, (edges.size() + pageSize - 1) / pageSize);
        graphPage = Math.max(0, Math.min(graphPages - 1, graphPage));
        g.drawString(font, trunc(str(graph, "centerName")
                        + " 眼中的大家（內圈最親/最仇，點分數看理由）圖 "
                        + (graphPage + 1) + "/" + graphPages, centerW() - 4),
                rx, top - 2, 0xFFFFAA);
        List<Integer> ranked = rankedEdges(edges);
        int from = graphPage * pageSize;
        int count = Math.min(pageSize, ranked.size() - from);
        int areaX = rx, areaW = centerW() - 4;
        int areaY = top + 14, areaH = Math.max(40, graphBottom() - areaY);
        g.enableScissor(areaX, areaY - 2, areaX + areaW, areaY + areaH);
        int cx = areaX + areaW / 2;
        int cy = areaY + areaH / 2;
        int outerRX = Math.max(52, areaW / 2 - 46);
        int outerRY = Math.max(40, areaH / 2 - 18);
        int innerRX = Math.max(30, outerRX * 52 / 100);
        int innerRY = Math.max(24, outerRY * 52 / 100);
        int innerCount = Math.min(count <= 8 ? 3 : count <= 12 ? 4 : INNER_MAX, count);
        int outerCount = count - innerCount;
        // 先算節點與標籤位置，再靜態排斥標籤，最後才畫（確定性）
        record Node(int edgeIdx, int nx, int ny, double ang, boolean inner) { }
        List<Node> nodes = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            boolean inner = k < innerCount;
            int ringIdx = inner ? k : k - innerCount;
            int ringSize = inner ? innerCount : outerCount;
            double ang = 2 * Math.PI * ringIdx / Math.max(1, ringSize)
                    - Math.PI / 2 + (inner ? 0 : Math.PI / Math.max(1, ringSize));
            int nx = cx + (int) ((inner ? innerRX : outerRX) * Math.cos(ang));
            int ny = cy + (int) ((inner ? innerRY : outerRY) * Math.sin(ang));
            nodes.add(new Node(ranked.get(from + k), nx, ny, ang, inner));
        }
        // 標籤初始位置（往外推）＋靜態排斥
        List<int[]> labels = new ArrayList<>(); // x,y,w
        for (Node n : nodes) {
            JsonObject e = edges.get(n.edgeIdx()).getAsJsonObject();
            String label = trunc(shortName(str(e, "toName")), 42);
            int lw2 = font.width(label);
            double cos = Math.cos(n.ang()), sin = Math.sin(n.ang());
            int lx, ly;
            if (cos > 0.45) { lx = n.nx() + 8; ly = n.ny() - 4; }
            else if (cos < -0.45) { lx = n.nx() - 8 - lw2; ly = n.ny() - 4; }
            else if (sin < 0) { lx = n.nx() - lw2 / 2; ly = n.ny() - 16; }
            else { lx = n.nx() - lw2 / 2; ly = n.ny() + 8; }
            labels.add(new int[]{lx, ly, lw2});
        }
        repelLabels(labels, areaX, areaY, areaX + areaW, areaY + areaH);
        for (int k = 0; k < nodes.size(); k++) {
            Node n = nodes.get(k);
            JsonObject e = edges.get(n.edgeIdx()).getAsJsonObject();
            int aff = e.get("affinity").getAsInt();
            int color = e.get("gone").getAsBoolean() ? 0xFF555555
                    : aff >= 25 ? 0xFF44CC44 : aff <= -25 ? 0xFFCC4444 : 0xFF999999;
            drawLine(g, cx, cy, n.nx(), n.ny(), color, 1 + Math.min(3, Math.abs(aff) / 25));
            int off = (k % 2 == 0 ? 8 : -8);
            int mx = (cx + n.nx()) / 2 + (int) (-Math.sin(n.ang()) * off);
            int my = (cy + n.ny()) / 2 + (int) (Math.cos(n.ang()) * off);
            String score = String.valueOf(aff);
            int cw = font.width(score) + 8;
            // 分數膠囊只標內圈/強關係/選中，其餘只畫線與名字，畫面不糊成一坨
            if (n.inner() || Math.abs(aff) >= 25 || n.edgeIdx() == selectedEdge) {
                g.fill(mx - cw / 2, my - 6, mx + cw / 2, my + 6, aff >= 0 ? 0xFF2E6B2E : 0xFF7A2E2E);
                if (n.edgeIdx() == selectedEdge) g.fill(mx - cw / 2, my - 8, mx + cw / 2, my - 6, 0xFFFFFF44);
                g.drawString(font, score, mx - font.width(score) / 2, my - 4, 0xFFFFFF);
            }
            capsuleBoxes.add(new int[]{mx - cw / 2, my - 7, cw, 14, n.edgeIdx()});
            g.fill(n.nx() - 4, n.ny() - 4, n.nx() + 5, n.ny() + 5, color);
            int[] lb = labels.get(k);
            String label = trunc(shortName(str(e, "toName")), 42);
            g.fill(lb[0] - 2, lb[1] - 1, lb[0] + lb[2] + 2, lb[1] + 10, 0x90000000);
            g.drawString(font, label, lb[0], lb[1],
                    e.get("gone").getAsBoolean() ? 0x777777 : 0xFFFFFF);
            nodeBoxes.add(new int[]{Math.min(n.nx() - 10, lb[0]), Math.min(n.ny() - 10, lb[1]),
                    Math.max(24, lb[2] + 12), 30, n.edgeIdx()});
        }
        g.fill(cx - 6, cy - 6, cx + 7, cy + 7, 0xFFFFCC44);
        String cname = trunc(str(graph, "centerName"), 72);
        int cwx = font.width(cname);
        g.fill(cx - cwx / 2 - 2, cy - 22, cx + cwx / 2 + 2, cy - 10, 0xC0000000);
        g.drawString(font, cname, cx - cwx / 2, cy - 20, 0xFFFFCC44);
        if (edges.isEmpty()) g.drawString(font, "這隻還沒有關係邊", cx - 40, cy + 26, 0xAAAAAA);
        g.disableScissor();
    }

    /** 靜態排斥：固定 60 次迭代把重疊標籤推開並夾回圖區（同輸入同輸出）。 */
    private void repelLabels(List<int[]> labels, int minX, int minY, int maxX, int maxY) {
        for (int[] lb : labels) clampLabel(lb, minX, minY, maxX, maxY);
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
                    clampLabel(a, minX, minY, maxX, maxY);
                    clampLabel(b, minX, minY, maxX, maxY);
                }
            }
            if (!moved) break;
        }
    }

    private void clampLabel(int[] lb, int minX, int minY, int maxX, int maxY) {
        lb[0] = Math.max(minX, Math.min(lb[0], Math.max(minX, maxX - lb[2])));
        lb[1] = Math.max(minY, Math.min(lb[1], Math.max(minY, maxY - 11)));
    }

    /** 右欄（寬版）/底部抽屜（窄版）：永遠有內容。 */
    private void renderRightPanel(GuiGraphics g, int mouseX, int mouseY) {
        rankBoxes.clear();
        int px = rightX();
        int pw = rightW();
        int py = narrow() ? height - 30 - drawerH() : 30;
        int pBottom = height - 30;
        if (narrow()) g.fill(px - 4, py - 2, width - 2, pBottom, 0xA0000000);
        int wrapW = Math.max(60, pw - 6);
        g.enableScissor(px, py, px + pw, pBottom);
        int y = py + 2 - factorScroll * 12;
        if (tab == 1 && selectedEdge >= 0 && data.has("graph")
                && selectedEdge < data.getAsJsonObject("graph").getAsJsonArray("edges").size()) {
            JsonObject graph = data.getAsJsonObject("graph");
            JsonArray edges = graph.getAsJsonArray("edges");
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
                factorBlock(g, px, y, str(e, "toName") + " → " + str(graph, "centerName")
                        + " 合計 " + e.get("reverseAffinity").getAsInt(),
                        e.getAsJsonArray("reverseFactors"), wrapW);
            } else {
                g.drawString(font, trunc(str(e, "toName") + " → 中心：無紀錄", wrapW), px, y, 0xAAAAAA);
            }
        } else {
            // 預設總覽：選中 NPC 摘要＋關係排行（可點）/法則狀態/年表說明
            y = renderSummary(g, px, y, wrapW, mouseX, mouseY, pBottom);
        }
        g.disableScissor();
    }

    private int renderSummary(GuiGraphics g, int px, int y, int wrapW,
                              int mouseX, int mouseY, int pBottom) {
        int total = data.has("total") ? data.get("total").getAsInt() : 0;
        long day = data.has("day") ? data.get("day").getAsLong() : 0;
        g.drawString(font, trunc("總覽：第 " + day + " 天・共 " + total + " 隻 NPC", wrapW),
                px, y, 0xFFFFAA);
        y += 14;
        if (data.has("detail")) {
            JsonObject d = data.getAsJsonObject("detail");
            for (String line : new String[]{
                    "目前選：" + str(d, "name") + "（" + str(d, "profession") + "）",
                    "情緒 " + emotionZh(str(d, "emotion")) + "・耐心 "
                            + d.get("patience").getAsInt() + "/" + d.get("patienceMax").getAsInt()
                            + "・對你好感 " + d.get("affinity").getAsInt(),
                    "關係邊 " + (d.has("edgeCount") ? d.get("edgeCount").getAsInt() : 0) + " 條"}) {
                if (y + 12 > pBottom) break;
                g.drawString(font, trunc(line, wrapW), px, y, 0xFFFFFF); y += 12;
            }
            if (!str(d, "pinned").isBlank()) {
                for (String w : wrap("釘選記憶：" + str(d, "pinned"), wrapW)) {
                    if (y + 12 > pBottom) break;
                    g.drawString(font, w, px, y, 0xBBBBBB); y += 12;
                }
            }
        } else {
            g.drawString(font, "點左邊清單選一隻 NPC", px, y, 0xAAAAAA); y += 12;
        }
        y += 4;
        if (tab == 3 && data.has("rules")) {
            g.drawString(font, "法則目前狀態：", px, y, 0xFFFFAA); y += 13;
            for (JsonElement el : data.getAsJsonArray("rules")) {
                JsonObject r = el.getAsJsonObject();
                boolean on = r.get("on").getAsBoolean();
                g.drawString(font, trunc((on ? "✔ " : "✘ ") + str(r, "label"), wrapW),
                        px, y, on ? 0x88FF88 : 0xFF8888);
                y += 12;
            }
            for (String w : wrap("關掉法則會立刻影響全世界 NPC 行為並存檔，想清楚再按。", wrapW)) {
                g.drawString(font, w, px, y, 0xAAAAAA); y += 12;
            }
            return y;
        }
        if (tab == 2) {
            for (String w : wrap("年表記大事：出生、死亡、復活、關係大變。滾輪捲動中欄看更早的紀錄。", wrapW)) {
                g.drawString(font, w, px, y, 0xAAAAAA); y += 12;
            }
            return y;
        }
        if (tab == 1 && data.has("graph")) {
            JsonArray edges = data.getAsJsonObject("graph").getAsJsonArray("edges");
            g.drawString(font, "關係排行（點一條看理由）：", px, y, 0xFFFFAA); y += 13;
            if (edges.isEmpty()) {
                g.drawString(font, "還沒有關係邊", px, y, 0xAAAAAA); y += 12;
            }
            for (int idx : rankedEdges(edges)) {
                if (y + 12 > pBottom) break;
                JsonObject e = edges.get(idx).getAsJsonObject();
                int aff = e.get("affinity").getAsInt();
                if (mouseX >= px && mouseX < px + wrapW && mouseY >= y - 1 && mouseY < y + 11)
                    g.fill(px - 2, y - 1, px + wrapW, y + 11, 0x40FFFFFF);
                g.drawString(font, trunc((aff >= 0 ? "+" : "") + aff + " "
                                + str(e, "toName") + "（" + str(e, "type") + "）", wrapW),
                        px, y, aff >= 25 ? 0x88FF88 : aff <= -25 ? 0xFF8888 : 0xDDDDDD);
                rankBoxes.add(new int[]{px, y - 1, wrapW, 12, idx});
                y += 13;
            }
        }
        return y;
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
        if (!data.has("history")) { g.drawString(font, "載入中…", rx, 52, 0xAAAAAA); return; }
        JsonArray hist = data.getAsJsonArray("history");
        histScroll = Math.max(0, Math.min(Math.max(0, hist.size() - 1), histScroll));
        int y = 54;
        int bottom = height - 30 - drawerH();
        g.enableScissor(rx, 50, rx + centerW(), bottom);
        for (int i = hist.size() - 1 - histScroll; i >= 0; i--) {
            JsonObject h = hist.get(i).getAsJsonObject();
            g.drawString(font, trunc("第 " + h.get("day").getAsLong() + " 天｜" + str(h, "text"),
                    centerW() - 8), rx, y, 0xFFFFFF);
            y += 14;
            if (y > bottom - 8) break;
        }
        g.disableScissor();
        if (hist.isEmpty()) g.drawString(font, "還沒有大事發生", rx, y, 0xAAAAAA);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int dir = scrollY < 0 ? 1 : -1;
        if (mouseX < leftW()) listScroll = Math.max(0, listScroll + dir);
        else if (!narrow() && mouseX >= rightX()) factorScroll = Math.max(0, Math.min(40, factorScroll + dir));
        else if (tab == 2) histScroll = Math.max(0, histScroll + dir);
        else if (tab == 0) detailScroll = Math.max(0, detailScroll + dir);
        else if (tab == 1) factorScroll = Math.max(0, Math.min(40, factorScroll + dir));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        List<JsonObject> rows = visibleRows();
        for (int[] box : rowBoxes) {
            if (inBox(mouseX, mouseY, box) && box[4] < rows.size()) {
                selected = str(rows.get(box[4]), "uuid");
                center = selected; selectedEdge = -1; graphPage = 0; factorScroll = 0;
                request(1);
                return true;
            }
        }
        for (int[] box : rankBoxes) {
            if (inBox(mouseX, mouseY, box)) { selectedEdge = box[4]; factorScroll = 0; return true; }
        }
        if (tab == 1 && data.has("graph")) {
            JsonArray edges = data.getAsJsonObject("graph").getAsJsonArray("edges");
            for (int[] box : capsuleBoxes) {
                if (inBox(mouseX, mouseY, box)) { selectedEdge = box[4]; factorScroll = 0; return true; }
            }
            for (int[] box : nodeBoxes) {
                if (inBox(mouseX, mouseY, box)) {
                    JsonObject e = edges.get(box[4]).getAsJsonObject();
                    if (!str(e, "toUuid").isBlank()) {
                        center = str(e, "toUuid"); selected = center;
                        selectedEdge = -1; graphPage = 0; factorScroll = 0; request(1);
                    }
                    return true;
                }
            }
        }
        return false;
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
            cur.append(c);
            if (font.width(cur.toString()) > maxWidth) {
                out.add(cur.toString()); cur = new StringBuilder();
            }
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
            case "AFRAID" -> "害怕";
            case "SAD" -> "難過";
            default -> "平靜";
        };
    }
}
