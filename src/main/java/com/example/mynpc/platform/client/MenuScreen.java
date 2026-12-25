package com.example.mynpc.platform.client;

import com.example.mynpc.core.MenuLayout;
import com.example.mynpc.platform.network.MenuPayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** 1.7 MyNPC 主選單（按 N）：不用打指令，主要操作都在這。
 * alpha1.4：按鈕變多後 Scale 4 面板超出畫面、底部被切且不能捲。
 * 版面走 core MenuLayout：面板不超出畫面，Scale 2/3/4 全放得下，
 * 更矮視窗用滾輪/拖捲軸/方向鍵捲動，所有按鈕都到得了。 */
public class MenuScreen extends Screen {
    private boolean advancedOpen = false;
    private boolean peopleOpen = false; // 「我的人」門內：看全部/做新人/兵團，入口只此一份
    private int rows() { return advancedOpen ? 9 : 5; } // alpha1.16 三個門；進階展開 9 列
    private final List<Button> rowButtons = new ArrayList<>();
    private int scrollOffset = 0;
    private boolean draggingScrollbar = false;

    public MenuScreen() { this(false); }

    /** 從兵團頁返回時直接回到「我的人」門內，不用再點一次。 */
    MenuScreen(boolean peopleOpen) {
        super(Component.literal("MyNPC 選單"));
        this.peopleOpen = peopleOpen;
    }

    private MenuLayout.Layout layout() { return MenuLayout.compute(this.height, rows()); }
    private int panelW() { return Math.min(260, this.width - 16); }
    private int panelX() { return this.width / 2 - panelW() / 2; }
    private int buttonW(MenuLayout.Layout l) {
        return panelW() - 20 - (l.scrollable() ? 10 : 0);
    }
    private int scrollbarX() { return panelX() + panelW() - 9; }

    @Override
    protected void init() {
        // alpha1.9 根因修復：直接呼叫 init() 不會自動清舊 widget，
        // 進階工具展開時舊 6 顆按鈕留著與新 11 顆重疊。先清再建。
        clearWidgets();
        rowButtons.clear();
        MenuLayout.Layout l = layout();
        scrollOffset = l.clampOffset(scrollOffset);
        int bw = buttonW(l);
        int x = this.width / 2 - bw / 2 - (l.scrollable() ? 5 : 0);
        // alpha1.16 三個門：場所 / 我的人 / 魔杖；其餘全進進階摺疊，不再五個入口搶第一眼
        // 人卡去重複：看全部(god)/做新人(create)/兵團(org_ui) 只在「我的人」門內各一份，
        // 進階不再重複放上帝視角與創建（舊版 god 出現兩次、做新人標籤卻進不了人卡）。
        List<String> labelList;
        List<String> actionList;
        if (peopleOpen) {
            labelList = new ArrayList<>(List.of(
                    "👁 看全部的人（編輯・關係・世界法則）",
                    "➕ 做新人（人卡：名字・人設・工作）",
                    "⚔ 兵團（造兵・下令・拿指揮棒）",
                    "← 回三個門",
                    "關閉（Esc）"));
            actionList = new ArrayList<>(List.of("god", "create", "org_ui", "back_people", ""));
        } else {
            labelList = new ArrayList<>(List.of(
                    "🏪 我的場所（圈建築・派人上班）",
                    "👤 我的人（看全部・做新人・兵團）",
                    "✨ 拿認領魔杖（圈房子・點站位）",
                    advancedOpen ? "▾ 進階工具（收起）" : "▸ 進階工具",
                    "關閉（Esc）"));
            actionList = new ArrayList<>(List.of(
                    "my_places", "people", "place_wand", "", ""));
            if (advancedOpen) {
                labelList.addAll(4, List.of(
                        "🕯 復活死亡的 NPC（找牧師）",
                        "⭐ 一鍵體驗小隊（商人/雇傭兵/村民/牧師）",
                        "📐 繼續認領剛圈的建築",
                        "❓ 怎麼玩（新手說明）"));
                actionList.addAll(4, List.of("revive_list", "squad", "open_pending_place", ""));
            }
        }
        String[] labels = labelList.toArray(String[]::new);
        String[] actions = actionList.toArray(String[]::new);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = UiButton.of(Component.literal(labels[i]), btn -> {
                if (labels[idx].startsWith("▸") || labels[idx].startsWith("▾")) {
                    advancedOpen = !advancedOpen; scrollOffset = 0; init(); return;
                }
                if (labels[idx].startsWith("❓")) { MinecraftHelp.open(this); return; }
                if (labels[idx].startsWith("關閉")) { onClose(); return; }
                if ("people".equals(actions[idx])) {
                    peopleOpen = true; advancedOpen = false; scrollOffset = 0; init(); return;
                }
                if ("back_people".equals(actions[idx])) {
                    peopleOpen = false; scrollOffset = 0; init(); return;
                }
                if ("org_ui".equals(actions[idx])) { net.minecraft.client.Minecraft.getInstance().setScreen(new OrgScreen()); return; }
                PacketDistributor.sendToServer(new MenuPayloads.Action(actions[idx], ""));
                onClose();
            }).bounds(x, l.rowY(i, scrollOffset), bw, l.rowH())
                    .kind(labels[i].startsWith("⭐") ? UiButton.Kind.PRIMARY : null).build();
            rowButtons.add(b);
            addRenderableWidget(b);
        }
        applyScroll();
    }

    /** 捲動後重排按鈕 y；完全在可視區外的隱藏（不畫、不點）。 */
    private void applyScroll() {
        MenuLayout.Layout l = layout();
        scrollOffset = l.clampOffset(scrollOffset);
        for (int i = 0; i < rowButtons.size(); i++) {
            Button b = rowButtons.get(i);
            int y = l.rowY(i, scrollOffset);
            b.setY(y);
            b.visible = y + b.getHeight() > l.viewportTop() && y < l.viewportBottom();
        }
    }

    private void scrollBy(int delta) {
        MenuLayout.Layout l = layout();
        int next = l.clampOffset(scrollOffset + delta);
        if (next != scrollOffset) { scrollOffset = next; applyScroll(); }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        MenuLayout.Layout l = layout();
        boolean inPanel = mouseX >= panelX() && mouseX < panelX() + panelW()
                && mouseY >= l.panelTop() && mouseY < l.panelTop() + l.panelH();
        if (inPanel && l.scrollable() && scrollY != 0) {
            scrollBy((scrollY < 0 ? 1 : -1) * (l.rowH() + l.gap()));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && peopleOpen) {
            peopleOpen = false; scrollOffset = 0; init(); return true; // Esc 先退回三個門
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && advancedOpen) {
            advancedOpen = false; scrollOffset = 0; init(); return true; // Esc 先收進階
        }
        MenuLayout.Layout l = layout();
        if (l.scrollable()) {
            if (keyCode == GLFW.GLFW_KEY_DOWN) { scrollBy(l.rowH() + l.gap()); return true; }
            if (keyCode == GLFW.GLFW_KEY_UP) { scrollBy(-(l.rowH() + l.gap())); return true; }
            if (keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
                scrollBy(l.viewportBottom() - l.viewportTop()); return true;
            }
            if (keyCode == GLFW.GLFW_KEY_PAGE_UP) {
                scrollBy(-(l.viewportBottom() - l.viewportTop())); return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private int thumbH(MenuLayout.Layout l) {
        int trackH = l.viewportBottom() - l.viewportTop();
        return Math.max(16, trackH * trackH / Math.max(1, l.contentH()));
    }
    private int thumbY(MenuLayout.Layout l) {
        int trackH = l.viewportBottom() - l.viewportTop();
        if (l.maxScroll() == 0) return l.viewportTop();
        return l.viewportTop() + (trackH - thumbH(l)) * scrollOffset / l.maxScroll();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        MenuLayout.Layout l = layout();
        if (l.scrollable() && button == 0) {
            // 點捲軸：拖曳捲動
            if (mouseX >= scrollbarX() - 2 && mouseX <= scrollbarX() + 6
                    && mouseY >= l.viewportTop() && mouseY <= l.viewportBottom()) {
                draggingScrollbar = true;
                dragScrollbarTo(mouseY);
                return true;
            }
            // 可視區外（標題/底部提示區）不讓被裁切的按鈕吃到點擊
            if (mouseX >= panelX() && mouseX <= panelX() + panelW()
                    && (mouseY < l.viewportTop() || mouseY >= l.viewportBottom())) {
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void dragScrollbarTo(double mouseY) {
        MenuLayout.Layout l = layout();
        int trackH = l.viewportBottom() - l.viewportTop();
        int travel = Math.max(1, trackH - thumbH(l));
        double frac = (mouseY - l.viewportTop() - thumbH(l) / 2.0) / travel;
        scrollOffset = l.clampOffset((int) Math.round(frac * l.maxScroll()));
        applyScroll();
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button,
                                double dragX, double dragY) {
        if (draggingScrollbar) { dragScrollbarTo(mouseY); return true; }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingScrollbar) { draggingScrollbar = false; return true; }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int cx = this.width / 2;
        MenuLayout.Layout l = layout();
        renderBackground(g, mouseX, mouseY, partialTick);
        UiComponents.panel(g, panelX(), l.panelTop(), panelW(), l.panelH(), 31);
        // 按鈕只畫在可視區內，上下不溢出壓標題/提示。不走 super.render：它會在裁切區裡再畫一次背景
        g.enableScissor(panelX(), l.viewportTop(), panelX() + panelW(), l.viewportBottom());
        for (Button b : rowButtons) b.render(g, mouseX, mouseY, partialTick);
        g.disableScissor();
        g.drawCenteredString(font, "MyNPC v" + com.example.mynpc.MyNpcMod.VERSION + " beta",
                cx, l.panelTop() + 7, 0xFFFFFF);
        g.drawCenteredString(font, peopleOpen ? "我的人：看全部・做新人・兵團"
                : "右鍵 NPC 聊天・Shift+右鍵編輯", cx, l.panelTop() + 19, 0xA0A0A0);
        int footerY = l.panelTop() + l.panelH() - 13;
        if (l.scrollable()) {
            // 捲軸軌道＋滑塊＋提示，讓人知道下面還有
            g.fill(scrollbarX(), l.viewportTop(), scrollbarX() + 4, l.viewportBottom(), 0x60FFFFFF);
            g.fill(scrollbarX(), thumbY(l), scrollbarX() + 4, thumbY(l) + thumbH(l), 0xFFFFFFFF);
            String hint = scrollOffset >= l.maxScroll() ? "↕ 已捲到底，滾輪往上回頂部"
                    : "↕ 下面還有，滾輪往下滑";
            g.drawCenteredString(font, hint, cx, footerY, 0xFFD75E);
        } else if (!SeenTips.hasSeen("menu-first")) {
            g.drawCenteredString(font, "第一次玩？領魔杖圈建築，或到「我的人」做新人", cx, footerY, 0xFFD75E);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() {
        SeenTips.markSeen("menu-first");
        super.onClose();
    }

    /** 新手說明頁（白話，一頁看完）。 */
    static final class MinecraftHelp extends Screen {
        private final Screen parent;
        MinecraftHelp(Screen parent) {
            super(Component.literal("怎麼玩"));
            this.parent = parent;
        }
        static void open(Screen parent) {
            net.minecraft.client.Minecraft.getInstance().setScreen(new MinecraftHelp(parent));
        }
        private static final String[] LINES = {
                "MyNPC 怎麼玩",
                "1. 按 N 開選單 → 我的人 → 做新人，填名字和一句人設就好。",
                "2. 右鍵 NPC 直接聊天；交易、僱傭、任務、復活、贈書都在對話畫面按按鈕。",
                "3. Shift+右鍵編輯他（職業點開列表直接選）。",
                "4. 商人照作息開店：休息/睡覺打烊不能交易，開店再來。",
                "5. 他有耐心和情緒：一直煩他他會翻臉，隔天就好。",
                "6. 他會記得你說過的話，也會聽說村裡發生的事。",
                "7. 他死了找牧師付綠寶石請回來，記憶還在（牧師不賣東西）。",
                "8. 我的人 → 看全部的人：全部 NPC、關係和世界法則。",
                "9. 我的人 → 兵團：造兵、拿指揮棒。左鍵跟我來，右鍵指地點守著、指怪物集火。",
                "AI 回話需要金鑰：config/mynpc.properties 填 Gemini 金鑰，",
                "沒填也能玩，只是回話比較笨（簡易模式）。",
        };
        private int scroll = 0;
        private int panelW() { return Math.min(400, this.width - 16); }
        private int lineH() { return this.height >= 340 ? 14 : this.height >= 240 ? 12 : 10; }
        private int panelH() {
            return Math.min(this.height - 8, 12 + LINES.length * lineH() + 8 + 20 + 10);
        }
        private int panelTop() { return Math.max(4, (this.height - panelH()) / 2); }
        private java.util.List<String> wrappedLines() {
            java.util.List<String> out = new ArrayList<>();
            for (String line : LINES) {
                String rest = line;
                while (!rest.isEmpty()) {
                    String part = font.plainSubstrByWidth(rest, panelW() - 24);
                    if (part.isEmpty()) part = rest.substring(0, 1);
                    out.add(part);
                    rest = rest.substring(part.length());
                }
            }
            return out;
        }
        private int visibleLines() {
            return Math.max(1, (panelH() - 10 - 34) / lineH());
        }
        @Override
        public boolean mouseScrolled(double mx, double my, double sx, double sy) {
            int cx = this.width / 2;
            if (mx >= cx - panelW() / 2 && mx < cx + panelW() / 2
                    && my >= panelTop() && my < panelTop() + panelH()) {
                int max = Math.max(0, wrappedLines().size() - visibleLines());
                scroll = Math.max(0, Math.min(max, scroll + (sy < 0 ? 1 : -1)));
                return true;
            }
            return super.mouseScrolled(mx, my, sx, sy);
        }
        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { // Esc 退回選單，不整頁關掉
                net.minecraft.client.Minecraft.getInstance().setScreen(parent);
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        protected void init() {
            clearWidgets();
            int cx = this.width / 2;
            addRenderableWidget(UiButton.of(Component.literal("← 回選單"),
                    b -> net.minecraft.client.Minecraft.getInstance().setScreen(parent))
                    .bounds(cx - 60, panelTop() + panelH() - 30, 120, 20).build());
        }
        @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
            super.renderBackground(g, mouseX, mouseY, pt);
            UiComponents.panel(g, this.width / 2 - panelW() / 2, panelTop(), panelW(), panelH(), 0);
        }
        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int cx = this.width / 2;
            int top = panelTop();
            int pw = panelW();
            super.render(g, mouseX, mouseY, partialTick);
            java.util.List<String> wrapped = wrappedLines();
            int vis = visibleLines();
            scroll = Math.max(0, Math.min(Math.max(0, wrapped.size() - vis), scroll));
            int y = top + 10;
            g.enableScissor(cx - pw / 2, top + 8, cx + pw / 2, top + panelH() - 34);
            for (int i = scroll; i < Math.min(wrapped.size(), scroll + vis); i++) {
                String line = wrapped.get(i);
                g.drawString(font, line, cx - pw / 2 + 12, y,
                        i == 0 ? 0xFFE08A : 0xE0E0E0);
                y += lineH();
            }
            g.disableScissor();
            if (wrapped.size() > vis) {
                int trackTop = top + 10, trackH = vis * lineH();
                int thumbH = Math.max(14, trackH * vis / wrapped.size());
                int max = Math.max(1, wrapped.size() - vis);
                int thumbY = trackTop + (trackH - thumbH) * scroll / max;
                g.fill(cx + pw / 2 - 7, trackTop, cx + pw / 2 - 3,
                        trackTop + trackH, 0x50FFFFFF);
                g.fill(cx + pw / 2 - 7, thumbY, cx + pw / 2 - 3,
                        thumbY + thumbH, 0xFFFFD75E);
            }
        }
        @Override
        public boolean isPauseScreen() { return false; }
    }
}
