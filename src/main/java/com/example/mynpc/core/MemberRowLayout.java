package com.example.mynpc.core;

/** alpha1.15.1 成員表列版面：左列自繪三行文字（按鈕不換行會把長字置中切掉），
 * 右側三顆操作鈕縮窄讓左列變寬；任何 Scale 下總寬不超出內容寬。 */
public final class MemberRowLayout {
    private MemberRowLayout() {}
    public static final int STAND_W = 62, REASSIGN_W = 46, LEAVE_W = 46, GAP = 6;
    public record Layout(int textW, int standX, int reassignX, int leaveX,
                         int standW, int reassignW, int leaveW) {}
    public static Layout compute(int contentW) {
        int buttons = STAND_W + REASSIGN_W + LEAVE_W + GAP * 3;
        if (contentW >= buttons + 88) { // 寬版：固定鈕寬，左列吃剩餘
            int textW = contentW - buttons;
            int standX = textW + GAP;
            int reassignX = standX + STAND_W + GAP;
            int leaveX = reassignX + REASSIGN_W + GAP;
            return new Layout(textW, standX, reassignX, leaveX,
                    STAND_W, REASSIGN_W, LEAVE_W);
        }
        // 窄窗：鈕跟著縮、總寬永遠等於 contentW，不溢出面板（文字截斷顯示）
        int gap = 4;
        int avail = Math.max(30, contentW - gap * 3);
        int textW = Math.max(30, avail * 38 / 100);
        int rest = Math.max(0, avail - textW);
        int standW = rest * 42 / 100;
        int reassignW = rest * 29 / 100;
        int leaveW = rest - standW - reassignW;
        int standX = textW + gap;
        int reassignX = standX + standW + gap;
        int leaveX = reassignX + reassignW + gap;
        return new Layout(textW, standX, reassignX, leaveX,
                standW, reassignW, leaveW);
    }
}
