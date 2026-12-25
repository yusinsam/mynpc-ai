package com.example.mynpc.core;

import java.util.ArrayList;
import java.util.List;

/**
 * NPC 之間的關係怎麼隨相處與事件改變（core 純 Java）。只動「A 怎麼看 B」這一個方向。
 * 每種事件各有自己的因子、每日次數與累計上限：天天打招呼只會變熟，不會把冤家磨成家人；
 * 上帝視角看得到每個因子從哪來。
 */
public final class SocialBonds {
    private SocialBonds() {
    }

    public enum Event {
        GREET("相處", 1, 20, 2, "", ""),
        AVOID("相處", -1, 20, 1, "", ""),
        MEET("相處", 3, 20, 1, "剛認識", "你們最近才認識，還在熟悉。"),
        HURT("衝突", -15, 60, 2, "有過節", "他動手打過你，你記得。"),
        SAVED("救命之恩", 10, 40, 2, "恩人", "他幫你擊退過怪物，你很感激。");

        public final String factor;
        public final int delta;
        public final int cap;
        public final int perDay;
        /** 原本不認識時，用這個種類與說明建立關係；空字串＝不認識就不建立。 */
        public final String newType;
        public final String newNote;

        Event(String factor, int delta, int cap, int perDay, String newType, String newNote) {
            this.factor = factor;
            this.delta = delta;
            this.cap = cap;
            this.perDay = perDay;
            this.newType = newType;
            this.newNote = newNote;
        }
    }

    /** 套用一次事件；到上限就回傳原本那條（呼叫端以 == 判斷沒變）。 */
    public static Relations.Edge apply(Relations.Edge edge, Event ev) {
        int now = 0;
        for (Relations.Factor f : edge.factors()) if (f.name().equals(ev.factor)) now = f.value();
        int next = Math.max(-ev.cap, Math.min(ev.cap, now + ev.delta));
        // 已經超過上限（舊資料）時不倒退，也不往反方向跳
        if (next == now || (next - now > 0) != (ev.delta > 0)) return edge;
        return edge.withFactorDelta(ev.factor, next - now);
    }

    public static Relations.Edge first(String otherUuid, String otherName, Event ev) {
        return new Relations.Edge(otherUuid, "", otherName,
                List.of(new Relations.Factor(ev.factor, ev.delta)), ev.newType, List.of(), ev.newNote,
                List.of(), false);
    }

    /** 態度跨過門檻時寫進年表的一句話；沒跨過回空字串。 */
    public static String turningPoint(String me, String other, int before, int after) {
        List<String> out = new ArrayList<>();
        if (before < 50 && after >= 50) out.add(me + "把" + other + "當成自己人了");
        else if (before < 20 && after >= 20) out.add(me + "和" + other + "熟起來了");
        else if (before > -50 && after <= -50) out.add(me + "再也不想看到" + other);
        else if (before > -20 && after <= -20) out.add(me + "對" + other + "起了疙瘩");
        return out.isEmpty() ? "" : out.get(0);
    }
}
