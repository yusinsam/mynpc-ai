package com.example.mynpc.core;

import java.util.*;

/** Slice 1 掃描候選政策（純邏輯）：BED 只認 HEAD、候選上限 24、預設勾選規則。 */
public final class PlaceScanPolicy {
    private PlaceScanPolicy() {}
    public static final int MAX_CANDIDATES = 24;
    public record Candidate(PlaceModel.SlotType type, PlaceModel.Pos pos, String label,
                            boolean bedHead, boolean recommended, boolean defaultChecked) {}

    /** 原始掃描結果收斂：床尾丟棄、去重、依類型優先序截 24。 */
    public static List<Candidate> refine(List<Candidate> raw) {
        List<Candidate> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (raw != null) for (Candidate c : raw) {
            if (c == null || c.type() == null || c.pos() == null) continue;
            if (c.type() == PlaceModel.SlotType.BED && !c.bedHead()) continue;
            String key = c.type() + "@" + c.pos().x() + "," + c.pos().y() + "," + c.pos().z();
            if (!seen.add(key)) continue;
            boolean def = switch (c.type()) {
                case BED, WORK_SPOT -> true;
                case COUNTER -> c.recommended();
                case POST -> false;
            };
            out.add(new Candidate(c.type(), c.pos(), PlaceModel.cut(c.label(), 24),
                    c.bedHead(), c.recommended(), def));
        }
        // 排序 BED>WORK_SPOT>COUNTER>POST：截 24 時先保床/工位，
        // 裝飾柵欄/半磚等 COUNTER 候選再多也不能擠掉它們。
        out.sort(Comparator.comparingInt(c -> switch (c.type()) {
            case BED -> 0; case WORK_SPOT -> 1; case COUNTER -> 2; case POST -> 3;
        }));
        return out.size() > MAX_CANDIDATES ? List.copyOf(out.subList(0, MAX_CANDIDATES)) : List.copyOf(out);
    }
}
