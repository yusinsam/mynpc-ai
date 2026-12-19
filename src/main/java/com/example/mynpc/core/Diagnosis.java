package com.example.mynpc.core;

/** Slice 1 一行白話診斷（純邏輯）：單行 <=32 字，異常原因優先於正常狀態。 */
public final class Diagnosis {
    private Diagnosis() {}
    public record State(String npcName, String placeName, boolean sleeping, boolean trading,
                        boolean counterMissing, boolean bedMissing, boolean workSpotMissing,
                        boolean blocked, boolean hired, String phaseLabel, boolean badStand) {
        public State(String npcName, String placeName, boolean sleeping, boolean trading,
                     boolean counterMissing, boolean bedMissing, boolean workSpotMissing,
                     boolean blocked, boolean hired, String phaseLabel) {
            this(npcName, placeName, sleeping, trading, counterMissing, bedMissing,
                    workSpotMissing, blocked, hired, phaseLabel, false);
        }
    }
    public static String line(State s) {
        String out;
        if (s.counterMissing()) out = s.npcName() + "：櫃台不見了，沒法營業";
        else if (s.bedMissing()) out = s.npcName() + "：床不見了，晚上沒地方睡";
        else if (s.workSpotMissing()) out = s.npcName() + "：工位不見了";
        else if (s.badStand()) out = s.npcName() + "：站位不平，換個平坦地板";
        else if (s.blocked()) out = s.npcName() + "：路被堵住，過不去";
        else if (s.sleeping()) out = s.npcName() + "：正在睡覺";
        else if (s.trading()) out = s.npcName() + "：正在櫃台營業";
        else if (s.hired()) out = s.npcName() + "：僱傭中，跟著僱主";
        else if (s.placeName() != null && !s.placeName().isBlank())
            out = s.npcName() + "：" + s.phaseLabel() + "（" + s.placeName() + "）";
        else out = s.npcName() + "：" + s.phaseLabel();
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
