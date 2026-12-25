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
    /**
     * 沒空床時整晚待的格子：被占的床旁邊 → 附近靠牆的安全格 → 原地。
     * 避開門（距離 {@link com.example.mynpc.core.DoorPolicy#CLAIM_RANGE} 內會擋人進出）、
     * 別人已經待著或挑走的格子；中心在屋內就只挑有屋頂的，不半夜站到外面。
     */
    static BlockPos restCell(ServerLevel level, CustomNpc npc, BlockPos takenBed, BlockPos center) {
        settle(npc);
        npc.restRetryTick = npc.tickCount + 600; // 半分鐘還沒走到就重挑；走到了會被清掉，不漂移
        if (takenBed != null) {
            BlockPos side = approachCell(level, npc, takenBed);
            if (side != null && free(level, npc, side) && reaches(npc, side, true)) return side;
        }
        boolean indoors = !level.canSeeSky(center.above());
        java.util.List<BlockPos> cells = new java.util.ArrayList<>();
        java.util.List<BlockPos> doors = new java.util.ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-9, -2, -9), center.offset(9, 2, 9))) {
            BlockPos door = DoorCoordinator.passageAt(level, pos);
            if (door != null) doors.add(door);
        }
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-6, -1, -6), center.offset(6, 1, 6))) {
            if (!CustomNpc.isSafeStandCell(level, pos) || indoors && level.canSeeSky(pos.above())) continue;
            if (level.getBlockState(pos).is(BlockTags.BEDS) || !againstWall(level, pos)) continue;
            double clear = com.example.mynpc.core.DoorPolicy.CLAIM_RANGE;
            if (doors.stream().anyMatch(d -> d.distSqr(pos) < clear * clear) || !free(level, npc, pos)) continue;
            cells.add(pos.immutable());
        }
        cells.sort(java.util.Comparator.comparingDouble(c -> c.distSqr(center)));
        for (int i = 0; i < Math.min(12, cells.size()); i++) {
            BlockPos cell = cells.get(i);
            if (reaches(npc, cell, i == 0)) return cell; // 大範圍尋路貴，只給第一順位用
        }
        return npc.blockPosition();
    }
    /** 附近其他人指定要睡的床：有別張空床時不去占，免得認床的主人整晚站在旁邊。 */
    static java.util.Set<BlockPos> bedsOfOthers(ServerLevel level, CustomNpc npc) {
        java.util.Set<BlockPos> beds = new java.util.HashSet<>();
        for (CustomNpc o : level.getEntitiesOfClass(CustomNpc.class, npc.getBoundingBox().inflate(64.0D), o -> o != npc && o.isAlive()))
            if (o.getSleepPos() != null && !"NONE".equals(o.getSleepMode())) beds.add(o.getSleepPos());
        return beds;
    }
    private static boolean againstWall(ServerLevel level, BlockPos cell) {
        for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.Plane.HORIZONTAL)
            if (level.getBlockState(cell.relative(dir)).isSolidRender(level, cell.relative(dir))
                    && level.getBlockState(cell.relative(dir).above()).isSolidRender(level, cell.relative(dir).above())) return true;
        return false;
    }
    private static boolean free(ServerLevel level, CustomNpc npc, BlockPos cell) {
        return level.getEntitiesOfClass(CustomNpc.class, new net.minecraft.world.phys.AABB(cell).inflate(16.0D),
                o -> o != npc && o.isAlive() && (o.blockPosition().equals(cell) || cell.equals(o.noBedRestCell()))).isEmpty();
    }
    private static void settle(CustomNpc npc) {
        if (!npc.onGround() && npc.level() instanceof ServerLevel sl
                && CustomNpc.isSafeStandCell(sl, npc.blockPosition())) npc.setOnGround(true);
    }
    /** 移動執行：傳送/生成後 onGround=false 時原版 canUpdatePath 直接拒絕尋路
     *  （navTarget=null、moved=false，alpha5.8 M1_NAV_DIAG 鎖定）；腳下是安全站立格
     *  就先落地對帳再下導航，真在空中/流體不假裝落地。 */
    static boolean move(CustomNpc npc, double x, double y, double z, double speed, boolean gate) {
        // alpha6.5 躺床拒絕一切移動令：殘留/排隊遞補/flee 曾把睡著的人拉偏床躺地板
        if (!gate || npc.isSleeping()) return false;
        settle(npc);
        boolean moved = npc.getNavigation().moveTo(x, y, z, speed);
        return detour(npc, BlockPos.containing(x, y, z), speed) || moved;
    }

    /**
     * 原版一次只探 512 個格子、32 格路程：目標隔著牆、門在另一側時額度耗在牆邊，
     * 得到「離目標最近的牆外」，每次重算都一樣，人就整晚站在屋外。
     * 路走不到底時放大範圍重找一次；同一目標的路徑原版會沿用，不會每次重算。
     * 真的走不到（鎖住的鐵門）就隔久一點再試，不拖慢伺服器。
     */
    private static boolean detour(CustomNpc npc, BlockPos goal, double speed) {
        var nav = npc.getNavigation();
        var path = nav.getPath();
        if (path == null || path.canReach() || npc.tickCount < npc.nextDetourTick) return false;
        var wide = widePath(npc, goal);
        boolean found = wide != null && wide.canReach();
        npc.nextDetourTick = npc.tickCount + (found ? 40 : 200);
        return found && nav.moveTo(wide, speed);
    }

    private static net.minecraft.world.level.pathfinder.Path widePath(CustomNpc npc, BlockPos goal) {
        var nav = npc.getNavigation();
        nav.stop(); // 不清掉的話，原版會直接把那條走不到的舊路還回來
        nav.setMaxVisitedNodesMultiplier(8.0F);
        try {
            return nav.createPath(goal, 1, 64);
        } finally {
            nav.resetMaxVisitedNodesMultiplier();
        }
    }

    private static boolean reaches(CustomNpc npc, BlockPos cell, boolean mayDetour) {
        var path = npc.getNavigation().createPath(cell, 1);
        if (mayDetour && (path == null || !path.canReach())) path = widePath(npc, cell);
        return path != null && path.canReach();
    }
    static boolean move(CustomNpc npc, net.minecraft.world.entity.Entity t, double speed, boolean gate) {
        if (!gate || npc.isSleeping()) return false;
        settle(npc);
        return npc.getNavigation().moveTo(t, speed);
    }
    /** alpha6.5 睡覺錨點對帳：原版躺床把人放床頭中心(+0.6875)，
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
