package com.example.mynpc.platform.client;

import com.example.mynpc.platform.network.ChatPayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.6.1 對話 GUI：右鍵 NPC 直接開，輸入框自動聚焦，Enter 送出，
 * NPC 回覆顯示在視窗內；Esc/關閉按鈕結束對話（通知 Server，NPC 恢復行動）。
 */
public class ChatScreen extends Screen {
    private final String npcUuid;
    private final String npcName;
    private final List<String> lines = new ArrayList<>();
    private EditBox input;
    private boolean closedSent = false;
    // 1.8 IME：中文輸入法按 Enter 確認候選字時，keyPressed 會先到、charTyped 後到。
    // Enter 先延後 2 tick 送出，期間有字元進來就取消（那下 Enter 是選字不是送出）。
    private int pendingSendTicks = -1;
    private final boolean canTrade;
    private final boolean canHire;
    private final boolean canRevive;
    private final int hirePrice;
    private final String tradeClosedReason;

    public ChatScreen(String npcUuid, String npcName, boolean canTrade,
                      boolean canHire, boolean canRevive, int hirePrice,
                      String tradeClosedReason) {
        super(Component.literal(npcName));
        this.npcUuid = npcUuid;
        this.npcName = npcName;
        // 牧師（canRevive）不交易：就算 Server 資料殘留 canTrade，Client 也不顯示交易鈕
        this.canTrade = canTrade && !canRevive;
        this.canHire = canHire;
        this.canRevive = canRevive;
        this.hirePrice = hirePrice;
        this.tradeClosedReason = tradeClosedReason == null ? "" : tradeClosedReason;
        lines.add("（跟" + npcName + "對話中：打字按 Enter 送出，Esc 結束）");
        if (this.canTrade && !this.tradeClosedReason.isBlank()) {
            lines.add("（" + this.tradeClosedReason + "）");
        }
    }

    // 1.8.1 版面（Scale2 960x540 / 3 640x360 / 4 480x270 共用同一套錨點）：
    // 輸入列貼底、功能鈕列在輸入列上方、對話面板只到功能鈕列上方，互不重疊。
    private int panelW() { return Math.min(420, this.width - 24); }
    private int panelX() { return (this.width - panelW()) / 2; }
    private int inputY() { return this.height - 30; }
    private int actionY() { return inputY() - 24; }
    private int panelTop() { return Math.max(26, Math.min(60, this.height / 6)); }
    private int panelBottom() { return actionY() - 8; }

    public String npcUuid() { return npcUuid; }

    public void addLine(String line) {
        lines.add(line);
        while (lines.size() > 50) lines.remove(0);
    }

    @Override
    protected void init() {
        int w = panelW();
        int x = panelX();
        int inputY = inputY();
        this.input = new EditBox(this.font, x, inputY, w - 110, 20,
                Component.literal("說點什麼"));
        this.input.setMaxLength(200);
        this.input.setHint(Component.literal("說點什麼，Enter 送出"));
        this.addRenderableWidget(this.input);
        this.addRenderableWidget(Button.builder(Component.literal("送出"), b -> send())
                .bounds(x + w - 105, inputY, 50, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("結束"), b -> this.onClose())
                .bounds(x + w - 50, inputY, 50, 20).build());
        // 按鈕排序：復活第一（牧師主功能）、交易第二、僱傭第三；牧師無交易鈕。
        int btnX = x;
        if (canRevive) {
            this.addRenderableWidget(Button.builder(Component.literal("🕯 復活別人"), b -> {
                        closedSent = true;
                        PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 4, ""));
                    }).bounds(btnX, actionY(), 100, 20).build());
            btnX += 106;
        }
        if (canTrade) {
            boolean closed = !tradeClosedReason.isBlank();
            Button trade = Button.builder(
                    Component.literal(closed ? "🛒 交易（打烊）" : "🛒 交易"), b -> {
                        // 不設 closedSent：拒絕時畫面還在，Esc 仍要通知 Server 結束對話
                        PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 2, ""));
                    }).bounds(btnX, actionY(), closed ? 110 : 70, 20).build();
            trade.active = !closed; // 打烊灰顯，原因寫在對話區第一行
            this.addRenderableWidget(trade);
            btnX += (closed ? 110 : 70) + 6;
        }
        if (canHire) {
            int hireW = Math.min(150, x + w - btnX);
            this.addRenderableWidget(Button.builder(
                    Component.literal("⚔ 僱傭（" + hirePrice + " 綠寶石）"), b -> {
                        PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 3, ""));
                    }).bounds(btnX, actionY(), Math.max(70, hireW), 20).build());
        }
        // 贈書學習：不關對話、保持焦點；放不下就換到按鈕列上方
        int bookW = 90;
        int bookX = btnX + (canHire ? Math.max(70, Math.min(150, x + w - btnX)) + 6 : 0);
        int bookY = actionY();
        if (bookX + bookW > x + w) { bookX = x; bookY = actionY() - 24; }
        this.addRenderableWidget(Button.builder(Component.literal("📖 贈書學習"), b -> {
                    PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 5, ""));
                    this.input.setFocused(true);
                }).bounds(bookX, bookY, bookW, 20).build());
        this.setInitialFocus(this.input);
        this.input.setFocused(true);
    }

    private void send() {
        String text = this.input.getValue().trim();
        if (text.isEmpty()) return;
        lines.add("<你> " + text);
        PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 0, text));
        this.input.setValue("");
        this.input.setFocused(true);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (pendingSendTicks < 0) pendingSendTicks = 2;
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        // IME 確認候選字送出的字元：取消待送出，字元照常進輸入框
        if (pendingSendTicks >= 0) pendingSendTicks = -1;
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public void tick() {
        super.tick();
        if (pendingSendTicks > 0) pendingSendTicks--;
        else if (pendingSendTicks == 0) { pendingSendTicks = -1; send(); }
    }

    /** Server 強關：不回送 kind=1（Server 已清狀態），直接關畫面。 */
    public void forceClose() {
        closedSent = true;
        super.onClose();
    }

    @Override
    public void onClose() {
        if (!closedSent) {
            closedSent = true;
            PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 1, ""));
        }
        super.onClose();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int w = panelW();
        int x = panelX();
        int top = panelTop();
        int bottom = panelBottom();
        // 面板底先畫、按鈕後畫（舊版 fill 在 super 之後，會把按鈕蓋暗一層）
        g.fill(x - 6, top - 22, x + w + 6, bottom + 4, 0xB0000000);
        super.render(g, mouseX, mouseY, partialTick);
        g.drawString(this.font, npcName, x, top - 16, 0xFFFFFF);
        List<String> wrapped = new ArrayList<>();
        for (String line : lines) {
            wrapped.addAll(wrap(line, w));
        }
        int maxLines = Math.max(1, (bottom - top) / 11);
        int start = Math.max(0, wrapped.size() - maxLines);
        int y = top;
        for (int i = start; i < wrapped.size(); i++) {
            g.drawString(this.font, wrapped.get(i), x, y, 0xE0E0E0);
            y += 11;
        }
    }

    private List<String> wrap(String s, int width) {
        List<String> out = new ArrayList<>();
        String rest = s;
        while (!rest.isEmpty()) {
            String part = this.font.plainSubstrByWidth(rest, width);
            if (part.isEmpty()) part = rest.substring(0, 1);
            out.add(part);
            rest = rest.substring(part.length());
        }
        if (out.isEmpty()) out.add("");
        return out;
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
