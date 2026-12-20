package com.example.mynpc.platform.test;

import com.example.mynpc.core.Depth;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.spawn.NpcSpawner;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

/**
 * alpha5.4 daytest 物理斷言（組長 P0）：不只驗狀態標籤，在空中測試場真生成
 * NPC、真跑 runBehavior，斷言導航目標/站位距離/躺床/夜不講話/招手姿勢。
 * 時段切換用旋轉作息表（讓目前時刻落入目標時段），不改世界時間。
 * 測試 NPC 與測試場方塊跑完即清，不留垃圾、不碰玩家建築（高空 24 格）。
 */
public final class PhysicalDayTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private PhysicalDayTest() {}

    public record Result(boolean ok, int passed, int failed, String detail) {}

    private static Depth.Schedule scheduleFor(Depth.Phase phase, long dayTime) {
        int t = (int) Math.floorMod(dayTime, 24000L);
        return switch (phase) {
            case WORK -> new Depth.Schedule(t - 100, t + 1000, t + 1000, t + 2000, t + 2000, t + 3000).clamped();
            case REST -> new Depth.Schedule(t + 2000, t + 3000, t - 100, t + 1000, t + 1000, t + 2000).clamped();
            case SLEEP -> new Depth.Schedule(t + 2000, t + 3000, t + 1000, t + 2000, t - 100, t + 1000).clamped();
        };
    }

    public static Result run(ServerLevel level, BlockPos origin) {
        StringBuilder d = new StringBuilder();
        int[] c = {0, 0}; // passed, failed
        BlockPos base = origin.offset(6, 24, 6);
        BlockPos stand = base;
        BlockPos bedHead = base.offset(10, 0, 0);
        CustomNpc owner = null, watch = null;
        try {
            // 測試場：地板 20x9、櫃台柵欄、床（床頭朝南）
            for (int dx = -3; dx <= 16; dx++) for (int dz = -4; dz <= 4; dz++)
                level.setBlock(base.offset(dx, -1, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            level.setBlock(base.offset(0, 0, -1), Blocks.OAK_FENCE.defaultBlockState(), 3);
            level.setBlock(bedHead, Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART, BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING, Direction.SOUTH), 3);
            level.setBlock(bedHead.south(), Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART, BedPart.FOOT)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING, Direction.SOUTH), 3);

            long dayTime = level.getDayTime();
            owner = NpcSpawner.spawn(level, Vec3.atCenterOf(base.offset(4, 0, 0)), 0,
                    "daytest店長", "物理測試", 0);
            owner.setPlaceAssignment("daytest-place", "", "FLEE", true);
            owner.setPlaceRole("OWNER");
            owner.setWorkSpot(stand);
            owner.setSleepAssignment("NONE", "", null); // 住家無
            owner.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
            owner.setHomePos(base);

            // 1) 工作：被推離站位 4 格 -> 導航目標必須是站位（先站點位）
            owner.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
            owner.teleportTo(base.getX() + 4.5, base.getY(), base.getZ() + 0.5);
            owner.getNavigation().stop();
            owner.runBehaviorOnce(level);
            check(c, d, "workNavToStand", stand.equals(owner.getNavigation().getTargetPos()));

            // 2) 工作：站到點位中心 -> 到站判定真、導航停
            owner.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
            owner.getNavigation().stop();
            owner.runBehaviorOnce(level);
            check(c, d, "atStand", owner.isOnDutyAtStand() && owner.getNavigation().isDone());

            // 3) 招手閘門：站穩時一個週期內有招手窗口、且不是整段都在擺
            int gestureTicks = 0;
            for (long t = 0; t < 480; t++) if (owner.computePose(t) == 3) gestureTicks++;
            check(c, d, "gestureOccasional", gestureTicks > 0 && gestureTicks <= 60);

            // 4) 招手閘門：離開站位不招手
            owner.teleportTo(base.getX() + 4.5, base.getY(), base.getZ() + 0.5);
            owner.getNavigation().stop();
            int offStand = 0;
            for (long t = 0; t < 480; t++) if (owner.computePose(t) == 3) offStand++;
            check(c, d, "noGestureOffStand", offStand == 0);

            // 5) 休息：導航目標在站位附近（不漂走）
            owner.setSchedule(scheduleFor(Depth.Phase.REST, dayTime));
            owner.teleportTo(base.getX() + 4.5, base.getY(), base.getZ() + 0.5);
            owner.getNavigation().stop();
            owner.runBehaviorOnce(level);
            BlockPos restTarget = owner.getNavigation().getTargetPos();
            check(c, d, "restNearStand", restTarget == null
                    || restTarget.distSqr(stand) <= 36);

            // 6) 睡覺（住家無、床在 10 格外）：導航目標必須是床（找得到床）
            owner.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
            owner.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
            owner.getNavigation().stop();
            owner.runBehaviorOnce(level);
            check(c, d, "sleepNavToBed", bedHead.equals(owner.getNavigation().getTargetPos()));

            // 7) 睡覺：夜裡不主動講話（閒置台詞回空）
            check(c, d, "noTalkAtNight", owner.sayIdleLine(level).isEmpty());

            // 8) 睡覺：走到床邊 -> 真躺下、睡在那張床
            owner.teleportTo(bedHead.getX() + 1.5, bedHead.getY(), bedHead.getZ() + 0.5);
            owner.getNavigation().stop();
            owner.runBehaviorOnce(level);
            check(c, d, "inBed", owner.isSleeping()
                    && owner.getSleepingPos().filter(bedHead::equals).isPresent());

            // 9) 早上：切工作時段 -> 起床、導航回站位
            owner.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
            owner.runBehaviorOnce(level);
            check(c, d, "wakeAndCommute", !owner.isSleeping()
                    && stand.equals(owner.getNavigation().getTargetPos()));

            // 10) 夜哨：永不招手（任何 tick 姿勢都不是 3）
            watch = NpcSpawner.spawn(level, Vec3.atCenterOf(base.offset(2, 0, 2)), 0,
                    "daytest夜哨", "物理測試", 0);
            watch.setPlaceAssignment("daytest-place", "", "FLEE", true);
            watch.setPlaceRole("NIGHT_WATCH");
            watch.setPost(base.offset(2, 0, 2));
            watch.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
            watch.teleportTo(base.getX() + 2.5, base.getY(), base.getZ() + 2.5);
            watch.getNavigation().stop();
            int watchGesture = 0;
            for (long t = 0; t < 960; t++) if (watch.computePose(t) == 3) watchGesture++;
            check(c, d, "nightWatchNoGesture", watchGesture == 0);
        } catch (Exception e) {
            c[1]++;
            d.append("exception=").append(e.getClass().getSimpleName())
                    .append(':').append(e.getMessage()).append(' ');
            LOGGER.warn("[MyNPC] physical daytest exception", e);
        } finally {
            if (owner != null) { owner.stopSleeping(); owner.discard(); }
            if (watch != null) watch.discard();
            for (int dx = -3; dx <= 16; dx++) for (int dz = -4; dz <= 4; dz++) {
                level.setBlock(base.offset(dx, -1, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(base.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        Result r = new Result(c[1] == 0, c[0], c[1], d.toString().strip());
        LOGGER.info("[MyNPC] physical daytest ok={} passed={} failed={} {}",
                r.ok(), r.passed(), r.failed(), r.detail());
        return r;
    }

    private static void check(int[] c, StringBuilder d, String name, boolean ok) {
        if (ok) c[0]++; else c[1]++;
        d.append(name).append('=').append(ok).append(' ');
    }
}
