package com.example.mynpc.platform.client;

import com.example.mynpc.platform.network.MenuPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * Slice2 組織兵團 UI：批次造兵、組織/小隊、命令。Server 權威。
 * alpha1.16 人卡稽核：組織/小隊/人數不再「點切換」循環按（人數舊版點 +1、
 * Shift 點 -1，要 30 人得點 20 下且看不到全部選項），一律走共用
 * UiComponents.Dropdown 下拉選單；人數改預設檔位（3/5/10/15/20/30，
 * Server 本來就夾 1-30）。入口只在 N 選單「我的人」門內一份，
 * 返回/Esc 回該門，不直接掉回遊戲。版面依視窗高度縮列高，
 * Scale 2/3/4 與矮視窗都不爆版（GuiAuditTest 鎖公式）。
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
    private static final int ROWS = 8; // 組織/小隊/人數/造兵/跟隨/待命/巡邏/返回

    private int orgIdx = 0;
    private int squadIdx = 0;
    private int countIdx = 2; // 預設 10 人
    private final UiComponents.Dropdown dropdown = new UiComponents.Dropdown();
    private int lastW = -1, lastH = -1;

    public OrgScreen() {
        super(Component.literal("組織兵團"));
    }

    private String org() { return ORGS.get(orgIdx); }
    private String squad() { return SQUADS.get(squadIdx); }
    private int count() { return COUNT_PRESETS[countIdx]; }

    // 版面公式（GuiAuditTest 以同公式驗 Scale2/3/4 與矮視窗不爆版，改這裡要同步測試）
    private int rowH() { return height >= 340 ? 20 : height >= 240 ? 17 : 14; }
    private int gap() { return height >= 240 ? 4 : 3; }
    private boolean compact() { return height < 240; }
    private int headerH() { return compact() ? 18 : 30; }
    private int panelW() { return Math.min(320, Math.max(180, width - 16)); }
    private int pad() { return compact() ? 6 : 12; }
    private int panelH() { return pad() + headerH() + ROWS * rowH() + (ROWS - 1) * gap() + pad(); }
    private int panelX() { return Math.max(4, width / 2 - panelW() / 2); }
    private int panelTop() { return Math.max(4, (height - panelH()) / 2); }

    private void send(String json) {
        PacketDistributor.sendToServer(new MenuPayloads.Action("org", json));
    }

    private String order(String o) {
        return "{\"op\":\"order\",\"org\":\"" + org() + "\",\"squad\":\"" + squad()
                + "\",\"order\":\"" + o + "\"}";
    }

    @Override
    protected void init() {
        if (width != lastW || height != lastH) { // resize 後下拉座標失效，關掉重開
            dropdown.close();
            lastW = width;
            lastH = height;
        }
        clearWidgets();
        int x = panelX() + 10;
        int w = panelW() - 20;
        int y = panelTop() + pad() + headerH();
        int step = rowH() + gap();
        addDropdown("org", x, y, w, "組織：" + org(), ORG_LABELS, orgIdx, i -> orgIdx = i);
        addDropdown("squad", x, y + step, w, "小隊：" + squad(), SQUADS, squadIdx, i -> squadIdx = i);
        addDropdown("count", x, y + 2 * step, w, "人數：" + COUNT_LABELS.get(countIdx),
                COUNT_LABELS, countIdx, i -> countIdx = i);
        addButton(x, y + 3 * step, w,
                "⚔ 批次造兵（" + count() + " 人：隊長＋士兵＋魔法師）", b -> {
                    send("{\"op\":\"batch\",\"org\":\"" + org() + "\",\"squad\":\"" + squad()
                            + "\",\"count\":" + count() + "}");
                    onClose();
                });
        addButton(x, y + 4 * step, w, "命令：" + squad() + " 跟隨我",
                b -> { send(order("FOLLOW")); onClose(); });
        addButton(x, y + 5 * step, w, "命令：" + squad() + " 原地待命",
                b -> { send(order("STAY")); onClose(); });
        addButton(x, y + 6 * step, w, "命令：" + squad() + " 巡邏",
                b -> { send(order("PATROL")); onClose(); });
        addButton(x, y + 7 * step, w, "← 回選單（我的人）", b -> backToMenu());
    }

    private void backToMenu() {
        Minecraft.getInstance().setScreen(new MenuScreen(true));
    }

    /** 下拉選單：共用 UiComponents.Dropdown（同 PlaceScreen 派送方式，不循環按）。 */
    private void addDropdown(String key, int x, int y, int w, String label,
                             List<String> options, int selected, IntConsumer pick) {
        addRenderableWidget(Button.builder(Component.literal(label + " ▼"), b -> {
            dropdown.toggle(key, x, y, w, rowH(), height, options, selected, pick);
            init();
        }).bounds(x, y, w, rowH()).build());
        if (key.equals(dropdown.key)) {
            int vis = Math.min(dropdown.visible, options.size());
            for (int i = 0; i < vis; i++) {
                final int idx = dropdown.scroll + i;
                if (idx >= options.size()) break;
                addRenderableWidget(Button.builder(Component.literal(
                        (idx == selected ? "✔ " : "   ") + options.get(idx)), b -> {
                    dropdown.close();
                    pick.accept(idx);
                    init();
                }).bounds(x, dropdown.y + i * (rowH() + 1), w, rowH()).build());
            }
        }
    }

    private void addButton(int x, int y, int w, String label, Button.OnPress press) {
        addRenderableWidget(Button.builder(Component.literal(label), press)
                .bounds(x, y, w, rowH()).build());
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (dropdown.open()) {
            if (!dropdown.contains(mx, my, rowH())) {
                dropdown.close();
                init();
                return true; // 點外關閉並吃掉，不穿透底下按鈕
            }
            int idx = button == 0 ? dropdown.indexAt(mx, my, rowH()) : -1;
            if (idx >= 0) {
                var pick = dropdown.pick;
                dropdown.close();
                pick.accept(idx);
                init();
            }
            return true; // 縫隙/邊框也吃掉，不穿透
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (dropdown.open()) {
            if (dropdown.contains(mx, my, rowH()) && dropdown.scrollBy(sy < 0 ? 1 : -1)) init();
            return true; // 下拉開著時滾輪不穿透
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (dropdown.open()) { dropdown.close(); init(); return true; } // Esc 先關下拉
            backToMenu(); // 再按 Esc 回「我的人」門，不直接掉回遊戲
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int top = panelTop();
        g.fill(panelX(), top, panelX() + panelW(), top + panelH(), 0xB0000000);
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, "⚔ 組織兵團", width / 2, top + pad() - 4, 0xFFFFFF);
        if (!compact()) {
            String summary = "目前：" + org() + "・" + squad() + "・" + count()
                    + " 人（隊長有光環，魔法師會真魔法）";
            g.drawCenteredString(font,
                    font.plainSubstrByWidth(summary, panelW() - 16),
                    width / 2, top + pad() + 8, 0xAAAAAA);
        }
        dropdown.render(g, font, mouseX, mouseY, rowH()); // 最高 z，蓋在按鈕上
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
