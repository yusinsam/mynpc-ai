package com.example.mynpc.platform.entity;

import net.minecraft.server.level.ServerLevel;

/** alpha6.1 半夜診斷快照（不長上帝類）：/mynpc nightdiag 一行一隻。 */
final class NightDiag {
    private NightDiag() {}
    static String line(CustomNpc npc) {
        long dt = npc.level() instanceof ServerLevel sl
                ? Math.floorMod(CustomNpc.dayTimeOf(sl), 24000L) : -1;
        var nav = npc.getNavigation();
        return "npc=" + npc.getData().name + " dayTime=" + dt + " phase=" + npc.currentPhase()
            + " state=" + npc.primaryState() + " behavior=" + npc.getBehavior()
            + " hired=" + npc.isHired() + " nightWatch=" + npc.isNightWatch()
            + " canFight=" + npc.canFight() + " duty=" + npc.nightWatchDutyActive()
            + " nightGuard=" + npc.nightGuardActive() + " sleeping=" + npc.isSleeping()
            + " target=" + (npc.getTarget() == null ? "null" : npc.getTarget().getName().getString())
            + " pos=" + npc.blockPosition().toShortString()
            + " xyz=" + String.format("%.2f,%.2f,%.2f", npc.getX(), npc.getY(), npc.getZ())
            + " sleepPos=" + npc.getSleepingPos().map(p -> p.toShortString()).orElse("none") + " sleepStartTod=" + npc.sleepStartTod() + " sleepStableTicks=" + npc.sleepStableTicks()
            + " navTarget=" + (nav.getTargetPos() == null ? "null" : nav.getTargetPos().toShortString())
            + " navDone=" + nav.isDone() + " door=" + npc.doorDiag() + " bedDiag=" + npc.lastBedDiag()
            + " placeId=" + npc.getPlaceId()
            + " placeHint=" + (com.example.mynpc.core.PlaceModel.unboundPlaceHint(
                    npc.getPlaceRole(), npc.getCustomRoleName(), npc.getPlaceId(),
                    npc.getStallPos() != null || npc.getWorkSpotPos() != null
                            || npc.getPostPos() != null).isEmpty()
                    ? "none" : "unbound-place")
            + " sleepMode=" + npc.getSleepMode()
            + " homePlaceId=" + npc.getHomePlaceId() + " stall=" + (npc.getStallPos() == null ? "null" : npc.getStallPos().toShortString())
            + " standDist=" + npc.standDiag()
            + " homePos=" + (npc.getHomePos() == null ? "null" : npc.getHomePos().toShortString())
            + " schedule=sleep" + npc.getSchedule().sleepStart() + "-" + npc.getSchedule().sleepEnd()
            + " modules=" + npc.behaviorModulesCsv() + " profile=" + npc.profile().diag();
    }

    /** alpha6.1 怕怪後退：真實距離 8 格、20 tick 冷卻；睡覺時段往家跑
     * （舊版每 10 tick 隨機遠離蓋掉睡覺導航，整晚到不了床）。 */
    static void monsterFleeTick(CustomNpc npc, ServerLevel level, long now) {
        if (!npc.hasModule("monster_flee") || npc.getTarget() != null || npc.isSleeping()
                || npc.isConversing() || now < npc.nextMonsterFleeTick) return;
        net.minecraft.world.entity.monster.Monster nearest = null;
        double best = Double.MAX_VALUE;
        for (var m : level.getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class,
                npc.getBoundingBox().inflate(8.0D))) {
            if (!m.isAlive()) continue;
            double d = npc.distanceToSqr(m);
            if (d < best) { best = d; nearest = m; }
        }
        if (nearest == null || !com.example.mynpc.core.NightPolicy.monsterFleeTriggers(Math.sqrt(best))) return;
        npc.nextMonsterFleeTick = now + 20;
        npc.setEmotion(com.example.mynpc.core.Depth.Emotion.SCARED, 2, "monster-near");
        npc.getLookControl().setLookAt(nearest);
        net.minecraft.core.BlockPos anchor = npc.sleepAnchor() != null ? npc.sleepAnchor() : npc.getHomePos();
        if (com.example.mynpc.core.NightPolicy.fleeDest(npc.isSleepPhase(), anchor != null)
                == com.example.mynpc.core.NightPolicy.FleeDest.HOME) {
            if (npc.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(anchor)) > 4.0D)
                npc.brainMoveTo(anchor.getX() + 0.5D, anchor.getY(), anchor.getZ() + 0.5D, 1.2D);
            org.slf4j.LoggerFactory.getLogger(NightDiag.class)
                    .info("[MyNPC] monster flee home npc={} dist={}", npc.getData().name, Math.sqrt(best));
        } else {
            var dest = npc.safeAwayTarget(level, nearest.position(), 8.0D);
            npc.brainMoveTo(dest.x, dest.y, dest.z, 1.2D);
        }
    }
}
