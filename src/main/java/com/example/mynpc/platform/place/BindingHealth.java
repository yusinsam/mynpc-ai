package com.example.mynpc.platform.place;

import com.example.mynpc.core.BindingStatus;
import com.example.mynpc.platform.entity.CustomNpc;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 站位與床的健康狀態：開場所頁時算一次、NPC 附近有 OP 時偶爾對帳一次。
 * 同一個問題只提示一次（記在實體的持久資料，重進世界不會再吵），修好後再壞才會重新提示。
 */
public final class BindingHealth {
    private static final String NOTIFIED = "mynpcBindingNotified";
    private static final String LOST = "mynpcBindingLost";
    private static final double NOTICE_RANGE = 24.0;

    private BindingHealth() {
    }

    public static BindingStatus stand(ServerLevel level, CustomNpc npc) {
        BlockPos pos = PlaceService.primaryStand(npc);
        if (pos == null) return BindingStatus.NONE;
        if (!level.isLoaded(pos)) return BindingStatus.UNKNOWN;
        if (!PlaceService.isFlatStand(level, pos)) return BindingStatus.invalid("站不住人");
        for (CustomNpc other : level.getEntitiesOfClass(CustomNpc.class,
                new net.minecraft.world.phys.AABB(pos).inflate(48.0D))) {
            if (other != npc && other.isAlive() && pos.equals(PlaceService.primaryStand(other))) {
                return BindingStatus.occupied(other.getNpcName());
            }
        }
        return BindingStatus.OK;
    }

    public static BindingStatus bed(ServerLevel level, CustomNpc npc) {
        BlockPos pos = npc.getSleepPos();
        if (pos == null || npc.isNightWatch()) return BindingStatus.NONE;
        if (!level.isLoaded(pos)) return BindingStatus.UNKNOWN;
        BlockState st = level.getBlockState(pos);
        if (!st.is(BlockTags.BEDS)) return BindingStatus.invalid("床不見了");
        if (!st.getValue(BedBlock.OCCUPIED) || npc.isSleeping()) return BindingStatus.OK;
        for (var sleeper : level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                new net.minecraft.world.phys.AABB(pos).inflate(2.0D))) {
            if (sleeper != npc && sleeper.getSleepingPos().filter(pos::equals).isPresent()) {
                return BindingStatus.occupied(sleeper.getName().getString());
            }
        }
        return BindingStatus.occupied("");
    }

    /** 巡邏路線：指出第幾個點壞了；有任何一點太遠看不到，就不下結論。 */
    public static BindingStatus route(ServerLevel level, CustomNpc npc) {
        var points = npc.getRoutePoints();
        if (points.isEmpty()) return BindingStatus.NONE;
        boolean unsure = false;
        for (int i = 0; i < points.size(); i++) {
            BlockPos p = points.get(i);
            if (!level.isLoaded(p)) unsure = true;
            else if (!passable(level, p) && !passable(level, p.above()))
                return BindingStatus.invalid("第 " + (i + 1) + " 點被堵住");
        }
        return unsure ? BindingStatus.UNKNOWN : BindingStatus.OK;
    }

    private static boolean passable(ServerLevel level, BlockPos p) {
        return level.getBlockState(p).getCollisionShape(level, p).isEmpty()
                && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty();
    }

    /** 載入時發現場所已被刪除：先記著，等附近有 OP 再說。 */
    public static void markLost(CustomNpc npc, String what) {
        npc.getPersistentData().putString(LOST, what);
    }

    /** 每 10 秒對帳（呼叫端錯開）：有問題就在畫面下方提示一行，同一件事不重複。 */
    public static void noticeTick(ServerLevel level, CustomNpc npc) {
        String lost = npc.getPersistentData().getString(LOST);
        BindingStatus stand = stand(level, npc), bed = bed(level, npc), route = route(level, npc);
        String problem = !lost.isBlank() ? lost + "已經不在了，請重新安排"
                : stand.broken() ? stand.label("站位")
                : bed.state() == BindingStatus.State.INVALID ? bed.label("床")
                : route.broken() ? route.label("巡邏路線") : "";
        if (problem.isEmpty()) {
            boolean unsure = stand.state() == BindingStatus.State.UNKNOWN
                    || bed.state() == BindingStatus.State.UNKNOWN
                    || route.state() == BindingStatus.State.UNKNOWN;
            if (!unsure) npc.getPersistentData().remove(NOTIFIED);
            return;
        }
        if (problem.equals(npc.getPersistentData().getString(NOTIFIED))) return;
        if (!(level.getNearestPlayer(npc, NOTICE_RANGE) instanceof ServerPlayer player)
                || !player.hasPermissions(2)) return;
        npc.getPersistentData().putString(NOTIFIED, problem);
        npc.getPersistentData().remove(LOST);
        player.displayClientMessage(Component.literal(npc.getNpcName() + "：" + problem), true);
    }
}
