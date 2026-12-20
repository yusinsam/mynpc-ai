package com.example.mynpc.platform.entity;

import com.example.mynpc.core.PlaceModel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * alpha6.7 站位最後接近（不長上帝類）：林好隔著原木櫃台站在顧客側，
 * navTarget=站位正確、navDone=true、人卻離站位中心約 1.5 格，招手
 * 門檻恆不成立；到站判定收緊 0.35 格後 0.45 格也要修進中心。舊行為每 10 tick 重下同一條 moveTo，
 * 路徑跟隨被反覆重置、永遠繞不過櫃台端點；通勤保底又在 2 格內
 * 豁免，偏移沒人修。
 *
 * 修法三段：①導航進行中（目標=站位或站位附近中繼點）不重下令，
 * 讓路徑跑完；②navDone 但未到站且直線無碰撞→MoveControl 最後
 * 直行進站位中心；③直線被櫃台擋→挑站位同側、直線可進站位且
 * 本人路徑可達的中繼格，先繞到櫃台端點同側再進站位。
 */
final class StandNav {
    private static final Logger LOGGER = LoggerFactory.getLogger(StandNav.class);
    private static final Map<UUID, String> DIAG = new ConcurrentHashMap<>();

    private StandNav() {}

    static String diag(CustomNpc npc) {
        return DIAG.getOrDefault(npc.getUUID(), "none");
    }

    /** 前往指派站位；回傳 true 表示本輪已處置（移動中/恢復中/已到站）。 */
    static boolean moveToStand(CustomNpc npc, ServerLevel level, BlockPos spot, double speed) {
        double dx = npc.getX() - (spot.getX() + 0.5D);
        double dz = npc.getZ() - (spot.getZ() + 0.5D);
        double distSq = dx * dx + dz * dz;
        double dy = npc.getY() - spot.getY();
        var nav = npc.getNavigation();
        if (PlaceModel.standSettled(distSq, dy)) {
            DIAG.remove(npc.getUUID());
            npc.getNavigation().stop();
            return true;
        }
        // 已進 0.35 門檻但未收斂到 0.20：直線通暢就慢速往中心收，
        // 留緩衝不貼邊停（Day2 0.352 跨門檻教訓）；直線被擋就原地停，
        // 已在門檻內不繞行折騰。
        if (PlaceModel.atStandSpot(distSq, dy) && nav.isDone()) {
            Vec3 c = new Vec3(spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D);
            if (lineClear(level, npc, npc.position(), c)) {
                npc.getMoveControl().setWantedPosition(c.x, c.y, c.z, 0.25D);
                DIAG.put(npc.getUUID(), "settle dist=" + fmt(Math.sqrt(distSq)));
            } else {
                npc.getNavigation().stop();
                DIAG.put(npc.getUUID(), "settled-blocked dist=" + fmt(Math.sqrt(distSq)));
            }
            return true;
        }
        BlockPos target = nav.getTargetPos();
        // ① 路徑進行中不重下令：目標是站位本身、或站位 4 格內的中繼點
        // （本類剛派的繞行點）都讓它跑完，避免每 10 tick 重置路徑跟隨。
        if (!nav.isDone() && target != null
                && (target.equals(spot) || target.distSqr(spot) <= 16.0D)) {
            DIAG.put(npc.getUUID(), "enroute dist=" + fmt(Math.sqrt(distSq)));
            return true;
        }
        if (PlaceModel.standRecoveryNeeded(distSq, dy, nav.isDone())) {
            Vec3 center = new Vec3(spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D);
            if (lineClear(level, npc, npc.position(), center)) {
                // ② 直線通暢：最後直行，導航完成判定不再把人丟在門檻外。
                // 近站位降速防衝過頭在 0.35 門檻外來回晃（舊下限 0.7 太快）
                double approach = distSq <= 0.36D ? 0.25D : Math.max(speed, 0.7D);
                npc.getMoveControl().setWantedPosition(center.x, center.y, center.z, approach);
                DIAG.put(npc.getUUID(), "final-approach dist=" + fmt(Math.sqrt(distSq)));
                return true;
            }
            BlockPos waypoint = chooseWaypoint(level, npc, spot);
            if (waypoint != null) {
                // ③ 隔櫃台：先繞到站位同側中繼格，下一輪直線進站位。
                DIAG.put(npc.getUUID(), "waypoint=" + waypoint.toShortString()
                        + " dist=" + fmt(Math.sqrt(distSq)));
                LOGGER.info("[MyNPC] stand recovery waypoint npc={} spot={} waypoint={} dist={}",
                        npc.getData().name, spot.toShortString(), waypoint.toShortString(),
                        fmt(Math.sqrt(distSq)));
                return npc.brainMoveTo(waypoint.getX() + 0.5D, waypoint.getY(),
                        waypoint.getZ() + 0.5D, Math.max(speed, 0.9D));
            }
            DIAG.put(npc.getUUID(), "blocked-no-waypoint dist=" + fmt(Math.sqrt(distSq)));
            LOGGER.warn("[MyNPC] stand recovery blocked npc={} spot={} dist={} reason=no-waypoint",
                    npc.getData().name, spot.toShortString(), fmt(Math.sqrt(distSq)));
            return true; // 明確受阻（diag+log），通勤保底計時照跑，不靜默定格
        }
        DIAG.put(npc.getUUID(), "navigate dist=" + fmt(Math.sqrt(distSq)));
        return npc.brainMoveTo(spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D, speed);
    }

    /**
     * 中繼格：站位周圍 2–4 格、安全站立、本人路徑可達、且從該格
     * 直線進站位中心無碰撞（保證在櫃台同側）；挑總路程最短者。
     */
    private static BlockPos chooseWaypoint(ServerLevel level, CustomNpc npc, BlockPos spot) {
        Vec3 center = new Vec3(spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D);
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int r = 2; r <= 4; r++)
            for (int ox = -r; ox <= r; ox++) for (int oz = -r; oz <= r; oz++) {
                if (Math.max(Math.abs(ox), Math.abs(oz)) != r) continue;
                for (int oy = -1; oy <= 1; oy++) {
                    BlockPos cell = spot.offset(ox, oy, oz);
                    if (!CustomNpc.isSafeStandCell(level, cell)) continue;
                    if (occupied(level, npc, cell)) continue;
                    Vec3 cellCenter = new Vec3(cell.getX() + 0.5D, cell.getY(), cell.getZ() + 0.5D);
                    if (!lineClear(level, npc, cellCenter, center)) continue;
                    Path path = npc.getNavigation().createPath(cell, 0);
                    if (path == null || !path.canReach()) continue;
                    double score = path.getNodeCount()
                            + Math.sqrt(cell.distSqr(spot));
                    if (score < bestScore) { bestScore = score; best = cell.immutable(); }
                }
            }
        return best;
    }

    /** 直線掃掠無碰撞：沿線每 0.25 格以本人碰撞箱驗一次（櫃台擋路即 false）。 */
    private static boolean lineClear(ServerLevel level, CustomNpc npc, Vec3 from, Vec3 to) {
        double dist = from.distanceTo(to);
        int steps = Math.max(1, (int) Math.ceil(dist / 0.25D));
        AABB box = npc.getBoundingBox();
        for (int i = 1; i <= steps; i++) {
            Vec3 p = from.lerp(to, (double) i / steps);
            AABB moved = box.move(p.x - npc.getX(), p.y - npc.getY(), p.z - npc.getZ());
            if (!level.noCollision(npc, moved)) return false;
        }
        return true;
    }

    private static boolean occupied(ServerLevel level, CustomNpc self, BlockPos cell) {
        AABB box = new AABB(cell).inflate(0.25D, 0.0D, 0.25D);
        return !level.getEntitiesOfClass(CustomNpc.class, box,
                other -> other != self && other.isAlive()).isEmpty();
    }

    private static String fmt(double v) { return String.format("%.3f", v); }
}
