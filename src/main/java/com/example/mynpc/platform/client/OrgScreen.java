package com.example.mynpc.platform.client;

import com.example.mynpc.core.ArmyLayout;
import com.example.mynpc.core.Formation;
import com.example.mynpc.core.OrgModel;
import com.example.mynpc.platform.network.BatonPayloads;
import com.example.mynpc.platform.network.MenuPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * 兵團畫面：「帶兵」看每一隊還有幾人、在做什麼並下令；「造兵」選組織、小隊、人數。
 * 指揮棒 Shift+右鍵和 N 選單「我的人」開的是同一個畫面，選中的隊也是同一份（存在 Server）。
 * 下令後畫面不關，結果顯示在下面那行字。
 */
public class OrgScreen extends Screen {
    private static final List<String> ORGS = List.of("王國兵團", "商會護衛", "賽博保全");
    private static final List<String> ORG_LABELS = List.of(
            "王國兵團（士兵＋魔法師）", "商會護衛（護送商隊）", "賽博保全（街道巡邏）");
    private static final List<String> SQUADS = List.of("第一小隊", "第二小隊", "第三小隊", "第四小隊");
    private static final int[] COUNT_PRESETS = {3, 5, 10, 15, 20, 30};
    private static final List<String> COUNT_LABELS = List.of(
            "3 人（小巡邏隊）", "5 人（小隊）", "10 人（標準兵團）",
            "15 人（加強連）", "20 人（大隊）", "30 人（滿編・上限）");
    private static final String[][] ORDERS = {{"跟我來", "FOLLOW"}, {"原地待命", "STAY"},
            {"在附近巡邏", "PATROL"}, {"解散（照作息）", "REST"}};

    private final boolean fromMenu;
    private Boolean recruiting; // null＝還沒收到名單，收到後沒有隊就開造兵
    private int orgIdx = 0, squadIdx = 0, countIdx = 1;
    private String status = "";
    private final UiComponents.Dropdown dropdown = new UiComponents.Dropdown();
    private final UiComponents.ScrollList list = new UiComponents.ScrollList();
    private int lastW = -1, lastH = -1;

    public OrgScreen() { this(true); }

    OrgScreen(boolean fromMenu) {
        super(Component.literal("兵團"));
        this.fromMenu = fromMenu;
        ClientBaton.send("state", "");
    }

    /** Server 回報：更新名單；有訊息就顯示在畫面上。 */
    void onState(String message) {
        if (!message.isBlank()) status = message;
        if (recruiting == null) recruiting = rows().isEmpty();
        if (font != null) init();
    }

    private static List<BatonPayloads.Row> rows() { return ClientBaton.state().rows(); }
    private boolean recruiting() { return recruiting != null ? recruiting : rows().isEmpty(); }
    private ArmyLayout layout() { return ArmyLayout.compute(width, height, rows().size()); }

    @Override
    protected void init() {
        if (width != lastW || height != lastH) { // resize 後下拉座標失效，關掉重開
            dropdown.close();
            lastW = width;
            lastH = height;
        }
        clearWidgets();
        ArmyLayout l = layout();
        int half = (l.innerW() - 4) / 2;
        boolean recruit = recruiting();
        tab(l.innerX(), l.tabsY(), half, l.rowH(), "帶兵", !recruit, false);
        tab(l.innerX() + half + 4, l.tabsY(), l.innerW() - half - 4, l.rowH(), "造兵", recruit, true);
        if (recruit) initRecruit(l);
        else initCommand(l, half);
        button(l.innerX(), l.bottomY(), half, l.rowH(), "拿指揮棒", UiButton.Kind.NORMAL, () -> ClientBaton.send("take", ""));
        button(l.innerX() + half + 4, l.bottomY(), l.innerW() - half - 4, l.rowH(), fromMenu ? "← 回選單" : "關閉（Esc）",
                UiButton.Kind.QUIET, this::leave);
    }

    private void tab(int x, int y, int w, int h, String label, boolean on, boolean recruit) {
        button(x, y, w, h, label, on ? UiButton.Kind.SELECTED : UiButton.Kind.NORMAL,
                () -> { recruiting = recruit; status = ""; dropdown.close(); init(); });
    }

    private void initCommand(ArmyLayout l, int half) {
        var rows = rows();
        list.clamp(rows.size(), l.visible());
        int listW = l.innerW() - (rows.size() > l.visible() ? 8 : 0);
        for (int i = 0; i < l.visible() && list.offset + i < rows.size(); i++) {
            int idx = list.offset + i;
            var r = rows.get(idx);
            String text = r.label() + "　" + r.count() + " 人　" + r.order();
            button(l.innerX(), l.listY(i), listW, l.rowH(), font.plainSubstrByWidth(text, listW - 8),
                    idx == ClientBaton.state().selected() ? UiButton.Kind.SELECTED : UiButton.Kind.QUIET,
                    () -> ClientBaton.send("select", r.orgId() + "|" + r.squadId()));
        }
        boolean any = ClientBaton.selectedRow() != null;
        for (int i = 0; i < ORDERS.length; i++) {
            String order = ORDERS[i][1];
            button(l.innerX() + i % 2 * (half + 4), l.orderY(i / 2), i % 2 == 0 ? half : l.innerW() - half - 4, l.rowH(), ORDERS[i][0],
                    i == 0 ? UiButton.Kind.PRIMARY : UiButton.Kind.NORMAL, () -> ClientBaton.send("order", order)).active = any;
        }
        var kinds = Formation.Kind.values();
        int third = (l.innerW() - 4 * (kinds.length - 1)) / kinds.length;
        for (int i = 0; i < kinds.length; i++) {
            var k = kinds[i];
            button(l.innerX() + i * (third + 4), l.orderY(2), third, l.rowH(), k.label,
                    k.name().equals(ClientBaton.state().formation()) ? UiButton.Kind.SELECTED : UiButton.Kind.NORMAL,
                    () -> ClientBaton.send("form", k.name()));
        }
    }

    private void initRecruit(ArmyLayout l) {
        int x = l.innerX(), w = l.innerW(), step = l.rowH() + l.gap(), y = l.bodyY();
        var look = OrgModel.batchLook(ORGS.get(orgIdx));
        // 主按鈕先放，下拉打開時蓋在它上面
        button(x, y + 3 * step, w, l.rowH(), "⚔ 造 " + COUNT_PRESETS[countIdx] + " 人（" + look.captain() + "＋" + look.soldier()
                + (look.mage().isEmpty() ? "" : "＋" + look.mage()) + "）", UiButton.Kind.PRIMARY, () -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("org", "{\"op\":\"batch\",\"org\":\"" + ORGS.get(orgIdx)
                    + "\",\"squad\":\"" + SQUADS.get(squadIdx) + "\",\"count\":" + COUNT_PRESETS[countIdx] + "}"));
            recruiting = false;
        });
        addDropdown("org", x, y, w, l.rowH(), "組織：" + ORGS.get(orgIdx), ORG_LABELS, orgIdx, i -> orgIdx = i);
        addDropdown("squad", x, y + step, w, l.rowH(), "編入：" + SQUADS.get(squadIdx), SQUADS, squadIdx, i -> squadIdx = i);
        addDropdown("count", x, y + 2 * step, w, l.rowH(), "人數：" + COUNT_LABELS.get(countIdx), COUNT_LABELS, countIdx, i -> countIdx = i);
    }

    private UiButton button(int x, int y, int w, int h, String label, UiButton.Kind kind, Runnable run) {
        return addRenderableWidget(UiButton.of(Component.literal(label), b -> run.run()).bounds(x, y, w, h).kind(kind).build());
    }

    /** 下拉選單：共用 UiComponents.Dropdown，選項由它畫、點擊在 mouseClicked 派送。 */
    private void addDropdown(String key, int x, int y, int w, int h, String label, List<String> options, int selected, IntConsumer pick) {
        button(x, y, w, h, label + " ▼", UiButton.Kind.NORMAL,
                () -> { dropdown.toggle(key, x, y, w, h, height, options, selected, pick); init(); });
    }

    private void leave() { Minecraft.getInstance().setScreen(fromMenu ? new MenuScreen(true) : null); }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (!dropdown.open()) return super.mouseClicked(mx, my, button);
        int rowH = layout().rowH();
        if (!dropdown.contains(mx, my, rowH)) dropdown.close(); // 點外關閉並吃掉，不穿透底下按鈕
        else {
            int idx = button == 0 ? dropdown.indexAt(mx, my, rowH) : -1;
            if (idx < 0) return true; // 縫隙/邊框也吃掉
            var pick = dropdown.pick;
            dropdown.close();
            pick.accept(idx);
        }
        init();
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        ArmyLayout l = layout();
        if (dropdown.open()) {
            if (dropdown.contains(mx, my, l.rowH()) && dropdown.scrollBy(sy < 0 ? 1 : -1)) init();
            return true; // 下拉開著時滾輪不穿透
        }
        if (!recruiting() && my >= l.bodyY() && my < l.orderY(0)) {
            if (list.scrollBy(sy < 0 ? 1 : -1, rows().size(), l.visible())) init();
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (dropdown.open()) { dropdown.close(); init(); } // Esc 先關下拉
            else leave();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.renderBackground(g, mouseX, mouseY, pt);
        ArmyLayout l = layout();
        UiComponents.panel(g, l.x(), l.top(), l.w(), l.h(), ArmyLayout.TITLE_H);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        ArmyLayout l = layout();
        g.drawCenteredString(font, "⚔ 兵團", width / 2, l.top() + 6, 0xFFFFFF);
        String line = status;
        if (recruiting()) {
            if (line.isBlank()) line = "隊長有光環，魔法師會放魔法；人會出現在你身邊";
        } else {
            var rows = rows();
            for (int i = 0; i < l.visible() && list.offset + i < rows.size(); i++) { // 每列底邊一條血量
                var r = rows.get(list.offset + i);
                int barW = l.innerW() - (rows.size() > l.visible() ? 8 : 0) - 4, y = l.listY(i) + l.rowH() - 3;
                if (r.count() > 0) g.fill(l.innerX() + 2, y, l.innerX() + 2 + barW * r.hp() / 100, y + 1,
                        r.hp() > 60 ? 0xFF4CAF6D : r.hp() > 30 ? 0xFFE0A83A : 0xFFD9534F);
            }
            list.renderScrollbar(g, l.innerX() + l.innerW() - 5, l.bodyY(), l.listY(l.visible()) - 1, rows.size(), l.visible());
            if (rows.isEmpty()) g.drawCenteredString(font, ClientBaton.state().selected() == ClientBaton.NO_PERMISSION
                    ? "指揮兵團需要 OP 權限" : "還沒有小隊，先到「造兵」做一隊", width / 2, l.listY(0) + 4, 0xC4CAD3);
            if (line.isBlank()) line = "人數只算附近的；拿指揮棒可以直接指地點和怪物";
        }
        g.drawCenteredString(font, font.plainSubstrByWidth(line, l.innerW()), width / 2, l.statusY() + 1, 0xFFD75E);
        dropdown.render(g, font, mouseX, mouseY, l.rowH()); // 最高 z，蓋在按鈕上
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
