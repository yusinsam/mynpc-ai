package com.example.mynpc.core;

/** alpha1.15.1 成員表列版面：左列自繪三行文字（按鈕不換行會把長字置中切掉），
 * 右側三顆操作鈕縮窄讓左列變寬；任何 Scale 下總寬不超出內容寬。 */
public final class MemberRowLayout {
    private MemberRowLayout() {}
    public static final int STAND_W = 62, REASSIGN_W = 46, LEAVE_W = 46, GAP = 6;
    public record Layout(int textW, int standX, int reassignX, int leaveX) {}
    public static Layout compute(int contentW) {
        int buttons = STAND_W + REASSIGN_W + LEAVE_W + GAP * 3;
        int textW = Math.max(80, contentW - buttons);
        int standX = textW + GAP;
        int reassignX = standX + STAND_W + GAP;
        int leaveX = reassignX + REASSIGN_W + GAP;
        return new Layout(textW, standX, reassignX, leaveX);
    }
}
