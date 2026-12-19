package com.example.mynpc.platform.client;

import com.example.mynpc.platform.network.MenuPayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** 1.7 MyNPC 主選單（按 N）：不用打指令，主要操作都在這。 */
public class MenuScreen extends Screen {
    public MenuScreen() {
        super(Component.literal("MyNPC 選單"));
    }

    // 1.8.1：面板依內容高度置中，Scale4（480x270）提示行有專屬位置不壓按鈕。
    private int rowH() { return this.height >= 340 ? 22 : this.height >= 240 ? 19 : 15; }
    private int rowGap() { return this.height >= 240 ? 6 : 3; }
    private int panelTop() {
        int panelH = 34 + 9 * rowH() + 8 * rowGap() + 16;
        return Math.max(4, (this.height - panelH) / 2);
    }
    private int firstRowY() { return panelTop() + 34; }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int top = firstRowY();
        addRenderableWidget(Button.builder(Component.literal("➕ 創建新 NPC"), b -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("create", ""));
            onClose();
        }).bounds(cx - Math.min(110, width / 2 - 8), top, 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("👁 上帝視角（看全部 NPC 與關係）"), b -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("god", ""));
            onClose();
        }).bounds(cx - Math.min(110, width / 2 - 8), top + 1 * (rowH() + rowGap()), 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("🕯 復活死亡的 NPC（找牧師）"), b -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("revive_list", ""));
            onClose();
        }).bounds(cx - Math.min(110, width / 2 - 8), top + 2 * (rowH() + rowGap()), 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("⭐ 一鍵體驗小隊（商人/雇傭兵/村民/牧師）"), b -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("squad", ""));
            onClose();
        }).bounds(cx - Math.min(110, width / 2 - 8), top + 3 * (rowH() + rowGap()), 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("🏠 認領建築（拿魔杖圈房子）"), b -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("place_wand", ""));
            onClose();
        }).bounds(cx - Math.min(110, width / 2 - 8), top + 4 * (rowH() + rowGap()), 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("🏪 我的店面（已儲存，不用重圈）"), b -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("my_places", ""));
            onClose();
        }).bounds(cx - Math.min(110, width / 2 - 8), top + 5 * (rowH() + rowGap()), 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("📐 繼續認領剛圈的建築"), b -> {
            PacketDistributor.sendToServer(new MenuPayloads.Action("open_pending_place", ""));
            onClose();
        }).bounds(cx - Math.min(110, width / 2 - 8), top + 6 * (rowH() + rowGap()), 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("❓ 怎麼玩（新手說明）"), b ->
                MinecraftHelp.open(this)).bounds(cx - Math.min(110, width / 2 - 8), top + 7 * (rowH() + rowGap()), 220, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("關閉（Esc）"), b -> onClose())
                .bounds(cx - Math.min(110, width / 2 - 8), top + 8 * (rowH() + rowGap()), 220, rowH()).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int cx = this.width / 2;
        int top = panelTop();
        int panelH = 34 + 9 * rowH() + 8 * rowGap() + 16;
        g.fill(cx - 130, top, cx + 130, top + panelH, 0xB0000000);
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, "MyNPC v" + com.example.mynpc.MyNpcMod.VERSION + " beta", cx, top + 7, 0xFFFFFF);
        g.drawCenteredString(font, "右鍵 NPC 聊天・Shift+右鍵編輯", cx, top + 19, 0xA0A0A0);
        if (!SeenTips.hasSeen("menu-first")) {
            g.drawCenteredString(font, "第一次玩？先按「一鍵體驗小隊」", cx,
                    top + panelH - 13, 0xFFD75E);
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
                "1. 按 N 開選單 → 創建新 NPC，填名字和一句人設就好。",
                "2. 右鍵 NPC 直接聊天；交易、僱傭、任務、復活、贈書都在對話畫面按按鈕。",
                "3. Shift+右鍵編輯他（職業點開列表直接選）。",
                "4. 商人照作息開店：休息/睡覺打烊不能交易，開店再來。",
                "5. 他有耐心和情緒：一直煩他他會翻臉，隔天就好。",
                "6. 他會記得你說過的話，也會聽說村裡發生的事。",
                "7. 他死了找牧師付綠寶石請回來，記憶還在（牧師不賣東西）。",
                "8. 上帝視角看全部 NPC、關係和世界法則。",
                "AI 回話需要金鑰：config/mynpc.properties 填 Gemini 金鑰，",
                "沒填也能玩，只是回話比較笨（簡易模式）。",
        };
        private int panelW() { return Math.min(400, this.width - 16); }
        private int lineH() { return this.height >= 340 ? 14 : this.height >= 240 ? 12 : 10; }
        private int panelH() { return 12 + LINES.length * lineH() + 8 + 20 + 10; }
        private int panelTop() { return Math.max(4, (this.height - panelH()) / 2); }

        @Override
        protected void init() {
            int cx = this.width / 2;
            addRenderableWidget(Button.builder(Component.literal("← 回選單"),
                    b -> net.minecraft.client.Minecraft.getInstance().setScreen(parent))
                    .bounds(cx - 60, panelTop() + panelH() - 30, 120, 20).build());
        }
        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int cx = this.width / 2;
            int top = panelTop();
            int pw = panelW();
            g.fill(cx - pw / 2, top, cx + pw / 2, top + panelH(), 0xC0000000);
            super.render(g, mouseX, mouseY, partialTick);
            int y = top + 10;
            for (String line : LINES) {
                String shown = font.plainSubstrByWidth(line, pw - 24);
                g.drawString(font, shown, cx - pw / 2 + 12, y,
                        line.startsWith("MyNPC") ? 0xFFFFFF : 0xE0E0E0);
                y += lineH();
            }
        }
        @Override
        public boolean isPauseScreen() { return false; }
    }
}
