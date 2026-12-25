package com.example.mynpc.platform.client;

import com.example.mynpc.core.WandMode;
import com.example.mynpc.platform.network.PlacePayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** 認領魔杖選單（Shift+右鍵）：常用三個模式、比較少用的兩個、復原和清掉範圍。 */
public class WandModeScreen extends Screen {
    private final WandMode current;
    private int panelX, panelY, panelW, panelH, lessUsedY;
    public WandModeScreen(String currentMode) {
        super(Component.literal("魔杖模式"));
        this.current = WandMode.fromName(currentMode);
    }
    @Override protected void init() {
        clearWidgets();
        int bw = Math.max(120, Math.min(340, width - 32));
        panelW = bw + 16;
        panelH = 26 + 3 * 24 + 14 + 24 + 8 + 2 * 24 + 6;
        panelX = width / 2 - panelW / 2;
        panelY = Math.max(4, (height - panelH) / 2);
        int x = width / 2 - bw / 2, y = panelY + 26;
        for (WandMode m : new WandMode[]{WandMode.INSPECT, WandMode.PLACE, WandMode.SPOT}) {
            modeButton(m, m.label + "（" + m.hint + "）", x, y, bw);
            y += 24;
        }
        lessUsedY = y + 2;
        y += 14;
        modeButton(WandMode.ROUTE, WandMode.ROUTE.label, x, y, bw / 2 - 3);
        modeButton(WandMode.BIND, WandMode.BIND.label, x + bw / 2 + 3, y, bw - bw / 2 - 3);
        y += 32;
        action("↩ 復原上一步", "wand_undo", x, y, bw / 2 - 3);
        action("清掉圈到一半的範圍", "wand_clear", x + bw / 2 + 3, y, bw - bw / 2 - 3);
        addRenderableWidget(UiButton.of(Component.literal("關閉（Esc）"), b -> onClose()).bounds(x, y + 24, bw, 20).build());
    }
    private void modeButton(WandMode m, String text, int x, int y, int w) {
        String full = (m == current ? "✔ " : "") + text;
        addRenderableWidget(UiButton.of(Component.literal(font.plainSubstrByWidth(full, w - 8)), b -> {
            PacketDistributor.sendToServer(new PlacePayloads.Action("wand_mode", "{\"mode\":\"" + m.name() + "\"}"));
            onClose();
        }).bounds(x, y, w, 20).tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(m.label + "：" + m.hint))).build());
    }
    private void action(String text, String action, int x, int y, int w) {
        addRenderableWidget(UiButton.of(Component.literal(text), b -> {
            PacketDistributor.sendToServer(new PlacePayloads.Action(action, "{}"));
            onClose();
        }).bounds(x, y, w, 20).build());
    }
    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.renderBackground(g, mouseX, mouseY, pt);
        UiComponents.panel(g, panelX, panelY, panelW, panelH, 20);
    }
    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        g.drawCenteredString(font, font.plainSubstrByWidth(
                "認領魔杖（Ctrl+滾輪也能換）", panelW - 12),
                width / 2, panelY + 7, 0xFFFFFF);
        g.drawCenteredString(font, "比較少用", width / 2, lessUsedY, 0x8A929D);
    }
    @Override public boolean isPauseScreen() { return false; }
}
