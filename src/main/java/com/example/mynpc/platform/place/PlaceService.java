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
    /** 魔杖站位指定模式：player -> [placeId, role]，下一次點地面就設該分工站位。 */
    private static final Map<UUID, String[]> STAND_MODE = new HashMap<>();
    public static void setStandMode(UUID player, String placeId, PlaceModel.Role role) {
        setStandMode(player, placeId, role, "");
    }
    public static void setStandMode(UUID player, String placeId, PlaceModel.Role role, String customName) {
        setStandMode(player, placeId, role, customName, "");
    }
    /** alpha1.8 單次指派：記住場所＋成員，點完由 Server 快照自動回原場所頁。 */
    public static void setStandMode(UUID player, String placeId, PlaceModel.Role role,
                                    String customName, String npcUuid) {
        STAND_MODE.put(player, new String[]{placeId, role.name(),
                customName == null ? "" : customName.strip(),
                npcUuid == null ? "" : npcUuid.strip()});
    }
    public static String standModePlaceId(UUID player) {
        String[] v = STAND_MODE.get(player);
        return v == null ? "" : v[0];
    }
    public static boolean inStandMode(UUID player) { return STAND_MODE.containsKey(player); }

    /** 座標落在已儲存店面內回傳該店（同維度），魔杖提示不用重圈。 */
    public static PlaceModel.Place placeAt(ServerLevel level, BlockPos pos) {
        String dim = level.dimension().location().toString();
        for (PlaceModel.Place pl : PlaceData.get(level).places())
            if (dim.equals(pl.dimension()) && pl.contains(
                    new PlaceModel.Pos(pos.getX(), pos.getY(), pos.getZ()))) return pl;
        return null;
    }
    public static String wandClick(ServerPlayer player, BlockPos pos, boolean radiusMode) {
        if (!player.hasPermissions(2)) return "認領建築需要管理員權限（單人請先開作弊）";
        String[] standMode = STAND_MODE.get(player.getUUID());
        if (standMode != null) {
            PlaceModel.Place pl = PlaceData.get(player.serverLevel()).place(standMode[0]);
            if (pl == null) { STAND_MODE.remove(player.getUUID()); return "店面不見了，站位指定取消"; }
            // 點地面方塊=站它上面那格；點到半磚/家具頂不合格就講明不設
            BlockPos feet = pos.above();
            if (!isFlatStand(player.serverLevel(), feet) && isFlatStand(player.serverLevel(), pos))
                feet = pos;
            String custom = standMode.length > 2 ? standMode[2] : "";
            String err = setManualStand(player.serverLevel(), pl,
                    PlaceModel.Role.valueOf(standMode[1]), feet, custom);
            if (err != null) return err + "（還在站位模式，換一格平坦地板點）";
            STAND_MODE.remove(player.getUUID());
            return "站位設好了：" + (custom.isBlank()
                    ? PlaceModel.roleLabel(PlaceModel.Role.valueOf(standMode[1])) : custom)
                    + " 之後就站在 " + feet.toShortString() + "（粉紅標記）";
        }
        PlaceModel.Place saved = placeAt(player.serverLevel(), pos);
        String hint = saved == null ? ""
                : "（這裡已存店面「" + saved.name() + "」，按 N 選「我的店面」直接管理，不用重圈）";
        if (radiusMode) {
            Bounds b = new Bounds(pos.offset(-8, -3, -8), pos.offset(8, 5, 8));
            PENDING.put(player.getUUID(), b);
            return "已用中心半徑 8 格圈好（藍色框就是範圍），不急著進選單：按 N「繼續認領剛圈的建築」再掃描存店" + hint;
        }
        BlockPos first = CORNER1.remove(player.getUUID());
        if (first == null) {
            CORNER1.put(player.getUUID(), pos.immutable());
            return "第一個角記好了（金色標記），移動準星會預覽範圍，再點建築對角完成" + hint;
        }
        Bounds b = new Bounds(
                new BlockPos(Math.min(first.getX(), pos.getX()), Math.min(first.getY(), pos.getY()),
                        Math.min(first.getZ(), pos.getZ())),
                new BlockPos(Math.max(first.getX(), pos.getX()), Math.max(first.getY(), pos.getY()),
                        Math.max(first.getZ(), pos.getZ())));
        if (b.max().getX() - b.min().getX() + 1 > PlaceModel.MAX_X
                || b.max().getY() - b.min().getY() + 1 > PlaceModel.MAX_Y
                || b.max().getZ() - b.min().getZ() + 1 > PlaceModel.MAX_Z)
            return "圈太大了（最多寬32、高16、深32格），重新點兩個角";
        PENDING.put(player.getUUID(), b);
        return "圈好了（藍色框就是範圍），不急著進選單：按 N「繼續認領剛圈的建築」再掃描存店" + hint;
    }
    public static Bounds pending(UUID player) { return PENDING.get(player); }
    /** alpha1.5 建築模式左鍵=角1（統一極性，左設定右完成）。 */
    public static String wandCorner1(ServerPlayer player, BlockPos pos) {
        CORNER1.put(player.getUUID(), pos.immutable());
        PlaceModel.Place saved = placeAt(player.serverLevel(), pos);
        return "角1記好了（金色標記），右鍵點建築對角完成圈選"
                + (saved == null ? "" : "（這裡已存店面「" + saved.name() + "」，不用重圈）");
    }
    /** alpha1.5 建築模式右鍵=角2完成圈選。 */
    public static String wandCorner2(ServerPlayer player, BlockPos pos) {
        BlockPos first = CORNER1.remove(player.getUUID());
        if (first == null) return "還沒記角1：先左鍵點建築第一個角，再右鍵點對角";
        Bounds b = new Bounds(
                new BlockPos(Math.min(first.getX(), pos.getX()), Math.min(first.getY(), pos.getY()),
                        Math.min(first.getZ(), pos.getZ())),
                new BlockPos(Math.max(first.getX(), pos.getX()), Math.max(first.getY(), pos.getY()),
                        Math.max(first.getZ(), pos.getZ())));
        if (b.max().getX() - b.min().getX() + 1 > PlaceModel.MAX_X
                || b.max().getY() - b.min().getY() + 1 > PlaceModel.MAX_Y
                || b.max().getZ() - b.min().getZ() + 1 > PlaceModel.MAX_Z)
            return "圈太大了（最多寬32、高16、深32格），左鍵重新記角1";
        PENDING.put(player.getUUID(), b);
        return "圈好了（藍色框就是範圍），按 N「繼續認領剛圈的建築」掃描存店";
    }
    /** alpha1.5 建築模式 Shift+左鍵=中心半徑 8。 */
    public static String wandRadius(ServerPlayer player, BlockPos pos) {
        PENDING.put(player.getUUID(),
                new Bounds(pos.offset(-8, -3, -8), pos.offset(8, 5, 8)));
        return "已用中心半徑 8 格圈好（藍色框），按 N「繼續認領剛圈的建築」掃描存店";
    }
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
                                          RoleArchetype.Archetype arch, boolean liveAtWork) {
        return spawnResident(player.serverLevel(), player.getYRot(), place, arch, liveAtWork);
    }
    public static CustomNpc spawnResident(ServerLevel level, float yaw, PlaceModel.Place place,
                                          RoleArchetype.Archetype arch) {
        return spawnResident(level, yaw, place, arch, false);
    }
    /** liveAtWork=false（預設）：只在這裡上班，晚上不睡商店；
     * true 是玩家明確勾「住店裡」才睡商店的床。 */
    public static CustomNpc spawnResident(ServerLevel level, float yaw, PlaceModel.Place place,
                                          RoleArchetype.Archetype arch, boolean liveAtWork) {
        PlaceModel.Place fresh = refreshStatus(level, place);
        Set<BlockPos> occupied = new HashSet<>(occupiedStands(level, fresh.id(), null));
        BlockPos spawn = fresh.firstSlot(PlaceModel.SlotType.COUNTER)
                .map(slot -> standPos(level, fresh, slot, occupied))
                .orElseGet(() -> new BlockPos((fresh.min().x() + fresh.max().x()) / 2,
                        fresh.min().y() + 1, (fresh.min().z() + fresh.max().z()) / 2));
        String persona = arch.persona().isBlank()
                ? "我是" + arch.name() + "，住在" + fresh.name() + "。" : arch.persona();
        CustomNpc npc = NpcSpawner.spawn(level, Vec3.atBottomCenterOf(spawn),
                yaw, arch.name(), persona, arch.skinId());
        npc.setPlaceAssignment(fresh.id(), arch.id(), arch.dangerMode().name(), arch.freeAiChat());
        npc.setPlaceRole(PlaceModel.Role.OWNER.name());
        // 積木落地：站家具旁邊地板格（不站櫃台上），多人同店站位不重疊
        String boundSlot = "";
        var counter = preferredSlot(fresh, PlaceModel.Role.OWNER)
                .filter(sl -> sl.type() == PlaceModel.SlotType.COUNTER);
        if (counter.isPresent()) {
            BlockPos stallStand = standPos(level, fresh, counter.get(), occupied);
            occupied.add(stallStand);
            npc.setStall(stallStand, fresh.name(), standYaw(fresh, counter.get(), stallStand));
            boundSlot = counter.get().id();
        } else if (arch.cards().contains(RoleArchetype.Card.COUNTER))
            LOGGER.warn("[MyNPC] resident no counter place={} npc={}", fresh.id(), arch.name());
        // alpha1.7：一人只佔自己分工那一格，不再同時佔工位+崗位擠掉同店其他人
        // 睡覺解耦：預設不睡商店；明確住店裡才綁商店床
        if (liveAtWork) {
            var bed = fresh.firstSlot(PlaceModel.SlotType.BED);
            npc.setSleepAssignment("WORK", "",
                    bed.map(sl -> new BlockPos(sl.pos().x(), sl.pos().y(), sl.pos().z())).orElse(null));
            if (bed.isEmpty())
                LOGGER.warn("[MyNPC] resident liveAtWork but no bed place={} npc={}", fresh.id(), arch.name());
        } else {
            npc.setSleepAssignment("NONE", "", null);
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
        PlaceData.get(level).assign(npc.getUUID(),
                new PlaceModel.Binding(fresh.id(), arch.id(), PlaceModel.Role.OWNER, boundSlot,
                        "", liveAtWork ? PlaceModel.SleepMode.WORK : PlaceModel.SleepMode.NONE));
        rebalanceStands(level, fresh);
        LOGGER.info("[MyNPC] resident spawned npc={} place={} archetype={} cards={}",
                arch.name(), fresh.id(), arch.id(), arch.cards());
        return npc;
    }

    /** 掃描結果 json：{candidates:[...], skipped:n}；candidate 帶穩定 id，
     * client apply 時原樣帶回，server 尊重該 id（重掃合併靠它＋type/pos 對齊）。 */
    /** NPC 站位（alpha1.2 修「站在櫃台上」）：掃描槽位記的是家具方塊本身，
     * 站它旁邊的地板格、面對家具；手動槽位記的是玩家站位，第一候選就是它。
     * 逐格驗：腳下有地板、腳與頭兩格沒被堵、沒被同店其他 NPC 佔走。
     * 全部候選都不行才退回家具旁第一格（寧可擠也不要站上櫃台）。 */
    /** 手動指定分工站位：存成手動槽位（重啟保留），優先於自動站位；
     * 已綁該分工的 NPC 立刻改站這格（多人分散）。回 null=成功，否則錯誤訊息。 */
    public static String setManualStand(ServerLevel level, PlaceModel.Place place,
                                        PlaceModel.Role role, BlockPos feet) {
        return setManualStand(level, place, role, feet, "");
    }
    /** 自訂職位站位：槽位依職位名區分（廚師/保全各站各的，不互相覆蓋）。 */
    public static String setManualStand(ServerLevel level, PlaceModel.Place place,
                                        PlaceModel.Role role, BlockPos feet, String customName) {
        if (!place.contains(new PlaceModel.Pos(feet.getX(), feet.getY(), feet.getZ())))
            return "這格不在「" + place.name() + "」範圍內";
        if (!isFlatStand(level, feet))
            return "這格不是平坦地板（半磚/樓梯/家具上不能站）";
        String custom = PlaceModel.sanitizePositionName(customName);
        String slotId = custom.isBlank()
                ? "manual_stand_" + role.name().toLowerCase(Locale.ROOT)
                : "manual_stand_custom_" + Integer.toHexString(custom.hashCode());
        List<PlaceModel.Slot> slots = new ArrayList<>(place.slots());
        slots.removeIf(sl -> sl.id().equals(slotId));
        slots.add(0, new PlaceModel.Slot(slotId, PlaceModel.roleSlot(role),
                new PlaceModel.Pos(feet.getX(), feet.getY(), feet.getZ()),
                custom.isBlank() ? "手動站位:" + role.name() : "手動站位:CUSTOM:" + custom,
                PlaceModel.SlotStatus.OK));
        PlaceModel.Place updated = new PlaceModel.Place(place.id(), place.name(),
                place.dimension(), place.min(), place.max(), slots, place.noRandomEvents());
        PlaceData.get(level).put(updated);
        // 手動格給該分工第一位（UUID序穩定），同分工其他人依序分配旁邊格不重疊
        rebalanceStands(level, updated, true);
        LOGGER.info("[MyNPC] manual stand place={} role={} feet={}", place.id(), role, feet);
        return null;
    }
    /** 分工槽位：手動站位優先於自動掃描槽位。 */
    public static java.util.Optional<PlaceModel.Slot> preferredSlot(
            PlaceModel.Place place, PlaceModel.Role role) {
        return preferredSlot(place, role, "");
    }
    public static java.util.Optional<PlaceModel.Slot> preferredSlot(
            PlaceModel.Place place, PlaceModel.Role role, String customName) {
        String custom = PlaceModel.sanitizePositionName(customName);
        if (!custom.isBlank()) {
            var cm = place.slots().stream().filter(sl ->
                    ("手動站位:CUSTOM:" + custom).equals(sl.label())
                    && sl.status() == PlaceModel.SlotStatus.OK).findFirst();
            if (cm.isPresent()) return cm;
        }
        var manual = place.slots().stream().filter(sl ->
                ("手動站位:" + role.name()).equals(sl.label())
                && sl.status() == PlaceModel.SlotStatus.OK).findFirst();
        if (manual.isPresent()) return manual;
        return place.firstSlot(PlaceModel.roleSlot(role))
                .or(() -> place.firstSlot(PlaceModel.SlotType.POST))
                .or(() -> place.firstSlot(PlaceModel.SlotType.COUNTER));
    }
    /** 站位朝向：面對櫃台/家具（顧客在櫃台另一側，等於面對顧客）；
     * 手動站位面對場所內最近的櫃台，沒有櫃台回 NaN（不強制朝向）。 */
    public static float standYaw(PlaceModel.Place place, PlaceModel.Slot slot, BlockPos stand) {
        PlaceModel.Pos target = null;
        if (slot != null && slot.label() != null && slot.label().startsWith("手動站位:")) {
            if (place != null) {
                double best = Double.MAX_VALUE;
                for (PlaceModel.Slot sl : place.slots()) {
                    if (sl.type() != PlaceModel.SlotType.COUNTER) continue;
                    double d = Math.pow(sl.pos().x() - stand.getX(), 2)
                            + Math.pow(sl.pos().z() - stand.getZ(), 2);
                    if (d < best) { best = d; target = sl.pos(); }
                }
            }
        } else if (slot != null) {
            target = slot.pos();
        }
        if (target == null) return Float.NaN;
        double dx = target.x() + 0.5D - (stand.getX() + 0.5D);
        double dz = target.z() + 0.5D - (stand.getZ() + 0.5D);
        if (dx == 0 && dz == 0) return Float.NaN;
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }
    public static BlockPos standPos(ServerLevel level, PlaceModel.Slot s, Set<BlockPos> occupied) {
        return standPos(level, null, s, occupied);
    }
    /** 站位（alpha1.3）：場所內平坦地板格——完整方塊頂、腳下同高、頭頂2格空，
     * 不站半磚/樓梯/柵欄/家具頂；多人分散（優先與已佔格保持距離）；
     * 找不到合格格退場所中心附近地板並 WARN（診斷也會提示站位不平）。 */
    public static BlockPos standPos(ServerLevel level, PlaceModel.Place place,
                                    PlaceModel.Slot s, Set<BlockPos> occupied) {
        boolean manual = s.label() != null && s.label().contains("手動");
        Set<BlockPos> occ = occupied == null ? Set.of() : occupied;
        // 手動站位絕對優先：玩家點的那格就是那格，不被分散邏輯擠掉
        if (s.label() != null && s.label().startsWith("手動站位:")) {
            BlockPos exact = new BlockPos(s.pos().x(), s.pos().y(), s.pos().z());
            if (!occ.contains(exact) && isFlatStand(level, exact)) return exact;
        }
        // alpha1.6 櫃台站位：相鄰格優先，且櫃台另一側（顧客側）暢通的那邊優先，
        // 店主站櫃台後面對顧客，不隨便偏一格。手動站位上面已精確回傳。
        java.util.List<PlaceModel.Pos> cands = new java.util.ArrayList<>(
                PlaceModel.standCandidates(s.pos(), manual));
        if (s.type() == PlaceModel.SlotType.COUNTER && !manual) {
            cands.sort(java.util.Comparator.comparingInt(c -> {
                int dist = Math.abs(c.x() - s.pos().x()) + Math.abs(c.z() - s.pos().z());
                int ring = dist == 1 ? 0 : dist == 2 && (c.x() == s.pos().x() || c.z() == s.pos().z()) ? 2 : 1;
                // 顧客側 = 櫃台往站位反方向一格，暢通（可站地板）加分
                BlockPos customer = new BlockPos(2 * s.pos().x() - c.x(), c.y(), 2 * s.pos().z() - c.z());
                int open = dist == 1 && isFlatStand(level, customer) ? 0 : 1;
                return ring * 2 + open;
            }));
        }
        // 第一輪同高+不貼已佔格，第二輪同高，第三輪上下一格
        for (int pass = 0; pass < 3; pass++) {
            for (PlaceModel.Pos c : cands) {
                int[] dys = pass < 2 ? new int[]{0} : new int[]{-1, 1};
                for (int dy : dys) {
                    BlockPos feet = new BlockPos(c.x(), c.y() + dy, c.z());
                    if (place != null && !place.contains(
                            new PlaceModel.Pos(feet.getX(), feet.getY(), feet.getZ()))) continue;
                    if (occ.contains(feet)) continue;
                    if (pass == 0 && occ.stream().anyMatch(o ->
                            Math.abs(o.getX() - feet.getX()) + Math.abs(o.getZ() - feet.getZ()) <= 1
                            && o.getY() == feet.getY())) continue;
                    if (isFlatStand(level, feet)) return feet;
                }
            }
        }
        // 退路：場所中心附近找平坦地板
        if (place != null) {
            int cx = (place.min().x() + place.max().x()) / 2;
            int cz = (place.min().z() + place.max().z()) / 2;
            for (int r = 0; r <= 6; r++)
                for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++)
                    for (int y = place.min().y(); y <= place.max().y(); y++) {
                        BlockPos feet = new BlockPos(cx + dx, y, cz + dz);
                        if (!occ.contains(feet) && isFlatStand(level, feet)) {
                            LOGGER.warn("[MyNPC] stand fallback to place center place={} slot={} feet={}",
                                    place.id(), s.id(), feet);
                            return feet;
                        }
                    }
            LOGGER.warn("[MyNPC] no flat stand in place={} slot={}", place.id(), s.id());
            return new BlockPos(cx, place.min().y() + 1, cz);
        }
        return new BlockPos(s.pos().x() + 1, s.pos().y(), s.pos().z());
    }
    /** 平坦地板站位：腳下完整方塊（頂面齊平）、腳與頭兩格全空、無液體，
     * 半磚/樓梯/柵欄/牆/床/門等家具頂一律不合格。 */
    public static boolean isFlatStand(ServerLevel level, BlockPos feet) {
        if (!level.hasChunk(feet.getX() >> 4, feet.getZ() >> 4)) return false;
        BlockPos floorPos = feet.below();
        var floor = level.getBlockState(floorPos);
        Block fb = floor.getBlock();
        if (fb instanceof SlabBlock || fb instanceof StairBlock || fb instanceof FenceBlock
                || fb instanceof WallBlock || fb instanceof BedBlock || fb instanceof DoorBlock
                || fb instanceof TrapDoorBlock || fb instanceof FenceGateBlock
                || fb instanceof CampfireBlock || !floor.getFluidState().isEmpty()) return false;
        var shape = floor.getCollisionShape(level, floorPos);
        if (shape.isEmpty()) return false;
        var bounds = shape.bounds();
        // 完整方塊頂：碰撞箱滿格且頂面正好在腳下
        if (bounds.minX > 0.001 || bounds.maxX < 0.999 || bounds.minZ > 0.001
                || bounds.maxZ < 0.999 || bounds.maxY < 0.999) return false;
        var feetState = level.getBlockState(feet);
        boolean feetClear = feetState.getBlock() instanceof CarpetBlock
                || feetState.getCollisionShape(level, feet).isEmpty();
        return feetClear && feetState.getFluidState().isEmpty()
                && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty();
    }
    /** 同場所其他 NPC 已佔的站位（櫃台/工位/崗位），新綁定避開不重疊。 */
    public static Set<BlockPos> occupiedStands(ServerLevel level, String placeId, UUID exclude) {
        Set<BlockPos> out = new HashSet<>();
        for (CustomNpc n : allNpcs(level)) {
            if (exclude != null && n.getUUID().equals(exclude)) continue;
            if (!placeId.equals(n.getPlaceId())) continue;
            if (n.getStallPos() != null) out.add(n.getStallPos());
            if (n.getWorkSpotPos() != null) out.add(n.getWorkSpotPos());
            if (n.getPostPos() != null) out.add(n.getPostPos());
        }
        return out;
    }
    /** 把已有 NPC 綁進已儲存的場所上班（不用重創）。睡覺另外選：
     * HOME=回自己家（homePlaceId 指定住家場所，空=沿用既有住家不覆蓋）、
     * WORK=明確住店裡、NONE=不指定不睡商店。預設沿用既有住家，沒有就 NONE。 */
    public static String bindExisting(ServerLevel level, CustomNpc npc,
                                      PlaceModel.Place place, PlaceModel.Role role) {
        PlaceModel.SleepMode def = "HOME".equals(npc.getSleepMode())
                ? PlaceModel.SleepMode.HOME : PlaceModel.SleepMode.NONE;
        return bindExisting(level, npc, place, role, def, "");
    }
    public static String bindExisting(ServerLevel level, CustomNpc npc,
                                      PlaceModel.Place place, PlaceModel.Role role,
                                      PlaceModel.SleepMode sleepMode, String homePlaceId) {
        PlaceModel.Role r = role == null ? PlaceModel.Role.CLERK : role;
        // alpha1.10 夜哨只派具攻擊能力 NPC（戰鬥標籤），server 攔截不改任何狀態
        if (!PlaceModel.nightWatchAllowed(r, npc.canFight()))
            return npc.getNpcName() + "（" + npc.getProfessionName() + "）" + PlaceModel.NIGHT_WATCH_REJECT;
        PlaceModel.Place fresh = refreshStatus(level, place);
        Set<BlockPos> occupied = occupiedStands(level, fresh.id(), npc.getUUID());
        var slot = preferredSlot(fresh, r, npc.getCustomRoleName());
        npc.setPlaceAssignment(fresh.id(), npc.getArchetypeId(), "FLEE", npc.isFreeAiChat());
        npc.setPlaceRole(r.name());
        String slotId = "";
        if (slot.isPresent()) {
            BlockPos stand = standPos(level, fresh, slot.get(), occupied);
            slotId = slot.get().id();
            switch (r) {
                case OWNER, CLERK -> npc.setStall(stand, fresh.name(), standYaw(fresh, slot.get(), stand));
                case WORKER -> npc.setWorkSpot(stand);
                case NIGHT_WATCH -> npc.setPost(stand);
            }
        }
        // 睡覺地點（與上班解耦，綁商店不覆蓋既有住家）
        PlaceModel.SleepMode sm = sleepMode == null ? PlaceModel.SleepMode.NONE : sleepMode;
        String homeId = npc.getHomePlaceId();
        String sleepNote;
        if (r == PlaceModel.Role.NIGHT_WATCH) {
            // 夜哨晚上站崗不睡、白天休息：不動既有睡覺/住家設定（白天休息錨點沿用）
            try { sm = PlaceModel.SleepMode.valueOf(npc.getSleepMode()); }
            catch (Exception e) { sm = PlaceModel.SleepMode.NONE; }
            sleepNote = "，夜哨晚上站崗不睡、白天休息";
        } else if (PlaceModel.NO_HOME.equals(homePlaceId)) {
            // 住家明確選「無」：清住家，晚上就近休息，不要求建築
            sm = PlaceModel.SleepMode.NONE;
            homeId = "";
            npc.setSleepAssignment("NONE", "", null);
            sleepNote = "，住家：無，晚上就近找床睡";
        } else switch (sm) {
            case WORK -> {
                var bed = pickBed(level, fresh, npc);
                npc.setSleepAssignment("WORK", homeId, bed);
                sleepNote = bed != null ? "，住店裡睡商店的床" : "，想住店裡但這裡沒床";
            }
            case HOME -> {
                PlaceModel.Place home = homePlaceId != null && !homePlaceId.isBlank()
                        ? PlaceData.get(level).place(homePlaceId) : null;
                if (home != null) {
                    homeId = home.id();
                    BlockPos bed = pickBed(level, refreshStatus(level, home), npc);
                    BlockPos anchor = bed != null ? bed : new BlockPos(
                            (home.min().x() + home.max().x()) / 2, home.min().y() + 1,
                            (home.min().z() + home.max().z()) / 2);
                    npc.setSleepAssignment("HOME", homeId, anchor);
                    sleepNote = "，晚上回「" + home.name() + "」睡、早上來上班";
                } else if ("HOME".equals(npc.getSleepMode()) && npc.getSleepPos() != null) {
                    sleepNote = "，晚上回自己家睡（住家不變）";
                } else {
                    sm = PlaceModel.SleepMode.NONE;
                    npc.setSleepAssignment("NONE", homeId, null);
                    sleepNote = "，還沒綁住家，晚上就近找床睡";
                }
            }
            default -> {
                npc.setSleepAssignment("NONE", homeId, null);
                sleepNote = "，睡覺不指定，晚上就近找床睡";
            }
        }
        npc.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
        PlaceData.get(level).assign(npc.getUUID(),
                new PlaceModel.Binding(fresh.id(), npc.getArchetypeId(), r, slotId, homeId, sm,
                        npc.getCustomRoleName(), PlaceModel.priority(r), PlaceModel.dutyModeFor(r)));
        rebalanceStands(level, fresh);
        LOGGER.info("[MyNPC] npc bound npc={} place={} role={} slot={} sleep={} home={}",
                npc.getNpcName(), fresh.id(), r, slotId, sm, homeId);
        return npc.getNpcName() + " 已加入「" + fresh.name() + "」當"
                + PlaceModel.roleLabel(r) + (slot.isEmpty() ? "（這裡還沒有對應位置，先在店裡待著）" : "")
                + sleepNote;
    }
    /** 主站位（依分工）：店主/店員=櫃台攤位、工匠=工位、夜哨=崗位。 */
    public static BlockPos primaryStand(CustomNpc n) {
        return switch (n.getPlaceRole() == null ? "" : n.getPlaceRole()) {
            case "WORKER" -> n.getWorkSpotPos();
            case "NIGHT_WATCH" -> n.getPostPos();
            default -> n.getStallPos();
        };
    }
    private static PlaceModel.Role roleOf(CustomNpc n) {
        try { return PlaceModel.Role.valueOf(n.getPlaceRole()); }
        catch (Exception e) { return PlaceModel.Role.CLERK; }
    }
    private static void applyStand(PlaceModel.Place place, CustomNpc n, BlockPos stand) {
        // 一人一格：清掉非分工的舊站位，避免一人佔多格擠掉別人
        switch (roleOf(n)) {
            case OWNER, CLERK -> {
                var slot = preferredSlot(place, roleOf(n));
                n.setStall(stand, place.name(),
                        slot.map(sl -> standYaw(place, sl, stand)).orElse(Float.NaN));
                n.setWorkSpot(null); n.setPost(null);
            }
            case WORKER -> { n.setWorkSpot(stand); n.setPost(null); n.clearStall(); }
            case NIGHT_WATCH -> { n.setPost(stand); n.setWorkSpot(null); n.clearStall(); }
        }
    }
    public static void rebalanceStands(ServerLevel level, PlaceModel.Place place) {
        rebalanceStands(level, place, false);
    }
    /** alpha1.7 同場所站位分配：每人不同站格、櫃台相鄰格依序分配不重疊、保持間距。
     * UUID 排序決定先後（重啟穩定）；已站穩且不撞格不貼鄰的保留原格不亂搬，
     * 舊存檔同格擠一起的只留第一位、其他人改分配旁邊合格格。
     * forceManual=true（剛設手動站位）時該分工第一位強制站手動格。 */
    /** 站位優先權：店長 > 店員 > 工匠 > 夜哨，同級 UUID 序（重啟穩定）。 */
    private static int rolePriority(CustomNpc n) {
        return switch (roleOf(n)) {
            case OWNER -> 0;
            case CLERK -> 1;
            case WORKER -> 2;
            case NIGHT_WATCH -> 3;
        };
    }
    public static void rebalanceStands(ServerLevel level, PlaceModel.Place place, boolean forceManual) {
        if (place == null) return;
        PlaceModel.Place fresh = refreshStatus(level, place);
        List<CustomNpc> residents = allNpcs(level).stream()
                .filter(n -> fresh.id().equals(n.getPlaceId()))
                .sorted(java.util.Comparator.comparingInt(PlaceService::rolePriority)
                        .thenComparing(n -> n.getUUID().toString()))
                .toList();
        if (residents.isEmpty()) return;
        Set<BlockPos> taken = new HashSet<>();
        Set<CustomNpc> done = new HashSet<>();
        // 手動站位格先保留給該分工第一位（玩家明確指定，不被優先權搶走）
        for (CustomNpc n : residents) {
            var slot = preferredSlot(fresh, roleOf(n), n.getCustomRoleName());
            if (slot.isEmpty() || slot.get().label() == null
                    || !slot.get().label().startsWith("手動站位:")) continue;
            if (residents.stream().filter(m -> roleOf(m) == roleOf(n)
                    && java.util.Objects.equals(m.getCustomRoleName(), n.getCustomRoleName()))
                    .findFirst().map(m -> m != n).orElse(true)) continue;
            BlockPos exact = new BlockPos(slot.get().pos().x(), slot.get().pos().y(), slot.get().pos().z());
            if (!taken.contains(exact) && isFlatStand(level, exact)) {
                taken.add(exact); done.add(n); applyStand(fresh, n, exact);
            }
        }
        // 依優先權依序分配：櫃台最佳格先店長、再店員，工匠次之，夜哨最後；
        // standPos 候選排序確定性，同成員同地形重啟分配一致；有人離開釋放後自動遞補
        for (CustomNpc n : residents) {
            if (done.contains(n)) continue;
            var slot = preferredSlot(fresh, roleOf(n), n.getCustomRoleName());
            if (slot.isEmpty()) continue;
            BlockPos stand = standPos(level, fresh, slot.get(), taken);
            taken.add(stand);
            applyStand(fresh, n, stand);
            LOGGER.info("[MyNPC] stand assigned place={} npc={} role={} stand={}",
                    fresh.id(), n.getNpcName(), roleOf(n), stand.toShortString());
        }
    }
    /** 舊存檔同格自癒：與同店其他人主站位完全同格才觸發重排（tick 節流呼叫）。 */
    public static void rebalanceIfDuplicate(ServerLevel level, CustomNpc npc) {
        if (npc.getPlaceId() == null || npc.getPlaceId().isBlank()) return;
        BlockPos mine = primaryStand(npc);
        if (mine == null) return;
        boolean dup = allNpcs(level).stream().anyMatch(o -> o != npc
                && npc.getPlaceId().equals(o.getPlaceId()) && mine.equals(primaryStand(o)));
        if (!dup) return;
        PlaceModel.Place pl = PlaceData.get(level).place(npc.getPlaceId());
        if (pl != null) {
            LOGGER.info("[MyNPC] duplicate stand healed place={} stand={}", pl.id(), mine.toShortString());
            rebalanceStands(level, pl);
        }
    }
    /** 場所內挑一張床（一人一張優先，沒有就共用第一張；沒有床回 null）。 */
    private static BlockPos pickBed(ServerLevel level, PlaceModel.Place place, CustomNpc npc) {
        var beds = place.slots().stream()
                .filter(sl -> sl.type() == PlaceModel.SlotType.BED
                        && sl.status() == PlaceModel.SlotStatus.OK).toList();
        if (beds.isEmpty()) return null;
        Set<BlockPos> used = new HashSet<>();
        for (CustomNpc n : allNpcs(level))
            if (!n.getUUID().equals(npc.getUUID()) && n.getSleepPos() != null)
                used.add(n.getSleepPos());
        var bed = beds.stream().filter(b -> !used.contains(
                new BlockPos(b.pos().x(), b.pos().y(), b.pos().z()))).findFirst()
                .orElse(beds.get(0));
        return new BlockPos(bed.pos().x(), bed.pos().y(), bed.pos().z());
    }
    /** 解綁：NPC 不再屬於場所，站位清除，本人/記憶/交易保留。 */
    public static String unbind(ServerLevel level, CustomNpc npc) {
        String placeId = npc.getPlaceId();
        PlaceData.get(level).unassign(npc.getUUID());
        npc.clearPlaceAssignment();
        // 有人離開釋放站格，同店其他人重排（已站穩的不亂搬）
        PlaceModel.Place pl = placeId == null || placeId.isBlank() ? null
                : PlaceData.get(level).place(placeId);
        if (pl != null) rebalanceStands(level, pl);
        LOGGER.info("[MyNPC] npc unbound npc={} wasPlace={}", npc.getNpcName(), placeId);
        return npc.getNpcName() + " 已離開場所，之後不會再回店裡站崗";
    }
    static List<CustomNpc> allNpcs(ServerLevel level) {
        List<CustomNpc> out = new ArrayList<>();
        for (var e : level.getAllEntities()) if (e instanceof CustomNpc n) out.add(n);
        return out;
    }
    /** 改名已儲存店面：只換顯示名，id 與綁定不變。回 null=找不到。 */
    public static PlaceModel.Place renamePlace(ServerLevel level, String placeId, String newName) {
        PlaceModel.Place pl = PlaceData.get(level).place(placeId);
        if (pl == null || newName == null || newName.isBlank()) return null;
        PlaceModel.Place renamed = pl.withName(newName.strip());
        PlaceData.get(level).put(renamed);
        // 已綁 NPC 的攤名同步新名
        for (CustomNpc n : allNpcs(level))
            if (placeId.equals(n.getPlaceId()) && n.getStallPos() != null)
                n.setStall(n.getStallPos(), renamed.name(), n.getStallYaw());
        LOGGER.info("[MyNPC] place renamed id={} name={}", placeId, renamed.name());
        return renamed;
    }
    /** 刪除已儲存店面：已載入綁定 NPC 先解綁（本人/記憶/交易保留），
     * 未載入居民指派由 PlaceData.remove 一併清。回 null=找不到。 */
    public static PlaceModel.Place deletePlace(ServerLevel level, String placeId) {
        PlaceModel.Place pl = PlaceData.get(level).place(placeId);
        if (pl == null) return null;
        for (CustomNpc n : allNpcs(level))
            if (placeId.equals(n.getPlaceId())) unbind(level, n);
        PlaceModel.Place gone = PlaceData.get(level).remove(placeId);
        LOGGER.info("[MyNPC] place deleted id={} name={}", placeId, pl.name());
        return gone;
    }
    /** 新增自訂職位到一間店。回錯誤訊息，null=成功。 */
    public static String addPosition(ServerLevel level, String placeId, String name,
                                     PlaceModel.Duty duty) {
        PlaceModel.Place pl = PlaceData.get(level).place(placeId);
        if (pl == null) return "找不到這間店面";
        String clean = PlaceModel.sanitizePositionName(name);
        if (clean.isEmpty()) return "職位名稱不能空白，例：廚師、保全、接待";
        if (!PlaceData.get(level).addPosition(placeId,
                new PlaceModel.Position(clean, duty == null ? PlaceModel.Duty.FREE : duty)))
            return "這間店自訂職位已滿（最多 12 個）";
        LOGGER.info("[MyNPC] position added place={} name={} duty={}", placeId, clean, duty);
        return null;
    }
    /** 職位改名：派人下拉與點站位清單共用同一清單，改名同步已派 NPC 顯示名與手動站位槽。 */
    public static String renamePosition(ServerLevel level, String placeId, String oldName, String newName) {
        String clean = PlaceModel.sanitizePositionName(newName);
        if (clean.isEmpty()) return "新職位名稱不能空白";
        if (PlaceData.get(level).positionsOf(placeId).stream()
                .anyMatch(pp -> pp.name().equals(clean) && !clean.equals(oldName)))
            return "已有同名職位「" + clean + "」";
        if (!PlaceData.get(level).renamePosition(placeId, oldName, clean))
            return "找不到職位「" + oldName + "」";
        PlaceModel.Place pl = PlaceData.get(level).place(placeId);
        if (pl != null) {
            List<PlaceModel.Slot> slots = new ArrayList<>();
            for (PlaceModel.Slot sl : pl.slots())
                slots.add(("手動站位:CUSTOM:" + oldName).equals(sl.label())
                        ? new PlaceModel.Slot(
                            "manual_stand_custom_" + Integer.toHexString(clean.hashCode()),
                            sl.type(), sl.pos(), "手動站位:CUSTOM:" + clean, sl.status())
                        : sl);
            PlaceData.get(level).put(new PlaceModel.Place(pl.id(), pl.name(), pl.dimension(),
                    pl.min(), pl.max(), slots, pl.noRandomEvents()));
        }
        for (CustomNpc n : allNpcs(level))
            if (placeId.equals(n.getPlaceId()) && oldName.equals(n.getCustomRoleName()))
                n.setCustomRoleName(clean);
        return null;
    }
    /** 職位刪除：清單與手動站位槽同步移除，已派 NPC 本人保留、顯示名回預設分工。 */
    public static String deletePosition(ServerLevel level, String placeId, String name) {
        if (!PlaceData.get(level).deletePosition(placeId, name))
            return "找不到職位「" + name + "」";
        PlaceModel.Place pl = PlaceData.get(level).place(placeId);
        if (pl != null) {
            List<PlaceModel.Slot> slots = new ArrayList<>(pl.slots());
            slots.removeIf(sl -> ("手動站位:CUSTOM:" + name).equals(sl.label()));
            PlaceData.get(level).put(new PlaceModel.Place(pl.id(), pl.name(), pl.dimension(),
                    pl.min(), pl.max(), slots, pl.noRandomEvents()));
        }
        for (CustomNpc n : allNpcs(level))
            if (placeId.equals(n.getPlaceId()) && name.equals(n.getCustomRoleName()))
                n.setCustomRoleName("");
        return null;
    }
    /** 綁定介面資料：全部已儲存場所＋已載入 NPC（名字/目前場所/分工）。 */
    public static String bindableJson(ServerLevel level) {
        JsonObject root = new JsonObject();
        JsonArray places = new JsonArray();
        for (PlaceModel.Place pl : PlaceData.get(level).places()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", pl.id()); o.addProperty("name", pl.name());
            o.addProperty("residents", PlaceData.get(level).residentsOf(pl.id()).size());
            o.addProperty("dimension", pl.dimension());
            o.addProperty("minX", pl.min().x()); o.addProperty("minY", pl.min().y());
            o.addProperty("minZ", pl.min().z()); o.addProperty("maxX", pl.max().x());
            o.addProperty("maxY", pl.max().y()); o.addProperty("maxZ", pl.max().z());
            o.addProperty("hasCounter", pl.slots().stream().anyMatch(
                    sl -> sl.type() == PlaceModel.SlotType.COUNTER));
            JsonArray poss = new JsonArray();
            for (PlaceModel.Position pos : PlaceData.get(level).positionsOf(pl.id())) {
                JsonObject po = new JsonObject();
                po.addProperty("name", pos.name());
                po.addProperty("duty", pos.duty().name());
                poss.add(po);
            }
            o.add("positions", poss);
            JsonArray members = new JsonArray();
            for (CustomNpc n : allNpcs(level))
                if (pl.id().equals(n.getPlaceId())) members.add(memberJson(level, n));
            o.add("members", members);
            places.add(o);
        }
        root.add("places", places);
        JsonArray npcs = new JsonArray();
        for (CustomNpc n : allNpcs(level)) {
            npcs.add(memberJson(level, n));
            if (npcs.size() >= 64) break;
        }
        root.add("npcs", npcs);
        return root.toString();
    }

    /** 場所頁一人一列的 Server 快照：Client 只顯示，變更後一律重拿這份重繪。 */
    private static JsonObject memberJson(ServerLevel level, CustomNpc n) {
        JsonObject o = new JsonObject();
        PlaceModel.Role role;
        try { role = PlaceModel.Role.valueOf(n.getPlaceRole()); }
        catch (Exception e) { role = PlaceModel.Role.CLERK; }
        PlaceModel.DutyMode dutyMode = PlaceModel.dutyModeFor(role);
        o.addProperty("uuid", n.getUUID().toString());
        o.addProperty("name", n.getNpcName());
        o.addProperty("profession", n.getProfessionName());
        o.addProperty("canFight", n.canFight());
        o.addProperty("placeId", n.getPlaceId());
        o.addProperty("role", n.getPlaceRole());
        o.addProperty("customRole", n.getCustomRoleName());
        o.addProperty("jobTitle", PlaceModel.roleShort(n.getPlaceRole(), n.getCustomRoleName()));
        o.addProperty("priority", PlaceModel.priority(role));
        o.addProperty("dutyMode", dutyMode.name());
        o.addProperty("dutyLabel", PlaceModel.dutyModeLabel(dutyMode));
        BlockPos stand = primaryStand(n);
        o.addProperty("stand", stand == null ? "未指定" : stand.toShortString());
        var sc = n.getSchedule();
        o.addProperty("schedule", dutyMode == PlaceModel.DutyMode.RESIDENT
                ? "晚上站崗・白天休息"
                : "工作 " + tickHour(sc.workStart()) + "–" + tickHour(sc.workEnd())
                        + "・睡 " + tickHour(sc.sleepStart()) + " 起");
        o.addProperty("sleepMode", n.getSleepMode());
        o.addProperty("homePlaceId", n.getHomePlaceId());
        PlaceModel.Place home = n.getHomePlaceId().isBlank() ? null
                : PlaceData.get(level).place(n.getHomePlaceId());
        o.addProperty("homeLabel", dutyMode == PlaceModel.DutyMode.RESIDENT ? "常駐，不用住家"
                : "WORK".equals(n.getSleepMode()) ? "住店裡"
                : home != null ? "住家：" + home.name() : "住家：無");
        return o;
    }
    private static String tickHour(int tick) {
        int hour = Math.floorMod(tick / 1000 + 6, 24);
        return String.format("%02d:00", hour);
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
