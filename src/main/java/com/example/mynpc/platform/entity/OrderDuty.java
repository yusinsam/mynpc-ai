package com.example.mynpc.platform.entity;

import com.example.mynpc.core.Formation;
import com.example.mynpc.core.OrgTree;
import com.example.mynpc.core.PlaceModel;
import com.example.mynpc.platform.org.OrgData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * 軍令執行（每隻 NPC 一份，不長上帝類）：守點與集火。
 * 守點的人日夜都在位子上、會打靠近的怪；集火的人追著指定的怪打，打完回到原本的命令。
 */
final class OrderDuty {
    /** 集火最久 30 秒，追不到就放棄，不會追到天邊。 */
    static final int FOCUS_TICKS = 600;
    private static final double FOCUS_RANGE = 72.0D;

    private final CustomNpc npc;
    private String order = "";
    private Formation.Slot ahead;
    private int checkedAt = Integer.MIN_VALUE;
    private UUID focus;
    private long focusUntil;

    OrderDuty(CustomNpc npc) { this.npc = npc; }

    /** 剛收到新命令：下次詢問立刻重算，不等半秒。 */
    void refresh() { checkedAt = Integer.MIN_VALUE; }

    /**
     * 正在執行小隊最後一道命令：他照做了，而且行為還對得上。行為被別的方式改掉（聊天叫他等著、編輯畫面）
     * 就不算，不會把玩家後來的安排搶回去。解散（REST）不算執勤。
     */
    private boolean underOrder() {
        if (npc.getSquadId().isBlank() || npc.isHired() || !(npc.level() instanceof ServerLevel level)) return false;
        if (checkedAt == Integer.MIN_VALUE || npc.tickCount < checkedAt || npc.tickCount - checkedAt >= 10) {
            checkedAt = npc.tickCount;
            var squad = OrgData.get(level).squad(npc.getSquadId());
            order = squad == null || squad.unseenBy(npc.getOrgOrderSeen()) ? "" : squad.order();
            ahead = OrgTree.holdsPosition(order) ? Formation.parsePost(squad.post()).map(p -> Formation.forward(p.facing())).orElse(null) : null;
        }
        return switch (order) {
            case "STAY", "MOVE" -> npc.getBehavior() == CustomNpc.Behavior.STAY;
            case "FOLLOW" -> npc.getBehavior() == CustomNpc.Behavior.FOLLOW;
            case "PATROL" -> npc.getBehavior() == CustomNpc.Behavior.PATROL;
            default -> false;
        };
    }

    /** 守點中：最後命令是待命／守點。 */
    boolean holding() { return underOrder() && OrgTree.holdsPosition(order); }

    boolean focusing() { return focus != null; }
    boolean focusing(LivingEntity target) { return focus != null && target != null && focus.equals(target.getUUID()); }
    /** 執勤中不套作息：下了命令就日夜做到「解散」為止；集火時不被「該回家了」拉走。 */
    boolean onDuty() { return focusing() || underOrder(); }

    void focus(LivingEntity target, long now) {
        focus = target.getUUID();
        focusUntil = now + FOCUS_TICKS;
    }

    void clearFocus() {
        if (focusing(npc.getTarget())) npc.setTarget(null);
        focus = null;
    }

    void tick(ServerLevel level) {
        if (focus != null) {
            if (!(level.getEntity(focus) instanceof LivingEntity target) || !target.isAlive()
                    || level.getGameTime() >= focusUntil || npc.isHired() || npc.guardDuty.tooHurtToFight()
                    || npc.distanceToSqr(target) > FOCUS_RANGE * FOCUS_RANGE) clearFocus();
            else if (npc.getTarget() != target && !npc.isSleeping()) npc.setTarget(target);
        }
        if (ahead != null && npc.getTarget() == null && !npc.isConversing() && holding() && settled())
            npc.getLookControl().setLookAt(npc.getX() + ahead.dx() * 8, npc.getEyeY(), npc.getZ() + ahead.dz() * 8);
    }

    private boolean settled() {
        BlockPos post = npc.getHomePos();
        if (post == null) return false;
        double dx = npc.getX() - post.getX() - 0.5D, dz = npc.getZ() - post.getZ() - 0.5D;
        return PlaceModel.standSettled(dx * dx + dz * dz, npc.getY() - post.getY());
    }

    /** 行為 Goal 先問這裡；回 true 代表這一輪的移動由軍令決定。 */
    boolean move(ServerLevel level) {
        BlockPos post = npc.getHomePos();
        if (post == null || !holding()) return false;
        if (settled()) { npc.getNavigation().stop(); return true; }
        double far = npc.distanceToSqr(Vec3.atBottomCenterOf(post));
        if (far > 9.0D) npc.brainMoveTo(post.getX() + 0.5D, post.getY(), post.getZ() + 0.5D, far > 100.0D ? 1.3D : 1.0D);
        else StandNav.moveToStand(npc, level, post, far > 1.0D ? 1.0D : 0.6D);
        return true;
    }
}
