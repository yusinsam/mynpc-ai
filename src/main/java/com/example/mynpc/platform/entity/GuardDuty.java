package com.example.mynpc.platform.entity;

import com.example.mynpc.core.BehaviorProfile;
import com.example.mynpc.core.GuardLines;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 站哨、撤退與養傷（每隻 NPC 一份，不長上帝類）：把 {@link BehaviorProfile} 的參數
 * 套到實際世界。數值只從 profile 來，這裡不另訂半徑或門檻。
 */
final class GuardDuty {
    private static final Logger LOGGER = LoggerFactory.getLogger(GuardDuty.class);
    private static final int WARN_COOLDOWN = 400;
    private static final int RECOVER_INTERVAL = 200;
    private static final ResourceLocation TRAINING = ResourceLocation.fromNamespaceAndPath("mynpc", "training");
    private static final double TRAINED_ARMOR = 12.0D;
    private static final double TRAINED_DAMAGE = 2.0D;

    private final CustomNpc npc;
    private BehaviorProfile profile = BehaviorProfile.DEFAULT;
    private List<String> resolvedTraits;
    private int resolvedTemperament;
    private long resolvedAt;
    private ServerPlayer unwelcome;
    private long nextWarnTick;
    private int warnCount;
    private boolean intercepting;
    private boolean stallFight;
    private long nextStallTick;
    private long nextCryTick;
    private static final double STALL_RANGE = 6.0D;
    private static final double STALL_LEASH = 10.0D;
    private static final double STAND_OFF_SQR = 2.5D * 2.5D;

    GuardDuty(CustomNpc npc) {
        this.npc = npc;
    }

    /** 特質或脾氣一變就重算；職業與模組每 2 秒對一次，tick 裡其餘時間只讀。 */
    BehaviorProfile profile() {
        List<String> traits = npc.getTraits();
        if (resolvedTraits != traits || resolvedTemperament != npc.getTemperament()
                || npc.tickCount - resolvedAt >= 40 || npc.tickCount < resolvedAt) {
            resolvedTraits = traits;
            resolvedTemperament = npc.getTemperament();
            resolvedAt = npc.tickCount;
            profile = BehaviorProfile.resolve(resolvedTemperament, traits, npc.canFight());
            if (!npc.level().isClientSide) train(profile.fighter() && !npc.isEphemeral());
        }
        return profile;
    }

    /**
     * 會打架的人受過訓練：護甲至少 {@link #TRAINED_ARMOR}（自己穿的算在內，不疊加）、攻擊多一點。
     * 數值來自對照實測（隔離場地，守衛與夜哨各 16 場）：原本同時遇到 2 隻殭屍存活 10/32、
     * 3 隻 0/32；加了以後 24/32、3/32。刻意不再往上加，留空間給玩家發裝備。臨時路人（劫匪）不加，隨機事件難度不變。暫時修正，不寫進存檔。
     */
    private void train(boolean trained) {
        bonus(Attributes.ARMOR, 0);
        bonus(Attributes.ATTACK_DAMAGE, trained ? TRAINED_DAMAGE : 0);
        if (trained) bonus(Attributes.ARMOR, TRAINED_ARMOR - npc.getAttributeValue(Attributes.ARMOR));
    }

    private void bonus(Holder<Attribute> attribute, double amount) {
        AttributeInstance at = npc.getAttribute(attribute);
        if (at == null) return;
        if (amount <= 0) at.removeModifier(TRAINING);
        else at.addOrUpdateTransientModifier(new AttributeModifier(TRAINING, amount, AttributeModifier.Operation.ADD_VALUE));
    }

    static boolean isGuardProfession(String professionId, String professionName) {
        return "guard".equals(professionId) || "守衛".equals(professionName);
    }

    /** 守著家點打怪：守衛職業、玩家開了「守點打怪」，或小隊正奉命守點。 */
    boolean guardsHome() {
        return npc.getHomePos() != null && (npc.hasModule("guard_post") || npc.orderDuty.holding()
                || isGuardProfession(npc.getProfessionId(), npc.getProfessionName()));
    }

    static boolean within(LivingEntity target, BlockPos center, double range) {
        return target.distanceToSqr(Vec3.atCenterOf(center)) <= range * range;
    }

    /**
     * 拿近戰武器不主動招惹苦力怕：牠本來只找玩家，衝上去砍等於自己引爆，20 血一次就沒了
     * （原版鐵傀儡同樣不碰）。有弓弩的照射；受僱護主不走這條。
     */
    static boolean suicidalMelee(CustomNpc npc, LivingEntity target) {
        return target instanceof net.minecraft.world.entity.monster.Creeper && !npc.hasRangedWeapon();
    }

    /** 傷到該撤退的程度，養好之前不主動找架打（一挨打就逃的人不看血量，另外處理）。 */
    boolean tooHurtToFight() {
        return npc.hasModule("flee") && !profile().fleesAtOnce()
                && profile().shouldRetreat(npc.getHealth(), npc.getMaxHealth());
    }

    /** 守家點的人追太遠要放棄；玩家目標走反擊規則，不在這裡管。 */
    boolean strayedFromHome(LivingEntity target) {
        return target != null && !(target instanceof net.minecraft.world.entity.player.Player)
                && !npc.isHired() && !npc.orderDuty.focusing(target) && npc.getBehavior() != CustomNpc.Behavior.FOLLOW
                && guardsHome() && !within(target, npc.getHomePos(), profile().guardLeash());
    }

    /** 夜哨追擊牽繩：目標離哨點太遠就回哨點；白天休息不打。 */
    void nightLeashTick() {
        LivingEntity target = npc.getTarget();
        if (!npc.isNightWatch() || npc.isHired() || target == null) return;
        BlockPos post = npc.getPostPos() != null ? npc.getPostPos() : npc.blockPosition();
        if (npc.nightWatchDutyActive() && within(target, post, profile().nightLeash())) return;
        LOGGER.info("[MyNPC] nightwatch leash npc={} target={} duty={} return post",
                npc.getNpcName(), target.getName().getString(), npc.nightWatchDutyActive());
        npc.setTarget(null);
        npc.getNavigation().stop();
    }

    void tick(ServerLevel level) {
        nightLeashTick();
        stallTick(level);
        if (npc.tickCount % RECOVER_INTERVAL == 0) recover(level);
        if (npc.tickCount % 20 == 0) watchPlayers(level);
        if (intercepting) haltIntercept();
    }

    /** 行為 Goal 隔一陣子才重算一次移動；到了面前或人已經離開哨點範圍，要當下就停，不能沿舊路線走下去。 */
    private void haltIntercept() {
        BlockPos post = npc.getPostPos() != null ? npc.getPostPos() : npc.blockPosition();
        boolean gone = unwelcome == null || !unwelcome.isAlive() || unwelcome.isRemoved()
                || !within(unwelcome, post, profile().aggroRange());
        if (gone) unwelcome = null;
        else if (npc.distanceToSqr(unwelcome) > STAND_OFF_SQR) return;
        npc.getNavigation().stop();
        intercepting = false;
    }

    /** 反差：膽小的守衛撤退前先喊一聲，一分鐘內不重複。 */
    void cryRetreat(net.minecraft.world.level.Level world) {
        if (!(world instanceof ServerLevel level) || level.getGameTime() < nextCryTick
                || profile().contrast() != BehaviorProfile.Contrast.WARN_THEN_RETREAT) return;
        nextCryTick = level.getGameTime() + 1200;
        String line = GuardLines.retreat(npc.getUUID().hashCode() + (int) (nextCryTick / 1200));
        for (ServerPlayer p : level.players()) if (p.distanceToSqr(npc) <= 24.0D * 24.0D) npc.warnPlayer(level, p.getUUID(), line);
        LOGGER.info("[MyNPC] contrast warn-then-retreat npc={} hp={}", npc.getNpcName(), npc.getHealth());
    }

    /**
     * 反差：好戰的店主。玩家要開著「惹毛就打」，而且人在上班、站在攤位旁、血還夠，才會出手；
     * 打烊、追出攤位十格、或血剩六成就收手，半分鐘內不再出手。
     */
    boolean stallReady() {
        BlockPos stand = npc.assignedStandSpot();
        return profile().contrast() == BehaviorProfile.Contrast.DEFEND_STALL && npc.hasModule("retaliate")
                && !npc.isEphemeral() && !npc.isHired() && stand != null
                && npc.currentPhase() == com.example.mynpc.core.Depth.Phase.WORK
                && npc.getHealth() > npc.getMaxHealth() * 0.6F
                && npc.level().getGameTime() >= nextStallTick && within(npc, stand, STALL_LEASH);
    }

    boolean defendsStall(LivingEntity target) {
        return stallReady() && within(target, npc.assignedStandSpot(), STALL_RANGE);
    }

    private void stallTick(ServerLevel level) {
        LivingEntity target = npc.getTarget();
        if (target == null || target instanceof net.minecraft.world.entity.player.Player) { stallFight = false; return; }
        if (!stallFight) {
            if (!defendsStall(target)) return;
            stallFight = true;
            LOGGER.info("[MyNPC] contrast defend-stall npc={} target={}", npc.getNpcName(), target.getName().getString());
        } else if (!stallReady() || !within(target, npc.assignedStandSpot(), STALL_LEASH)) {
            stallFight = false;
            nextStallTick = level.getGameTime() + 600;
            npc.setTarget(null);
            npc.getNavigation().stop();
        }
    }

    /** 沒在打架、十秒內沒挨打就慢慢養傷，睡覺時快一倍；沒有這條，守衛每晚掉血會越來越弱。 */
    private void recover(ServerLevel level) {
        if (npc.isEphemeral() || npc.getHealth() >= npc.getMaxHealth() || npc.getTarget() != null) return;
        if (npc.getLastHurtByMob() != null && npc.tickCount - npc.getLastHurtByMobTimestamp() < RECOVER_INTERVAL) return;
        npc.heal(npc.isSleeping() ? 2.0F : 1.0F);
    }

    /**
     * 夜哨看到不受歡迎的玩家（對他的好感 ≤ {@link BehaviorProfile#UNWELCOME_AFFINITY}）：
     * 依性格只看著、出聲，或走上前。這裡只會說話和走動，永遠不會把玩家設成攻擊目標。
     */
    // LOCKED 守夜不傷玩家：這條路徑不得呼叫 setTarget(player)；要改成會動手，先問專案擁有者。
    private void watchPlayers(ServerLevel level) {
        unwelcome = null;
        if (!npc.nightWatchDutyActive() || npc.getTarget() != null || npc.isConversing()
                || npc.isTradingNow()) return;
        BlockPos post = npc.getPostPos() != null ? npc.getPostPos() : npc.blockPosition();
        double best = Double.MAX_VALUE;
        for (ServerPlayer p : level.players()) {
            if (!p.isAlive() || p.isSpectator() || p.isCreative()
                    || npc.getAffinity(p.getUUID()) > BehaviorProfile.UNWELCOME_AFFINITY
                    || !within(p, post, profile().aggroRange()) || !npc.hasLineOfSight(p)) continue;
            double d = npc.distanceToSqr(p);
            if (d < best) { best = d; unwelcome = p; }
        }
        if (unwelcome == null) { warnCount = 0; return; }
        npc.getLookControl().setLookAt(unwelcome, 30.0F, 30.0F);
        long now = level.getGameTime();
        if (profile().nightTier() == BehaviorProfile.NightTier.PASSIVE || now < nextWarnTick) return;
        nextWarnTick = now + WARN_COOLDOWN;
        npc.warnPlayer(level, unwelcome.getUUID(), GuardLines.unwelcome(profile().nightTier(), warnCount++));
        LOGGER.info("[MyNPC] nightwatch warn npc={} player={} tier={} count={}", npc.getNpcName(),
                unwelcome.getUUID(), profile().nightTier(), warnCount);
    }

    /** 行為 Goal 先問這裡：要攔人就走到對方面前兩格半，回 true 代表這一輪的移動已經決定。 */
    boolean interceptMove() {
        if (unwelcome == null || profile().nightTier() != BehaviorProfile.NightTier.INTERCEPT
                || !unwelcome.isAlive() || unwelcome.isRemoved()) return false;
        if (npc.distanceToSqr(unwelcome) > STAND_OFF_SQR) intercepting = npc.brainMoveTo(unwelcome, 1.1D);
        return true;
    }
}
