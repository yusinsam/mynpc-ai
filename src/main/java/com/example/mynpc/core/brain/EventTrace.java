package com.example.mynpc.core.brain;

import java.util.ArrayList;
import java.util.List;

/**
 * 因果環形日誌（多人連鎖倒追 Patient Zero 用）。
 * 統一時間軸：seq／tick／npc／事件／資源／細節，滿了丟最舊。
 */
public final class EventTrace {
    public record Entry(long seq, long tick, String npcId, String event, String resource, String detail) {}

    private final int capacity;
    private final ArrayList<Entry> entries = new ArrayList<>();
    private long seq = 0;

    public EventTrace(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity 必須 > 0");
        this.capacity = capacity;
    }

    public void log(long tick, String npcId, String event, String resource, String detail) {
        entries.add(new Entry(++seq, tick, npcId, event, resource, detail == null ? "" : detail));
        while (entries.size() > capacity) entries.remove(0);
    }

    public List<Entry> entries() { return List.copyOf(entries); }

    /** 倒追：某資源在 failTick 前 windowTicks 內的第一筆事件（源頭候選）。 */
    public List<Entry> beforeFailure(String resource, long failTick, long windowTicks) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.resource().equals(resource) && e.tick() <= failTick
                    && failTick - e.tick() <= windowTicks) out.add(e);
        }
        return out;
    }
}
