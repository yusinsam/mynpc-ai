package com.example.mynpc.core;

import java.util.*;

/** 精靈生成一次性 token 去重（純邏輯）：同 token 只准成功一次，
 * 連點/重送封包第二次直接擋。token 過期自動清，表有上限防灌爆。 */
public final class SpawnTokenPolicy {
    private SpawnTokenPolicy() {}
    public static final int MAX_TOKENS = 256;
    public static final long TTL_MS = 10 * 60 * 1000L;
    private static final Map<String, Long> USED = new LinkedHashMap<>();

    /** true=第一次（放行並記下）；false=重複/不合法 token（擋下）。 */
    public static synchronized boolean claim(String playerKey, String token, long nowMs) {
        if (playerKey == null || playerKey.isBlank() || token == null
                || !token.matches("[A-Za-z0-9_-]{8,64}")) return false;
        USED.entrySet().removeIf(e -> nowMs - e.getValue() > TTL_MS);
        String key = playerKey + "|" + token;
        if (USED.containsKey(key)) return false;
        USED.put(key, nowMs);
        while (USED.size() > MAX_TOKENS) {
            var it = USED.keySet().iterator();
            it.next(); it.remove();
        }
        return true;
    }
    public static synchronized void clearForTest() { USED.clear(); }
}
