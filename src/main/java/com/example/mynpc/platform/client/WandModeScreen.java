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
    public WandModeScreen(String currentMode) {
        super(Component.literal("魔杖模式"));
        this.current = WandMode.fromName(currentMode);
    }
    @Override protected void init() {
        clearWidgets();
        int bw = Math.min(340, width - 16);
        int cx = width / 2, y = Math.max(24, height / 2 - 80);
        for (WandMode m : WandMode.values()) {
            String label = (m == current ? "✔ " : "") + m.label + "（" + m.hint + "）";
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
        }).bounds(cx - bw / 2, y + 4, bw / 2 - 5, 20).build());
        addRenderableWidget(Button.builder(Component.literal("取消（Esc）"), b -> onClose())
                .bounds(cx + 5, y + 4, 165, 20).build());
    }
    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        g.drawCenteredString(font, "魔杖模式（Ctrl+滾輪也能切）", width / 2, height / 2 - 100, 0xFFFFFF);
    }
    @Override public boolean isPauseScreen() { return false; }
}
