package com.example.mynpc.platform.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * 全模組共用按鈕：一眼分得出「主要動作／現在選的／離開」。
 * UiButton.of(文字, 動作).bounds(…).build()；沒指定種類時看開頭：✔ ▶ 是選中，← 關閉 取消是離開。
 */
public class UiButton extends Button {
    public enum Kind {
        NORMAL(0xFF3A424E, 0xFF4C5766, 0xFFFFFFFF),
        PRIMARY(0xFF2E7D4C, 0xFF3A9A5F, 0xFFFFFFFF),
        SELECTED(0xFF5C4B1C, 0xFF705C24, 0xFFFFE08A),
        QUIET(0xFF262B33, 0xFF39404B, 0xFFC4CAD3),
        DANGER(0xFF7C2F2F, 0xFF9A3B3B, 0xFFFFFFFF);
        final int fill, hover, text;
        Kind(int fill, int hover, int text) { this.fill = fill; this.hover = hover; this.text = text; }
    }

    private final Kind kind;

    protected UiButton(int x, int y, int w, int h, Component label, OnPress press, Kind kind) {
        super(x, y, w, h, label, press, DEFAULT_NARRATION);
        this.kind = kind;
    }

    private Kind kind() {
        if (kind != null) return kind;
        String s = getMessage().getString();
        if (s.startsWith("✔ ") || s.startsWith("▶ ")) return Kind.SELECTED;
        return s.startsWith("← ") || s.startsWith("關閉") || s.startsWith("取消（") || s.equals("取消")
                || s.startsWith("先不要") || s.equals("結束") ? Kind.QUIET : Kind.NORMAL;
    }

    @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float pt) {
        Kind k = kind();
        int x = getX(), y = getY(), r = getRight(), b = getBottom();
        g.fill(x, y, r, b, isFocused() && active ? 0xFFFFFFFF : k == Kind.SELECTED && active ? 0xFFFFD75E : 0xFF0C0E11);
        g.fill(x + 1, y + 1, r - 1, b - 1, !active ? 0xFF20242A : isHovered() ? k.hover : k.fill);
        if (active) g.fill(x + 1, y + 1, r - 1, y + 2, 0x30FFFFFF); // 上緣亮線，看起來是凸的、可以按
        renderString(g, Minecraft.getInstance().font, active ? k.text : 0xFF6E757F);
    }

    public static Builder of(Component label, OnPress press) { return new Builder(label, press); }

    public static final class Builder {
        private final Component label;
        private final OnPress press;
        private int x, y, w = 150, h = 20;
        private Kind kind;
        private Tooltip tip;
        private Builder(Component label, OnPress press) { this.label = label; this.press = press; }
        public Builder bounds(int x, int y, int w, int h) { this.x = x; this.y = y; this.w = w; this.h = h; return this; }
        public Builder kind(Kind kind) { this.kind = kind; return this; }
        public Builder tooltip(Tooltip tip) { this.tip = tip; return this; }
        public UiButton build() {
            UiButton b = new UiButton(x, y, w, h, label, press, kind);
            if (tip != null) b.setTooltip(tip);
            return b;
        }
    }
}
