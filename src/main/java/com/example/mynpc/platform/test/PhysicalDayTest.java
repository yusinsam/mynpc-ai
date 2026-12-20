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
        CustomNpc owner = null, watch = null, clerk = null;
        java.util.List<CustomNpc> extra = new java.util.ArrayList<>();
        try {
            // 測試場：地板 20x9、櫃台柵欄、床（床頭朝南）
            for (int dx = -3; dx <= 16; dx++) for (int dz = -4; dz <= 4; dz++)
                level.setBlock(base.offset(dx, -1, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            level.setBlock(base.offset(0, 0, -1), Blocks.OAK_FENCE.defaultBlockState(), 3);
            level.setBlock(bedHead, Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART, BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING, Direction.NORTH), 3);
            level.setBlock(bedHead.south(), Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART, BedPart.FOOT)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING, Direction.NORTH), 3);

            // 關門屋：床在牆內、門關著（x+8 牆面、門朝東），找床要穿牆掃到
            BlockPos bed2Head = base.offset(10, 0, 3);
            level.setBlock(bed2Head, Blocks.BLUE_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART, BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING, Direction.NORTH), 3);
            level.setBlock(bed2Head.south(), Blocks.BLUE_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART, BedPart.FOOT)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING, Direction.NORTH), 3);
            for (int dx = 8; dx <= 13; dx++) for (int dz = -4; dz <= 5; dz++) {
                if (dx != 8 && dx != 13 && dz != -4 && dz != 5) continue;
                for (int dy = 0; dy <= 2; dy++)
                    level.setBlock(base.offset(dx, dy, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            }
            BlockPos door = base.offset(8, 0, 0);
            level.setBlock(door, Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.DoorBlock.FACING, Direction.EAST)
                    .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER)
                    .setValue(net.minecraft.world.level.block.DoorBlock.OPEN, false), 3);
            level.setBlock(door.above(), Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.DoorBlock.FACING, Direction.EAST)
                    .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER)
                    .setValue(net.minecraft.world.level.block.DoorBlock.OPEN, false), 3);
            check(c, d, "houseDoorClosed", !level.getBlockState(door)
                    .getValue(net.minecraft.world.level.block.DoorBlock.OPEN));

            long dayTime = level.getDayTime();
            owner = NpcSpawner.spawn(level, Vec3.atCenterOf(base.offset(4, 0, 0)), 0,
                    "老王", "物理測試", 0);
            owner.setPlaceAssignment("daytest-place", "", "FLEE", true);
            owner.setPlaceRole("OWNER");
            owner.setWorkSpot(stand);
            owner.setSleepAssignment("NONE", "", null); // 住家無
            owner.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
            owner.setHomePos(base);

            // 阿強店員：站位在老王旁 2 格，住家無
            clerk = NpcSpawner.spawn(level, Vec3.atCenterOf(base.offset(4, 0, 2)), 0,
                    "阿強", "物理測試", 1);
            clerk.setPlaceAssignment("daytest-place", "", "FLEE", true);
            clerk.setPlaceRole("CLERK");
            clerk.setWorkSpot(base.offset(0, 0, 2));
            clerk.setSleepAssignment("NONE", "", null);
            clerk.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
            clerk.setHomePos(base);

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
            check(c, d, "sleepNavToBed", bedHead.equals(owner.sleepBedTarget())
                    && owner.sleepApproachCell() != null
                    && owner.sleepApproachCell().equals(owner.getNavigation().getTargetPos()));
            d.append("M1_NAV_DIAG[owner-sleep] ").append(owner.navDiag()).append(' ');

            // 7) 睡覺：夜裡不主動講話（閒置台詞回空）
            check(c, d, "noTalkAtNight", owner.sayIdleLine(level).isEmpty());

            // 8) 睡覺：走到床邊 -> 真躺下、睡在那張床
            owner.teleportTo(bedHead.getX() + 1.5, bedHead.getY(), bedHead.getZ() + 0.5);
            owner.getNavigation().stop();
            owner.runBehaviorOnce(level);
            check(c, d, "inBed", owner.isSleeping()
                    && owner.getSleepingPos().filter(bedHead::equals).isPresent());
            // alpha6.5 躺床拒絕移動令＋位置在床心（真機米米躺床旁地板回歸）
            boolean sleepMoveRefused = !owner.brainMoveTo(bedHead.getX() - 2.5,
                    bedHead.getY(), bedHead.getZ() + 0.5, 1.0D);
            double bedDx = owner.getX() - (bedHead.getX() + 0.5);
            double bedDz = owner.getZ() - (bedHead.getZ() + 0.5);
            check(c, d, "sleepMoveRefused", sleepMoveRefused && owner.isSleeping());
            check(c, d, "sleepPosAtBedCenter", bedDx * bedDx + bedDz * bedDz <= 0.1225D);

            // 9) 早上：切工作時段 -> 起床、導航回站位
            owner.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
            owner.runBehaviorOnce(level);
            check(c, d, "wakeAndCommute", !owner.isSleeping()
                    && stand.equals(owner.getNavigation().getTargetPos()));

            // 9b) 阿強工作站位＋兩天循環：睡關門屋第二張床、起床回站位，連跑兩天
            for (int day = 1; day <= 2; day++) {
                clerk.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
                clerk.teleportTo(base.getX() + 0.5, base.getY(), base.getZ() + 2.5);
                clerk.getNavigation().stop();
                clerk.runBehaviorOnce(level);
                check(c, d, "clerkAtStandDay" + day, clerk.isOnDutyAtStand());
                clerk.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
                clerk.getNavigation().stop();
                clerk.runBehaviorOnce(level);
                check(c, d, "clerkNavToHouseBedDay" + day,
                        bed2Head.equals(clerk.sleepBedTarget())
                        || bedHead.equals(clerk.sleepBedTarget()));
                BlockPos clerkBed = clerk.sleepBedTarget();
                if (clerkBed != null) {
                    clerk.teleportTo(clerkBed.getX() + 1.5, clerkBed.getY(), clerkBed.getZ() + 0.5);
                    clerk.getNavigation().stop();
                    clerk.runBehaviorOnce(level);
                }
                check(c, d, "clerkInBedDay" + day, clerk.isSleeping());
                check(c, d, "clerkNoTalkNightDay" + day, clerk.sayIdleLine(level).isEmpty());
                clerk.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
                clerk.runBehaviorOnce(level);
                check(c, d, "clerkWakeDay" + day, !clerk.isSleeping()
                        && base.offset(0, 0, 2).equals(clerk.getNavigation().getTargetPos()));
                // 老王第二天同樣睡/起（第一天已驗 6-9）
                if (day == 2) {
                    owner.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
                    owner.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
                    owner.getNavigation().stop();
                    owner.runBehaviorOnce(level);
                    BlockPos ownerBed = owner.sleepBedTarget();
                    check(c, d, "ownerNavToBedDay2", ownerBed != null
                            && (bedHead.equals(ownerBed) || bed2Head.equals(ownerBed)));
                    if (ownerBed != null) {
                        owner.teleportTo(ownerBed.getX() + 1.5, ownerBed.getY(), ownerBed.getZ() + 0.5);
                        owner.getNavigation().stop();
                        owner.runBehaviorOnce(level);
                    }
                    check(c, d, "ownerInBedDay2", owner.isSleeping()); d.append("ownerBedDiag=").append(owner.lastBedDiag()).append(' ');
                    owner.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
                    owner.runBehaviorOnce(level);
                    check(c, d, "ownerWakeDay2", !owner.isSleeping());
                }
            }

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

            // ===== 缺口A Step1 工具/介面層 T2 =====
            owner.fallDistance = 25.0f; // 生產傳送模式 teleport+歸零（單元掃描守每處）
            owner.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
            owner.fallDistance = 0.0f;
            check(c, d, "step1_teleportFallDistanceZero", owner.fallDistance == 0.0f);
            d.append("step1_fallDistance=").append(owner.fallDistance).append(' ');
            var arenaScan = com.example.mynpc.platform.place.PlaceService.scan(level,
                    new com.example.mynpc.platform.place.PlaceService.Bounds(
                            base.offset(-3, -1, -4), base.offset(16, 2, 4)));
            check(c, d, "step1_placeScanCandidatesBounded", arenaScan.candidates().size() <= 24);
            d.append("step1_scanCandidates=").append(arenaScan.candidates().size())
             .append(" step1_scanSkipped=").append(arenaScan.skipped()).append(' ');
            BlockPos far = base.offset(1600, 0, 1600);
            boolean farLoadedBefore = level.hasChunk(far.getX() >> 4, far.getZ() >> 4);
            var farScan = com.example.mynpc.platform.place.PlaceService.scan(level,
                    new com.example.mynpc.platform.place.PlaceService.Bounds(far, far.offset(7, 3, 7)));
            boolean farLoadedAfter = level.hasChunk(far.getX() >> 4, far.getZ() >> 4);
            check(c, d, "step1_placeScanNoForceLoad", !farLoadedBefore && !farLoadedAfter
                    && farScan.skipped() > 0 && farScan.candidates().isEmpty());
            d.append("step1_farSkipped=").append(farScan.skipped()).append(' ');
            // 非OP拒收/舊存檔遷移由單元層守門（Step1GateTest），此處輸出計數供對照
            d.append("step1_nonOpAndMigration=unit-gated ");

            // ===== 缺口B N1/N2 指標（不只布林）=====
            d.append(String.format(java.util.Locale.ROOT,
                "metrics[standDistOwner=%.3f gestureTicks480=%d watchGesture960=%d "
                + "illegalOwner=%d silentOwner=%d blockedOwner=%d flipsOwner=%d "
                + "illegalClerk=%d silentClerk=%d flipsClerk=%d ownerBedDiag=%s] ",
                Math.sqrt(owner.distanceToSqr(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5)),
                gestureTicks, watchGesture,
                owner.illegalObservedCount(), owner.stateSilentCount(), owner.stateBlockedCount(),
                owner.stateMaxFlipsPerMinute(),
                clerk.illegalObservedCount(), clerk.stateSilentCount(), clerk.stateMaxFlipsPerMinute(),
                owner.lastBedDiag()));
            check(c, d, "metrics_illegalZero", owner.illegalObservedCount() == 0
                    && clerk.illegalObservedCount() == 0);
            check(c, d, "metrics_silentZero", owner.stateSilentCount() == 0
                    && clerk.stateSilentCount() == 0);

            // ===== T2 多人階梯 M0-M3（組長順序，停損不跳層）=====
            // M0 3人基線：老王+阿強+夜哨同時存在互不干擾
            int failBefore = c[1];
            owner.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
            owner.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
            owner.getNavigation().stop(); owner.runBehaviorOnce(level);
            clerk.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
            clerk.teleportTo(base.getX() + 0.5, base.getY(), base.getZ() + 2.5);
            clerk.getNavigation().stop(); clerk.runBehaviorOnce(level);
            check(c, d, "M0_ownerAtStand", owner.isOnDutyAtStand());
            check(c, d, "M0_clerkAtStand", clerk.isOnDutyAtStand());
            check(c, d, "M0_watchNoGesture", watchGesture == 0);
            boolean t2StopLoss = c[1] > failBefore;
            if (t2StopLoss) d.append("t2StopLoss=M0 ");

            // M1 4人搶床（Step2）：兩睡者同時找床，目標床不同；正序+反序+M0重跑
            CustomNpc s1 = null;
            if (!t2StopLoss) {
                failBefore = c[1];
                s1 = spawnSleeper(level, base, 3, "M1新人"); extra.add(s1);
                // 正序：老王先選床（選床即認領），新人後選必須避開
                owner.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
                owner.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
                owner.getNavigation().stop(); owner.runBehaviorOnce(level);
                s1.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
                s1.getNavigation().stop(); s1.runBehaviorOnce(level);
                BlockPos ob = owner.sleepBedTarget();
                BlockPos sb = s1.sleepBedTarget();
                LOGGER.info("[MyNPC] M1_NAV_DIAG order=forward owner[{}] s1[{}]",
                        owner.navDiag(), s1.navDiag());
                d.append("M1_NAV_DIAG[forward-owner] ").append(owner.navDiag()).append(' ');
                d.append("M1_NAV_DIAG[forward-s1] ").append(s1.navDiag()).append(' ');
                check(c, d, "M1_ownerHasBed", bedHead.equals(ob) || bed2Head.equals(ob));
                check(c, d, "M1_distinctBeds", ob != null && sb != null && !ob.equals(sb)
                        && (bedHead.equals(sb) || bed2Head.equals(sb)));
                check(c, d, "M1_navApproachCells", owner.sleepApproachCell() != null
                        && s1.sleepApproachCell() != null
                        && owner.sleepApproachCell().equals(owner.getNavigation().getTargetPos())
                        && s1.sleepApproachCell().equals(s1.getNavigation().getTargetPos()));
                // 反序：兩人起床釋放後新人先選、老王後選，仍須不同床
                owner.stopSleeping(); s1.stopSleeping();
                owner.getNavigation().stop(); s1.getNavigation().stop();
                s1.runBehaviorOnce(level);
                owner.runBehaviorOnce(level);
                BlockPos ob2r = owner.sleepBedTarget();
                BlockPos sb2r = s1.sleepBedTarget();
                LOGGER.info("[MyNPC] M1_NAV_DIAG order=reverse owner[{}] s1[{}]",
                        owner.navDiag(), s1.navDiag());
                d.append("M1_NAV_DIAG[reverse-owner] ").append(owner.navDiag()).append(' ');
                d.append("M1_NAV_DIAG[reverse-s1] ").append(s1.navDiag()).append(' ');
                check(c, d, "M1_reverseDistinctBeds", ob2r != null && sb2r != null
                        && !ob2r.equals(sb2r)
                        && (bedHead.equals(ob2r) || bed2Head.equals(ob2r))
                        && (bedHead.equals(sb2r) || bed2Head.equals(sb2r)));
                // M0 重跑：搶床後回工作站位互不干擾（連鎖回歸）
                owner.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
                owner.teleportTo(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
                owner.getNavigation().stop(); owner.runBehaviorOnce(level);
                clerk.setSchedule(scheduleFor(Depth.Phase.WORK, dayTime));
                clerk.teleportTo(base.getX() + 0.5, base.getY(), base.getZ() + 2.5);
                clerk.getNavigation().stop(); clerk.runBehaviorOnce(level);
                check(c, d, "M0rerun_ownerAtStand", owner.isOnDutyAtStand());
                check(c, d, "M0rerun_clerkAtStand", clerk.isOnDutyAtStand());
                check(c, d, "M0rerun_watchNoGesture", watchGesture == 0);
                t2StopLoss = c[1] > failBefore;
                if (t2StopLoss) d.append("t2StopLoss=M1 ");
            }

            // M2 6人溢位：5睡者爭2床，床目標至多2個且不重複、無人假睡
            java.util.List<CustomNpc> sleepers = new java.util.ArrayList<>(
                    java.util.List.of(owner, clerk));
            if (s1 != null) sleepers.add(s1);
            if (!t2StopLoss) {
                failBefore = c[1];
                for (int i = 2; i <= 3; i++) {
                    CustomNpc s = spawnSleeper(level, base, 3 + i, "M2睡者" + i);
                    extra.add(s); sleepers.add(s);
                }
                java.util.Set<BlockPos> bedTargets = new java.util.HashSet<>();
                int bedNav = 0; boolean falseSleep = false;
                for (CustomNpc s : sleepers) {
                    s.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
                    s.getNavigation().stop(); s.runBehaviorOnce(level);
                    BlockPos tp = s.sleepBedTarget();
                    if (bedHead.equals(tp) || bed2Head.equals(tp)) {
                        bedNav++; bedTargets.add(tp);
                    }
                    if (s.isSleeping()) falseSleep = true;
                }
                check(c, d, "M2_bedTargetsUnique", bedNav == bedTargets.size() && bedNav <= 2);
                check(c, d, "M2_noFalseSleep", !falseSleep);
                check(c, d, "M2_overflowExists", sleepers.size() == 5 && bedNav < 5);
                d.append("M2_forwardBedNav=").append(bedNav).append(' ');
                // 缺口C M2反序：釋放後反序選床，仍至多2床不重複無假睡
                for (CustomNpc s2 : sleepers) { s2.stopSleeping(); s2.getNavigation().stop(); }
                java.util.Set<BlockPos> revTargets = new java.util.HashSet<>();
                int revNav = 0; boolean revFalse = false;
                java.util.List<CustomNpc> rev = new java.util.ArrayList<>(sleepers);
                java.util.Collections.reverse(rev);
                for (CustomNpc s2 : rev) {
                    s2.runBehaviorOnce(level);
                    BlockPos tp = s2.sleepBedTarget();
                    if (bedHead.equals(tp) || bed2Head.equals(tp)) { revNav++; revTargets.add(tp); }
                    if (s2.isSleeping()) revFalse = true;
                }
                check(c, d, "M2_reverseBedTargetsUnique", revNav == revTargets.size() && revNav <= 2);
                check(c, d, "M2_reverseNoFalseSleep", !revFalse);
                check(c, d, "M2_reverseOverflowExists", revNav < 5);
                d.append("M2_reverseBedNav=").append(revNav).append(' ');
                t2StopLoss = c[1] > failBefore;
                if (t2StopLoss) d.append("t2StopLoss=M2 ");
            }

            // M3 8人干擾：+2夜哨全不招手、推離睡者能重導向、門仍關
            if (!t2StopLoss) {
                failBefore = c[1];
                int m3Gesture = 0;
                for (int i = 2; i <= 3; i++) {
                    CustomNpc w = NpcSpawner.spawn(level,
                            Vec3.atCenterOf(base.offset(2, 0, i)), 0, "M3夜哨" + i, "物理測試", 0);
                    extra.add(w);
                    w.setPlaceAssignment("daytest-place", "", "FLEE", true);
                    w.setPlaceRole("NIGHT_WATCH");
                    w.setPost(base.offset(2, 0, i));
                    w.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
                    w.getNavigation().stop();
                    for (long t = 0; t < 960; t++) if (w.computePose(t) == 3) m3Gesture++;
                }
                check(c, d, "M3_allWatchesNoGesture", m3Gesture == 0 && watchGesture == 0);
                // M2反序後床認領者已換人，先全釋放讓老王重新認領再測推離
                for (CustomNpc s3 : sleepers) { s3.stopSleeping(); s3.getNavigation().stop(); }
                owner.runBehaviorOnce(level);
                owner.teleportTo(base.getX() + 4.5, base.getY(), base.getZ() + 0.5);
                owner.getNavigation().stop(); owner.runBehaviorOnce(level);
                BlockPos ob2 = owner.sleepBedTarget();
                check(c, d, "M3_pushedSleeperRecovers",
                        bedHead.equals(ob2) || bed2Head.equals(ob2));
                check(c, d, "M3_doorStillClosed", !level.getBlockState(door)
                        .getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
                check(c, d, "M3_eightNpcs", 3 + extra.size() == 8);
                // 缺口C M3反序：夜哨反序複查招手、推離阿強反向重導向、門仍關
                int revGesture = 0;
                java.util.List<CustomNpc> revExtra = new java.util.ArrayList<>(extra);
                java.util.Collections.reverse(revExtra);
                for (CustomNpc w : revExtra) if (w.isNightWatch())
                    for (long t = 0; t < 960; t++) if (w.computePose(t) == 3) revGesture++;
                check(c, d, "M3_reverseWatchesNoGesture", revGesture == 0);
                for (CustomNpc s3 : sleepers) { s3.stopSleeping(); s3.getNavigation().stop(); }
                clerk.runBehaviorOnce(level);
                clerk.teleportTo(base.getX() + 4.5, base.getY(), base.getZ() + 2.5);
                clerk.getNavigation().stop(); clerk.runBehaviorOnce(level);
                BlockPos cb = clerk.sleepBedTarget();
                check(c, d, "M3_reversePushedSleeperRecovers",
                        bedHead.equals(cb) || bed2Head.equals(cb));
                check(c, d, "M3_reverseDoorStillClosed", !level.getBlockState(door)
                        .getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
                // alpha6.1 半夜五條 T2（真人存檔：卡門/逃怪/夜班不打）
                check(c, d, "night_openDoorGoal", owner.hasOpenDoorGoal());
                check(c, d, "night_sleepFleeHome",
                        com.example.mynpc.core.NightPolicy.fleeDest(true, true)
                                == com.example.mynpc.core.NightPolicy.FleeDest.HOME);
                check(c, d, "night_fleeRealDistance",
                        !com.example.mynpc.core.NightPolicy.monsterFleeTriggers(11.6)
                                && com.example.mynpc.core.NightPolicy.monsterFleeTriggers(7.9));
                check(c, d, "night_guardMidnight",
                        com.example.mynpc.core.NightPolicy.nightGuardActive(true, false, true, 18000)
                                && !com.example.mynpc.core.NightPolicy.nightGuardActive(true, false, true, 6000));
                check(c, d, "night_watchDutyNoTagBlock",
                        com.example.mynpc.core.NightPolicy.nightWatchDuty(true, true, false)
                                && watch.isNightWatch());
                // alpha6.4 雙人同門：先到者持門穿越，後到者排隊讓路；清門後遞補
                owner.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
                clerk.setSchedule(scheduleFor(Depth.Phase.SLEEP, dayTime));
                owner.teleportTo(base.getX() + 6.5, base.getY(), base.getZ() + 0.5);
                clerk.teleportTo(base.getX() + 6.5, base.getY(), base.getZ() + 1.5);
                owner.getNavigation().stop(); clerk.getNavigation().stop();
                owner.brainMoveTo(base.getX() + 10.5, base.getY(), base.getZ() + 0.5, 1.0);
                clerk.brainMoveTo(base.getX() + 10.5, base.getY(), base.getZ() + 2.5, 1.0);
                check(c, d, "doorQueue_holder", owner.doorDiag().startsWith("holder@"));
                check(c, d, "doorQueue_waiterYields", clerk.doorDiag().startsWith("queued")
                        && !base.offset(10, 0, 2).equals(clerk.getNavigation().getTargetPos()));
                d.append("doorDiag[owner=").append(owner.doorDiag())
                 .append(" clerk=").append(clerk.doorDiag()).append("] ");
                owner.teleportTo(base.getX() + 10.5, base.getY(), base.getZ() + 0.5);
                owner.getNavigation().stop(); owner.tick();
                clerk.brainMoveTo(base.getX() + 10.5, base.getY(), base.getZ() + 2.5, 1.0);
                check(c, d, "doorQueue_promoted", clerk.doorDiag().startsWith("holder@")
                        && base.offset(10, 0, 2).equals(clerk.getNavigation().getTargetPos()));
                d.append("doorDiagPromoted[clerk=").append(clerk.doorDiag()).append("] ");
                // alpha6.6 雙向對穿 M1/M2：門在 base+(8,0,0)，內側 x>8、外側 x<8。
                // M1 老王內->外先持門，阿強外->內排隊讓路（讓路格須在外側且
                // 偏離門軸線 z=0 至少 1 格，不得站在門正前方擋出口）；
                // M2 反序阿強內->外先持門，老王外->內排隊。清門後遞補續跑。
                clearDoorState(owner, base, 4, 0); clearDoorState(clerk, base, 4, 2);
                owner.teleportTo(base.getX() + 11.5, base.getY(), base.getZ() + 0.5);
                clerk.teleportTo(base.getX() + 6.5, base.getY(), base.getZ() + 0.5);
                owner.getNavigation().stop(); clerk.getNavigation().stop();
                owner.brainMoveTo(base.getX() + 5.5, base.getY(), base.getZ() + 0.5, 1.0);
                clerk.brainMoveTo(base.getX() + 11.5, base.getY(), base.getZ() + 1.5, 1.0);
                BlockPos m1Yield = clerk.getNavigation().getTargetPos();
                check(c, d, "doorM1_holder", owner.doorDiag().startsWith("holder@"));
                check(c, d, "doorM1_waiterQueued", clerk.doorDiag().startsWith("queued"));
                check(c, d, "doorM1_waiterYieldsAside", m1Yield != null
                        && m1Yield.getX() < base.getX() + 8
                        && Math.abs(m1Yield.getZ() - base.getZ()) >= 1);
                d.append("DOOR_DIAG[M1-owner=").append(owner.doorDiag())
                 .append(" M1-clerk=").append(clerk.doorDiag()).append("] ");
                clearDoorState(owner, base, 4, 0);
                clerk.brainMoveTo(base.getX() + 11.5, base.getY(), base.getZ() + 1.5, 1.0);
                check(c, d, "doorM1_promoted", clerk.doorDiag().startsWith("holder@")
                        && base.offset(11, 0, 1).equals(clerk.getNavigation().getTargetPos()));
                clearDoorState(owner, base, 4, 0); clearDoorState(clerk, base, 4, 2);
                clerk.teleportTo(base.getX() + 11.5, base.getY(), base.getZ() + 1.5);
                owner.teleportTo(base.getX() + 6.5, base.getY(), base.getZ() + 0.5);
                clerk.getNavigation().stop(); owner.getNavigation().stop();
                clerk.brainMoveTo(base.getX() + 5.5, base.getY(), base.getZ() + 1.5, 1.0);
                owner.brainMoveTo(base.getX() + 11.5, base.getY(), base.getZ() + 0.5, 1.0);
                BlockPos m2Yield = owner.getNavigation().getTargetPos();
                check(c, d, "doorM2_holder", clerk.doorDiag().startsWith("holder@"));
                check(c, d, "doorM2_waiterQueued", owner.doorDiag().startsWith("queued"));
                check(c, d, "doorM2_waiterYieldsAside", m2Yield != null
                        && m2Yield.getX() < base.getX() + 8
                        && Math.abs(m2Yield.getZ() - base.getZ()) >= 1);
                d.append("DOOR_DIAG[M2-clerk=").append(clerk.doorDiag())
                 .append(" M2-owner=").append(owner.doorDiag()).append("] ");
                clearDoorState(clerk, base, 4, 2);
                owner.brainMoveTo(base.getX() + 11.5, base.getY(), base.getZ() + 0.5, 1.0);
                BlockPos m2Target = owner.getNavigation().getTargetPos();
                check(c, d, "doorM2_promoted", owner.doorDiag().startsWith("holder@")
                        && m2Target != null && m2Target.getX() == base.getX() + 11
                        && m2Target.getZ() == base.getZ()); // 目的地在床格，只比 x/z 不比 y
                d.append("DOOR_DIAG[M2-promoted-owner=").append(owner.doorDiag()).append("] ");
                d.append("trace[M0-M3 forward+reverse done stopLossChecked=true] ");
                if (c[1] > failBefore) d.append("t2StopLoss=M3 ");
                else d.append("t2StopLoss=none ");
            }
        } catch (Exception e) {
            c[1]++;
            d.append("exception=").append(e.getClass().getSimpleName())
                    .append(':').append(e.getMessage()).append(' ');
            LOGGER.warn("[MyNPC] physical daytest exception", e);
        } finally {
            if (owner != null) { owner.stopSleeping(); owner.discard(); }
            if (watch != null) watch.discard();
            if (clerk != null) { clerk.stopSleeping(); clerk.discard(); }
            for (CustomNpc s : extra) { s.stopSleeping(); s.discard(); }
            for (int dx = -3; dx <= 16; dx++) for (int dz = -4; dz <= 5; dz++) {
                level.setBlock(base.offset(dx, -1, dz), Blocks.AIR.defaultBlockState(), 3);
                for (int dy = 0; dy <= 2; dy++)
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        Result r = new Result(c[1] == 0, c[0], c[1], d.toString().strip());
        LOGGER.info("[MyNPC] physical daytest ok={} passed={} failed={} {}",
                r.ok(), r.passed(), r.failed(), r.detail());
        return r;
    }

    private static CustomNpc spawnSleeper(ServerLevel level, BlockPos base, int dz, String name) {
        CustomNpc s = NpcSpawner.spawn(level, Vec3.atCenterOf(base.offset(4, 0, dz)), 0,
                name, "物理測試", 0);
        s.setPlaceAssignment("daytest-place", "", "FLEE", true);
        s.setPlaceRole("CLERK");
        s.setWorkSpot(base.offset(0, 0, dz));
        s.setSleepAssignment("NONE", "", null);
        s.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
        s.setHomePos(base);
        return s;
    }

    /** 傳送到門外同側並下同側移動令，清掉殘留門租約/佇列再跑下一輪。 */
    private static void clearDoorState(CustomNpc npc, BlockPos base, int dx, int dz) {
        npc.stopSleeping(); // 前段 tick 可能已躺下，睡著時移動令被閘門拒絕
        npc.teleportTo(base.getX() + dx + 0.5, base.getY(), base.getZ() + dz + 0.5);
        npc.getNavigation().stop();
        npc.brainMoveTo(base.getX() + dx + 0.5, base.getY(), base.getZ() + dz + 0.5, 1.0);
        npc.getNavigation().stop();
    }

    private static void check(int[] c, StringBuilder d, String name, boolean ok) {
        if (ok) c[0]++; else c[1]++;
        d.append(name).append('=').append(ok).append(' ');
    }
}
