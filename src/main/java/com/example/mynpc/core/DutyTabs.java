package com.example.mynpc.core;

/**
 * 人員職責頁的分頁狀態（core 純 Java）。
 * INVARIANT 只有「換了一個人」或「主職責真的變了」才自動跳頁；資料刷新、重建畫面都不動玩家正在看的分頁。
 */
public final class DutyTabs {
    public enum Tab {
        WORK("工作"), NIGHT("守夜"), SLEEP("睡覺"), SOCIAL("互動");
        public final String label;
        Tab(String label) { this.label = label; }
    }

    private String npc = "", role = "";
    private Tab tab = Tab.WORK;

    public static Tab primary(String role) {
        return "NIGHT_WATCH".equals(role) ? Tab.NIGHT : Tab.WORK;
    }

    /** 每次拿到這個人的資料都呼叫。 */
    public void show(String npcId, String currentRole) {
        String r = currentRole == null ? "" : currentRole;
        if (!npcId.equals(npc) || !r.equals(role)) tab = primary(r);
        npc = npcId;
        role = r;
    }

    public void pick(Tab chosen) { tab = chosen; }

    public Tab tab() { return tab; }

    public String npc() { return npc; }
}
