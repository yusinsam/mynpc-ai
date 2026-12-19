package com.example.mynpc.core;

import com.google.gson.*;
import java.util.*;

/** Slice 1 Place 純模型（零 Minecraft import）：場所邊界＋具型別錨點槽位。
 * 座標只存在這裡（世界實例）與 SavedData，絕不進 RoleArchetype 藍圖。 */
public final class PlaceModel {
    private PlaceModel() {}
    public enum SlotType { COUNTER, WORK_SPOT, BED, POST }
    public enum SlotStatus { OK, MISSING, BLOCKED }
    public record Pos(int x, int y, int z) {}
    public record Slot(String id, SlotType type, Pos pos, String label, SlotStatus status) {
        public Slot withStatus(SlotStatus s) { return new Slot(id, type, pos, label, s); }
    }
    public record Place(String id, String name, String dimension, Pos min, Pos max,
                        List<Slot> slots, boolean noRandomEvents) {
        public Place { slots = slots == null ? List.of() : List.copyOf(slots); }
        public Optional<Slot> firstSlot(SlotType t) {
            return slots.stream().filter(s -> s.type() == t && s.status() == SlotStatus.OK).findFirst();
        }
        public boolean contains(Pos p) {
            return p.x() >= min.x() && p.x() <= max.x() && p.y() >= min.y() && p.y() <= max.y()
                    && p.z() >= min.z() && p.z() <= max.z();
        }
    }
    public static final int MAX_X = 32, MAX_Y = 16, MAX_Z = 32, MAX_SLOTS = 48;

    /** 兩對角正規化＋體積上限；超限回 null（拒收不夾限，避免圈錯建築還假裝成功）。 */
    public static Place create(String id, String name, String dimension, Pos a, Pos b, List<Slot> slots) {
        if (a == null || b == null) return null;
        Pos min = new Pos(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
        Pos max = new Pos(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
        if (max.x() - min.x() + 1 > MAX_X || max.y() - min.y() + 1 > MAX_Y || max.z() - min.z() + 1 > MAX_Z)
            return null;
        String pid = sanitizeId(id);
        if (pid.isEmpty()) return null;
        List<Slot> clean = new ArrayList<>();
        if (slots != null) for (Slot s : slots) {
            if (s == null || s.type() == null || s.pos() == null) continue;
            if (s.pos().x() < min.x() || s.pos().x() > max.x() || s.pos().y() < min.y()
                    || s.pos().y() > max.y() || s.pos().z() < min.z() || s.pos().z() > max.z()) continue;
            clean.add(new Slot(sanitizeId(s.id()).isEmpty() ? "slot" + clean.size() : sanitizeId(s.id()),
                    s.type(), s.pos(), cut(s.label(), 24),
                    s.status() == null ? SlotStatus.OK : s.status()));
            if (clean.size() >= MAX_SLOTS) break;
        }
        return new Place(pid, cut(name, 32).isBlank() ? "未命名場所" : cut(name, 32),
                dimension == null || dimension.isBlank() ? "minecraft:overworld" : cut(dimension, 64),
                min, max, clean, true);
    }

    /** 中心半徑圈選（預設 8、上限 16）；半徑夾限，體積仍受 create 上限管。 */
    public static Place createRadius(String id, String name, String dimension, Pos center, int radius,
                                     List<Slot> slots) {
        int r = Math.max(1, Math.min(15, radius)); // 半徑16直徑33超32上限，夾15
        return create(id, name, dimension,
                new Pos(center.x() - r, center.y() - 3, center.z() - r),
                new Pos(center.x() + r, center.y() + 5, center.z() + r), slots);
    }

    public static String sanitizeId(String raw) {
        if (raw == null) return "";
        String s = raw.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_")
                .replaceAll("_+", "_").replaceAll("^_+|_+$", "");
        return s.length() > 48 ? s.substring(0, 48) : s;
    }
    static String cut(String s, int n) {
        if (s == null) return "";
        String t = s.strip().replaceAll("[\r\n\t]", " ");
        return t.length() > n ? t.substring(0, n) : t;
    }

    public static String toJson(Place p) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.id()); o.addProperty("name", p.name());
        o.addProperty("dimension", p.dimension());
        o.add("min", posJson(p.min())); o.add("max", posJson(p.max()));
        o.addProperty("noRandomEvents", p.noRandomEvents());
        JsonArray arr = new JsonArray();
        for (Slot s : p.slots()) {
            JsonObject so = new JsonObject();
            so.addProperty("id", s.id()); so.addProperty("type", s.type().name());
            so.add("pos", posJson(s.pos())); so.addProperty("label", s.label());
            so.addProperty("status", s.status().name());
            arr.add(so);
        }
        o.add("slots", arr);
        return o.toString();
    }
    private static JsonObject posJson(Pos p) {
        JsonObject o = new JsonObject();
        o.addProperty("x", p.x()); o.addProperty("y", p.y()); o.addProperty("z", p.z());
        return o;
    }
    public static Place fromJson(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            List<Slot> slots = new ArrayList<>();
            if (o.has("slots") && o.get("slots").isJsonArray())
                for (JsonElement e : o.getAsJsonArray("slots")) {
                    JsonObject so = e.getAsJsonObject();
                    slots.add(new Slot(str(so, "id"), SlotType.valueOf(str(so, "type")),
                            pos(so.getAsJsonObject("pos")), str(so, "label"),
                            so.has("status") ? SlotStatus.valueOf(str(so, "status")) : SlotStatus.OK));
                }
            Place p = create(str(o, "id"), str(o, "name"), str(o, "dimension"),
                    pos(o.getAsJsonObject("min")), pos(o.getAsJsonObject("max")), slots);
            if (p == null) return null;
            boolean nre = !o.has("noRandomEvents") || o.get("noRandomEvents").getAsBoolean();
            return new Place(p.id(), p.name(), p.dimension(), p.min(), p.max(), p.slots(), nre);
        } catch (Exception e) { return null; }
    }
    private static Pos pos(JsonObject o) {
        return new Pos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
    }
    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
