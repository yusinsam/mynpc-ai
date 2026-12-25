package com.example.mynpc.core;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** 隔離模式（測核心流程用）：哪些法則要關、結束後怎麼還原。只還原原本就開著的，不替玩家打開他關掉的。 */
public final class IsolatePolicy {
    private IsolatePolicy() {}

    private static final List<String> CLOSED =
            List.of("social", "gossip", "idleLines", "particles", "magic", "randomEvents", "retaliate");
    private static final String KEPT_ON = "schedule";

    /** 進入隔離前要記住的「本來開著」清單。 */
    public static Set<String> remember(Predicate<String> isOn) {
        Set<String> on = new LinkedHashSet<>();
        for (String r : CLOSED) if (isOn.test(r)) on.add(r);
        if (isOn.test(KEPT_ON)) on.add(KEPT_ON);
        return on;
    }

    /** 隔離中每條法則該是什麼。 */
    public static Map<String, Boolean> isolated() {
        return restored(Set.of(KEPT_ON));
    }

    /** 結束隔離後每條法則該是什麼。 */
    public static Map<String, Boolean> restored(Set<String> before) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String r : CLOSED) out.put(r, before.contains(r));
        out.put(KEPT_ON, before.contains(KEPT_ON));
        return out;
    }
}
