package com.example.mynpc.core;

import java.util.Collection;
import java.util.List;

/** 認領魔杖要講的話：上方提示、掃描摘要、店名建議。純文字，不碰遊戲。 */
public final class ClaimText {
    private ClaimText() {}

    public static final String TOO_BIG = "太大了（上限 寬32×高16×深32）";

    /** 正在點第一角之後：每動一下準星就更新。 */
    public static String corner(ClaimBox preview) {
        return preview == null ? "第一角好了　指著對角的方塊按右鍵　左鍵：重選第一角"
                : preview.tooBig() ? preview.size() + "　" + TOO_BIG + "，指近一點"
                : preview.size() + "　右鍵：就圈到這裡　左鍵：重選第一角";
    }
    public static String draft(ClaimBox box, boolean aimedAtIt, String altKey) {
        return "圈好了 " + box.size() + "　" + (aimedAtIt ? "右鍵：認領" : "右鍵：改圈那一棟") + "　"
                + altKey + "+滾輪：推拉黃色那面　左鍵：自己重點兩個角";
    }
    public static String saved(String name, int people) {
        return "「" + name + "」已認領（" + (people > 0 ? people + " 人" : "還沒派人") + "）　右鍵：開管理頁";
    }
    public static String idle(boolean aimed) {
        return aimed ? "右鍵：自動圈這棟　左鍵：自己點兩個角　Shift+左鍵：以這格為中心圈一塊" : "指著要認領的房子（64 格內都可以）";
    }

    /** 掃描摘要：「2 張床、1 個櫃台、3 個工位」；什麼都沒有回空字串。 */
    public static String summary(Collection<PlaceModel.SlotType> found) {
        StringBuilder sb = new StringBuilder();
        for (PlaceModel.SlotType t : List.of(PlaceModel.SlotType.BED, PlaceModel.SlotType.COUNTER, PlaceModel.SlotType.WORK_SPOT)) {
            long n = found.stream().filter(x -> x == t).count();
            if (n == 0) continue;
            if (sb.length() > 0) sb.append("、");
            sb.append(n).append(switch (t) { case BED -> " 張床"; case COUNTER -> " 個櫃台"; default -> " 個工位"; });
        }
        return sb.toString();
    }

    /** 店名先幫忙取好：看裡面有什麼；重複就加號碼。玩家隨時可以改。 */
    public static String suggestName(Collection<PlaceModel.SlotType> found, Collection<String> labels, Collection<String> taken) {
        boolean anvil = labels.stream().anyMatch(l -> l.contains("鐵砧"));
        boolean bed = found.contains(PlaceModel.SlotType.BED);
        String base = anvil ? "鐵匠鋪" : found.contains(PlaceModel.SlotType.COUNTER) ? "店面"
                : bed ? "住家" : found.contains(PlaceModel.SlotType.WORK_SPOT) ? "工坊" : "我的建築";
        String name = base;
        for (int i = 2; taken.contains(name); i++) name = base + i;
        return name;
    }
}
