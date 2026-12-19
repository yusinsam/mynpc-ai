package com.example.mynpc.platform.place;

import com.example.mynpc.core.*;
import com.example.mynpc.platform.config.EconomyPreset;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.spawn.NpcSpawner;
import com.google.gson.*;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import java.nio.file.*;
import java.util.*;

/** Slice 1 Place 服務：掃描（OP 按鈕觸發一次、只讀不改方塊、不強載區塊）、
 * 槽位健康檢查、藍圖存檔與居民生成。包裝既有 Stall/claimedBeds/作息，不重寫。 */
public final class PlaceService {
    private static final Logger LOGGER = LogUtils.getLogger();
    private PlaceService() {}

    public record Bounds(BlockPos min, BlockPos max) {}
    private static final Map<UUID, BlockPos> CORNER1 = new HashMap<>();
    private static final Map<UUID, Bounds> PENDING = new HashMap<>();

    public static String wandClick(ServerPlayer player, BlockPos pos, boolean radiusMode) {
        if (!player.hasPermissions(2)) return "認領建築需要 OP 權限（單人請開作弊）";
        if (radiusMode) {
            Bounds b = new Bounds(pos.offset(-8, -3, -8), pos.offset(8, 5, 8));
            PENDING.put(player.getUUID(), b);
            return "已用中心半徑 8 格圈好，開介面掃描吧";
        }
        BlockPos first = CORNER1.remove(player.getUUID());
        if (first == null) {
            CORNER1.put(player.getUUID(), pos.immutable());
            return "第一個角記好了，再點建築對角";
        }
        Bounds b = new Bounds(
                new BlockPos(Math.min(first.getX(), pos.getX()), Math.min(first.getY(), pos.getY()),
                        Math.min(first.getZ(), pos.getZ())),
                new BlockPos(Math.max(first.getX(), pos.getX()), Math.max(first.getY(), pos.getY()),
                        Math.max(first.getZ(), pos.getZ())));
        if (b.max().getX() - b.min().getX() + 1 > PlaceModel.MAX_X
                || b.max().getY() - b.min().getY() + 1 > PlaceModel.MAX_Y
                || b.max().getZ() - b.min().getZ() + 1 > PlaceModel.MAX_Z)
            return "圈太大了（上限 32x16x32），重新點兩個角";
        PENDING.put(player.getUUID(), b);
        return "圈好了，開介面掃描吧";
    }
    public static Bounds pending(UUID player) { return PENDING.get(player); }
    public static void setPending(UUID player, Bounds b) { PENDING.put(player, b); }

    /** 掃描結果：候選＋因區塊未載入略過的格數（不強載，略過要明講不假裝掃完）。 */
    public record ScanResult(List<PlaceScanPolicy.Candidate> candidates, int skipped) {}

    /** 基礎掃描：只讀已載入區塊（hasChunk 檢查，不強載），候選收斂上限 24。
     * 體積有界 32x16x32，逐格掃完；每型別各自上限，裝飾柵欄再多也擠不掉床/工位
     * （舊版 raw>200 break 會讓先掃到的柵欄把後面的床截掉，已移除）。 */
    public static ScanResult scan(ServerLevel level, Bounds b) {
        List<PlaceScanPolicy.Candidate> raw = new ArrayList<>();
        int skipped = 0;
        Map<PlaceModel.SlotType, Integer> perType = new EnumMap<>(PlaceModel.SlotType.class);
        for (BlockPos pos : BlockPos.betweenClosed(b.min(), b.max())) {
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) { skipped++; continue; }
            BlockState st = level.getBlockState(pos);
            PlaceModel.Pos p = new PlaceModel.Pos(pos.getX(), pos.getY(), pos.getZ());
            PlaceScanPolicy.Candidate c = null;
            if (st.is(BlockTags.BEDS)) {
                boolean head = st.getValue(BedBlock.PART) == BedPart.HEAD;
                c = new PlaceScanPolicy.Candidate(PlaceModel.SlotType.BED, p, "床", head, false, true);
            } else if (isWorkBlock(st)) {
                c = new PlaceScanPolicy.Candidate(PlaceModel.SlotType.WORK_SPOT, p,
                        workLabel(st), false, false, true);
            } else if (isCounterBlock(st)) {
                c = new PlaceScanPolicy.Candidate(PlaceModel.SlotType.COUNTER, p,
                        "櫃台（推薦）", false, true, true);
            }
            if (c != null) {
                int cap = c.type() == PlaceModel.SlotType.COUNTER ? 4096 : 1024;
                if (perType.merge(c.type(), 1, Integer::sum) <= cap) raw.add(c);
            }
        }
        List<PlaceScanPolicy.Candidate> out = PlaceScanPolicy.refine(raw);
        LOGGER.info("[MyNPC] place scan bounds={}..{} candidates={} skipped={}",
                b.min(), b.max(), out.size(), skipped);
        return new ScanResult(out, skipped);
    }
    private static boolean isWorkBlock(BlockState st) {
        Block b = st.getBlock();
        return b instanceof CraftingTableBlock || b instanceof FurnaceBlock
                || b instanceof AnvilBlock || b instanceof SmithingTableBlock
                || b instanceof LecternBlock || b instanceof BarrelBlock
                || b instanceof ChestBlock || b instanceof BrewingStandBlock
                || b instanceof GrindstoneBlock || b instanceof LoomBlock
                || b instanceof CartographyTableBlock || b instanceof StonecutterBlock
                || b instanceof ComposterBlock || b instanceof SmokerBlock
                || b instanceof BlastFurnaceBlock;
    }
    private static String workLabel(BlockState st) {
        Block b = st.getBlock();
        if (b instanceof AnvilBlock) return "鐵砧工位";
        if (b instanceof FurnaceBlock || b instanceof SmokerBlock || b instanceof BlastFurnaceBlock) return "爐灶工位";
        if (b instanceof ChestBlock || b instanceof BarrelBlock) return "儲物工位";
        if (b instanceof LecternBlock) return "講台工位";
        return "工位";
    }
    private static boolean isCounterBlock(BlockState st) {
        Block b = st.getBlock();
        return b instanceof FenceBlock || b instanceof WallBlock || b instanceof SlabBlock
                || b instanceof StairBlock;
    }

    /** 槽位健康：方塊消失=MISSING、頭頂兩格被堵=BLOCKED；資料保留不刪。 */
    public static PlaceModel.Place refreshStatus(ServerLevel level, PlaceModel.Place place) {
        List<PlaceModel.Slot> slots = new ArrayList<>();
        for (PlaceModel.Slot s : place.slots()) {
            BlockPos pos = new BlockPos(s.pos().x(), s.pos().y(), s.pos().z());
            PlaceModel.SlotStatus status;
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                status = s.status();
            } else {
                BlockState st = level.getBlockState(pos);
                // 手動槽位記的是玩家站位（腳下空氣格），不靠方塊存在判健康
                boolean manual = s.label() != null && s.label().contains("手動");
                boolean present = manual || switch (s.type()) {
                    case BED -> st.is(BlockTags.BEDS) && st.getValue(BedBlock.PART) == BedPart.HEAD;
                    case WORK_SPOT -> isWorkBlock(st);
                    case COUNTER -> isCounterBlock(st) || !st.isAir();
                    case POST -> true;
                };
                if (!present) status = PlaceModel.SlotStatus.MISSING;
                else if (s.type() != PlaceModel.SlotType.BED
                        && !level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()
                        && !level.getBlockState(pos.above(2)).getCollisionShape(level, pos.above(2)).isEmpty())
                    status = PlaceModel.SlotStatus.BLOCKED;
                else status = PlaceModel.SlotStatus.OK;
            }
            slots.add(s.withStatus(status));
        }
        PlaceModel.Place updated = new PlaceModel.Place(place.id(), place.name(), place.dimension(),
                place.min(), place.max(), slots, place.noRandomEvents());
        PlaceData.get(level).put(updated);
        return updated;
    }

    public static Path archetypeDir() {
        return Paths.get("config", "mynpc", "archetypes");
    }
    /** 存藍圖（零座標）；檔名 sanitize 擋路徑穿越。 */
    public static String saveArchetype(RoleArchetype.Archetype a) {
        String fn = RoleArchetype.fileName(a.id());
        if (fn == null) return "藍圖編號不合法";
        try {
            Files.createDirectories(archetypeDir());
            Path target = archetypeDir().resolve(fn).normalize();
            if (!target.startsWith(archetypeDir().normalize())) return "藍圖路徑不合法";
            Files.writeString(target, RoleArchetype.toJson(a));
            LOGGER.info("[MyNPC] archetype saved id={} file={}", a.id(), fn);
            return null;
        } catch (Exception e) {
            LOGGER.warn("[MyNPC] archetype save failed id={} err={}", a.id(), e.toString());
            return "藍圖存檔失敗：" + e.getMessage();
        }
    }

    /** 依藍圖＋場所生成 1 隻居民：櫃台->Stall、床->home、工位/崗位->站點，缺件降級 WARN。 */
    public static CustomNpc spawnResident(ServerPlayer player, PlaceModel.Place place,
                                          RoleArchetype.Archetype arch) {
        return spawnResident(player.serverLevel(), player.getYRot(), place, arch);
    }
    public static CustomNpc spawnResident(ServerLevel level, float yaw, PlaceModel.Place place,
                                          RoleArchetype.Archetype arch) {
        PlaceModel.Place fresh = refreshStatus(level, place);
        BlockPos spawn = fresh.firstSlot(PlaceModel.SlotType.COUNTER)
                .map(PlaceService::standPos)
                .orElseGet(() -> new BlockPos((fresh.min().x() + fresh.max().x()) / 2,
                        fresh.min().y() + 1, (fresh.min().z() + fresh.max().z()) / 2));
        String persona = arch.persona().isBlank()
                ? "我是" + arch.name() + "，住在" + fresh.name() + "。" : arch.persona();
        CustomNpc npc = NpcSpawner.spawn(level, Vec3.atBottomCenterOf(spawn),
                yaw, arch.name(), persona, arch.skinId());
        npc.setPlaceAssignment(fresh.id(), arch.id(), arch.dangerMode().name(), arch.freeAiChat());
        // 積木落地：櫃台營業=攤位站位＋交易；工位=工作站點；夜晚休息=床邊 home；遇險=模塊
        fresh.firstSlot(PlaceModel.SlotType.COUNTER).ifPresentOrElse(
                s -> npc.setStall(standPos(s), fresh.name(), Float.NaN),
                () -> { if (arch.cards().contains(RoleArchetype.Card.COUNTER))
                    LOGGER.warn("[MyNPC] resident no counter place={} npc={}", fresh.id(), arch.name()); });
        fresh.firstSlot(PlaceModel.SlotType.WORK_SPOT).ifPresent(
                s -> npc.setWorkSpot(standPos(s)));
        fresh.firstSlot(PlaceModel.SlotType.POST).ifPresent(
                s -> npc.setPost(standPos(s)));
        if (arch.cards().contains(RoleArchetype.Card.NIGHT_REST)) {
            fresh.firstSlot(PlaceModel.SlotType.BED).ifPresentOrElse(
                    s -> npc.setHomePos(new BlockPos(s.pos().x(), s.pos().y(), s.pos().z())),
                    () -> LOGGER.warn("[MyNPC] resident no bed place={} npc={}", fresh.id(), arch.name()));
        }
        if (arch.cards().contains(RoleArchetype.Card.COUNTER)) {
            List<EconomyPreset.TradeDef> defs = new ArrayList<>();
            for (RoleArchetype.Trade t : arch.trades()) {
                ResourceLocation rl = ResourceLocation.tryParse(t.itemId());
                if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) {
                    LOGGER.warn("[MyNPC] archetype trade item missing item={} npc={} skipped",
                            t.itemId(), arch.name());
                    continue;
                }
                String currency = RoleArchetype.sanitizeCurrency(t.currency());
                ResourceLocation crl = currency == null ? null : ResourceLocation.tryParse(currency);
                if (crl == null || !BuiltInRegistries.ITEM.containsKey(crl)) {
                    LOGGER.warn("[MyNPC] archetype trade currency missing currency={} item={} npc={} skipped",
                            t.currency(), t.itemId(), arch.name());
                    continue;
                }
                defs.add(new EconomyPreset.TradeDef(
                        new EconomyPreset.ItemDef(currency, t.price()), null,
                        new EconomyPreset.ItemDef(t.itemId(), t.count()), 12, "daily"));
            }
            if (defs.isEmpty()) defs.add(new EconomyPreset.TradeDef(
                    new EconomyPreset.ItemDef("minecraft:emerald", 1), null,
                    new EconomyPreset.ItemDef("minecraft:bread", 1), 12, "daily"));
            npc.setCustomTrades(defs);
            npc.applyInteractions(true, false, false, false);
        }
        java.util.Set<String> modules = new java.util.HashSet<>();
        if (arch.cards().contains(RoleArchetype.Card.DANGER)) {
            switch (arch.dangerMode()) {
                case FLEE -> modules.add("flee");
                case DEFEND -> modules.add("retaliate");
                case HOLD -> modules.add("guard_post");
            }
        }
        npc.setBehaviorModules(modules);
        npc.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
        PlaceData.get(level).assign(npc.getUUID(), fresh.id(), arch.id());
        LOGGER.info("[MyNPC] resident spawned npc={} place={} archetype={} cards={}",
                arch.name(), fresh.id(), arch.id(), arch.cards());
        return npc;
    }

    /** 掃描結果 json：{candidates:[...], skipped:n}；candidate 帶穩定 id，
     * client apply 時原樣帶回，server 尊重該 id（重掃合併靠它＋type/pos 對齊）。 */
    /** NPC 站位：掃描槽位記的是家具方塊，站它上面（+1）；手動槽位記的是玩家站位本身。 */
    static BlockPos standPos(PlaceModel.Slot s) {
        boolean manual = s.label() != null && s.label().contains("手動");
        return new BlockPos(s.pos().x(), s.pos().y() + (manual ? 0 : 1), s.pos().z());
    }

    public static String candidatesJson(ScanResult result) {
        JsonArray arr = new JsonArray();
        for (PlaceScanPolicy.Candidate c : result.candidates()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", PlaceModel.sanitizeId(c.type().name().toLowerCase(Locale.ROOT)
                    + "_" + c.pos().x() + "_" + c.pos().y() + "_" + c.pos().z()));
            o.addProperty("type", c.type().name());
            o.addProperty("x", c.pos().x()); o.addProperty("y", c.pos().y()); o.addProperty("z", c.pos().z());
            o.addProperty("label", c.label());
            o.addProperty("checked", c.defaultChecked());
            o.addProperty("recommended", c.recommended());
            arr.add(o);
        }
        JsonObject root = new JsonObject();
        root.add("candidates", arr);
        root.addProperty("skipped", result.skipped());
        return root.toString();
    }
    public static void tell(ServerPlayer p, String msg) {
        p.sendSystemMessage(Component.literal(msg));
    }
}
