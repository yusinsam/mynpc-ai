package com.example.mynpc.platform.place;

import com.example.mynpc.core.PlaceModel;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.*;

/** Slice 1 Place 世界實例 SavedData：場所＋居民指派（座標只在這裡與實體 NBT）。
 * 舊存檔沒有此檔=空表，不影響既有 NPC。 */
public final class PlaceData extends SavedData {
    public static final String DATA_NAME = "mynpc_places";
    public static final Factory<PlaceData> FACTORY = new Factory<>(PlaceData::new, PlaceData::load);
    private final Map<String, PlaceModel.Place> places = new LinkedHashMap<>();
    /** npcUuid -> Binding.encode()（舊格式 placeId|archetypeId 相容讀） */
    private final Map<String, String> residents = new LinkedHashMap<>();
    /** placeId -> 自訂職位 encode 清單（舊存檔沒有=空） */
    private final Map<String, List<String>> positions = new LinkedHashMap<>();

    public static PlaceData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }
    public Collection<PlaceModel.Place> places() { return places.values(); }
    public PlaceModel.Place place(String id) { return places.get(id); }
    public void put(PlaceModel.Place p) { places.put(p.id(), p); setDirty(); }
    /** 刪除店面：場所與全部居民指派一起清（NPC 本人不在這裡刪）。 */
    public PlaceModel.Place remove(String id) {
        PlaceModel.Place gone = places.remove(id);
        if (gone != null) {
            residents.values().removeIf(v -> {
                PlaceModel.Binding b = PlaceModel.Binding.decode(v);
                return b != null && b.placeId().equals(id);
            });
            positions.remove(id);
            setDirty();
        }
        return gone;
    }
    public void assign(UUID npc, String placeId, String archetypeId) {
        assign(npc, new PlaceModel.Binding(placeId, archetypeId, PlaceModel.Role.OWNER, ""));
    }
    public void assign(UUID npc, PlaceModel.Binding b) {
        residents.put(npc.toString(), b.encode()); setDirty();
    }
    public void unassign(UUID npc) { residents.remove(npc.toString()); setDirty(); }
    public PlaceModel.Binding binding(UUID npc) {
        return PlaceModel.Binding.decode(residents.get(npc.toString()));
    }
    public String residentPlace(UUID npc) {
        PlaceModel.Binding b = binding(npc);
        return b == null ? null : b.placeId();
    }
    /** 同一場所全部綁定（多 NPC 共用一間店）。 */
    public Map<UUID, PlaceModel.Binding> residentsOf(String placeId) {
        Map<UUID, PlaceModel.Binding> out = new LinkedHashMap<>();
        residents.forEach((k, v) -> {
            PlaceModel.Binding b = PlaceModel.Binding.decode(v);
            if (b != null && b.placeId().equals(placeId)) {
                try { out.put(UUID.fromString(k), b); } catch (Exception ignored) {}
            }
        });
        return out;
    }
    public List<PlaceModel.Position> positionsOf(String placeId) {
        List<PlaceModel.Position> out = new ArrayList<>();
        for (String v : positions.getOrDefault(placeId, List.of())) {
            PlaceModel.Position pos = PlaceModel.Position.decode(v);
            if (pos != null) out.add(pos);
        }
        return out;
    }
    /** 新增自訂職位：同名覆蓋積木，上限 12。回 false=已滿。 */
    public boolean addPosition(String placeId, PlaceModel.Position pos) {
        List<String> list = positions.computeIfAbsent(placeId, k -> new ArrayList<>());
        list.removeIf(v -> { var old = PlaceModel.Position.decode(v);
            return old != null && old.name().equals(pos.name()); });
        if (list.size() >= 12) return false;
        list.add(pos.encode()); setDirty(); return true;
    }
    public boolean renamePosition(String placeId, String oldName, String newName) {
        List<String> list = positions.get(placeId);
        if (list == null) return false;
        for (int i = 0; i < list.size(); i++) {
            var pos = PlaceModel.Position.decode(list.get(i));
            if (pos != null && pos.name().equals(oldName)) {
                list.set(i, new PlaceModel.Position(newName, pos.duty()).encode());
                setDirty(); return true;
            }
        }
        return false;
    }
    public boolean deletePosition(String placeId, String name) {
        List<String> list = positions.get(placeId);
        if (list == null) return false;
        boolean gone = list.removeIf(v -> { var pos = PlaceModel.Position.decode(v);
            return pos != null && pos.name().equals(name); });
        if (gone) setDirty();
        return gone;
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        places.values().forEach(p -> list.add(StringTag.valueOf(PlaceModel.toJson(p))));
        tag.put("places", list);
        CompoundTag res = new CompoundTag();
        residents.forEach(res::putString);
        tag.put("residents", res);
        CompoundTag posTag = new CompoundTag();
        positions.forEach((k, v) -> {
            ListTag lt = new ListTag();
            v.forEach(s -> lt.add(StringTag.valueOf(s)));
            posTag.put(k, lt);
        });
        tag.put("positions", posTag);
        return tag;
    }
    public static PlaceData load(CompoundTag tag, HolderLookup.Provider provider) {
        PlaceData d = new PlaceData();
        if (tag.contains("places", Tag.TAG_LIST))
            for (Tag t : tag.getList("places", Tag.TAG_STRING)) {
                PlaceModel.Place p = PlaceModel.fromJson(t.getAsString());
                if (p != null) d.places.put(p.id(), p);
            }
        if (tag.contains("residents", Tag.TAG_COMPOUND)) {
            CompoundTag res = tag.getCompound("residents");
            res.getAllKeys().forEach(k -> d.residents.put(k, res.getString(k)));
        }
        if (tag.contains("positions", Tag.TAG_COMPOUND)) {
            CompoundTag posTag = tag.getCompound("positions");
            for (String k : posTag.getAllKeys()) {
                List<String> list = new ArrayList<>();
                for (Tag t : posTag.getList(k, Tag.TAG_STRING)) list.add(t.getAsString());
                d.positions.put(k, list);
            }
        }
        return d;
    }
}
