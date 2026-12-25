package com.example.mynpc.platform.place;

import com.example.mynpc.core.BuildingFinder;
import com.example.mynpc.core.ClaimBox;
import com.example.mynpc.core.ClaimText;
import com.example.mynpc.core.PlaceModel;
import com.example.mynpc.core.PlaceScanPolicy;
import com.example.mynpc.platform.network.PlacePayloads;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 認領魔杖「圈房子」的 Server 端：自動找整棟、推拉邊界、開認領畫面。權限由 WandService 先驗過。 */
public final class ClaimService {
    private ClaimService() {}

    static ClaimBox boxOf(PlaceService.Bounds b) {
        return new ClaimBox(b.min().getX(), b.min().getY(), b.min().getZ(), b.max().getX(), b.max().getY(), b.max().getZ());
    }
    static ClaimBox boxOf(PlaceModel.Place p) {
        return new ClaimBox(p.min().x(), p.min().y(), p.min().z(), p.max().x(), p.max().y(), p.max().z());
    }
    private static PlaceService.Bounds boundsOf(ClaimBox b) {
        return new PlaceService.Bounds(new BlockPos(b.minX(), b.minY(), b.minZ()), new BlockPos(b.maxX(), b.maxY(), b.maxZ()));
    }
    private static String dim(ServerPlayer p) { return p.serverLevel().dimension().location().toString(); }
    static Optional<ClaimBox> draft(ServerPlayer p) {
        return Optional.ofNullable(PlaceService.pendingIn(p.getUUID(), dim(p))).map(ClaimService::boxOf);
    }
    private static void setDraft(ServerPlayer p, ClaimBox b) { PlaceService.setPending(p.getUUID(), boundsOf(b), dim(p)); }

    /** 範圍碰到的已存店面；同一塊地蓋到好幾間時取第一間。 */
    static Optional<PlaceModel.Place> overlapping(ServerPlayer p, ClaimBox b) {
        return PlaceData.get(p.serverLevel()).places().stream()
                .filter(pl -> dim(p).equals(pl.dimension()) && boxOf(pl).overlaps(b)).findFirst();
    }

    /** 右鍵一格：有第一角＝點對角；點在圈好的範圍＝認領；點在已存的店＝開管理頁；都不是＝自動圈這一棟。回空字串代表已經開畫面。 */
    static String rightClick(ServerPlayer p, BlockPos pos, Direction side) {
        if (PlaceService.cornerIn(p.getUUID(), dim(p)).isPresent()) return PlaceService.wandCorner2(p, pos);
        Optional<ClaimBox> draft = draft(p);
        if (draft.isPresent() && draft.get().contains(pos.getX(), pos.getY(), pos.getZ(), 1)) return openClaim(p);
        PlaceModel.Place saved = PlaceService.placeAt(p.serverLevel(), pos);
        if (saved != null) { openPage(p, saved.id(), "「" + saved.name() + "」：派人、點站位、改名都在這裡"); return ""; }
        return find(p, pos, side);
    }

    private static String find(ServerPlayer p, BlockPos pos, Direction side) {
        ServerLevel level = p.serverLevel();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        BlockPos front = pos.relative(side);
        var found = BuildingFinder.find((x, y, z) -> cell(level, at.set(x, y, z)), pos.getX(), pos.getY(), pos.getZ(),
                front.getX(), front.getY(), front.getZ());
        if (!found.ok()) return found.outcome() == BuildingFinder.Outcome.TOO_BIG
                ? "這棟超過上限（寬32×高16×深32）或跟隔壁連在一起：走進要的那間，對牆按右鍵；或左鍵、右鍵各點一個對角"
                : "這裡看不出是一棟房子：指著牆、屋頂或門按右鍵；或左鍵、右鍵各點一個對角";
        setDraft(p, found.box());
        return (found.outcome() == BuildingFinder.Outcome.ROOM ? "圈好你在的這一間了" : "圈好整棟了") + "，藍框對的話再按一次右鍵認領"
                + overlapping(p, found.box()).map(o -> "（有一部分是已存的「" + o.name() + "」）").orElse("");
    }

    /** 推拉一面。回要顯示的話。 */
    static String push(ServerPlayer p, int face, int by) {
        Optional<ClaimBox> draft = draft(p);
        if (draft.isEmpty()) return "還沒圈範圍：先對房子按右鍵";
        if (face < 0 || face > 5) return "看著藍框的其中一面再滾";
        ClaimBox next = draft.get().push(face, Math.max(-8, Math.min(8, by)));
        if (next.equals(draft.get())) return by > 0 ? "這個方向到上限了" : "不能再小了";
        setDraft(p, next);
        return "";
    }

    /** 開認領畫面，順便掃描好、名字先取好。回空字串＝開了。 */
    static String openClaim(ServerPlayer p) {
        Optional<ClaimBox> draft = draft(p);
        if (draft.isEmpty()) return "還沒圈建築：拿認領魔杖對房子按右鍵，會自動圈起來";
        ClaimBox b = draft.get();
        PacketDistributor.sendToPlayer(p, new PlacePayloads.Open(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        sendScan(p, boundsOf(b));
        return "";
    }

    /** 掃描結果＋建議店名＋碰到哪間已存的店。 */
    public static void sendScan(ServerPlayer p, PlaceService.Bounds bounds) {
        var result = PlaceService.scan(p.serverLevel(), bounds);
        JsonObject o = JsonParser.parseString(PlaceService.candidatesJson(result)).getAsJsonObject();
        List<PlaceModel.SlotType> types = result.candidates().stream().map(PlaceScanPolicy.Candidate::type).toList();
        o.addProperty("summary", ClaimText.summary(types));
        o.addProperty("suggest", ClaimText.suggestName(types, result.candidates().stream().map(PlaceScanPolicy.Candidate::label).toList(),
                PlaceData.get(p.serverLevel()).places().stream().map(PlaceModel.Place::name).toList()));
        overlapping(p, boxOf(bounds)).ifPresent(pl -> {
            o.addProperty("overlapId", pl.id());
            o.addProperty("overlapName", pl.name());
        });
        PacketDistributor.sendToPlayer(p, new PlacePayloads.Result("scan", o.toString()));
    }

    /** 直接開某間店的管理頁。 */
    static void openPage(ServerPlayer p, String placeId, String status) {
        JsonObject o = new JsonObject();
        o.addProperty("placeId", placeId);
        o.addProperty("status", status);
        o.add("snapshot", JsonParser.parseString(PlaceService.bindableJson(p.serverLevel())));
        PacketDistributor.sendToPlayer(p, new PlacePayloads.Result("open_place", o.toString()));
    }

    /** 附近已認領的店面，給 Client 畫框和名字。 */
    static JsonArray nearby(ServerPlayer p) {
        JsonArray arr = new JsonArray();
        List<PlaceModel.Place> near = new ArrayList<>();
        for (PlaceModel.Place pl : PlaceData.get(p.serverLevel()).places())
            if (dim(p).equals(pl.dimension()) && boxOf(pl).contains(p.getBlockX(), p.getBlockY(), p.getBlockZ(), 96)) near.add(pl);
        for (PlaceModel.Place pl : near.subList(0, Math.min(32, near.size()))) {
            JsonObject o = new JsonObject();
            o.addProperty("name", pl.name());
            o.addProperty("people", PlaceData.get(p.serverLevel()).residentsOf(pl.id()).size());
            o.add("box", array(boxOf(pl)));
            arr.add(o);
        }
        return arr;
    }
    static JsonArray array(ClaimBox b) {
        JsonArray a = new JsonArray();
        for (int v : new int[]{b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()}) a.add(v);
        return a;
    }

    private static BuildingFinder.Cell cell(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return BuildingFinder.Cell.UNKNOWN;
        BlockState st = level.getBlockState(pos);
        var b = st.getBlock();
        if (b instanceof DoorBlock || b instanceof TrapDoorBlock || b instanceof FenceGateBlock) return BuildingFinder.Cell.BUILT; // 開著也算牆
        if (st.getCollisionShape(level, pos).isEmpty()) return BuildingFinder.Cell.OPEN;
        return natural(level, pos, st) ? BuildingFinder.Cell.NATURAL : BuildingFinder.Cell.BUILT;
    }
    /** 地形、路和樹不算房子的一部分，不然會一路連到整座山或整條街。 */
    private static boolean natural(ServerLevel level, BlockPos pos, BlockState st) {
        if (st.is(BlockTags.DIRT) || st.is(BlockTags.SAND) || st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(BlockTags.BASE_STONE_NETHER)
                || st.is(BlockTags.LEAVES) || st.is(BlockTags.ICE) || st.is(BlockTags.SNOW) || st.is(Tags.Blocks.ORES)
                || st.is(Blocks.DIRT_PATH) || st.is(Blocks.FARMLAND) || st.is(Blocks.GRAVEL) || st.is(Blocks.CLAY)
                || st.is(Blocks.BEDROCK) || st.is(Blocks.END_STONE) || st.is(Blocks.DRIPSTONE_BLOCK) || st.is(Blocks.CALCITE)) return true;
        if (!st.is(BlockTags.LOGS)) return false;
        for (Direction d : Direction.values()) { // 還長著野生葉子的原木是樹
            BlockState n = level.getBlockState(pos.relative(d));
            if (n.is(BlockTags.LEAVES) && n.hasProperty(LeavesBlock.PERSISTENT) && !n.getValue(LeavesBlock.PERSISTENT)) return true;
        }
        return false;
    }
}
