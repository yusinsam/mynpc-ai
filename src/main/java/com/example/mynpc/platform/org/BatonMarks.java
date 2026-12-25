package com.example.mynpc.platform.org;

import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 目前指揮的小隊要描邊的人（實體編號）。只有拿著指揮棒的那台電腦會填，別人看不到，Server 端永遠是空的。 */
public final class BatonMarks {
    private static final Set<Integer> IDS = ConcurrentHashMap.newKeySet();
    private BatonMarks() {}
    public static boolean has(int entityId) { return IDS.contains(entityId); }
    public static void set(Collection<Integer> ids) { IDS.retainAll(ids); IDS.addAll(ids); }
}
