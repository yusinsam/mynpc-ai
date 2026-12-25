package com.example.mynpc.platform.entity;

import com.example.mynpc.core.DoorPolicy;
import com.example.mynpc.core.ResourceLeases;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * LOCKED 排隊順序先到先過：性格只影響讓到哪一格（yieldScore），不得插隊或改順序。
 * alpha6.4 DoorCoordinator：把 Phase1 的 DOOR FIFO 租約接上真移動。
 * 兩隻同時擠 1 格門時只有持有者能下穿越導航；排隊者停下並退到同側
 * 讓路格，持有者清出門檻後自動遞補並續跑原目的地，不靠外界干涉。
 * alpha6.6：排隊者退到領租約範圍外仍保留佇列（舊版退太遠被當
 * no-door-path 踢出佇列、再走回門口重排，雙向來回擠）；diag 擴成
 * DOOR_DIAG 全欄位，卡門時一行鎖根因（角色/距離/側別/是否過門/
 * 持有 tick/導航目標/讓路格/門開關）。
 */
final class DoorCoordinator {
    private static final Logger LOGGER = LoggerFactory.getLogger(DoorCoordinator.class);
    private static final ResourceLeases LEASES = new ResourceLeases();
    private static final Map<UUID, State> STATES = new HashMap<>();
    private static final long TTL = 100L;

    private DoorCoordinator() {}

    private static final class State {
        String key;
        BlockPos door;
        boolean holder;
        long sinceTick;
        long lastSeenTick;
        double pendingX, pendingY, pendingZ, pendingSpeed;
        boolean hasPending;
        BlockPos yieldPos;
        int queuePosition;
        double destSide;
        State(String key, BlockPos door, long now) {
            this.key = key; this.door = door.immutable();
            this.sinceTick = now; this.lastSeenTick = now;
        }
    }

    static boolean move(CustomNpc npc, double x, double y, double z, double speed, boolean gate) {
        if (!gate) return false;
        if (!(npc.level() instanceof ServerLevel level) || npc.isSleeping()) {
            return BedNav.move(npc, x, y, z, speed, true);
        }
        long now = level.getGameTime();
        LEASES.expireAll(now, TTL);
        BlockPos door = upcomingPassage(level, npc, x, y, z);
        State state = STATES.get(npc.getUUID());
        if (door == null) {
            if (state != null && (!state.holder
                    || distance(npc, state.door) > DoorPolicy.RELEASE_RANGE)) {
                release(npc, level, "no-door-path");
            }
            return BedNav.move(npc, x, y, z, speed, true);
        }
        String key = key(level, door);
        if (state != null && !state.key.equals(key)) release(npc, level, "door-changed");
        state = STATES.get(npc.getUUID());
        // 還沒近門且未排隊：先自由接近，進領租約範圍才領；已排隊/持有
        // 者即使退到範圍外也保留佇列，不被踢出後走回門口重擠。
        if (state == null && !DoorPolicy.shouldClaim(distance(npc, door))) {
            return BedNav.move(npc, x, y, z, speed, true);
        }
        var claim = LEASES.claim(ResourceLeases.Kind.DOOR, key,
                npc.getUUID().toString(), now, TTL, 0);
        if (state == null) {
            state = new State(key, door, now);
            STATES.put(npc.getUUID(), state);
        }
        state.door = door.immutable();
        state.lastSeenTick = now;
        state.queuePosition = claim.queuePosition();
        state.destSide = side(new Vec3(x, y, z), Vec3.atCenterOf(door),
                passageFacing(level, door));
        if (claim.granted()) {
            if (!state.holder) {
                state.holder = true;
                state.sinceTick = now;
                state.yieldPos = null;
                LOGGER.info("[MyNPC] door granted npc={} door={}", npc.getData().name,
                        door.toShortString());
            }
            state.hasPending = false;
            return BedNav.move(npc, x, y, z, speed, true);
        }
        state.holder = false;
        state.pendingX = x; state.pendingY = y; state.pendingZ = z;
        state.pendingSpeed = speed; state.hasPending = true;
        yieldAside(level, npc, state);
        return true; // 已排隊讓路是成功處置，不是靜默失敗
    }

    static boolean move(CustomNpc npc, Entity target, double speed, boolean gate) {
        if (!gate) return false;
        return move(npc, target.getX(), target.getY(), target.getZ(), speed, true);
    }

    static void tick(CustomNpc npc, ServerLevel level) {
        long now = level.getGameTime();
        if (now % 20 == 0) LEASES.expireAll(now, TTL);
        State state = STATES.get(npc.getUUID());
        if (state == null) return;
        if (!npc.isAlive() || npc.isRemoved() || npc.isSleeping()) {
            release(npc, level, "inactive");
            return;
        }
        boolean owner = LEASES.ownerOf(ResourceLeases.Kind.DOOR, state.key)
                .filter(npc.getUUID().toString()::equals).isPresent();
        if (!state.holder && owner) {
            state.holder = true;
            state.sinceTick = now;
            state.yieldPos = null;
            state.queuePosition = 0;
            LOGGER.info("[MyNPC] door promoted npc={} door={}", npc.getData().name,
                    state.door.toShortString());
            if (state.hasPending) {
                state.hasPending = false;
                BedNav.move(npc, state.pendingX, state.pendingY, state.pendingZ,
                        state.pendingSpeed, true);
            }
            return;
        }
        if (state.holder) {
            if (now % 20 == 0) {
                LEASES.renew(ResourceLeases.Kind.DOOR, state.key,
                        npc.getUUID().toString(), now, TTL);
            }
            double curSide = side(npc.position(), Vec3.atCenterOf(state.door),
                    passageFacing(level, state.door));
            boolean release = DoorPolicy.shouldRelease(distance(npc, state.door),
                    npc.getNavigation().isDone(), npc.isSleeping(), now - state.sinceTick,
                    DoorPolicy.crossedThreshold(curSide, state.destSide));
            if (release) release(npc, level, "cleared");
        } else if (now - state.lastSeenTick > 80) {
            release(npc, level, "waiter-stale");
        }
    }

    static void release(CustomNpc npc, ServerLevel level, String why) {
        State state = STATES.remove(npc.getUUID());
        if (state == null) return;
        var released = LEASES.release(ResourceLeases.Kind.DOOR, state.key,
                npc.getUUID().toString(), level.getGameTime(), TTL);
        LOGGER.info("[MyNPC] door release npc={} door={} why={} next={}",
                npc.getData().name, state.door.toShortString(), why, released.nextHolder());
    }

    /** DOOR_DIAG：卡門一行鎖根因。前綴 holder@/queuedN@ 維持舊格式。 */
    static String diag(CustomNpc npc) {
        State state = STATES.get(npc.getUUID());
        if (state == null) return "none";
        String holder = LEASES.ownerOf(ResourceLeases.Kind.DOOR, state.key).orElse("none");
        long now = npc.level() instanceof ServerLevel sl ? sl.getGameTime() : state.sinceTick;
        double curSide = npc.level() instanceof ServerLevel sl
                ? side(npc.position(), Vec3.atCenterOf(state.door),
                        passageFacing(sl, state.door)) : 0.0D;
        var nav = npc.getNavigation();
        return (state.holder ? "holder" : "queued" + state.queuePosition)
                + "@" + state.door.toShortString()
                + " DOOR_DIAG[dist=" + String.format("%.2f", distance(npc, state.door))
                + ",side=" + String.format("%.2f", curSide)
                + ",destSide=" + String.format("%.2f", state.destSide)
                + ",crossed=" + DoorPolicy.crossedThreshold(curSide, state.destSide)
                + ",held=" + (now - state.sinceTick)
                + ",queue=" + state.queuePosition
                + ",holder=" + (holder.length() > 8 ? holder.substring(0, 8) : holder)
                + ",navTarget=" + (nav.getTargetPos() == null ? "null"
                        : nav.getTargetPos().toShortString())
                + ",navDone=" + nav.isDone()
                + ",pending=" + (state.hasPending
                        ? BlockPos.containing(state.pendingX, state.pendingY, state.pendingZ)
                                .toShortString() : "none")
                + ",yield=" + (state.yieldPos == null ? "none" : state.yieldPos.toShortString())
                + ",open=" + passageOpen(npc, state.door) + "]";
    }

    private static String passageOpen(CustomNpc npc, BlockPos door) {
        if (!(npc.level() instanceof ServerLevel sl)) return "na";
        BlockState st = sl.getBlockState(door);
        if (st.getBlock() instanceof DoorBlock) return String.valueOf(st.getValue(DoorBlock.OPEN));
        if (st.getBlock() instanceof FenceGateBlock) {
            return String.valueOf(st.getValue(FenceGateBlock.OPEN));
        }
        return "na";
    }

    private static void yieldAside(ServerLevel level, CustomNpc npc, State state) {
        double dist = distance(npc, state.door);
        if (!DoorPolicy.needsYield(dist)) {
            npc.getNavigation().stop();
            return;
        }
        if (state.yieldPos == null || !CustomNpc.isSafeStandCell(level, state.yieldPos)
                || occupied(level, npc, state.yieldPos)) {
            state.yieldPos = chooseYieldCell(level, npc, state);
        }
        if (state.yieldPos == null
                || npc.distanceToSqr(Vec3.atCenterOf(state.yieldPos)) <= 0.2D) {
            npc.getNavigation().stop();
            return;
        }
        BedNav.move(npc, state.yieldPos.getX() + 0.5D, state.yieldPos.getY(),
                state.yieldPos.getZ() + 0.5D, 1.05D, true);
    }

    private static BlockPos chooseYieldCell(ServerLevel level, CustomNpc npc, State state) {
        Direction facing = passageFacing(level, state.door);
        Vec3 doorCenter = Vec3.atCenterOf(state.door);
        double npcSide = side(npc.position(), doorCenter, facing);
        if (Math.abs(npcSide) < 0.35D) {
            // 人已在門檻中央：退回目的地反側，讓持有者先穿。
            double destSide = side(new Vec3(state.pendingX, state.pendingY, state.pendingZ),
                    doorCenter, facing);
            npcSide = destSide >= 0 ? -1.0D : 1.0D;
        }
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        BlockPos origin = npc.blockPosition();
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++)
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos cell = origin.offset(dx, dy, dz);
                if (!CustomNpc.isSafeStandCell(level, cell)
                        || passageAt(level, cell) != null || occupied(level, npc, cell)) continue;
                Vec3 center = Vec3.atCenterOf(cell);
                double score = DoorPolicy.yieldScore(npcSide, side(center, doorCenter, facing),
                        center.distanceTo(doorCenter), npc.position().distanceTo(center),
                        lateral(center, doorCenter, facing), npc.profile().doorYield());
                if (score >= bestScore) continue;
                Path path = npc.getNavigation().createPath(cell, 0);
                if (path == null || !path.canReach()
                        || pathCrossesPassage(level, npc, path)) continue;
                best = cell.immutable();
                bestScore = score;
            }
        if (best != null) {
            LOGGER.info("[MyNPC] door yield npc={} door={} yield={} queue={}",
                    npc.getData().name, state.door.toShortString(), best.toShortString(),
                    state.queuePosition);
        }
        return best;
    }

    private static BlockPos upcomingPassage(ServerLevel level, CustomNpc npc,
                                            double x, double y, double z) {
        Path path = npc.getNavigation().createPath(x, y, z, 0);
        if (path != null) {
            for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
                var node = path.getNode(i);
                BlockPos door = passageAt(level, new BlockPos(node.x, node.y, node.z));
                // 路徑上第一道門（距離門檻在 move() 判，已排隊者保留佇列）
                if (door != null) return door;
            }
        }
        // 已站在門檻內時路徑節點可能已越過門格；近門且目的地在另一側仍要領租約。
        BlockPos origin = npc.blockPosition();
        BlockPos found = null;
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-1, -1, -1),
                origin.offset(1, 1, 1))) {
            BlockPos door = passageAt(level, pos);
            if (door == null || distance(npc, door) > 1.6D) continue;
            Direction facing = passageFacing(level, door);
            Vec3 center = Vec3.atCenterOf(door);
            double npcSide = side(npc.position(), center, facing);
            double destSide = side(new Vec3(x, y, z), center, facing);
            if (npcSide * destSide <= 0.1D) found = door;
        }
        return found;
    }

    private static boolean pathCrossesPassage(ServerLevel level, CustomNpc npc, Path path) {
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            var node = path.getNode(i);
            BlockPos pos = new BlockPos(node.x, node.y, node.z);
            // 人已站在門檻格時起點節點就是門格，不算穿越，否則退不出門
            if (pos.equals(npc.blockPosition())) continue;
            if (passageAt(level, pos) != null) return true;
        }
        return false;
    }

    static BlockPos passageAt(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof DoorBlock) {
            return state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                    ? pos.below().immutable() : pos.immutable();
        }
        return state.getBlock() instanceof FenceGateBlock ? pos.immutable() : null;
    }

    private static Direction passageFacing(ServerLevel level, BlockPos door) {
        BlockState state = level.getBlockState(door);
        if (state.getBlock() instanceof DoorBlock) return state.getValue(DoorBlock.FACING);
        if (state.getBlock() instanceof FenceGateBlock) return state.getValue(FenceGateBlock.FACING);
        return Direction.NORTH;
    }

    private static boolean occupied(ServerLevel level, CustomNpc self, BlockPos cell) {
        AABB box = new AABB(cell).inflate(0.25D, 0.0D, 0.25D);
        return !level.getEntitiesOfClass(CustomNpc.class, box,
                other -> other != self && other.isAlive()).isEmpty();
    }

    private static double side(Vec3 pos, Vec3 doorCenter, Direction facing) {
        return facing.getAxis() == Direction.Axis.X
                ? pos.x - doorCenter.x : pos.z - doorCenter.z;
    }

    private static double lateral(Vec3 pos, Vec3 doorCenter, Direction facing) {
        return Math.abs(facing.getAxis() == Direction.Axis.X
                ? pos.z - doorCenter.z : pos.x - doorCenter.x);
    }

    private static double distance(CustomNpc npc, BlockPos door) {
        Vec3 center = Vec3.atCenterOf(door);
        double dx = npc.getX() - center.x, dz = npc.getZ() - center.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static String key(ServerLevel level, BlockPos door) {
        return level.dimension().location() + "@" + door.getX() + "," + door.getY()
                + "," + door.getZ();
    }
}
