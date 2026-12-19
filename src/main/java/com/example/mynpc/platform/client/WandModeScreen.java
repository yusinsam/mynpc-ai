package com.example.mynpc.platform.client;

import com.example.mynpc.core.WandMode;
import com.example.mynpc.platform.network.PlacePayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** alpha1.5 魔杖模式快選面板（蹲下右鍵空氣）：5 模式白話說明，點了就切換關頁。 */
public class WandModeScreen extends Screen {
    private final WandMode current;
    private int panelX, panelY, panelW, panelH;
    public WandModeScreen(String currentMode) {
        super(Component.literal("魔杖模式"));
        this.current = WandMode.fromName(currentMode);
    }
    @Override protected void init() {
        clearWidgets();
        int bw = Math.max(120, Math.min(340, width - 32));
        panelW = bw + 16;
        panelH = 24 + WandMode.values().length * 24 + 4 + 20 + 10;
        panelX = width / 2 - panelW / 2;
        panelY = Math.max(4, Math.min((height - panelH) / 2, height - panelH - 4));
        int cx = width / 2, y = panelY + 24;
        for (WandMode m : WandMode.values()) {
            String label = font.plainSubstrByWidth(
                    (m == current ? "✔ " : "") + m.label + "（" + m.hint + "）", bw - 8);
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                PacketDistributor.sendToServer(new PlacePayloads.Action("wand_mode",
                        "{\"mode\":\"" + m.name() + "\"}"));
                onClose();
            }).bounds(cx - bw / 2, y, bw, 20).build());
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.literal("↩ 復原上一步（Undo）"), b -> {
            PacketDistributor.sendToServer(new PlacePayloads.Action("wand_undo", "{}"));
            onClose();
        }).bounds(cx - bw / 2, y + 4, bw / 2 - 3, 20).build());
        addRenderableWidget(Button.builder(Component.literal("取消（Esc）"), b -> onClose())
                .bounds(cx + 3, y + 4, bw - bw / 2 - 3, 20).build());
    }
    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, 0xC0000000);
        g.renderOutline(panelX, panelY, panelW, panelH, 0xFF808080);
        super.render(g, mx, my, partial);
        g.drawCenteredString(font, font.plainSubstrByWidth(
                "魔杖模式（Ctrl+滾輪也能切）", panelW - 12),
                width / 2, panelY + 8, 0xFFFFFF);
    }
    @Override public boolean isPauseScreen() { return false; }
}
