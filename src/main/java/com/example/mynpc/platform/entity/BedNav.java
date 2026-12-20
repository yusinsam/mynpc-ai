package com.example.mynpc.platform.entity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
/** alpha5.8 床導航兩段式 helper（不長上帝類）：接近格選擇＋M1_NAV_DIAG 格式化。 */
final class BedNav {
    private BedNav() {}
    /** 床邊接近格：床頭/床尾四鄰中可安全站立、離自己最近者；優先可達路徑。 */
    static BlockPos approachCell(ServerLevel level, CustomNpc npc, BlockPos bed) {
        BlockState st = level.getBlockState(bed);
        BlockPos foot = st.is(BlockTags.BEDS) ? bed.relative(st.getValue(BedBlock.FACING).getOpposite()) : bed; // 原版 FACING=床尾->床頭
        BlockPos best = null; double bestScore = Double.MAX_VALUE;
        for (BlockPos part : new BlockPos[]{bed, foot})
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                BlockPos cell = part.relative(dir);
                if (!CustomNpc.isSafeStandCell(level, cell)) continue;
                double score = npc.distanceToSqr(Vec3.atCenterOf(cell));
                if (npc.getNavigation().createPath(cell, 0) == null) score += 10000.0D;
                if (score < bestScore) { bestScore = score; best = cell.immutable(); }
            }
        return best;
    }
    /** 移動執行：傳送/生成後 onGround=false 時原版 canUpdatePath 直接拒絕尋路
     *  （navTarget=null、moved=false，alpha5.8 M1_NAV_DIAG 鎖定）；腳下是安全站立格
     *  就先落地對帳再下導航，真在空中/流體不假裝落地。 */
    static boolean move(CustomNpc npc, double x, double y, double z, double speed, boolean gate) {
        // alpha6.5 躺床拒絕一切移動令：殘留/排隊遞補/flee 曾把睡著的人拉偏床躺地板
        if (!gate || npc.isSleeping()) return false;
        if (!npc.onGround() && npc.level() instanceof ServerLevel sl
                && CustomNpc.isSafeStandCell(sl, npc.blockPosition())) npc.setOnGround(true);
        return npc.getNavigation().moveTo(x, y, z, speed);
    }
    static boolean move(CustomNpc npc, net.minecraft.world.entity.Entity t, double speed, boolean gate) {
        if (!gate || npc.isSleeping()) return false;
        if (!npc.onGround() && npc.level() instanceof ServerLevel sl
                && CustomNpc.isSafeStandCell(sl, npc.blockPosition())) npc.setOnGround(true);
        return npc.getNavigation().moveTo(t, speed);
    }
    /** alpha6.5 睡覺錨點對帳：原版 startSleeping 把人放床頭中心(+0.6875)，
     * 之後被推擠/殘留導航拉偏 >0.35 格就拉回床心，視覺不再躺床旁地板。 */
    static void sleepAnchorTick(CustomNpc npc) {
        if (!npc.isSleeping()) return;
        var bedOpt = npc.getSleepingPos();
        if (bedOpt.isEmpty()) return;
        BlockPos bed = bedOpt.get();
        double ex = bed.getX() + 0.5D, ey = bed.getY() + 0.6875D, ez = bed.getZ() + 0.5D;
        double dx = npc.getX() - ex, dz = npc.getZ() - ez;
        if (dx * dx + dz * dz <= 0.1225D && Math.abs(npc.getY() - ey) <= 0.35D) return;
        npc.getNavigation().stop();
        npc.setDeltaMovement(Vec3.ZERO);
        npc.setPos(ex, ey, ez);
        org.slf4j.LoggerFactory.getLogger(BedNav.class).info(
                "[MyNPC] sleep anchor snap npc={} bed={} drift={}",
                npc.getData().name, bed.toShortString(),
                String.format("%.2f", Math.sqrt(dx * dx + dz * dz)));
    }
    /** M1_NAV_DIAG 單行：狀態/閘門/導航目標/路徑終點/床/接近格，鎖真兇用。 */
    static String diag(CustomNpc npc) {
        var nav = npc.getNavigation(); var path = nav.getPath();
        String end = path == null || path.getEndNode() == null ? "null"
                : path.getEndNode().x + "," + path.getEndNode().y + "," + path.getEndNode().z;
        return "pos=" + npc.blockPosition().toShortString() + " state=" + npc.primaryState()
            + " phase=" + npc.currentPhase()
            + " canMove=" + npc.canDoNow(com.example.mynpc.core.NpcStateMachine.Action.MOVE)
            + " canSleep=" + npc.canDoNow(com.example.mynpc.core.NpcStateMachine.Action.SLEEP)
            + " navTarget=" + (nav.getTargetPos() == null ? "null" : nav.getTargetPos().toShortString())
            + " navDone=" + nav.isDone() + " pathEnd=" + end + " onGround=" + npc.onGround()
            + " brainCanMove=" + npc.brainCanDo(com.example.mynpc.core.brain.NpcBrain.Act.MOVE)
            + " bedTarget=" + (npc.sleepBedTarget() == null ? "null" : npc.sleepBedTarget().toShortString())
            + " approach=" + (npc.sleepApproachCell() == null ? "null" : npc.sleepApproachCell().toShortString())
            + " bedDiag=" + npc.lastBedDiag() + " brain=" + npc.brainDecisionSummary();
    }
}
