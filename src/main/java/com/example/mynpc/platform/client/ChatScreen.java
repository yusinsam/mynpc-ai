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
    private int questState; // 0 無委託 1 可接 2 進行中（Server 同步）
    private boolean questExpanded = false;
    private boolean hiredByMe;
    private int hireRemainingMin;
    private int actionRows = 1;
    private String inputDraft = ""; // rebuild（任務展開/狀態同步）不吃掉打到一半的字
    private int chatScroll = 0; // 往上捲的行數（0=貼底看最新）

    public ChatScreen(String npcUuid, String npcName, boolean canTrade,
                      boolean canHire, boolean canRevive, int hirePrice,
                      String tradeClosedReason, boolean hasQuests, boolean questActive,
                      boolean hiredByMe, int hireRemainingMin) {
        super(Component.literal(npcName));
        this.npcUuid = npcUuid;
        this.npcName = npcName;
        // 1.15 互動多選：交易與復活可同時開，Server 傳什麼就顯示什麼（舊牧師殘留由 Server 防線擋）
        this.canTrade = canTrade;
        this.canHire = canHire;
        this.canRevive = canRevive;
        this.hirePrice = hirePrice;
        this.tradeClosedReason = tradeClosedReason == null ? "" : tradeClosedReason;
        this.questState = !hasQuests ? 0 : questActive ? 2 : 1;
        this.hiredByMe = hiredByMe;
        this.hireRemainingMin = hireRemainingMin;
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
    /** 只佔下半部，看得到他的臉；矮視窗至少留 8 行字。 */
    private int panelTop() { return Math.max(26, Math.min(this.height * 45 / 100, panelBottom() - 88)); }
    private int panelBottom() { return actionY() - (actionRows - 1) * 24 - 8; }

    public void setQuestState(int state) {
        // font 未就緒（init 前）只存狀態，init() 會依 questState 建 widget；
        // 先 rebuild 會用 null font 建 EditBox 造成 render NPE（同 GodScreen P0）
        if (state != questState) { questState = state; if (font != null) rebuildWidgets(); }
    }

    public String npcUuid() { return npcUuid; }

    /** 僱傭/解僱/續約後 Server 同步，面板按鈕立刻切換，不用關掉重開。 */
    public void setHireState(int state) {
        if ((state > 0) == hiredByMe && state == hireRemainingMin) return;
        hiredByMe = state > 0;
        hireRemainingMin = state;
        if (font != null) rebuildWidgets();
    }

    public void addLine(String line) {
        int added = 0;
        for (String part : line.split("\n")) { lines.add(part); added++; }
        while (lines.size() > 50) lines.remove(0);
        if (chatScroll > 0) chatScroll += added; // 捲上去看舊紀錄時不被新訊息拉走
    }
    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int x = panelX(), w = panelW();
        if (mx >= x - 6 && mx < x + w + 6 && my >= panelTop() - 22 && my < panelBottom() + 4) {
            chatScroll = Math.max(0, chatScroll + (sy < 0 ? -3 : 3));
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    protected void init() {
        clearWidgets();
        if (this.input != null) inputDraft = this.input.getValue();
        int w = panelW();
        int x = panelX();
        int inputY = inputY();
        this.input = new EditBox(this.font, x, inputY, Math.max(60, w - 110), 20,
                Component.literal("說點什麼"));
        this.input.setMaxLength(200);
        this.input.setHint(Component.literal("說點什麼，Enter 送出"));
        this.input.setValue(inputDraft);
        this.addRenderableWidget(this.input);
        this.addRenderableWidget(UiButton.of(Component.literal("送出"), b -> send())
                .bounds(x + w - 105, inputY, 50, 20).build());
        this.addRenderableWidget(UiButton.of(Component.literal("結束"), b -> this.onClose())
                .bounds(x + w - 50, inputY, 50, 20).build());
        // 功能鈕流式排版：放不下自動換到上一列（小視窗不互壓、不出畫面）
        record Act(String label, int w, boolean active, Runnable run) {}
        java.util.List<Act> acts = new ArrayList<>();
        if (canRevive) acts.add(new Act("🕯 復活別人", 100, true, () -> {
            closedSent = true;
            PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 4, ""));
        }));
        if (canTrade) {
            boolean closed = !tradeClosedReason.isBlank();
            acts.add(new Act(closed ? "🛒 交易（打烊）" : "🛒 交易", closed ? 110 : 70, !closed,
                    () -> PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 2, ""))));
        }
        if (canHire && hiredByMe) {
            // 1.16.2 真機回報：已僱傭不再顯示僱傭鈕反覆扣錢，改解僱＋續約分開
            acts.add(new Act("⚔ 解僱（剩約" + hireRemainingMin + "分，不退錢）", 190, true,
                    () -> PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 7, ""))));
            acts.add(new Act("續約（" + hirePrice + " 綠寶石）", 120, true,
                    () -> PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 8, ""))));
        } else if (canHire) {
            acts.add(new Act("⚔ 僱傭（" + hirePrice + " 綠寶石）", 130, true,
                    () -> PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 3, ""))));
        }
        String questLabel = questState == 2 ? "📋 任務（進行中）"
                : questState == 1 ? "📋 任務（可接）" : "📋 任務（無委託）";
        acts.add(new Act(questLabel, 118, questState > 0, () -> {
            questExpanded = !questExpanded;
            rebuildWidgets();
        }));
        acts.add(new Act("📖 贈書學習", 90, true, () -> {
            PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 5, ""));
            if (this.input != null) this.input.setFocused(true);
        }));
        if (questExpanded && questState > 0) {
            // 任務子列：查看可接/進行中、接受、交付、取消（Server 驗距離與條件）
            acts.add(new Act("查看委託", 76, true, () -> questAction("status")));
            acts.add(new Act("接受委託", 76, questState == 1, () -> questAction("accept")));
            acts.add(new Act("交付", 56, questState == 2, () -> questAction("turnin")));
            acts.add(new Act("取消委託", 76, questState == 2, () -> questAction("cancel")));
        }
        // 先分列再由上而下放，最底列貼齊輸入列上方
        java.util.List<java.util.List<Act>> rows = new ArrayList<>();
        java.util.List<Act> cur = new ArrayList<>();
        int used = 0;
        for (Act a : acts) {
            int bw = Math.min(a.w(), w);
            if (!cur.isEmpty() && used + bw > w) { rows.add(cur); cur = new ArrayList<>(); used = 0; }
            cur.add(a); used += bw + 6;
        }
        if (!cur.isEmpty()) rows.add(cur);
        actionRows = Math.max(1, rows.size());
        for (int r = 0; r < rows.size(); r++) {
            int rowY = actionY() - (rows.size() - 1 - r) * 24;
            int btnX = x;
            for (Act a : rows.get(r)) {
                int bw = Math.min(a.w(), w);
                Button btn = UiButton.of(Component.literal(a.label()), btn2 -> a.run().run())
                        .bounds(btnX, rowY, bw, 20).build();
                btn.active = a.active();
                this.addRenderableWidget(btn);
                btnX += bw + 6;
            }
        }
        this.setInitialFocus(this.input);
        this.input.setFocused(true);
    }

    private void questAction(String act) {
        PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 6, act));
        if (this.input != null) this.input.setFocused(true);
    }

    private void send() {
        String text = this.input.getValue().trim();
        if (text.isEmpty()) return;
        lines.add("<你> " + text);
        chatScroll = 0; // 自己送出就貼回最新
        PacketDistributor.sendToServer(new ChatPayloads.Send(npcUuid, 0, text));
        this.input.setValue("");
        this.input.setFocused(true);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && questExpanded) {
            questExpanded = false; rebuildWidgets(); return true; // Esc 先收任務展開
        }
        // Enter 只在輸入框聚焦時送出；焦點在按鈕上交給按鈕（鍵盤操作不被攔）
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)
                && input != null && input.isFocused()) {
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

    /** 對話時不模糊背景：正在跟他講話，要看得到人。 */
    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        UiComponents.panel(g, panelX() - 6, panelTop() - 22, panelW() + 12, this.height - panelTop() + 18, 18);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int w = panelW();
        int x = panelX();
        int top = panelTop();
        int bottom = panelBottom();
        super.render(g, mouseX, mouseY, partialTick);
        g.drawString(this.font, font.plainSubstrByWidth(npcName, w), x, top - 17, 0xFFE08A);
        List<String> wrapped = new ArrayList<>();
        for (String line : lines) {
            wrapped.addAll(wrap(line, w));
        }
        int maxLines = Math.max(1, (bottom - top) / 11);
        chatScroll = Math.max(0, Math.min(
                Math.max(0, wrapped.size() - maxLines), chatScroll));
        int end = wrapped.size() - chatScroll;
        int start = Math.max(0, end - maxLines);
        int y = top;
        for (int i = start; i < end; i++) {
            g.drawString(this.font, wrapped.get(i), x, y, 0xE0E0E0);
            y += 11;
        }
        if (wrapped.size() > maxLines) {
            int trackH = bottom - top;
            int thumbH = Math.max(14, trackH * maxLines / wrapped.size());
            int maxScroll = Math.max(1, wrapped.size() - maxLines);
            int thumbY = top + (trackH - thumbH) * (maxScroll - chatScroll) / maxScroll;
            g.fill(x + w - 2, top, x + w + 2, bottom, 0x50FFFFFF);
            g.fill(x + w - 2, thumbY, x + w + 2, thumbY + thumbH, 0xFFFFD75E);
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
