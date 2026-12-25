package com.example.mynpc.platform.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/** alpha1.8 共用 UI 元件：全站下拉與捲動清單只用這一份實作。
 * 下拉全不透明、亮邊框、最高 z、向上翻轉、Esc 先關、點外吃掉點擊；
 * 超過 3 項一律下拉不循環按，捲動清單統一夾限與捲軸。 */
public final class UiComponents {
    private UiComponents() {}

    /** 全模組共用面板：實底、細邊、標題列。titleH=0 不畫標題列。要在 renderBackground 裡畫，才不會被背景模糊糊掉。 */
    public static void panel(GuiGraphics g, int x, int y, int w, int h, int titleH) {
        g.fill(x, y, x + w, y + h, 0xFF454E5A);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xF0171A1F);
        if (titleH <= 0) return;
        g.fill(x + 1, y + 1, x + w - 1, y + titleH, 0xFF232931);
        g.fill(x + 1, y + titleH, x + w - 1, y + titleH + 1, 0xFFB08D2E);
    }

    public static final class Dropdown {
        public String key;
        public int scroll, x, y, w, visible, selected = -1;
        public List<String> options = List.of();
        public Set<Integer> disabled = Set.of();
        public IntConsumer pick = i -> {};
        public boolean open() { return key != null; }
        public void close() { key = null; }
        public void toggle(String k, int bx, int by, int bw, int rowH, int screenH,
                           List<String> opts, int sel, IntConsumer onPick) {
            toggle(k, bx, by, bw, rowH, screenH, opts, sel, onPick, Set.of());
        }
        public void toggle(String k, int bx, int by, int bw, int rowH, int screenH,
                           List<String> opts, int sel, IntConsumer onPick,
                           Set<Integer> disabledOpts) {
            if (k.equals(key)) { close(); return; }
            key = k; options = List.copyOf(opts); pick = onPick; selected = sel;
            disabled = disabledOpts == null ? Set.of() : Set.copyOf(disabledOpts);
            x = bx; w = bw;
            int step = rowH + 1;
            int below = (screenH - 8 - (by + rowH + 2)) / step;
            int above = (by - 10) / step;
            int want = Math.min(options.size(), Math.max(3, Math.min(8, (screenH - 120) / step)));
            if (want > below && above > below) {
                visible = Math.max(1, Math.min(want, above));
                y = by - 2 - visible * step + 1;
            } else {
                visible = Math.max(1, Math.min(want, Math.max(1, below)));
                y = by + rowH + 2;
            }
            scroll = Math.max(0, Math.min(sel, Math.max(0, options.size() - visible)));
        }
        public boolean scrollBy(int dir) {
            if (!open() || options.size() <= visible) return false;
            scroll = Math.max(0, Math.min(options.size() - visible, scroll + dir));
            return true;
        }
        public boolean contains(double mx, double my, int rowH) {
            int vis = Math.min(visible, options.size());
            return open() && mx >= x - 2 && mx < x + w + 2
                    && my >= y - 2 && my < y + vis * (rowH + 1) + 2;
        }
        public void render(GuiGraphics g, Font font, int mouseX, int mouseY, int rowH) {
            if (!open()) return;
            int vis = Math.min(visible, options.size());
            int top = y - 2, bottom = y + vis * (rowH + 1) + 2;
            g.pose().pushPose();
            g.pose().translate(0, 0, 400);
            g.fill(x - 2, top, x + w + 2, bottom, 0xFF101418);
            g.fill(x - 2, top, x + w + 2, top + 1, 0xFFFFD75E);
            g.fill(x - 2, bottom - 1, x + w + 2, bottom, 0xFFFFD75E);
            g.fill(x - 2, top, x - 1, bottom, 0xFFFFD75E);
            g.fill(x + w + 1, top, x + w + 2, bottom, 0xFFFFD75E);
            for (int i = 0; i < vis; i++) {
                int idx = scroll + i;
                if (idx >= options.size()) break;
                int ry = y + i * (rowH + 1);
                boolean dis = disabled.contains(idx);
                boolean hover = !dis && mouseX >= x && mouseX < x + w
                        && mouseY >= ry && mouseY < ry + rowH;
                if (hover) g.fill(x, ry, x + w, ry + rowH, 0xFF2A4A7F);
                if (idx == selected) g.fill(x, ry, x + 3, ry + rowH,
                        dis ? 0xFF777777 : 0xFFFFD75E);
                String text = (idx == selected ? "✔ " : "   ") + options.get(idx);
                // disabled 灰字：自繪層在按鈕之上，必須自己畫灰，否則蓋掉按鈕的灰化
                g.drawString(font, font.plainSubstrByWidth(text, w - 20),
                        x + 8, ry + (rowH - 8) / 2, dis ? 0xFF777777 : 0xFFFFFFFF);
            }
            if (options.size() > vis) { // 捲軸＋上下提示：還有選項在外面
                int trackTop = y, trackH = vis * (rowH + 1) - 1;
                int thumbH = Math.max(12, trackH * vis / options.size());
                int maxScroll = Math.max(1, options.size() - vis);
                int thumbY = trackTop + (trackH - thumbH) * scroll / maxScroll;
                g.fill(x + w - 6, trackTop, x + w - 3, trackTop + trackH, 0x50FFFFFF);
                g.fill(x + w - 6, thumbY, x + w - 3, thumbY + thumbH, 0xFFFFD75E);
                if (scroll > 0) g.drawString(font, "▲", x + w - 16, y, 0xFFFFD75E);
                if (scroll < maxScroll)
                    g.drawString(font, "▼", x + w - 16, y + (vis - 1) * (rowH + 1), 0xFFFFD75E);
            }
            g.pose().popPose();
        }
        /** 點擊派送：回傳命中的選項 index，-1=沒命中列，-2=disabled 列。 */
        public int indexAt(double mx, double my, int rowH) {
            if (!open() || mx < x || mx >= x + w) return -1;
            int row = (int) ((my - y) / (rowH + 1));
            if (row < 0 || row >= Math.min(visible, options.size())) return -1;
            if (my - y - row * (rowH + 1) >= rowH) return -1; // 列間縫隙
            int idx = scroll + row;
            return disabled.contains(idx) ? -2 : idx;
        }
    }

    public static final class ScrollList {
        public int offset;
        public int clamp(int total, int visible) {
            offset = Math.max(0, Math.min(Math.max(0, total - visible), offset));
            return offset;
        }
        public boolean scrollBy(int dir, int total, int visible) {
            int before = offset;
            offset += dir;
            clamp(total, visible);
            return offset != before;
        }
        public void renderScrollbar(GuiGraphics g, int x, int top, int bottom,
                                    int total, int visible) {
            if (total <= visible) return;
            int track = bottom - top;
            int thumb = Math.max(14, track * visible / Math.max(1, total));
            int max = Math.max(1, total - visible);
            int ty = top + (track - thumb) * clamp(total, visible) / max;
            g.fill(x, top, x + 4, bottom, 0x60FFFFFF);
            g.fill(x, ty, x + 4, ty + thumb, 0xFFFFFFFF);
        }
    }
}
