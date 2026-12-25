package com.example.mynpc.platform.client;

import com.example.mynpc.platform.network.MenuPayloads;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** 1.7 復活選單：列死亡 NPC＋死因＋明碼費用，點一列付費請回來。 */
public class ReviveScreen extends Screen {
    private final String priestName;
    private final JsonArray entries;
    private int page = 0;

    // 1.8.1 版面：標題/清單/費用說明/按鈕列各有專屬區，多的分頁不 silently 藏掉。
    private int panelW() { return Math.min(380, this.width - 16); }
    private int listTop() { return Math.max(44, Math.min(90, this.height / 4)); }
    private int footerY() { return this.height - 52; }
    private int buttonRowY() { return this.height - 36; }
    private int rowsPerPage() {
        return Math.max(1, (footerY() - 6 - listTop()) / 36);
    }
    private int pages() {
        return Math.max(1, (entries.size() + rowsPerPage() - 1) / rowsPerPage());
    }

    public ReviveScreen(String json) {
        super(Component.literal("復活"));
        String priest = "牧師";
        JsonArray arr = new JsonArray();
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            priest = root.has("priestName") ? root.get("priestName").getAsString() : priest;
            if (root.has("entries")) arr = root.getAsJsonArray("entries");
        } catch (Exception ignored) { }
        this.priestName = priest;
        this.entries = arr;
    }

    @Override
    protected void init() {
        clearWidgets();
        int cx = this.width / 2;
        int bw = panelW() - 40;
        page = Math.max(0, Math.min(pages() - 1, page));
        if (entries.isEmpty()) {
            addRenderableWidget(UiButton.of(Component.literal("知道了"), b -> onClose())
                    .bounds(cx - 60, listTop() + 28, 120, 20).build());
            return;
        }
        int from = page * rowsPerPage();
        int to = Math.min(entries.size(), from + rowsPerPage());
        int y = listTop();
        for (int i = from; i < to; i++) {
            JsonObject o = entries.get(i).getAsJsonObject();
            String uuid = o.get("uuid").getAsString();
            String label = o.get("name").getAsString() + "（" + o.get("profession").getAsString()
                    + "）・" + o.get("cost").getAsInt() + " 顆綠寶石";
            label = font.plainSubstrByWidth("🕯 請回 " + label, bw - 8);
            addRenderableWidget(UiButton.of(Component.literal(label), b -> {
                PacketDistributor.sendToServer(new MenuPayloads.Action("revive_pick", uuid));
                onClose();
            }).bounds(cx - bw / 2, y + 12, bw, 20).build());
            y += 36;
        }
        // 底部按鈕列：上一頁/先不要/下一頁（費用說明在 footerY，不壓按鈕）
        int cancelW = pages() > 1 ? 84 : 120;
        if (pages() > 1) {
            int pageW = Math.max(48, (bw - cancelW - 12) / 2);
            Button prev = UiButton.of(Component.literal("← 上一頁"), b -> {
                if (page > 0) { page--; rebuildWidgets(); }
            }).bounds(cx - bw / 2, buttonRowY(), pageW, 20).build();
            prev.active = page > 0;
            addRenderableWidget(prev);
            Button next = UiButton.of(Component.literal("下一頁 →"), b -> {
                if (page < pages() - 1) { page++; rebuildWidgets(); }
            }).bounds(cx + bw / 2 - pageW, buttonRowY(), pageW, 20).build();
            next.active = page < pages() - 1;
            addRenderableWidget(next);
        }
        addRenderableWidget(UiButton.of(Component.literal("先不要（Esc）"), b -> onClose())
                .bounds(cx - cancelW / 2, buttonRowY(), cancelW, 20).build());
    }

    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.renderBackground(g, mouseX, mouseY, pt);
        int top = listTop() - 34, bottom = entries.isEmpty() ? listTop() + 60 : this.height - 8;
        UiComponents.panel(g, this.width / 2 - panelW() / 2, top, panelW(), bottom - top, 24);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int cx = this.width / 2;
        int pw = panelW();
        int top = listTop() - 34;
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, font.plainSubstrByWidth(
                priestName + "：「要請誰回來？」"
                        + (pages() > 1 ? "（" + (page + 1) + "/" + pages() + " 頁）" : ""),
                pw - 16), cx, top + 9, 0xFFFFFF);
        if (entries.isEmpty()) {
            g.drawCenteredString(font, "目前沒有需要回來的人。村裡都平安。", cx, listTop() + 4, 0xE0E0E0);
        } else {
            int bw = panelW() - 40;
            int from = page * rowsPerPage();
            int to = Math.min(entries.size(), from + rowsPerPage());
            int y = listTop();
            for (int i = from; i < to; i++) {
                JsonObject o = entries.get(i).getAsJsonObject();
                g.drawString(font, font.plainSubstrByWidth(
                                "第 " + o.get("deathDay").getAsLong() + " 天 "
                                        + o.get("cause").getAsString(), bw),
                        cx - bw / 2, y, 0xA0A0A0);
                y += 36;
            }
            g.drawCenteredString(font, font.plainSubstrByWidth(
                    "費用從你身上的綠寶石扣，牧師一天只能請回一隻。", pw - 16),
                    cx, footerY(), 0xFFD75E);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
