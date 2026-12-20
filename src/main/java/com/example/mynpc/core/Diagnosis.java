package com.example.mynpc.core;

/** Slice 1 一行白話診斷（純邏輯）：單行 <=32 字，異常原因優先於正常狀態。 */
public final class Diagnosis {
    private Diagnosis() {}
    public record State(String npcName, String placeName, boolean sleeping, boolean trading,
                        boolean counterMissing, boolean bedMissing, boolean workSpotMissing,
                        boolean blocked, boolean hired, String phaseLabel, boolean badStand, String roleName,
                        boolean hasStand, String bedState) {
        public State(String npcName, String placeName, boolean sleeping, boolean trading,
                     boolean counterMissing, boolean bedMissing, boolean workSpotMissing,
                     boolean blocked, boolean hired, String phaseLabel) {
            this(npcName, placeName, sleeping, trading, counterMissing, bedMissing,
                    workSpotMissing, blocked, hired, phaseLabel, false, "", false, "");
        }
        public State(String npcName, String placeName, boolean sleeping, boolean trading,
                     boolean counterMissing, boolean bedMissing, boolean workSpotMissing,
                     boolean blocked, boolean hired, String phaseLabel, boolean badStand) {
            this(npcName, placeName, sleeping, trading, counterMissing, bedMissing,
                    workSpotMissing, blocked, hired, phaseLabel, badStand, "", false, "");
        }
        public State(String npcName, String placeName, boolean sleeping, boolean trading,
                     boolean counterMissing, boolean bedMissing, boolean workSpotMissing,
                     boolean blocked, boolean hired, String phaseLabel, boolean badStand,
                     String roleName) {
            this(npcName, placeName, sleeping, trading, counterMissing, bedMissing,
                    workSpotMissing, blocked, hired, phaseLabel, badStand, roleName, false, "");
        }
        public State(String npcName, String placeName, boolean sleeping, boolean trading,
                     boolean counterMissing, boolean bedMissing, boolean workSpotMissing,
                     boolean blocked, boolean hired, String phaseLabel, boolean badStand,
                     String roleName, boolean hasStand) {
            this(npcName, placeName, sleeping, trading, counterMissing, bedMissing,
                    workSpotMissing, blocked, hired, phaseLabel, badStand, roleName, hasStand, "");
        }
    }
    public static String line(State s) {
        String who = s.roleName() == null || s.roleName().isBlank()
                ? s.npcName() : s.npcName() + "・" + s.roleName();
        String out;
        if (s.counterMissing()) out = who + "：櫃台不見了，沒法營業";
        else if (s.bedMissing()) out = who + "：床不見了，晚上沒地方睡";
        else if (s.workSpotMissing()) out = who + "：工位不見了";
        else if (s.badStand()) out = who + "：站位不平，換個平坦地板";
        else if (s.blocked()) out = who + "：路被堵住，過不去";
        else if (s.sleeping()) out = who + "：正在睡覺";
        else if ("occupied".equals(s.bedState())) out = who + "：找不到空床，床被占滿了";
        else if ("notFound".equals(s.bedState())) out = who + "：附近沒有床，沒地方睡";
        else if (s.trading()) out = who + "：正在櫃台營業";
        else if (s.hired()) out = who + "：僱傭中，跟著僱主";
        else if (((s.roleName() != null && !s.roleName().isBlank()) || s.hasStand())
                && (s.placeName() == null || s.placeName().isBlank()))
            out = who + "：還沒綁場所，派上班才招手";
        else if (s.placeName() != null && !s.placeName().isBlank())
            out = who + "：" + s.phaseLabel() + "（" + s.placeName() + "）";
        else out = who + "：" + s.phaseLabel();
        return out.length() > 32 ? out.substring(0, 32) : out;
    }
    public static String slotLine(String placeName, String slotLabel, PlaceModel.SlotStatus st) {
        String out = switch (st) {
            case MISSING -> placeName + "：" + slotLabel + "不見了";
            case BLOCKED -> placeName + "：" + slotLabel + "被堵住了";
            case OK -> placeName + "：" + slotLabel + "正常";
        };
        return out.length() > 32 ? out.substring(0, 32) : out;
    }
}
