package com.example.mynpc.platform.entity;

import com.example.mynpc.core.BehaviorModules;
import com.example.mynpc.core.HireGuardPolicy;
import com.example.mynpc.core.Depth;
import com.example.mynpc.core.Growth;
import com.example.mynpc.core.Economy;
import com.example.mynpc.platform.config.EconomyPreset;
import com.example.mynpc.core.NpcData;
import com.example.mynpc.core.ParticleSkills;
import com.example.mynpc.core.Relations;
import com.example.mynpc.core.Traits;
import com.example.mynpc.core.EmotionEvents;
import com.example.mynpc.platform.config.RelationPreset;
import com.example.mynpc.platform.relation.NpcRegistryData;
import com.example.mynpc.platform.relation.RelationService;
import com.example.mynpc.platform.config.DepthPreset;
import com.example.mynpc.platform.chat.ChatService;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.entity.player.Player;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.List;
import java.util.UUID;

/**
 * NPC 本體（platform 層）。第六步職業行為：
 * 原生 AI 管移動/戰鬥，LLM 只給高階決定（action 白名單，ChatService 驗證後呼叫 setBehavior）。
 * 行為狀態、家點、跟隨目標、閒置台詞都存 NBT，重啟還原。
 */
public class CustomNpc extends PathfinderMob implements Merchant {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final EntityDataAccessor<String> NPC_NAME =
            SynchedEntityData.defineId(CustomNpc.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> SKIN_ID =
            SynchedEntityData.defineId(CustomNpc.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> LOCAL_SKIN =
            SynchedEntityData.defineId(CustomNpc.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> SKIN_MODEL =
            SynchedEntityData.defineId(CustomNpc.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> POSE =
            SynchedEntityData.defineId(CustomNpc.class, EntityDataSerializers.INT);

    /** 行為白名單。STOP 是 LLM 用的說法，進來轉成 STAY；SCHEDULE 是村民作息（內部用）。 */
    public enum Behavior {NONE, FOLLOW, STAY, PATROL, WANDER, HOME, SCHEDULE}

    private NpcData data = NpcData.create("", "", "", "", 0);
    private Behavior behavior;
    // 1.6.1 對話停步：對話期間停下看玩家，結束/逾時/走遠恢復原行為
    private UUID conversingWith;
    private long conversationDeadlineTick;
    private BlockPos homePos;
    private UUID followTarget;
    private String memorySummary = "";
    private String memoryHistoryJson = "";
    private long nextIdleTick = -1;
    private int decisionCooldown = 0;

    // ---- D1 深度系統：耐心＋情緒＋作息（狀態只由程式管，存 NBT）----
    private int patience = 60;
    private int patienceMax = 60;
    private int temperament = 2;
    private Depth.Emotion emotion = Depth.Emotion.CALM;
    private int emotionIntensity = 0;
    private Depth.Schedule schedule = Depth.Schedule.DEFAULT;
    private int weaknessThunder = 0;
    private int weaknessDark = 0;
    private int weaknessWater = 0;
    private int weaknessFire = 0;
    private int weaknessMonster = 0;
    // ---- 成長系統：經驗/等級/弱點克服次數（存 NBT，規則見 core.Growth）----
    private int growthXp = 0;
    private int growthWeaknessReductions = 0;
    private long nextWaterLineTick = -1;
    private long nextFireLineTick = -1;
    private long nextFireFleeTick = -1;
    long nextMonsterFleeTick = -1;
    private long nextWaterParticleTick = -1;
    // 1.14 職業粒子技能（職業套餐複製進活體，存 NBT；白名單見 core.ParticleSkills）
    private java.util.List<ParticleSkills.ParticleSkill> particleSkills = java.util.List.of();
    private long nextParticleSkillTick = -1;
    private java.util.Map<String, String> emotionLines = java.util.Map.of();
    private long lastDepthTick = -1;
    private long awakenedUntilTick = -1;
    private long wakeWarnedTick = -1;
    private long wakeDay = -1;
    private int wakeCountToday = 0;
    private Depth.Phase lastPhase = null;
    /** 組長調整 1：好感每玩家一份 -100~100，記仇用負值區間不另做表。 */
    private final java.util.Map<UUID, Integer> affinity = new java.util.LinkedHashMap<>();
    /** 組長調整 2：時間差結算基準（gameTime），載入/靠近時補算，不每 tick 累加。 */
    private long lastUpdateGameTime = -1;
    /** 組長調整 4：作息尋路逾時保底計時。 */
    private long scheduleMoveSinceTick = -1;
    private Depth.Phase scheduleGaveUpPhase = null;
    private BlockPos dayRestAnchor = null; // alpha1.15 夜哨白天休息錨點鎖定，不以自己為中心漂移
    /** WORK 通勤逾時保底計時（目標站位＋起始 tick；換目標/到站重置）。 */
    private long workMoveSinceTick = -1;
    private BlockPos workMoveTarget = null;
    /** 僱傭上限登記：npcUuid -> 合約（跨維度/區塊卸載仍計入上限 2）。
     *  server 以身分比對，換世界/重開伺服器舊登記不誤計；到期以 paidUntil 判定自動失效。 */
    private record HireReg(UUID employer, long paidUntil,
                           net.minecraft.server.MinecraftServer server) {}
    private static final java.util.Map<UUID, HireReg> HIRE_REGISTRY =
            new java.util.concurrent.ConcurrentHashMap<>();
    private void registerHire() {
        if (isHired() && this.level() instanceof ServerLevel sl)
            HIRE_REGISTRY.put(getUUID(), new HireReg(employerUuid, paidUntilGameTime, sl.getServer()));
        else HIRE_REGISTRY.remove(getUUID());
    }
    /** 組長調整 5：記憶第三層程式事件釘選，上限 5 條。 */
    private final java.util.List<String> pinnedMemories = new java.util.ArrayList<>();

    // ---- 第七步 7a-7c：好感接線＋交易＋交付任務（錢貨只由程式管）----
    private static final class TradeState {
        final EconomyPreset.TradeDef def;
        int uses;
        TradeState(EconomyPreset.TradeDef def, int uses) { this.def = def; this.uses = uses; }
    }
    private record ActiveQuest(String questId, long acceptedDay) {}
    private final java.util.List<TradeState> tradeStates = new java.util.ArrayList<>();
    private java.util.List<EconomyPreset.QuestDef> questPool = java.util.List.of();
    private java.util.List<EconomyPreset.SecretDef> secrets = java.util.List.of();
    private final java.util.Map<UUID, ActiveQuest> activeQuests = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, Long> questCooldowns = new java.util.LinkedHashMap<>();
    /** 任務鏈完成紀錄：key=玩家|questId → 完成遊戲日（解鎖下一段用，存 NBT）。 */
    private final java.util.Map<String, Long> completedQuests = new java.util.LinkedHashMap<>();
    /** 每日計數（聊天好感/交易好感/送糖）：key=玩家|種類|遊戲日，防刷上限用。 */
    private final java.util.Map<String, Integer> dailyCounters = new java.util.LinkedHashMap<>();
    private boolean canTrade = false;
    private boolean canHire = false;
    // 1.15 身分互動多選：交易/僱傭/任務/復活可同時開（GUI 明確選過才算 customized，
    // 舊存檔牧師殘留交易表仍被 isPriest 防線擋下，不會因多選功能復活賣麵包 bug）
    private boolean canQuest = false;
    private boolean interactionsCustomized = false;
    /** 1.15 基礎血量上限（不含成長加成）；舊存檔缺欄位=20。 */
    private int baseMaxHealth = 20;
    // ---- 1.7 勢力＋牧師復活 ----
    private String factionId = "none";
    private boolean canRevive = false;
    private int reviveCostTier = 1;
    private boolean permanentDeath = false;
    private int reviveCount = 0;
    private long weakUntilGameTime = -1;
    private long reviveReadyGameTime = -1; // 牧師冷卻（復活後休息 1 遊戲日）
    private long lastDeathDay = -1;
    /** 1.4 多人修正：耐心每玩家一份（上限依性格 patienceMax）；patience 欄位保留為全域最低值顯示。 */
    private final java.util.Map<UUID, Integer> patienceByPlayer = new java.util.LinkedHashMap<>();
    // ---- 7d 僱傭合約（活體 NBT，計時認 gameTime）----
    private EconomyPreset.HireDef hireDef;
    private java.util.Map<String, String> hireLines = java.util.Map.of();
    private UUID employerUuid;
    private long paidUntilGameTime = -1;
    private int renewalsUsed = 0;
    private int totalPaid = 0;
    private boolean expiringWarned = false;
    private int employerHitCount = 0;
    private String beforeHire = ""; // 受僱前的行為與家，結束後回去過原本的日子
    private BlockPos homeBeforeHire;
    private long employerHitWindowTick = -1;
    /** 1.16.4 僱主攻擊滑動窗（10 秒=200 tick 內逐下時間戳，舊的自動滑出）。 */
    private final java.util.ArrayDeque<Long> employerHitTicks = new java.util.ArrayDeque<>();
    /** 1.16.6 P0-3 追擊牽繩：放棄追擊後鎖定回僱主至此 gameTime，期間不再索敵。 */
    private long returnToEmployerLockUntilTick = -1;
    /** 1.16.6 P1 自己登記的那張床在 BedLeases 裡的 key；沒登記是 null。 */
    private String claimedBedKey = null;
    private String professionId = "";
    private int activityRadius = 32;
    private EconomyPreset.ItemDef bonusItem;
    private int bonusAffinity = 0;
    // ---- 1.5 關係網：templateId 綁定關係邊（data.id 是實例 UUID，不可混用）----
    private String templateId = "";
    private final java.util.List<Relations.Edge> relations = new java.util.ArrayList<>();
    private final java.util.List<String> knownFactIds = new java.util.ArrayList<>();
    // ---- 1.5 特質（WorldBox 借鑑）：每特質對應實際機制，見 core.Traits ----
    private java.util.List<String> traits = java.util.List.of();
    // ---- 1.11 行為模塊：null=未設定（依個性/弱點/職業推導預設）；選單選過後以選單為準（空=全關）----
    private java.util.Set<String> behaviorModules = null;
    private long nextModuleTick = -1;
    private long fleeUntilTick = -1;
    private UUID fleeFromUuid;
    private Vec3 fleeStartPos;
    // 1.16 路線指定：每隻 NPC 自己的巡邏路線（最多 12 點，存 NBT）
    private final java.util.List<BlockPos> routePoints = new java.util.ArrayList<>();
    private int routeIndex = 0;
    private int routeDirection = 1;
    private boolean routePingPong = false;
    private long routeDwellUntilTick = -1;
    private long routePauseUntilTick = -1;
    private BlockPos routeNavTarget = null; // 1.16.3 已下令的目標，避免每0.5秒重算路徑抖動
    private int routeFailStreak = 0;
    // 1.16 商店/攤位指定：工作時間回攤位站好（存 NBT）
    private BlockPos stallPos;
    private String stallName = "";
    private float stallYaw = Float.NaN;
    // Slice 1 Place 居民指派（世界實例座標在這裡，藍圖零座標）
    private String placeId = "";
    private String archetypeId = "";
    private String dangerMode = "FLEE";
    private String placeRole = ""; // 店主/店員/工匠/夜哨（PlaceModel.Role 名稱，舊存檔空）
    private String customRoleName = ""; // alpha1.5 自訂職位顯示名（廚師/保全…），空=用預設職位名
    private boolean freeAiChat = true;
    private BlockPos workSpotPos;
    private BlockPos postPos;
    // alpha1.3 睡覺地點與工作解耦：預設不睡商店
    private String sleepMode = "NONE"; // HOME回自己家 / WORK住店裡 / NONE不指定
    // alpha5.3 夜間：沒床錨點鎖定（不以自己為中心漂移）＋找床節流快取
    private BlockPos noBedSleepAnchor;
    private BlockPos cachedBed;
    /** alpha5.6 組長拍板：節流只擋失敗重試，認單調時鐘 tickCount（不認可被 /time 倒轉的 gameTime）。 */
    private long nextBedSearchTick = -1;
    private long sleepMoveSinceTick = -1;
    /** alpha5.6 新一晚偵測：上次作息時段＋夜序號，進新一晚重置找床狀態。 */
    private Depth.Phase lastSleepPhaseSeen;
    private long sleepNightSeq = 0; private long sleepStartTod = -1; private long sleepStartGameTime = -1;
    private String lastBedDiag = "none"; private BlockPos nearestOccupiedBed; // 無空床時室內休息錨點（床被占滿≠附近沒床）
    public String lastBedDiag() { return lastBedDiag; } public long sleepStartTod() { return sleepStartTod; }
    /** HUD白話：睡覺時段沒躺下且找床失敗回 occupied/notFound。 */ public String bedStateForHud() { if (isSleeping() || !isSleepPhase()) return ""; return nearestOccupiedBed != null || lastBedDiag.startsWith("occupiedOnly") ? "occupied" : lastBedDiag.startsWith("notFound") ? "notFound" : ""; } // throttled不閃回
    public long sleepStableTicks() { return isSleeping() && sleepStartGameTime >= 0 && level() instanceof ServerLevel sl ? Math.max(0, sl.getGameTime() - sleepStartGameTime) : 0; }
    // alpha5.8 床兩段式：選床即認領、導航到接近格才躺（M1 distinct 真兇修復）
    private BlockPos sleepBedTarget, sleepApproachCell; public BlockPos sleepBedTarget() { return sleepBedTarget; } public BlockPos sleepApproachCell() { return sleepApproachCell; }
    int nextDetourTick, restRetryTick; BlockPos noBedRestCell() { return noBedSleepAnchor; } public String navDiag() { return BedNav.diag(this); }
    /** alpha5.6 起床/新一晚兜底釋放：清認領、快取、節流、錨點、移動計時。 */
    private void resetBedSearch(String why) {
        releaseBedClaim(); sleepBedTarget = null; sleepApproachCell = null;
        cachedBed = null; nextBedSearchTick = -1; noBedSleepAnchor = null; sleepMoveSinceTick = -1; nearestOccupiedBed = null;
        lastBedDiag = "reset:" + why + ":night=" + sleepNightSeq;
    }
    private String homePlaceId = ""; // Slice2 Org/Squad/Rank/Tier
    private String orgId=""; private String squadId=""; private int rankValue=0;
    private String rankTitle=""; private String tier="HERO"; private long nextMagicTick=-1; private long poseUntilTick=-1;
    // Slice3 隨機事件臨時 NPC：不存檔/不進名冊/不可復活/裝備零掉落，升格才轉具名
    private boolean ephemeral=false; private String encounterId=""; private String encounterRole="";
    public boolean isEphemeral(){return ephemeral;}
    public String getEncounterId(){return encounterId;}
    public String getEncounterRole(){return encounterRole;}
    public void markEphemeral(String eventId,String role){
      ephemeral=true;encounterId=eventId==null?"":eventId;encounterRole=role==null?"":role;
      setCanPickUpLoot(false);
      for(net.minecraft.world.entity.EquipmentSlot slot:net.minecraft.world.entity.EquipmentSlot.values())
        setDropChance(slot,0.0F);}
    /** 升格具名：翻轉 ephemeral，之後正常存檔/名冊（呼叫端負責 onSpawn 同步）。 */
    public void promoteToNamed(){
      ephemeral=false;encounterId="";encounterRole="";setPersistenceRequired();
      setCanPickUpLoot(false);
      pinMemory("曾在路上與玩家相遇，被邀請留下來成為具名居民");}
    @Override public boolean shouldBeSaved(){return !ephemeral && super.shouldBeSaved();}
    @Override public boolean removeWhenFarAway(double dist){return ephemeral || super.removeWhenFarAway(dist);}
    @Override public boolean canBeLeashed(){return !ephemeral && super.canBeLeashed();}
    @Override public boolean startRiding(Entity vehicle,boolean force){
      return !ephemeral && super.startRiding(vehicle,force);}
    public String getOrgId(){return orgId;} public String getSquadId(){return squadId;}
    public int getRankValue(){return rankValue;} public String getRankTitle(){return rankTitle;}
    public boolean isUnit(){return "UNIT".equals(tier);}
    public int getNpcPose(){return this.entityData.get(POSE);}
    public void setOrgAssignment(String org,String squad,int rank,String title,boolean unit){
      orgId=com.example.mynpc.core.OrgModel.id(org); if(org==null||org.isBlank())orgId="";
      squadId=squad==null||squad.isBlank()?"":com.example.mynpc.core.OrgModel.id(squad);
      var r=new com.example.mynpc.core.OrgModel.Rank(rank,title).clamped();
      rankValue=r.value(); rankTitle=r.title(); tier=unit?"UNIT":"HERO";}
    private long orgOrderSeen=0;
    public long getOrgOrderSeen(){return orgOrderSeen;} public void setOrgOrderSeen(long at){orgOrderSeen=at;}
    public boolean isMage(){return com.example.mynpc.core.OrgModel.isMage(professionId,data.profession);}
    private BlockPos sleepPos; // 住家床或（明確住店裡時）商店床
    // 1.16 複雜地形卡死偵測：6 秒位移 <1 格判定
    private Vec3 stuckCheckPos;
    private BlockPos stuckTargetPos;
    private long stuckSinceTick = -1;
    private int stuckStrikes = 0;
    // 1.11.1 組長紅線：兩段警告＋前搖、預設不致命（最多 3 下或玩家剩 2 心停手）、冷卻 2 分鐘
    private final java.util.Map<UUID, Integer> retaliateWarnStageByPlayer = new java.util.LinkedHashMap<>();
    private final java.util.Map<UUID, Long> retaliateCooldownByPlayer = new java.util.LinkedHashMap<>();
    private UUID retaliateTargetUuid;
    private long retaliateWindupUntilTick = -1;
    private long retaliateUntilTick = -1;
    private int retaliateHits = 0;
    private boolean retaliateEscalated = false; // 玩家在警告/攻擊期間反擊 -> 解除不致命限制（自衛）
    public java.util.Set<String> getBehaviorModules() {
        if (behaviorModules != null) return behaviorModules;
        return BehaviorModules.defaults(temperament, traits, GuardDuty.isGuardProfession(professionId, data.profession) ? "守衛" : data.profession, weaknessDark, weaknessThunder, weaknessMonster);
    }
    public boolean hasModule(String id) { return getBehaviorModules().contains(id); }
    public void setBehaviorModules(java.util.Set<String> modules) {
        behaviorModules = modules == null ? null : BehaviorModules.sanitize(modules);
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] behavior modules set npc={} modules={}",
                    data.name, BehaviorModules.names(getBehaviorModules()));
        }
    }
    public String behaviorModulesCsv() { return BehaviorModules.toCsv(getBehaviorModules()); }
    /** 手選模塊 CSV；null=自動推導（編輯預填不送欄位，避免把自動凍結成手選）。 */
    public String manualBehaviorModulesCsv() {
        return behaviorModules == null ? null : BehaviorModules.toCsv(behaviorModules);
    }
    public boolean hasActiveQuest(java.util.UUID playerId) { return activeQuests.containsKey(playerId); }
    public boolean isBadTemper() { return BehaviorModules.badTemper(temperament, traits); }
    public java.util.List<String> getTraits() { return traits; }
    public void setTraits(java.util.List<String> ids) {
        traits = Traits.sanitize(ids);
        applyGrowthAttributes();
    }
    /** 情緒事件表入口：事件查表＋特質權重縮放（統一管理，不散在各系統）。 */
    public void emotionEvent(String event) {
        EmotionEvents.Effect e = EmotionEvents.resolve(event, traits);
        if (e != null) setEmotion(e.emotion(), e.intensity(), event);
    }
    private Player tradingPlayer;
    private long tradeOpenedTick = -1;
    private MerchantOffers currentOffers;
    /** 審查第 3 項：offer→TradeState 對照，uses 同步不用索引猜。 */
    private final java.util.Map<MerchantOffer, TradeState> offerStates = new java.util.IdentityHashMap<>();
    private Player offersOwner;
    private long lastRestockDay = -1;

    public CustomNpc(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        // 1.16 複雜地形：會開木門回家/回攤（先前尋路不開門，卡在關著的門外）
        if (this.getNavigation() instanceof net.minecraft.world.entity.ai.navigation.GroundPathNavigation ground) {
            ground.setCanOpenDoors(true);
            ground.setCanPassDoors(true);
        }
    }

    // ---- 1.16 路線指定 API（指令/GUI 共用，Server 驗證）----
    public java.util.List<BlockPos> getRoutePoints() { return java.util.List.copyOf(routePoints); }
    public boolean isRoutePingPong() { return routePingPong; }
    public int getRouteIndex() { return routeIndex; }
    public String addRoutePoint(BlockPos pos) {
        if (pos == null) return "座標無效";
        if (routePoints.size() >= 12) return "路線最多 12 個點，先 clear 或 remove";
        if (!routePoints.isEmpty()) {
            BlockPos last = routePoints.get(routePoints.size() - 1);
            if (last.distSqr(pos) > 64.0D * 64.0D) return "跟上一點超過 64 格，太遠了";
            if (routePoints.contains(pos)) return "這個座標已經在路線裡，不用重複加";
        }
        int minX = pos.getX(), maxX = pos.getX(), minZ = pos.getZ(), maxZ = pos.getZ();
        for (BlockPos q : routePoints) {
            minX = Math.min(minX, q.getX()); maxX = Math.max(maxX, q.getX());
            minZ = Math.min(minZ, q.getZ()); maxZ = Math.max(maxZ, q.getZ());
        }
        if (maxX - minX > 128 || maxZ - minZ > 128) return "整條路線跨度超過 128 格";
        routePoints.add(pos.immutable());
        routePauseUntilTick = -1;
        LOGGER.info("[MyNPC] route add npc={} points={} pos={}", data.name, routePoints.size(), pos.toShortString());
        return "";
    }
    public String removeLastRoutePoint() {
        if (routePoints.isEmpty()) return "路線是空的";
        routePoints.remove(routePoints.size() - 1);
        routeIndex = Math.min(routeIndex, Math.max(0, routePoints.size() - 1));
        return "";
    }
    public void clearRoute() { routePoints.clear(); routeIndex = 0; routeDirection = 1; routeDwellUntilTick = -1; routeNavTarget = null; }
    /** alpha1.5 魔杖路線編輯：左鍵點節點（腳下格或其下方地板）移除該節點。 */
    public String removeRoutePointAt(BlockPos pos) {
        if (pos == null) return "座標無效";
        int idx = routePoints.indexOf(pos);
        if (idx < 0) idx = routePoints.indexOf(pos.above());
        if (idx < 0) return "這格沒有路線節點（左鍵點發光的節點格移除）";
        routePoints.remove(idx);
        routeIndex = Math.min(routeIndex, Math.max(0, routePoints.size() - 1));
        routeNavTarget = null;
        LOGGER.info("[MyNPC] route remove npc={} points={}", data.name, routePoints.size());
        return "";
    }
    public void setRoutePingPong(boolean pingPong) { routePingPong = pingPong; routeDirection = 1; }
    public String routeInfo() {
        if (routePoints.isEmpty()) return "路線=無（用 /mynpc route \"<名>\" add 站在定點加點）";
        StringBuilder sb = new StringBuilder("路線=" + routePoints.size() + "點 "
                + (routePingPong ? "折返" : "循環") + " 目前第" + (routeIndex + 1) + "點 [");
        for (int i = 0; i < routePoints.size(); i++) {
            if (i > 0) sb.append(" -> ");
            sb.append(routePoints.get(i).toShortString());
        }
        return sb.append("]").toString();
    }
    private void advanceRouteIndex() {
        if (routePoints.size() < 2) { routeIndex = 0; return; }
        if (!routePingPong) {
            routeIndex = (routeIndex + 1) % routePoints.size();
            return;
        }
        int next = routeIndex + routeDirection;
        if (next >= routePoints.size() || next < 0) {
            routeDirection = -routeDirection;
            next = routeIndex + routeDirection;
        }
        routeIndex = Math.max(0, Math.min(routePoints.size() - 1, next));
    }
    /** 路線巡邏一步（runBehavior 每 0.5 秒呼叫）；回傳 true 表示本輪由路線接管。 */
    private boolean routeBehavior(ServerLevel level) {
        if (routePoints.size() < 2) return false;
        long now = level.getGameTime();
        if (now < routePauseUntilTick) { this.getNavigation().stop(); return true; }
        routeIndex = Math.max(0, Math.min(routePoints.size() - 1, routeIndex));
        BlockPos target = routePoints.get(routeIndex);
        if (this.distanceToSqr(Vec3.atCenterOf(target)) <= 4.0D) {
            this.getNavigation().stop();
            if (routeDwellUntilTick < 0) {
                routeDwellUntilTick = now + 80; // 到點停留 4 秒
                routeFailStreak = 0;
                LOGGER.info("[MyNPC] route arrived npc={} point={}/{} pos={}",
                        data.name, routeIndex + 1, routePoints.size(), target.toShortString());
            } else if (now >= routeDwellUntilTick) {
                routeDwellUntilTick = -1;
                routeNavTarget = null;
                advanceRouteIndex();
            }
            return true;
        }
        // 停留中被推離半徑不重置計時（1.16.3 米米重複行為）：計時到才前進
        if (routeDwellUntilTick >= 0 && now < routeDwellUntilTick) {
            this.getNavigation().stop();
            return true;
        }
        routeDwellUntilTick = -1;
        if (!target.equals(routeNavTarget) || this.getNavigation().isDone()) {
            routeNavTarget = target.immutable();
            brainMoveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 1.0D);
        }
        return true;
    }
    /** 卡死跳點：連續 3 點走不到就暫停 30 秒，不高速跳點洗版。 */
    private void routeSkipStuckPoint(ServerLevel level) {
        routeFailStreak++;
        LOGGER.info("[MyNPC] route stuck skip npc={} point={} failStreak={}",
                data.name, routeIndex + 1, routeFailStreak);
        routeDwellUntilTick = -1;
        if (routeFailStreak >= 3) {
            routePauseUntilTick = level.getGameTime() + 600;
            routeFailStreak = 0;
            this.getNavigation().stop();
            LOGGER.info("[MyNPC] route paused 30s npc={} (3 points unreachable)", data.name);
        } else {
            advanceRouteIndex();
        }
    }

    // ---- 1.16 商店/攤位指定 API ----
    public BlockPos getStallPos() { return stallPos; }
    public String getStallName() { return stallName; }
    public float getStallYaw() { return stallYaw; }
    public void setStall(BlockPos pos, String name, float yaw) {
        stallPos = pos == null ? null : pos.immutable();
        stallName = name == null ? "" : name.strip();
        if (stallName.length() > 32) stallName = stallName.substring(0, 32);
        stallYaw = yaw;
        if (stallPos != null) {
            LOGGER.info("[MyNPC] stall set npc={} stall={} pos={}", data.name, stallName, stallPos.toShortString());
        }
    }
    public void clearStall() { stallPos = null; stallName = ""; stallYaw = Float.NaN; }
    public String getPlaceId() { return placeId; }
    public String getArchetypeId() { return archetypeId; }
    public boolean isFreeAiChat() { return freeAiChat; }
    public BlockPos getWorkSpotPos() { return workSpotPos; }
    public BlockPos getPostPos() { return postPos; }
    public void setPlaceAssignment(String place, String archetype, String danger, boolean freeAi) {
        placeId = place == null ? "" : place;
        archetypeId = archetype == null ? "" : archetype;
        dangerMode = danger == null ? "FLEE" : danger;
        freeAiChat = freeAi;
    }
    public String getPlaceRole() { return placeRole; }
    public String getCustomRoleName() { return customRoleName; }
    public void setCustomRoleName(String name) {
        customRoleName = name == null ? "" : name.strip();
        if (customRoleName.length() > 16) customRoleName = customRoleName.substring(0, 16);
    }
    /** 顯示用職位名（診斷/HUD）：自訂優先，沒職位回空。 */
    public String roleDisplayName() {
        return com.example.mynpc.core.PlaceModel.roleShort(placeRole, customRoleName);
    }
    public void setPlaceRole(String role) { placeRole = role == null ? "" : role; }
    /** 解綁場所：清場所指派與站位，NPC 本人/記憶/交易表保留。 */
    public void clearPlaceAssignment() {
        placeId = ""; archetypeId = ""; placeRole = ""; customRoleName = "";
        workSpotPos = null; postPos = null; clearStall();
        // 離開商店只清工作；住家綁定保留，住店裡則改不指定
        if ("WORK".equals(sleepMode)) { sleepMode = "NONE"; sleepPos = null; }
    }
    public String getSleepMode() { return sleepMode; }
    public String getHomePlaceId() { return homePlaceId; }
    public BlockPos getSleepPos() { return sleepPos; }
    /** 設定睡覺地點。HOME=回自己家（pos=住家床/中心），WORK=明確住店裡，NONE=不指定住家、晚上就近找床睡。 */
    public void setSleepAssignment(String mode, String homePlace, BlockPos pos) {
        sleepMode = mode == null ? "NONE" : mode;
        if (homePlace != null) homePlaceId = homePlace;
        sleepPos = pos == null ? null : pos.immutable();
        if ("HOME".equals(sleepMode) && sleepPos != null) homePos = sleepPos;
    }
    /** 晚上錨點：HOME/WORK 用 sleepPos；NONE 用 homePos 就近找床（alpha6.7 綁店不沒收家點）。 */
    public BlockPos sleepAnchor() {
        if ("HOME".equals(sleepMode) || "WORK".equals(sleepMode)) return sleepPos;
        return homePos; // alpha6.7 綁店不沒收家點：NONE 仍以家點找床（舊版回 null，站位偏掉就整晚找不到床）
    }
    public void setWorkSpot(BlockPos pos) { workSpotPos = pos == null ? null : pos.immutable(); }
    public void setPost(BlockPos pos) { postPos = pos == null ? null : pos.immutable(); }
    public void setHomePos(BlockPos pos) { if (pos != null) homePos = pos.immutable(); }
    public boolean isTradingNow() { return tradingPlayer != null; }
    /** 工作時段站在指派點位上（社交迴避不該把店員拖離櫃台）。 */
    public boolean isOnDutyAtStand() { BlockPos spot = assignedStandSpot();
        if (currentPhase() != Depth.Phase.WORK || spot == null) return false;
        double dx = getX() - (spot.getX() + 0.5D), dz = getZ() - (spot.getZ() + 0.5D);
        return com.example.mynpc.core.PlaceModel.onDutyStandGuard(dx * dx + dz * dz, getY() - spot.getY()); }
    public String stallInfo() {
        return stallPos == null ? "攤位=無（用 /mynpc stall \"<名>\" set 站在攤位指定）"
                : "攤位=" + (stallName.isBlank() ? "（未命名）" : stallName) + " @ " + stallPos.toShortString();
    }
    public String standDiag() { BlockPos s = assignedStandSpot(); if (s == null) return "none"; double d = Math.hypot(getX() - s.getX() - 0.5D, getZ() - s.getZ() - 0.5D);
        return String.format("%.3f", d) + "/" + com.example.mynpc.core.PlaceModel.standDiagLabel(d, currentPhase().name().equals("WORK"), StandNav.diag(this)); }
    /** alpha5.2 指派站位（攤位優先，其次工位/崗位）；沒指派回 null。 */
    BlockPos assignedStandSpot() {
        return stallPos != null ? stallPos : workSpotPos != null ? workSpotPos : postPos;
    }
    /** 是否已站到指派點位（水平 0.35 格內）；沒點位=沒站好，不招手不做其他事。 */
    private boolean atAssignedStandSpot() {
        BlockPos spot = assignedStandSpot();
        if (spot == null) return false;
        double dx = getX() - (spot.getX() + 0.5D), dz = getZ() - (spot.getZ() + 0.5D);
        return com.example.mynpc.core.PlaceModel.atStandSpot(dx * dx + dz * dz,
                getY() - spot.getY());
    }
    /** 工作時間回攤位：走回站位、站好面向櫃台外（有玩家靠近就看玩家）。 */
    private boolean stallBehavior(ServerLevel level) {
        if (stallPos == null) return false;
        // alpha6.7 優先站點位：偏離超過 0.35 格就先回點位中心（以前 1 格內
        // 算到站、只偶爾挪，店長貼櫃台旁邊就不動了）；站穩不再小挪步晃出點位，
        // 只轉頭看人。近距離放慢避免衝過頭撞櫃台。
        double sdx = this.getX() - (stallPos.getX() + 0.5D), sdz = this.getZ() - (stallPos.getZ() + 0.5D);
        double distSq = sdx * sdx + sdz * sdz;
        if (!com.example.mynpc.core.PlaceModel.standSettled(distSq, getY() - stallPos.getY())) {
            StandNav.moveToStand(this, level, stallPos, distSq > 1.0D ? 1.0D : 0.6D);
            return true;
        }
        this.getNavigation().stop();
        Player near = level.getNearestPlayer(this, 6.0D);
        if (near != null && !near.isSpectator()) {
            this.getLookControl().setLookAt(near, 30.0F, 30.0F);
        } else if (!Float.isNaN(stallYaw)) {
            this.setYRot(stallYaw);
            this.yHeadRot = stallYaw;
        }
        return true;
    }

    /** 安全逃跑目的地：避開水/岩漿/火/岩漿塊，怕水者尤其不往水裡跑。 */
    Vec3 safeAwayTarget(ServerLevel level, Vec3 fromPos, double dist) {
        Vec3 away = this.position().subtract(fromPos);
        away = new Vec3(away.x, 0, away.z);
        if (away.lengthSqr() < 0.01D) away = new Vec3(1, 0, 0);
        away = away.normalize();
        double[] angles = {0, 30, -30, 60, -60, 90, -90, 135, -135, 180};
        for (double deg : angles) {
            double rad = Math.toRadians(deg);
            double cos = Math.cos(rad), sin = Math.sin(rad);
            Vec3 dir = new Vec3(away.x * cos - away.z * sin, 0, away.x * sin + away.z * cos);
            Vec3 cand = this.position().add(dir.scale(dist));
            BlockPos feet = BlockPos.containing(cand.x, this.getY(), cand.z);
            boolean bad = false;
            for (BlockPos q : new BlockPos[]{feet, feet.below(), feet.above()}) {
                BlockState st = level.getBlockState(q);
                if (level.getFluidState(q).is(net.minecraft.tags.FluidTags.LAVA)
                        || st.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                        || st.is(net.minecraft.world.level.block.Blocks.FIRE)
                        || st.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)
                        || st.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)) { bad = true; break; }
                if (fearsWater() && level.getFluidState(q).is(net.minecraft.tags.FluidTags.WATER)) { bad = true; break; }
            }
            if (!bad) return cand;
        }
        return this.position().add(away.scale(dist));
    }

    /** 開附近關著的木門/柵欄門（卡死脫困用；鐵門不開，尊重玩家上鎖）。 */
    private boolean openNearbyPassages(ServerLevel level) {
        boolean opened = false;
        BlockPos center = this.blockPosition();
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-2, -1, -2), center.offset(2, 2, 2))) {
            BlockState state = level.getBlockState(pos);
            if (state.is(BlockTags.WOODEN_DOORS)
                    && state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door
                    && !state.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) {
                door.setOpen(this, level, state, pos, true);
                opened = true;
                LOGGER.info("[MyNPC] opened door npc={} pos={}", data.name, pos.toShortString());
            } else if (state.is(BlockTags.FENCE_GATES)
                    && state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock
                    && !state.getValue(net.minecraft.world.level.block.FenceGateBlock.OPEN)) {
                level.setBlock(pos, state.setValue(
                        net.minecraft.world.level.block.FenceGateBlock.OPEN, true), 3);
                opened = true;
                LOGGER.info("[MyNPC] opened fence gate npc={} pos={}", data.name, pos.toShortString());
            }
        }
        return opened;
    }

    /**
     * 1.16 卡死偵測（每秒檢查）：有移動目標但 6 秒位移 <1 格。
     * 第 1 次開門/柵欄門＋重下尋路；第 2 次路線跳點，
     * 非路線且沒玩家在 32 格內看著就貼回目標（有人看就停下不瞬移）。
     */
    private void stuckTick(ServerLevel level) {
        if (this.isPassenger()) return; // 騎乘中導航是馬的，卡死傳送會把人甩下馬
        long now = level.getGameTime();
        if (now % 20 != Math.floorMod(this.getUUID().hashCode(), 20)) return;
        BlockPos target = this.getNavigation().getTargetPos();
        if (target == null || this.getNavigation().isDone() || this.getTarget() != null
                || isConversing() || tradingPlayer != null || this.isSleeping()
                || this.distanceToSqr(Vec3.atCenterOf(target)) <= 4.0D) {
            stuckCheckPos = null; stuckTargetPos = null; stuckSinceTick = -1; stuckStrikes = 0;
            return;
        }
        if (stuckCheckPos == null || !target.equals(stuckTargetPos)) {
            stuckCheckPos = this.position(); stuckTargetPos = target.immutable();
            stuckSinceTick = now; stuckStrikes = 0;
            return;
        }
        if (this.position().distanceToSqr(stuckCheckPos) >= 1.0D) {
            stuckCheckPos = this.position(); stuckSinceTick = now; stuckStrikes = 0;
            return;
        }
        if (now - stuckSinceTick < 120) return;
        stuckStrikes++;
        LOGGER.info("[MyNPC] stuck detected npc={} target={} strikes={} pos={}",
                data.name, target.toShortString(), stuckStrikes, this.blockPosition().toShortString());
        stuckCheckPos = this.position(); stuckSinceTick = now;
        if (stuckStrikes == 1) {
            openNearbyPassages(level);
            brainMoveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 1.1D);
            return;
        }
        stuckStrikes = 0;
        boolean onRoute = routePoints.size() >= 2
                && target.equals(routePoints.get(Math.min(routeIndex, routePoints.size() - 1)));
        if (onRoute) {
            routeSkipStuckPoint(level);
        } else if (getBehavior() != Behavior.FOLLOW && !isHired()
                && level.getNearestPlayer(this, 32.0D) == null
                && isSafeStandCell(level, target)) {
            // FOLLOW/僱傭不走這裡：跟隨傳送有自己的安全落點＋飛行檢查（僱主飛天時
            // 目標格在空中，stuck 直傳會把 NPC 丟到空中摔死，繞過那套防護）。
            // 其餘也只傳到已驗證的安全落點格本身，不直傳未驗證的尋路目標。
            this.teleportTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D);
            this.fallDistance = 0;
            LOGGER.info("[MyNPC] stuck teleport to target npc={} target={}", data.name, target.toShortString());
        } else {
            this.getNavigation().stop();
            LOGGER.info("[MyNPC] stuck give up in place npc={} target={}", data.name, target.toShortString());
        }
        stuckCheckPos = null; stuckTargetPos = null; stuckSinceTick = -1;
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.25D)
                .add(Attributes.ATTACK_DAMAGE, 4.0D)
                .add(Attributes.FOLLOW_RANGE, 32.0D);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new RangedWeaponGoal());
        this.goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.2D, true) {
            // 狀態機真管攻擊：躺床/交易中不追打（惹毛反擊會先強制關交易叫醒，不受影響）
            @Override public boolean canUse() {
                return (!hasRangedWeapon() || isRetaliateTarget(getTarget()))
                        && !isSleeping() && tradingPlayer == null && super.canUse();
            }
            @Override public boolean canContinueToUse() {
                return (!hasRangedWeapon() || isRetaliateTarget(getTarget()))
                        && !isSleeping() && tradingPlayer == null && super.canContinueToUse();
            }
        });
        // alpha6.1 開門 Goal：canOpenDoors 只算路徑不開門，沒這顆卡家門口整晚
        this.goalSelector.addGoal(2, new OpenDoorGoal(this, true));
        // 行為狀態機做成正式 Goal（佔 MOVE），不然 goalSelector 會把 tick 裡下的移動令停掉。
        this.goalSelector.addGoal(3, new BehaviorGoal());
        // alpha5.3 睡著不轉頭看人/亂看
        this.goalSelector.addGoal(4, new LookAtPlayerGoal(this, Player.class, 8.0F) {
            @Override public boolean canUse() { return !isSleeping() && super.canUse(); }
            @Override public boolean canContinueToUse() {
                return !isSleeping() && super.canContinueToUse(); }
        });
        this.goalSelector.addGoal(5, new RandomLookAroundGoal(this) {
            @Override public boolean canUse() { return !isSleeping() && super.canUse(); }
            @Override public boolean canContinueToUse() {
                return !isSleeping() && super.canContinueToUse(); }
        });
        this.targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(
                this, Monster.class, 10, true, false, this::shouldAttack));
    }

    /** 主手持弓/弩＝遠程模式（近戰 Goal 停用，改拉開距離射擊）。 */
    public boolean hasRangedWeapon() {
        ItemStack hand = getMainHandItem();
        return hand.getItem() instanceof BowItem || hand.getItem() instanceof CrossbowItem;
    }

    /**
     * 遠程武器 AI：持弓/弩且有目標時保持 8~14 格、太近後退、太遠靠近、
     * 有視線每約 2 秒射一箭（弩 2.5 秒、傷害較高），箭不撿回、防友傷靠索敵白名單。
     * 不消耗箭（NPC 無背包管理，設計簡化，冷卻防連射）。
     */
    private final class RangedWeaponGoal extends Goal {
        private int shootCooldown;
        private int strafeDir = 1;
        RangedWeaponGoal() { setFlags(java.util.EnumSet.of(Flag.MOVE, Flag.LOOK)); }
        @Override public boolean canUse() {
            LivingEntity t = getTarget();
            return hasRangedWeapon() && t != null && t.isAlive() && !isSleeping()
                    && tradingPlayer == null
                    && !t.getUUID().equals(retaliateTargetUuid); // 惹毛就打只用近戰，不射惹他的人
        }
        @Override public boolean canContinueToUse() { return canUse(); }
        @Override public void start() { shootCooldown = 10; }
        @Override public void stop() { getNavigation().stop(); }
        @Override public void tick() {
            LivingEntity t = getTarget();
            if (t == null) return;
            double distSqr = distanceToSqr(t);
            getLookControl().setLookAt(t, 30.0F, 30.0F);
            if (distSqr < 64.0D) { // <8 格：後退拉開
                Vec3 away = position().subtract(t.position()).normalize().scale(6.0D);
                brainMoveTo(getX() + away.x, getY(), getZ() + away.z, 1.15D);
            } else if (distSqr > 196.0D) { // >14 格：靠近到射程
                brainMoveTo(t, 1.15D);
            } else {
                getNavigation().stop();
                if (tickCount % 40 == 0) strafeDir = -strafeDir;
                getMoveControl().strafe(0.0F, 0.35F * strafeDir);
            }
            if (shootCooldown > 0) shootCooldown--;
            boolean crossbow = getMainHandItem().getItem() instanceof CrossbowItem;
            if (shootCooldown <= 0 && distSqr <= 400.0D && hasLineOfSight(t)) {
                shootAt(t, crossbow);
                shootCooldown = crossbow ? 50 : 40;
            }
        }
        private void shootAt(LivingEntity t, boolean crossbow) {
            if (!(level() instanceof ServerLevel)) return;
            Arrow arrow = new Arrow(level(), CustomNpc.this, new ItemStack(Items.ARROW), getMainHandItem());
            double dx = t.getX() - getX();
            double dy = t.getY(0.5D) - arrow.getY();
            double dz = t.getZ() - getZ();
            double horiz = Math.sqrt(dx * dx + dz * dz);
            arrow.shoot(dx, dy + horiz * 0.12D, dz, crossbow ? 2.4F : 2.0F, 6.0F);
            arrow.setBaseDamage(crossbow ? 3.5D : 2.5D);
            arrow.pickup = Arrow.Pickup.DISALLOWED;
            level().addFreshEntity(arrow);
            playSound(crossbow ? SoundEvents.CROSSBOW_SHOOT : SoundEvents.ARROW_SHOOT, 1.0F, 1.0F);
            LOGGER.info("[MyNPC] ranged shot npc={} target={} dist={} crossbow={}",
                    data.name, t.getName().getString(), Math.round(Math.sqrt(distanceToSqr(t))), crossbow);
        }
    }

    private boolean shouldAttack(LivingEntity target) {
        // 睡中/交易/對話中不主動索敵（危機由被打/護主路徑觸發，不靠主動掃描打斷互動）
        if (this.isSleeping() || tradingPlayer != null || isConversing()) return false;
        if (this.level() instanceof ServerLevel sl && !RelationService.rule(sl, "retaliate")) {
            return false; // 法則：反擊關閉不索敵
        }
        if (isHired() && hireDef != null && hireDef.combat()) {
            Entity employer = employerEntity();
            if (employer == null) return false;
            // 打接近僱主 16 格的敵對生物/攻擊僱主或本人的，追擊不離僱主 24 格
            if (target.distanceToSqr(employer) > 24.0D * 24.0D) return false;
            return target.distanceToSqr(employer) <= 16.0D * 16.0D
                    || target.getLastHurtMob() == employer || target.getLastHurtMob() == this;
        }
        if (level().getGameTime() < fleeUntilTick || guardDuty.tooHurtToFight()) return false; // 逃跑中、傷重不主動找架
        if (GuardDuty.suicidalMelee(this, target)) return false;
        double range = profile().aggroRange(); // 性格決定索敵半徑，見 core.BehaviorProfile
        if (behavior == Behavior.FOLLOW) return GuardDuty.within(target, blockPosition(), profile().followAggroRange());
        if (nightWatchDutyActive() || nightGuardActive()) {
            BlockPos post = postPos != null ? postPos : homePos != null ? homePos : blockPosition();
            return GuardDuty.within(target, post, range);
        }
        return guardDuty.guardsHome() && GuardDuty.within(target, homePos, range) || guardDuty.defendsStall(target);
    }
    final GuardDuty guardDuty = new GuardDuty(this);
    final OrderDuty orderDuty = new OrderDuty(this);
    /** 指揮棒集火：追著這隻怪打，打完回到原本的命令。 */
    public void orderAttack(LivingEntity target) { orderDuty.focus(target, level().getGameTime()); }
    public boolean isFocusing(LivingEntity target) { return orderDuty.focusing(target); }
    /** 收到小隊命令：停掉上一個集火，重新判斷要不要守點。 */
    public void onSquadOrder(long at) { orgOrderSeen = at; orderDuty.clearFocus(); orderDuty.refresh(); }
    @Override public boolean isCurrentlyGlowing() {
        return super.isCurrentlyGlowing() || level().isClientSide && com.example.mynpc.platform.org.BatonMarks.has(getId());
    }
    /** 性格換算成的行為參數；戰鬥、睡床、讓門、prompt 都讀這一份。 */
    public com.example.mynpc.core.BehaviorProfile profile() { return guardDuty.profile(); }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(NPC_NAME, "");
        builder.define(SKIN_ID, 0);
        builder.define(LOCAL_SKIN, "");
        builder.define(SKIN_MODEL, "classic");
        builder.define(POSE, 0);
    }

    public NpcData getData() { return data; }
    public int getSkinId() { return this.entityData.get(SKIN_ID); }
    public String getPersonaPrompt() { return data.personaPrompt; }
    /** 1.13a：classic/slim，SynchedEntityData 同步，多人一致。 */
    public String getSkinModel() { return this.entityData.get(SKIN_MODEL); }
    public boolean isSlimSkin() { return "slim".equals(getSkinModel()); }
    /** 本機皮膚檔名（空＝用內建外觀）。只有檔名，圖由各玩家自己的電腦讀，見 client/LocalSkins。 */
    public String getLocalSkin() { return this.entityData.get(LOCAL_SKIN); }
    public void setLocalSkin(String file) { this.entityData.set(LOCAL_SKIN, com.example.mynpc.core.LocalSkinPolicy.safeName(file)); }
    public void setSkinModel(String model) {
        String clean = com.example.mynpc.core.SkinModel.sanitize(model).id();
        applyData(new NpcData(data.id, data.name, data.profession, data.personaPrompt,
                data.worldId, data.skinId, data.formatVersion, data.idleLines, clean));
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] skin model set npc={} skinId={} model={}", data.name, data.skinId, clean);
        }
    }
    public String getNpcName() { return this.entityData.get(NPC_NAME); }
    public Behavior getBehavior() { return behavior == null ? Behavior.NONE : behavior; }
    public BlockPos getHomePos() { return homePos; }
    public UUID getFollowTarget() { return followTarget; }
    public float getWaterMalus() { return this.getPathfindingMalus(PathType.WATER); }

    // ---- D1 getters / 深度狀態操作 ----
    public int getPatience() { return patience; }
    public int getPatienceMax() { return patienceMax; }
    /** 1.4：某玩家眼中的耐心（沒聊過=滿）；上限依性格。 */
    public int getPatience(UUID playerId) {
        if (playerId == null) return patience;
        return patienceByPlayer.getOrDefault(playerId, patienceMax);
    }
    public java.util.Map<UUID, Integer> patienceByPlayer() { return java.util.Map.copyOf(patienceByPlayer); }
    private void syncGlobalPatience() {
        patience = patienceByPlayer.isEmpty() ? patienceMax
                : patienceByPlayer.values().stream().mapToInt(Integer::intValue).min().orElse(patienceMax);
    }
    public Depth.Emotion getEmotion() { return emotion; }
    public int getEmotionIntensity() { return emotionIntensity; }
    public Depth.Schedule getSchedule() { return schedule; }
    public String emotionLine(String key) {
        String v = emotionLines.get(key);
        if (v != null && !v.isBlank()) return v;
        // 17 隻預設沒有專屬情緒台詞：通用備援，不讓流程開天窗
        return switch (key) {
            case "HAPPY" -> "（心情不錯）";
            case "IRRITATED" -> "（有點不耐煩）";
            case "SCARED" -> "（縮了一下）";
            case "SAD" -> "（低著頭）";
            case "TIRED" -> "（打了個哈欠）";
            case "WAKE" -> "誰？……是你啊。";
            case "REFUSE" -> "現在不想談這個。";
            case "EVADE" -> "……換個話題吧。";
            default -> "";
        };
    }

    public int getAffinity(UUID playerId) {
        return playerId == null ? 0 : affinity.getOrDefault(playerId, 0);
    }

    /** 好感加減唯一入口（程式事件呼叫，夾限 -100~100；負值區間即記仇）。 */
    public int addAffinity(UUID playerId, int delta, String reason) {
        if (playerId == null) return 0;
        int before = getAffinity(playerId);
        // 特質機制：善良正向增益×1.5、冷酷×0.5（至少±1 不吞掉）
        if (delta > 0) delta = Math.max(1, (int) Math.round(delta * Traits.positiveGainMult(traits)));
        int after = Math.max(-100, Math.min(100, before + delta));
        affinity.put(playerId, after);
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] affinity npc={} player={} {}->{} reason={}",
                    data.name, playerId, before, after, reason);
        }
        return after;
    }

    public java.util.List<String> getPinnedMemories() {
        return java.util.List.copyOf(pinnedMemories);
    }

    /** 記憶釘選：只由程式事件呼叫（不叫 LLM 打分），上限 5 條，滿了淘汰最舊。 */
    public void pinMemory(String text) {
        if (text == null || text.isBlank() || pinnedMemories.contains(text)) return;
        pinnedMemories.add(text.strip());
        while (pinnedMemories.size() > 5) pinnedMemories.remove(0);
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] memory pinned npc={} count={} text={}",
                    data.name, pinnedMemories.size(), text.strip());
        }
    }

    /** 1.8.2 贈書學習釘選：上限 5 條滿了淘汰最舊，重複回 false。 */
    public boolean pinBookMemory(String text) {
        if (text == null || text.isBlank() || pinnedMemories.contains(text.strip())) return false;
        pinnedMemories.add(text.strip());
        while (pinnedMemories.size() > 5) pinnedMemories.remove(0);
        return true;
    }

    // ================= 成長系統 =================
    public int getGrowthXp() { return growthXp; }
    public int getGrowthLevel() { return Growth.levelForXp(growthXp); }
    public int getWeaknessThunder() { return weaknessThunder; }
    public int getWeaknessDark() { return weaknessDark; }
    public int getWeaknessWater() { return weaknessWater; }

    public String growthInfo() {
        int level = getGrowthLevel();
        int toNext = Growth.xpToNextLevel(growthXp);
        return data.name + " 成長：等級=" + level + "/" + Growth.MAX_LEVEL
                + " 經驗=" + growthXp + (toNext < 0 ? "（滿級）" : "（下一級還差 " + toNext + "）")
                + " 弱點 雷=" + weaknessThunder + " 黑暗=" + weaknessDark + " 水=" + weaknessWater
                + " 已克服=" + growthWeaknessReductions + "級"
                + " 血量=" + String.format("%.0f/%.0f", getHealth(), getMaxHealth())
                + " 裝備=" + equipmentSummary();
    }

    /** 經驗唯一入口（程式事件呼叫）：升階套屬性加成＋弱點克服＋釘選記憶＋log。回傳升了幾級。 */
    public int gainGrowthXp(int amount, String reason) {
        if (amount <= 0 || this.level().isClientSide) return 0;
        int beforeLevel = getGrowthLevel();
        growthXp = Growth.clampXp(growthXp + amount);
        int afterLevel = getGrowthLevel();
        LOGGER.info("[MyNPC] growth xp npc={} +{} xp={} level={}->{} reason={}",
                data.name, amount, growthXp, beforeLevel, afterLevel, reason);
        if (afterLevel > beforeLevel) {
            patienceMax = Math.min(120, patienceMax
                    + Growth.patienceMaxBonus(afterLevel) - Growth.patienceMaxBonus(beforeLevel));
            applyGrowthAttributes();
            // 升階補滿新增血量（不回滿整條，只補加成差額）
            float bonusHp = (float) (Growth.maxHealthBonus(afterLevel) - Growth.maxHealthBonus(beforeLevel));
            if (bonusHp > 0) this.setHealth(Math.min(this.getMaxHealth(), this.getHealth() + bonusHp));
            pinMemory("第 " + gameDay() + " 天，我成長到 " + afterLevel + " 級，覺得自己比以前穩重了");
            emotionEvent("quest-complete");
            LOGGER.info("[MyNPC] growth levelup npc={} level={} patienceMax={} maxHealth={} attack={}",
                    data.name, afterLevel, patienceMax, getMaxHealth(),
                    this.getAttributeValue(Attributes.ATTACK_DAMAGE));
            applyWeaknessGrowth();
        }
        return afterLevel - beforeLevel;
    }

    /** 第 3/5 級各克服一級最高弱點（同級優先水>雷>黑暗，凱的招牌先被克服）。 */
    private void applyWeaknessGrowth() {
        int desired = Growth.weaknessReductionsForLevel(getGrowthLevel());
        while (growthWeaknessReductions < desired) {
            String which;
            int before, after;
            if (weaknessWater > 0 && weaknessWater >= weaknessThunder && weaknessWater >= weaknessDark) {
                before = weaknessWater; weaknessWater--; after = weaknessWater; which = "怕水";
            } else if (weaknessThunder > 0 && weaknessThunder >= weaknessDark) {
                before = weaknessThunder; weaknessThunder--; after = weaknessThunder; which = "怕打雷";
            } else if (weaknessDark > 0) {
                before = weaknessDark; weaknessDark--; after = weaknessDark; which = "怕黑";
            } else {
                break; // 沒弱點可克服，不消耗次數（之後新增弱點仍可克服）
            }
            growthWeaknessReductions++;
            applyWaterMalus();
            pinMemory("我慢慢克服了" + which + "，現在沒以前那麼怕了");
            LOGGER.info("[MyNPC] growth weakness reduced npc={} which={} {}->{} reductions={} waterMalus={}",
                    data.name, which, before, after, growthWeaknessReductions, getWaterMalus());
        }
    }

    /** 成長屬性：血量 20+加成、攻擊（老兵 7/一般 4）+加成。耐心上限在 applyDepthPreset/升階時處理。 */
    private void applyGrowthAttributes() {
        int level = getGrowthLevel();
        var hp = this.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) hp.setBaseValue(baseMaxHealth + Growth.maxHealthBonus(level));
        var dmg = this.getAttribute(Attributes.ATTACK_DAMAGE);
        if (dmg != null) dmg.setBaseValue((Traits.has(traits, "veteran") ? 7.0D : 4.0D) + Growth.attackBonus(level));
        if (this.getHealth() > this.getMaxHealth()) this.setHealth(this.getMaxHealth());
    }

    public String equipmentSummary() {
        StringBuilder sb = new StringBuilder();
        for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            ItemStack st = this.getItemBySlot(slot);
            if (!st.isEmpty()) {
                if (!sb.isEmpty()) sb.append(" ");
                sb.append(slot.getName()).append("=")
                        .append(BuiltInRegistries.ITEM.getKey(st.getItem()));
            }
        }
        return sb.isEmpty() ? "無" : sb.toString();
    }

    /** 生成時套用模板深度預設（耐心滿、情緒平靜、作息/弱點/台詞複製進活體）。 */
    public void applyDepthPreset(DepthPreset preset) {
        DepthPreset d = preset == null ? DepthPreset.DEFAULT : preset.clamped();
        setTraits(d.traits());
        // 特質機制：健談耐心+20、寡言-15
        this.patienceMax = Math.max(10, Math.min(120, d.patienceMax() + Traits.patienceMaxDelta(traits) + Growth.patienceMaxBonus(getGrowthLevel())));
        this.patience = this.patienceMax;
        this.patienceByPlayer.clear();
        this.temperament = d.temperament();
        this.schedule = d.schedule();
        this.weaknessThunder = d.weaknessThunder();
        this.weaknessDark = d.weaknessDark();
        this.weaknessWater = d.weaknessWater();
        this.weaknessFire = d.weaknessFire();
        this.weaknessMonster = d.weaknessMonster();
        applyWaterMalus();
        applyGrowthAttributes();
        this.emotionLines = d.emotionLines();
        this.emotion = Depth.Emotion.CALM;
        this.emotionIntensity = 0;
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] depth preset applied npc={} patienceMax={} temperament={} weakThunder={} weakDark={} weakWater={} waterMalus={} traits={}",
                    data.name, patienceMax, temperament, weaknessThunder, weaknessDark, weaknessWater, getWaterMalus(), Traits.names(traits));
            LOGGER.info("[MyNPC] depth weaknessFire npc={} weakFire={}", data.name, weaknessFire);
        }
    }

    /** 目前作息時段（被吵醒期間不算睡覺；跟隨優先於作息由呼叫端判斷）。 */
    public Depth.Phase currentPhase() {
        if (!(this.level() instanceof ServerLevel sl)) return Depth.Phase.WORK;
        if (!RelationService.rule(sl, "schedule")) return Depth.Phase.WORK; // 法則：作息關閉不睡
        if (orderDuty.onDuty()) return Depth.Phase.WORK; // 奉命守點或集火：日夜都在崗，不去散步也不去睡
        if (sl.getGameTime() < awakenedUntilTick) return Depth.Phase.REST;
        return effectivePhaseAt(dayTimeOf(sl));
    }

    /** 夜哨晚上站崗不睡、白天休息；其餘照作息表。 */
    public boolean isNightWatch() { return "NIGHT_WATCH".equals(placeRole); }
    /** alpha1.11 是否綁在店家（場所）期間：不接個人僱傭。 */
    public boolean isPlaceBound() {
        return com.example.mynpc.core.PlaceModel.hireBlockedByPlace(placeId);
    }
    /** 面板僱傭鈕顯示用：綁店家期間不接新僱傭所以隱藏（canHire 原始設定不動，解綁自動恢復）。
     *  例外：已僱傭給該玩家者（先僱後綁店）仍要看得到鈕才能解僱/續約，不因綁店被鎖死。 */
    public boolean hireButtonVisible() { return canHire && !isPlaceBound(); }
    public boolean hireButtonVisible(UUID playerId) {
        return isHiredBy(playerId) || hireButtonVisible();
    }
    /** alpha1.11 夜哨夜間站崗中：主動攻擊哨點周邊敵對怪。 */
    /** 測試/診斷：指定時刻夜哨是否會主動攻擊該目標（夜間站崗+哨點16格內）。 */
    public boolean nightWatchWouldAttackAt(LivingEntity target, long dayTime) {
        if (!com.example.mynpc.core.PlaceModel.nightWatchDutyActive(isNightWatch(),
                effectivePhaseAt(dayTime) == Depth.Phase.WORK, canFight(), isHired())) return false;
        BlockPos post = postPos != null ? postPos : blockPosition();
        return GuardDuty.within(target, post, profile().aggroRange());
    }
    public boolean nightWatchDutyActive() {
        // alpha6.1 已派夜哨就打，不被 canFight 二次擋（資格派工時已驗）
        return com.example.mynpc.core.NightPolicy.nightWatchDuty(
                isNightWatch(), currentPhase() == Depth.Phase.WORK, isHired());
    }
    /** alpha6.1 夜班守衛：守夜作息的戰鬥職業（凱）入夜主動打哨點周邊怪。 */
    public boolean nightGuardActive() {
        return level() instanceof ServerLevel sl && com.example.mynpc.core.NightPolicy.nightGuardActive(
                canFight(), isHired(), nightWatchDutyActive() || currentPhase().name().equals("WORK"), dayTimeOf(sl));
    }
    public boolean hasOpenDoorGoal() {
        return goalSelector.getAvailableGoals().stream().anyMatch(g -> g.getGoal() instanceof OpenDoorGoal);
    }
    public String nightDiagLine() { return NightDiag.line(this); }
    public String doorDiag() { return DoorCoordinator.diag(this); }
    public Depth.Phase effectivePhaseAt(long dayTime) {
        return Depth.effectivePhase(schedule, dayTime, isNightWatch());
    }

    public boolean isSleepPhase() {
        return currentPhase() == Depth.Phase.SLEEP && getBehavior() != Behavior.FOLLOW
                && !isHired() && !isNightWatch(); // 合約中/夜哨不睡（夜哨時段本就不含SLEEP，雙保險）
    }
    // alpha1.16 單一權威狀態：所有「該做/不該做」查這裡，不再各存布林
    private final com.example.mynpc.core.NpcStateMachine.Tracker stateTracker =
            new com.example.mynpc.core.NpcStateMachine.Tracker();
    public com.example.mynpc.core.NpcStateMachine.PrimaryState primaryState() {
        var ph = switch (currentPhase()) {
            case WORK -> com.example.mynpc.core.NpcStateMachine.DutyPhase.WORK;
            case REST -> com.example.mynpc.core.NpcStateMachine.DutyPhase.REST;
            case SLEEP -> com.example.mynpc.core.NpcStateMachine.DutyPhase.SLEEP; };
        boolean crisis = getTarget() != null && getTarget().isAlive()
                || (level() instanceof ServerLevel sl && sl.getGameTime() < fleeUntilTick);
        var next = com.example.mynpc.core.NpcStateMachine.decide(
            new com.example.mynpc.core.NpcStateMachine.Inputs(isAlive(), crisis, isHired(),
                isConversing() || tradingPlayer != null, isNightWatch(), routePoints.size() >= 2,
                // hasHome=會找床睡：有錨點，或有行為會跑 sleepBehavior 就近找床（住家無店員）；
                // Behavior.NONE 不跑睡覺行為才是 OFF_DUTY。以前只看 sleepPos/homePos，
                // 住家無店員走去床邊時狀態是 OFF_DUTY（可閒聊/接僱傭），與真行為不符。
                // alpha5.3：除臨時事件 NPC 外人人晚上找床睡（含住家無、行為 NONE），
                // 不再漏成 OFF_DUTY 站外面發呆講話
                ph, !ephemeral, isSleeping()));
        if (level() instanceof ServerLevel sl) stateTracker.transition(next, sl.getGameTime(), false);
        return stateTracker.current() == com.example.mynpc.core.NpcStateMachine.PrimaryState.IDLE
                && next != com.example.mynpc.core.NpcStateMachine.PrimaryState.IDLE
                ? next : stateTracker.current();
    }
    public boolean canDoNow(com.example.mynpc.core.NpcStateMachine.Action a) {
        return com.example.mynpc.core.NpcStateMachine.canDo(primaryState(), a);
    }
    // Phase3 Brain接線（適配器持有決策核心，實體只傳物理真值）
    private final BrainAdapter brainAdapter = new BrainAdapter();
    public void brainTick(ServerLevel level) { long now = level.getGameTime();
        if (now % 20 == Math.floorMod(getUUID().hashCode(), 20)) brainAdapter.tick(now, dayTimeOf(level), data.name, isNightWatch(), isHired(), ephemeral, schedule.workStart(), schedule.workEnd(), schedule.sleepStart(), isAlive(), getTarget() != null && getTarget().isAlive(), isConversing() || tradingPlayer != null, routePoints.size() >= 2, atAssignedStandSpot(), isSleeping(), level.getNearestPlayer(this, 6.0D) != null); }
    public boolean brainCanDo(com.example.mynpc.core.brain.NpcBrain.Act act) { return brainAdapter.canDo(data.name, isNightWatch(), isHired(), ephemeral, schedule.workStart(), schedule.workEnd(), schedule.sleepStart(), primaryState(), atAssignedStandSpot(), isSleeping(), act, level() instanceof ServerLevel sl ? sl.getGameTime() : 0L); }
    /** 3B 移動單一入口：全實體只准經此下導航，過Brain MOVE閘門。 */
    public boolean brainMoveTo(double x, double y, double z, double speed) { return DoorCoordinator.move(this, x, y, z, speed, brainCanDo(com.example.mynpc.core.brain.NpcBrain.Act.MOVE)); }
    public boolean brainMoveTo(net.minecraft.world.entity.Entity t, double speed) { return DoorCoordinator.move(this, t, speed, brainCanDo(com.example.mynpc.core.brain.NpcBrain.Act.MOVE)); }
    public String brainDecisionSummary() { return level() instanceof ServerLevel sl ? brainAdapter.summaryOrTick(sl.getGameTime(), dayTimeOf(sl), data.name, isNightWatch(), isHired(), ephemeral, schedule.workStart(), schedule.workEnd(), schedule.sleepStart(), isAlive(), getTarget() != null && getTarget().isAlive(), isConversing() || tradingPlayer != null, routePoints.size() >= 2, atAssignedStandSpot(), isSleeping(), sl.getNearestPlayer(this, 6.0D) != null) : brainAdapter.summary(); }
    static long dayTimeOf(ServerLevel level) { return level.getDayTime(); }
    // 狀態機真行為計數（daytest/診斷讀）：擋下次數、擋下沒給原因次數、違規組合次數
    private int stateBlockedCount = 0, stateSilentCount = 0, illegalObservedCount = 0;
    private long lastIllegalLogTick = -1200;
    public int stateBlockedCount() { return stateBlockedCount; }
    public int stateSilentCount() { return stateSilentCount; }
    public int illegalObservedCount() { return illegalObservedCount; }
    public int stateFlipsLastMinute() {
        return this.level() instanceof ServerLevel sl
                ? stateTracker.flipsLastMinute(sl.getGameTime()) : 0;
    }
    public int stateMaxFlipsPerMinute() { return stateTracker.maxFlipsPerMinute(); }
    /** 玩家入口被狀態擋下時記帳：reason 空白=靜默失敗，計 silent 並在 log 標出來。 */
    private void noteStateRefusal(String what, String reason) {
        stateBlockedCount++;
        if (reason == null || reason.isBlank()) stateSilentCount++;
        LOGGER.info("[MyNPC] state blocked npc={} what={} state={} reason={} blocked={} silent={}",
                data.name, what, primaryState(), reason, stateBlockedCount, stateSilentCount);
    }
    /** 每秒稽核違規組合：計數＋節流log，夜哨站崗躺床叫醒自癒。 */
    private void stateAuditTick(ServerLevel level) {
        long now = level.getGameTime();
        if (now % 20 != Math.floorMod(getUUID().hashCode(), 20)) return;
        var st = primaryState();
        if (!BrainAdapter.illegal(st, isNightWatch(), isHired(), isSleeping(),
                tradingPlayer != null, getTarget() != null && getTarget().isAlive())) return;
        illegalObservedCount++;
        if (now - lastIllegalLogTick >= 1200) { lastIllegalLogTick = now;
            LOGGER.warn("[MyNPC] state illegal npc={} state={} count={} {}", data.name, st,
                    illegalObservedCount, brainDecisionSummary()); }
        if (isSleeping() && isNightWatch() && nightWatchDutyActive()) stopSleeping();
    }

    /** 扣耐心（全域，舊呼叫相容）：所有玩家那份一起扣。 */
    public int drainPatience(int amount, String reason) {
        return drainPatience(null, amount, reason);
    }

    /** 1.4：扣某玩家那份耐心，其他玩家不受影響。playerId null=全員。 */
    public int drainPatience(UUID playerId, int amount, String reason) {
        // 法則：耐心關閉不消耗（恢復照常）
        if (amount > 0 && this.level() instanceof ServerLevel sl
                && !RelationService.rule(sl, "patience")) {
            return getPatience(playerId);
        }
        if (playerId == null) {
            if (patienceByPlayer.isEmpty()) patienceByPlayer.put(new UUID(0, 0), patience);
            patienceByPlayer.replaceAll((k, v) -> Math.max(0, Math.min(patienceMax, v - amount)));
            syncGlobalPatience();
            if (!this.level().isClientSide) {
                LOGGER.info("[MyNPC] patience npc={} global={} max={} reason={}", data.name, patience, patienceMax, reason);
            }
            return patience;
        }
        int before = getPatience(playerId);
        int after = Math.max(0, Math.min(patienceMax, before - amount));
        patienceByPlayer.put(playerId, after);
        if (amount > 0) retaliateWarnings(playerId, before, after);
        // 1.11 行為模塊：壞脾氣＋耐心被惹到歸零 -> 先前搖警告再攻擊惹他的人（好脾氣只拒絕不動手）
        if (before > 0 && after == 0 && amount > 0) maybeRetaliate(playerId, reason);
        syncGlobalPatience();
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] patience npc={} player={} {}->{} max={} reason={}",
                    data.name, playerId, before, after, patienceMax, reason);
        }
        return after;
    }

    /**
     * 1.11.1 兩段警告（組長紅線）：耐心跨過 30 第 1 警告、跨過 10 第 2 警告，
     * 只警告惹他的人本人；耐心恢復到門檻以上就重置，下次重新警告。
     * 單次從高處直接扣到 0 也會依序補齊兩段警告（不跳過）。
     */
    private void retaliateWarnings(UUID playerId, int before, int after) {
        if (playerId == null || !(this.level() instanceof ServerLevel sl)) return;
        if (!hasModule("retaliate") || !isBadTemper()) return;
        // 門檻取絕對值與比例較低者：耐心上限只有 25 的壞脾氣（如凱）也要有兩段警告
        int warn1At = Math.min(30, (int) Math.ceil(patienceMax * 0.6));
        int warn2At = Math.min(10, (int) Math.ceil(patienceMax * 0.25));
        int stage = retaliateWarnStageByPlayer.getOrDefault(playerId, 0);
        if (after > warn1At) stage = 0;
        else if (after > warn2At && stage > 1) stage = 1;
        if (before > warn1At && after <= warn1At && stage < 1) {
            stage = 1;
            warnPlayer(sl, playerId, "喂，夠了喔。再煩下去我可不客氣。");
            LOGGER.info("[MyNPC] behavior retaliate warn npc={} player={} stage=1 patience={}",
                    data.name, playerId, after);
        }
        if (before > warn2At && after <= warn2At && stage < 2) {
            stage = 2;
            warnPlayer(sl, playerId, "我警告你最後一次。住手，不然我動手了。");
            LOGGER.info("[MyNPC] behavior retaliate warn npc={} player={} stage=2 patience={}",
                    data.name, playerId, after);
        }
        retaliateWarnStageByPlayer.put(playerId, stage);
    }

    void warnPlayer(ServerLevel sl, UUID playerId, String line) {
        if (sl.getEntity(playerId) instanceof ServerPlayer sp) {
            sp.sendSystemMessage(Component.literal(
                    "<" + ChatService.sanitize(data.name, 32) + "> "
                            + ChatService.sanitize(line, 200)));
        }
    }

    public boolean isRetaliateTarget(LivingEntity t) {
        return t != null && retaliateTargetUuid != null && t.getUUID().equals(retaliateTargetUuid);
    }

    /**
     * 1.11.1 惹毛就打（組長紅線版）：模塊開＋壞脾氣＋對該玩家耐心歸零才進入前搖。
     * 前搖 1.5 秒（拔武器警告、強關交易/對話）後才攻擊；預設不致命：
     * 最多 6 下、玩家血量 <=4（2 心）停手、追擊 30 秒、距離 >20 格收手。
     * 1.16.2 真機回報「打兩下就不打了」：舊上限 3 下＋低血停手太早收手，
     * 放寬到 6 下並在收手時明講原因；冷卻中再被打會重新自衛（升級）。
     * 玩家在前搖/攻擊期間反擊才升級自衛解除限制。結束後對該玩家冷卻 2 分鐘。
     * 不打僱主/創造/旁觀/和平模式，好感 >=50 只怒吼拒聊，法則反擊關閉不打。
     */
    public void maybeRetaliate(UUID provokerId, String reason) {
        maybeRetaliate(provokerId, reason, false);
    }
    public void maybeRetaliate(UUID provokerId, String reason, boolean force) {
        if (provokerId == null || this.level().isClientSide) return;
        if (!(this.level() instanceof ServerLevel sl)) return;
        if (!hasModule("retaliate") || !isBadTemper()) return;
        if (getPatience(provokerId) > 0) return;
        if (!RelationService.rule(sl, "retaliate")) return;
        if (provokerId.equals(employerUuid)) return;
        if (retaliateTargetUuid != null) return; // 已在前搖/攻擊中，不重入
        long now = sl.getGameTime();
        boolean inCooldown = now < retaliateCooldownByPlayer.getOrDefault(provokerId, -1L);
        if (inCooldown && !force) return; // force=冷卻中又被打，自衛不被冷卻擋
        Entity e = sl.getEntity(provokerId);
        if (!(e instanceof LivingEntity target) || !target.isAlive() || target == this) return;
        if (target instanceof Player pl && (pl.isCreative() || pl.isSpectator())) return;
        if (sl.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL
                || getAffinity(provokerId) >= 50) {
            warnPlayer(sl, provokerId, "夠了！給我滾，我不想再看到你！");
            retaliateCooldownByPlayer.put(provokerId, now + 600);
            // 降級不動手也要補耐心保底，否則耐心停在 0 永遠拒聊（紅線驗證抓到）
            patienceByPlayer.put(provokerId,
                    Math.min(patienceMax, Math.max(getPatience(provokerId), 25)));
            retaliateWarnStageByPlayer.put(provokerId, 1);
            syncGlobalPatience();
            LOGGER.info("[MyNPC] behavior retaliate downgraded npc={} target={} reason={} peaceful={} affinity={}",
                    data.name, target.getName().getString(), reason,
                    sl.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL,
                    getAffinity(provokerId));
            return;
        }
        retaliateTargetUuid = provokerId;
        retaliateWindupUntilTick = now + 30; // 1.5 秒前搖
        retaliateUntilTick = retaliateWindupUntilTick + 600; // 追擊上限 30 秒
        retaliateHits = 0;
        retaliateEscalated = inCooldown && force; // 收手後還打他=自衛升級，不再留手
        if (this.isSleeping()) this.stopSleeping();
        setEmotion(Depth.Emotion.IRRITATED, 3, "retaliate");
        // 前搖當下強關交易與對話，不讓玩家卡在視窗裡被打（紅線）：
        // 惹他的人、正在交易的人、正在對話的人可能是不同玩家，全部都要關。
        boolean closedTrade = tradingPlayer instanceof ServerPlayer;
        if (tradingPlayer instanceof ServerPlayer sp) sp.closeContainer();
        setTradingPlayer(null);
        currentOffers = null;
        offerStates.clear();
        boolean closedChat = false;
        java.util.Set<UUID> toClose = new java.util.LinkedHashSet<>();
        toClose.add(provokerId);
        if (conversingWith != null) toClose.add(conversingWith);
        for (UUID id : toClose) {
            if (sl.getEntity(id) instanceof ServerPlayer sp2) {
                closedChat |= ChatService.forceCloseUi(sp2, this);
                sp2.closeContainer();
            }
        }
        conversingWith = null;
        LOGGER.info("[MyNPC] behavior retaliate forceclose npc={} closedTrade={} closedChat={} tradingPlayer=null conversingWith=null",
                data.name, closedTrade, closedChat);
        this.getNavigation().stop();
        this.getLookControl().setLookAt(target, 30.0F, 30.0F);
        LOGGER.info("[MyNPC] behavior retaliate windup npc={} target={} reason={} temperament={} patience=0 windupTicks=30 nonLethal=true",
                data.name, target.getName().getString(), reason, temperament);
        warnPlayer(sl, provokerId, "夠了！你惹毛我了！（他舉起了武器）");
    }

    /** 前搖結束才真正索敵；期間目標消失/走遠/和平模式就收手進冷卻。由 tick 呼叫。 */
    private void retaliateTick(ServerLevel sl) {
        if (retaliateTargetUuid == null) return;
        long now = sl.getGameTime();
        Entity e = sl.getEntity(retaliateTargetUuid);
        if (!(e instanceof LivingEntity target) || !target.isAlive()
                || this.distanceToSqr(target) > 20.0D * 20.0D
                || sl.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL
                || (target instanceof Player pl && (pl.isCreative() || pl.isSpectator()))) {
            // 和平/創造/旁觀中途切換也立刻收手（紅線，不只開始時檢查）
            endRetaliate(sl, "target-gone-far-peaceful-or-creative");
            return;
        }
        if (now < retaliateWindupUntilTick) {
            this.getNavigation().stop();
            this.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (this.getTarget() == target) this.setTarget(null); // 前搖不攻擊
            return;
        }
        if (!retaliateEscalated
                && (retaliateHits >= 6 || target.getHealth() <= 4.0F || now >= retaliateUntilTick)) {
            endRetaliate(sl, retaliateHits >= 6 ? "hit-limit"
                    : target.getHealth() <= 4.0F ? "low-hp" : "timeout");
            return;
        }
        if (this.getTarget() != target) this.setTarget(target);
    }

    private void endRetaliate(ServerLevel sl, String why) {
        UUID provoker = retaliateTargetUuid;
        if (provoker != null) {
            retaliateCooldownByPlayer.put(provoker, sl.getGameTime() + 600); // 冷卻 30 秒
            if (!retaliateEscalated) warnPlayer(sl, provoker,
                    "這次先放過你。再惹我，我不會只打幾下就停。");
            // 耐心補回保底 25（不超過上限），冷卻期間拒聊但不再攻擊，之後自然恢復
            patienceByPlayer.put(provoker,
                    Math.min(patienceMax, Math.max(getPatience(provoker), 25)));
            retaliateWarnStageByPlayer.put(provoker, 1);
            syncGlobalPatience();
        }
        if (this.getTarget() != null && this.getTarget().getUUID().equals(provoker)) {
            this.setTarget(null);
        }
        LOGGER.info("[MyNPC] behavior retaliate end npc={} target={} why={} hits={} escalated={} cooldownTicks=600 patienceAfter={}",
                data.name, provoker, why, retaliateHits, retaliateEscalated,
                provoker == null ? -1 : getPatience(provoker));
        retaliateTargetUuid = null;
        retaliateWindupUntilTick = -1;
        retaliateUntilTick = -1;
        retaliateHits = 0;
        retaliateEscalated = false;
    }

    /** 設定情緒：新強度 >= 舊強度才覆蓋（小事不蓋大事，設計 1.1）。 */
    public void setEmotion(Depth.Emotion newEmotion, int intensity, String reason) {
        int clamped = Math.max(0, Math.min(4, intensity));
        if (newEmotion == Depth.Emotion.CALM || clamped == 0) {
            emotion = Depth.Emotion.CALM;
            emotionIntensity = 0;
            return;
        }
        if (emotion != Depth.Emotion.CALM && clamped < emotionIntensity) return;
        if (emotion == newEmotion && emotionIntensity == clamped) return;
        emotion = newEmotion;
        emotionIntensity = clamped;
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] emotion npc={} emotion={} intensity={} reason={}",
                    data.name, emotion, emotionIntensity, reason);
        }
    }

    /**
     * 睡覺中被打擾的處理（設計 3.3）：第一次先警告不開對話，
     * 再來一次真的吵醒（耐心 -25、煩躁 2 級）；同一晚第二次吵醒直接拒絕。
     * 回傳 null=可以對話；非 null=要回給玩家的台詞（不開對話）。
     */
    public String wakeCheck() { return wakeCheck(null); }
    public String wakeCheck(UUID playerId) {
        if (!isSleepPhase()) return null;
        if (!(this.level() instanceof ServerLevel sl)) return null;
        long day = dayTimeOf(sl) / 24000L;
        if (day != wakeDay) {
            wakeDay = day;
            wakeCountToday = 0;
            wakeWarnedTick = -1;
        }
        long now = sl.getGameTime();
        // 緊急情況例外：附近有敵對生物或自己受傷，吵醒不扣耐心（設計 3.3）。
        boolean emergency = this.getHealth() < this.getMaxHealth()
                || !sl.getEntitiesOfClass(Monster.class, this.getBoundingBox().inflate(12.0D)).isEmpty();
        if (wakeWarnedTick < 0 || now - wakeWarnedTick > 600) {
            wakeWarnedTick = now;
            String line = emotionLine("WAKE");
            LOGGER.info("[MyNPC] wake warned npc={} emergency={}", data.name, emergency);
            return line.isBlank() ? "……誰啊？（再右鍵一次會真的吵醒他）" : line;
        }
        wakeWarnedTick = -1;
        wakeCountToday++;
        if (wakeCountToday >= 2 && !emergency) {
            LOGGER.info("[MyNPC] wake refused npc={} count={}", data.name, wakeCountToday);
            return "明天再說！";
        }
        awakenedUntilTick = now + 6000;
        if (this.isSleeping()) this.stopSleeping();
        if (!emergency) {
            drainPatience(playerId, Depth.COST_WAKE, "wake");
            setEmotion(Depth.Emotion.IRRITATED, 2, "wake");
        }
        LOGGER.info("[MyNPC] woken npc={} count={} emergency={} patience={}",
                data.name, wakeCountToday, emergency, getPatience(playerId));
        return null;
    }

    /**
     * D1 時間差結算（組長調整 2）：記 lastUpdateGameTime，載入/靠近時一次補算
     * 經過時間的耐心恢復與情緒衰減，不每 tick 累加。檢查頻率每秒一次只是觸發點。
     */
    private void depthTick(ServerLevel level) {
        long now = level.getGameTime();
        if (lastDepthTick < 0) {
            lastDepthTick = now;
            if (lastUpdateGameTime < 0) lastUpdateGameTime = now;
        }
        if (now - lastDepthTick < 20) return;
        lastDepthTick = now;
        long elapsed = Math.max(0, Math.min(now - lastUpdateGameTime, 24000L * 7));
        Depth.Phase phase = currentPhase();
        if (phase != lastPhase) {
            LOGGER.info("[MyNPC] schedule phase npc={} phase={} dayTime={}",
                    data.name, phase, dayTimeOf(level) % 24000L);
            lastPhase = phase;
            // 1.13 防呆：交易/對話開著不切作息（不吵醒、不走開關窗）；結束後下一輪自然切
            boolean interacting = tradingPlayer != null || conversingWith != null;
            if (!interacting && phase != Depth.Phase.SLEEP && this.isSleeping()) this.stopSleeping();
        }
        // 弱點情緒觸發：打雷怕雷者、夜晚怕黑者（設計第 5 節）
        if (level.isThundering() && weaknessThunder >= 2) {
            setEmotion(Depth.Emotion.SCARED, Math.min(3, weaknessThunder), "thunder");
        } else if (dayTimeOf(level) % 24000L >= 13000L && weaknessDark >= 2
                && phase != Depth.Phase.SLEEP) {
            setEmotion(Depth.Emotion.SCARED, Math.min(2, weaknessDark), "dark");
        }
        // 時間差結算：滿一遊戲小時才結算，餘數留在 lastUpdateGameTime 裡。
        long hours = elapsed / Depth.TICKS_PER_HOUR;
        if (hours <= 0) return;
        lastUpdateGameTime += hours * Depth.TICKS_PER_HOUR;
        int regen = Depth.regenPerHour(phase) * (int) Math.min(hours, 24);
        if (regen > 0 && patienceByPlayer.values().stream().anyMatch(v -> v < patienceMax)) {
            patienceByPlayer.replaceAll((k, v) -> Math.min(patienceMax, v + regen));
            int warn1At = Math.min(30, (int) Math.ceil(patienceMax * 0.6));
            int warn2At = Math.min(10, (int) Math.ceil(patienceMax * 0.25));
            patienceByPlayer.forEach((k, v) -> {
                if (v > warn1At) retaliateWarnStageByPlayer.put(k, 0);
                else if (v > warn2At && retaliateWarnStageByPlayer.getOrDefault(k, 0) > 1) {
                    retaliateWarnStageByPlayer.put(k, 1);
                }
            });
            syncGlobalPatience();
            LOGGER.info("[MyNPC] patience regen npc={} patience={} phase={} players={}",
                    data.name, patience, phase, patienceByPlayer.size());
        }
        if (emotionIntensity > 0) {
            int decay = (int) Math.min(hours, 4) * (phase == Depth.Phase.SLEEP ? 2 : 1);
            emotionIntensity -= decay;
            if (emotionIntensity <= 0) {
                emotion = Depth.Emotion.CALM;
                emotionIntensity = 0;
            }
            LOGGER.info("[MyNPC] emotion decay npc={} emotion={} intensity={}",
                    data.name, emotion, emotionIntensity);
        }
    }

    // ================= 第七步 7a-7c =================

    /** 生成時套用交易/任務/秘密（複製進活體，之後改模板不影響這隻）。 */
    public void applyEconomyPreset(EconomyPreset preset) {
        EconomyPreset e = preset == null ? EconomyPreset.EMPTY : preset.clamped();
        tradeStates.clear();
        e.trades().forEach(d -> tradeStates.add(new TradeState(d, 0)));
        questPool = e.quests();
        secrets = e.secrets();
        canTrade = e.canTrade();
        canHire = e.canHire();
        canQuest = !e.quests().isEmpty();
        canRevive = e.canRevive();
        reviveCostTier = e.reviveCostTier();
        permanentDeath = e.permanentDeath();
        if (!"none".equals(e.factionId())) factionId = e.factionId();
        hireDef = e.hire();
        hireLines = e.hireLines();
        bonusItem = e.bonusItem();
        if (!e.equipment().isEmpty()) applyEquipment(e.equipment());
        bonusAffinity = e.bonusAffinity();
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] economy preset applied npc={} trades={} quests={} secrets={} canTrade={} canHire={} hire={}",
                    data.name, tradeStates.size(), questPool.size(), secrets.size(), canTrade, canHire,
                    hireDef == null ? "none" : hireDef.price().count() + "x" + hireDef.durationMinutes() + "min");
        }
    }

    /** 1.7 GUI 選職業：套職業套餐（交易/任務/僱傭/作息），秘密保留個人欄位不覆寫。 */
    public void applyProfessionPackage(com.example.mynpc.platform.config.ProfessionPreset prof) {
        if (prof == null) return;
        java.util.List<EconomyPreset.SecretDef> keepSecrets = secrets;
        boolean priest = "priest".equals(prof.id());
        // 1.14 通用開關：職業 JSON 寫了 canTrade/canHire/canRevive 就尊重它（不再只認 priest）；
        // 沒寫才用舊推導（有交易表=可交易、有僱傭=可僱傭、牧師=可復活且不交易不僱傭）。
        boolean trade = prof.canTrade() != null ? prof.canTrade() && !prof.trades().isEmpty()
                : !prof.trades().isEmpty() && !priest;
        boolean hire = prof.canHire() != null ? prof.canHire() && prof.hire() != null
                : prof.hire() != null && !priest;
        boolean revive = prof.canRevive() != null ? prof.canRevive() : priest;
        if (revive && priest && !interactionsCustomized) { trade = false; hire = false; }
        applyEconomyPreset(new EconomyPreset(
                trade ? prof.trades() : java.util.List.of(), prof.quests(), keepSecrets,
                trade, hire, null, 0,
                hire ? prof.hire() : null, prof.hireLines(), prof.equipment(),
                revive, reviveCostTier, permanentDeath, factionId));
        if (prof.schedule() != null) schedule = prof.schedule();
        if (prof.temperament() != null) temperament = prof.temperament();
        particleSkills = ParticleSkills.normalize(prof.particleSkills());
        if (!this.level().isClientSide && !particleSkills.isEmpty()) {
            LOGGER.info("[MyNPC] particle skills applied npc={} profession={} skills={}",
                    data.name, prof.id(), particleSkills.size());
        }
    }

    public java.util.List<ParticleSkills.ParticleSkill> getParticleSkills() { return particleSkills; }

    /** 1.14 粒子技能發射：server 端、每條依 intervalTicks 限頻、睡覺不發（hurt 除外）、
     *  附近 32 格沒玩家不發（省封包）。粒子只做特效，不造成傷害/狀態。 */
    /** alpha5.4 姿勢判定抽出（daytest 物理斷言直接驗，不等真 tick）：
     *  施法>舉盾>對話點頭>夜裡打瞌睡>站穩偶爾招手（夜哨永不）。 */
    public int computePose(long now) {
      boolean gesture = com.example.mynpc.core.PlaceModel.workGestureActive(placeRole, currentPhase()==Depth.Phase.WORK && !placeId.isBlank(), atAssignedStandSpot(), tradingPlayer!=null || isHired() || getTarget()!=null || isSleeping() || !getNavigation().isDone(), now, getUUID().hashCode()); // 不重查 brain WAVE 冷卻：brain 每秒 tick 會先吃掉 lastWaveTick，玩家≤6格招手恆被自己擋（workGestureActive 已管職位/站位/忙碌/480週期）
      return BrainAdapter.pose(now<poseUntilTick, getOffhandItem().getItem() instanceof net.minecraft.world.item.ShieldItem && getTarget()!=null, (conversingWith!=null && (now/20)%4==0) || (currentPhase()==Depth.Phase.SLEEP && !isNightWatch() && !isHired() && !ephemeral), gesture);
    }
    /** daytest 物理斷言用：立刻跑一輪行為（與 BehaviorGoal 同一路徑）。 */
    public void runBehaviorOnce(ServerLevel level) { runBehavior(level); }

    private void slice2Tick(ServerLevel level){
      long now=level.getGameTime();
      int pose=computePose(now);
      if(this.entityData.get(POSE)!=pose) this.entityData.set(POSE,pose);
      // captain aura every second
      double ar=com.example.mynpc.core.OrgModel.auraRadius(rankValue);
      if(!RelationService.rule(level,"magic")) ar=0; // alpha5.5 隔離開關
      if(ar>0 && now%20==Math.floorMod(getUUID().hashCode(),20) && isAlive() && !isSleepPhase() && !isSleeping()){
        for(CustomNpc ally: level.getEntitiesOfClass(CustomNpc.class,getBoundingBox().inflate(ar),
            a->a!=this&&a.isAlive()&&com.example.mynpc.core.OrgTree.auraApplies(orgId,rankValue,a.orgId,a.rankValue))){ // 光環只給同組織低階
          ally.addEffect(new net.minecraft.world.effect.MobEffectInstance(
            net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE,60,
            com.example.mynpc.core.OrgModel.auraAmp(rankValue),true,false));
          ally.addEffect(new net.minecraft.world.effect.MobEffectInstance(
            net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED,60,0,true,false));
        }
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.ENCHANT,
          getX(),getY()+1.2,getZ(),8,1.2,0.5,1.2,0.02);
      }
      // mage real magic: beam instant + bolt projectile-like particles, no terrain damage, friendly exempt
      LivingEntity t=getTarget();
      if(RelationService.rule(level,"magic")&&isMage()&&t!=null&&t.isAlive()&&now>=nextMagicTick&&!isSleepPhase()&&!isSleeping()&&tradingPlayer==null
          &&distanceToSqr(t)<=24*24&&hasLineOfSight(t)){
        boolean friendlyTarget=t instanceof CustomNpc cn
          &&com.example.mynpc.core.OrgModel.magicFriendlyExempt(orgId,cn.orgId,squadId,cn.squadId);
        if(!friendlyTarget){
          boolean beam=(now/40)%2==0;
          nextMagicTick=now+com.example.mynpc.core.OrgModel.magicCooldown(beam?"beam":"bolt");
          poseUntilTick=now+15;
          getLookControl().setLookAt(t,30f,30f);
          Vec3 from=position().add(0,1.4,0), to=t.position().add(0,t.getBbHeight()*0.6,0);
          int steps=beam?24:12;
          for(int i=0;i<=steps;i++){Vec3 v=from.lerp(to,i/(double)steps);
            level.sendParticles(beam?net.minecraft.core.particles.ParticleTypes.END_ROD
              :net.minecraft.core.particles.ParticleTypes.WITCH,v.x,v.y,v.z,beam?2:3,0.05,0.05,0.05,0.01);}
          t.hurt(level.damageSources().magic(),com.example.mynpc.core.OrgModel.magicDamage(beam?"beam":"bolt"));
          playSound(net.minecraft.sounds.SoundEvents.EVOKER_CAST_SPELL,0.8f,1.2f);
          LOGGER.info("[MyNPC] magic npc={} kind={} target={}",data.name,beam?"beam":"bolt",t.getName().getString());
        }
      }
    }
    private void particleSkillTick(ServerLevel level) {
        if (!RelationService.rule(level, "particles")) return; // alpha5.5 隔離開關
        if (particleSkills.isEmpty() || !this.isAlive()) return;
        long now = level.getGameTime();
        if (now < nextParticleSkillTick) return;
        nextParticleSkillTick = now + 10; // 最快每 0.5 秒檢查一輪
        if (level.getNearestPlayer(this, 32.0D) == null) return;
        boolean sleeping = currentPhase() == Depth.Phase.SLEEP && getBehavior() != Behavior.FOLLOW;
        long dayTime = dayTimeOf(level) % 24000L;
        for (ParticleSkills.ParticleSkill sk : particleSkills) {
            // 錯開：用實體 id 當相位，避免同職業一群人同 tick 一起噴
            if ((now + this.getId()) % sk.intervalTicks() >= 10) continue;
            boolean fire = switch (sk.trigger()) {
                case "ambient" -> !sleeping;
                case "work" -> !sleeping && currentPhase() == Depth.Phase.WORK;
                case "night" -> !sleeping && dayTime >= 13000L;
                case "combat" -> this.getTarget() != null && this.getTarget().isAlive();
                case "hurt" -> this.hurtTime > 0;
                case "low_health" -> !sleeping && this.getHealth() <= this.getMaxHealth() * 0.3F;
                default -> false;
            };
            if (!fire) continue;
            var type = particleType(sk.particle());
            if (type == null) continue;
            level.sendParticles(type, this.getX(), this.getY() + sk.yOffset(), this.getZ(),
                    sk.count(), sk.radius(), 0.4D, sk.radius(), sk.speed());
        }
    }

    private static final java.util.Map<String, net.minecraft.core.particles.SimpleParticleType>
            PARTICLE_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private static net.minecraft.core.particles.SimpleParticleType particleType(String name) {
        return PARTICLE_CACHE.computeIfAbsent(name, n -> {
            try {
                Object v = net.minecraft.core.particles.ParticleTypes.class
                        .getField(n.toUpperCase(java.util.Locale.ROOT)).get(null);
                return v instanceof net.minecraft.core.particles.SimpleParticleType spt ? spt : null;
            } catch (Exception e) { return null; }
        });
    }

    /** 1.8.4 牧師保底套餐：職業模板查不到時也清交易/僱傭、開復活。 */
    public void applyPriestFallback() {
        setProfession("牧師");
        setProfessionId("priest", 16);
        try { setBehavior(Behavior.SCHEDULE, null); } catch (Exception ignored) { }
        java.util.List<EconomyPreset.SecretDef> keepSecrets = secrets;
        applyEconomyPreset(new EconomyPreset(List.of(), List.of(), keepSecrets,
                false, false, null, 0, null, java.util.Map.of(), java.util.Map.of(),
                true, reviveCostTier, permanentDeath, factionId));
    }

    /** 牧師不交易（復活走復活選單，不走交易介面）；舊存檔殘留 trades 也擋。 */
    public boolean isPriest() { return canRevive || "priest".equals(professionId) || "priest_anser".equals(templateId) || (data != null && data.profession != null && data.profession.contains("牧師")); }
    public boolean hasTrades() { return canTrade() && !tradeStates.isEmpty(); }

    /**
     * 打烊判定（1.8.1）：依作息表原始時段，不看「被吵醒」與跟隨例外——
     * 吵醒商人可以聊天，但不能因此半夜開店交易。工作時段外（休息/睡覺）
     * 一律打烊。回空字串=可交易；非空=白話原因（給 GUI 灰按鈕與拒絕台詞共用）。
     * 作息法則關閉時不打烊（玩家自己關的）。
     */
    public String tradeClosedReason() {
        if (!hasTrades()) return "";
        if (this.isSleeping()) return "他睡了，明早再來。"; // 躺床中一律不開店（作息法則關閉也一樣）
        if (!(this.level() instanceof ServerLevel sl)) return "";
        if (!RelationService.rule(sl, "schedule")) {
            // 作息法則關閉=不打烊，但僱傭/危機/站崗/死亡仍由狀態機擋
            var st = primaryState();
            return com.example.mynpc.core.NpcStateMachine.canDo(st,
                    com.example.mynpc.core.NpcStateMachine.Action.TRADE)
                    || st == com.example.mynpc.core.NpcStateMachine.PrimaryState.OFF_DUTY
                    || st == com.example.mynpc.core.NpcStateMachine.PrimaryState.GO_HOME
                    || st == com.example.mynpc.core.NpcStateMachine.PrimaryState.SLEEPING
                    ? "" : com.example.mynpc.core.NpcStateMachine.blockReason(st,
                            com.example.mynpc.core.NpcStateMachine.Action.TRADE);
        }
        Depth.Phase phase = effectivePhaseAt(dayTimeOf(sl));
        if (phase == Depth.Phase.WORK) {
            // 狀態機真管交易：上班時段但僱傭中/危機/站崗/已死照樣不開店
            // （以前只看時段，僱傭中的商人跟著僱主還能開交易、打架中也能賣）。
            // 交易已開著時狀態是 INTERACTING，canDo TRADE 為真，不會誤關自己。
            var st = primaryState();
            return com.example.mynpc.core.NpcStateMachine.canDo(st,
                    com.example.mynpc.core.NpcStateMachine.Action.TRADE) ? ""
                    : com.example.mynpc.core.NpcStateMachine.blockReason(st,
                            com.example.mynpc.core.NpcStateMachine.Action.TRADE);
        }
        // 往後掃作息表找下次進入工作時段的時間（休息後可能直接接睡覺，不能只看 workStart）
        long t = Math.floorMod(dayTimeOf(sl), 24000L);
        long reopen = t + 24000L;
        for (long off = 0; off <= 24000L; off += 100L) {
            if (effectivePhaseAt(t + off) == Depth.Phase.WORK) { reopen = t + off; break; }
        }
        int openHour = (int) ((Math.floorMod(reopen, 24000L) / 1000L + 6) % 24);
        String when = (reopen >= 24000L ? "明天 " : "今天 ")
                + String.format("%02d:00", openHour) + " 開店再來。";
        return phase == Depth.Phase.SLEEP
                ? "睡覺中，打烊了。" + when
                : "打烊了（休息時間）。" + when;
    }
    /** 交易開關：GUI 明確多選過以選單為準（可與復活同時開）；沒選過沿用舊防線，牧師不交易。 */
    public boolean canTrade() { return canTrade && (interactionsCustomized || !isPriest()); }
    public int tradeCount() { return tradeStates.size(); }
    public int getTemperament() { return temperament; }
    public void setTemperament(int v) { temperament = Math.max(0, Math.min(4, v)); }

    /** 1.12 作息自訂：選單/指令套用（職業套餐之後，玩家選的贏）。存既有 Schedule NBT。 */
    public void setSchedule(com.example.mynpc.core.Depth.Schedule s) {
        if (s == null) return;
        schedule = s.clamped();
        lastPhase = null;
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] schedule set npc={} work={}-{} rest={}-{} sleep={}-{} phase={}",
                    data.name, schedule.workStart(), schedule.workEnd(), schedule.restStart(),
                    schedule.restEnd(), schedule.sleepStart(), schedule.sleepEnd(), currentPhase());
        }
    }

    /** 1.12 交易表自訂；空表=不賣東西。舊防線：沒在互動選單明確開交易的牧師清表永不賣麵包；
     *  1.15 明確多選交易＋復活者照選單賣。只改表不動 canTrade 開關。存既有 Trades NBT。 */
    public void setCustomTrades(java.util.List<EconomyPreset.TradeDef> defs) {
        tradeStates.clear();
        if ((interactionsCustomized || !isPriest()) && defs != null) {
            // 1.13 防呆：綠寶石換綠寶石（套利）丟棄；同物品只留最便宜一筆
            java.util.Map<String, EconomyPreset.TradeDef> best = new java.util.LinkedHashMap<>();
            for (EconomyPreset.TradeDef d0 : defs) {
                EconomyPreset.TradeDef d = d0.clamped();
                if ("minecraft:emerald".equals(d.buy().item())
                        && "minecraft:emerald".equals(d.sell().item())) continue;
                best.merge(d.sell().item(), d,
                        (a, b) -> a.buy().count() <= b.buy().count() ? a : b);
            }
            best.values().stream().limit(24)
                    .forEach(d -> tradeStates.add(new TradeState(d, 0)));
        }
        // 只改交易表、不翻 canTrade 開關：開關由互動選單/職業套餐決定。
        // 以前依表重算會讓「明確關交易（尤其牧師）」者一編輯交易表就被打開賣東西，繞過不賣設定。
        currentOffers = null;
        offerStates.clear();
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] trades set npc={} trades={} canTrade={} priest={}",
                    data.name, tradeStates.size(), canTrade, isPriest());
        }
    }

    /** 目前交易表快照（編輯預填/指令查詢用）。 */
    public java.util.List<EconomyPreset.TradeDef> tradeDefs() {
        return tradeStates.stream().map(st -> st.def).toList();
    }
    public boolean canHire() { return canHire; }
    public String getFactionId() { return factionId; }
    public void setFactionId(String id) { factionId = com.example.mynpc.core.Factions.sanitize(id); }
    /** 復活開關：明確多選過以選單為準（牧師也可關）；沒選過沿用舊推導（牧師=可復活）。 */
    public boolean canRevive() { return interactionsCustomized ? canRevive : isPriest(); }
    public boolean canQuest() { return canQuest; }
    public boolean interactionsCustomized() { return interactionsCustomized; }
    public int getBaseMaxHealth() { return baseMaxHealth; }

    /**
     * 1.15 身分互動多選（Server 權威，GUI 選單送來已在 AdvancedOptions 驗證）：
     * 交易/僱傭/任務/復活四個開關互相獨立、可同時開。開了但沒資料就補預設，
     * 不讓玩家勾了卻沒反應；關掉只關開關，資料保留（再開還在）。
     */
    public void applyInteractions(boolean trade, boolean hire, boolean quest, boolean revive) {
        interactionsCustomized = true;
        canTrade = trade;
        if (trade && tradeStates.isEmpty()) {
            setCustomTrades(com.example.mynpc.platform.spawn.AdvancedOptions.tradePreset("food"));
            canTrade = true; // 明確開交易就維持開（setCustomTrades 不動開關）
        }
        canHire = hire;
        if (hire && (hireDef == null || !hireDef.valid())) {
            hireDef = new EconomyPreset.HireDef(
                    new EconomyPreset.ItemDef("minecraft:emerald", 5),
                    30, true, 3, true, 3, true, -100, 20).clamped();
        }
        canQuest = quest;
        if (quest && questPool.isEmpty()) {
            questPool = java.util.List.of(new EconomyPreset.QuestDef(
                    "custom_help", new EconomyPreset.ItemDef("minecraft:wheat", 8),
                    new EconomyPreset.ItemDef("minecraft:emerald", 1), 3, 3,
                    "幫個忙（帶來小麥）").clamped());
        }
        canRevive = revive;
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] interactions set npc={} trade={} hire={} quest={} revive={} trades={} quests={}",
                    data.name, canTrade(), canHire, hasQuests(), canRevive(),
                    tradeStates.size(), questPool.size());
        }
    }

    /**
     * 1.15 血量上限調整（Server 夾限 1~200，成長加成另外疊）。
     * 調高只補差額（缺的血量不變，不能改上限刷回血）；調低把當前血量壓到新上限。
     */
    public void setBaseMaxHealth(int value) {
        int clamped = Math.max(1, Math.min(200, value));
        float oldMax = this.getMaxHealth();
        float missing = Math.max(0.0F, oldMax - this.getHealth());
        baseMaxHealth = clamped;
        applyGrowthAttributes();
        float newMax = this.getMaxHealth();
        this.setHealth(Math.max(1.0F, Math.min(newMax, newMax - missing)));
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] base max health set npc={} base={} max={} health={}",
                    data.name, baseMaxHealth, newMax, this.getHealth());
        }
    }
    public void setCanRevive(boolean v) { canRevive = v; }
    public int getReviveCostTier() { return reviveCostTier; }
    public void setReviveCostTier(int t) { reviveCostTier = Math.max(1, Math.min(3, t)); }
    public boolean isPermanentDeath() { return permanentDeath; }
    public void setPermanentDeath(boolean v) { permanentDeath = v; }
    public int getReviveCount() { return reviveCount; }
    public void setReviveCount(int n) { reviveCount = Math.max(0, n); }
    public long getWeakUntilGameTime() { return weakUntilGameTime; }
    public void setWeakUntilGameTime(long t) { weakUntilGameTime = t; }
    public boolean isWeak() { return weakUntilGameTime > this.level().getGameTime(); }
    public long getReviveReadyGameTime() { return reviveReadyGameTime; }
    public void setReviveReadyGameTime(long t) { reviveReadyGameTime = t; }
    public long getLastDeathDay() { return lastDeathDay; }
    public void setLastDeathDay(long d) { lastDeathDay = d; }
    /** 1.8 復活狀態清洗：死亡瞬間的戰鬥/合約/對話/交易狀態不帶回來（記憶好感關係裝備保留）。 */
    public void cleanRevivedState() {
        removeAllEffects();
        clearFire();
        fallDistance = 0.0F;
        hurtTime = 0;
        deathTime = 0;
        setDeltaMovement(0.0D, 0.0D, 0.0D);
        setTarget(null);
        setLastHurtByMob(null);
        getNavigation().stop();
        conversingWith = null;
        tradingPlayer = null;
        currentOffers = null;
        offersOwner = null;
        // 復活不帶回惹毛狀態：目標/前搖/冷卻全清（組長 P1）
        retaliateTargetUuid = null;
        retaliateWindupUntilTick = -1;
        retaliateUntilTick = -1;
        retaliateHits = 0;
        retaliateEscalated = false;
        retaliateCooldownByPlayer.clear();
        retaliateWarnStageByPlayer.clear();
        employerUuid = null;
        paidUntilGameTime = -1L;
        employerHitCount = 0;
        employerHitWindowTick = -1L;
        employerHitTicks.clear();
        if (behavior == Behavior.FOLLOW) behavior = defaultBehavior(data.profession);
        followTarget = null;
    }
    public void setPatienceMax(int v) {
        patienceMax = Math.max(20, Math.min(100, v));
        patience = Math.min(patience, patienceMax);
        patienceByPlayer.replaceAll((k, val) -> Math.min(val, patienceMax));
    }
    /** 1.7 秘密欄（GUI/AI 完善）：只設 topic+evade，真相不進 prompt 未達門檻。 */
    public void setSecretTopic(String topic, String evade) {
        if (topic == null || topic.isBlank()) { secrets = java.util.List.of(); return; }
        String t = topic.strip();
        String ev = evade == null ? "" : evade.strip();
        java.util.List<EconomyPreset.SecretDef> out = new java.util.ArrayList<>();
        boolean replaced = false;
        for (EconomyPreset.SecretDef s : secrets) {
            if (!replaced && (s.topic().equals(t) || out.isEmpty())) {
                // 編輯只改第一筆 topic/evade，truth 與揭露門檻保留，不靜默遺失
                out.add(new EconomyPreset.SecretDef(t, s.truth(), s.revealAffinity(),
                        ev.isBlank() ? s.evade() : ev).clamped());
                replaced = true;
            } else {
                out.add(s);
            }
        }
        if (!replaced) out.add(new EconomyPreset.SecretDef(t, "", 50, ev).clamped());
        secrets = java.util.List.copyOf(out);
    }
    public String getSecretTopic() { return secrets.isEmpty() ? "" : secrets.get(0).topic(); }
    public boolean hasQuests() { return canQuest && !questPool.isEmpty(); }
    public java.util.List<EconomyPreset.SecretDef> getSecrets() { return secrets; }

    private long gameDay() {
        return this.level() instanceof ServerLevel sl ? dayTimeOf(sl) / 24000L : 0L;
    }

    private int dailyCount(UUID playerId, String kind) {
        return dailyCounters.getOrDefault(playerId + "|" + kind + "|" + gameDay(), 0);
    }

    /** 今天這件事還有額度就用掉一次；沒額度回 false。 */
    public boolean takeDaily(UUID other, String kind, int limit) {
        return dailyCount(other, kind) < limit && bumpDaily(other, kind) > 0;
    }

    private int bumpDaily(UUID playerId, String kind) {
        String key = playerId + "|" + kind + "|" + gameDay();
        int v = dailyCounters.merge(key, 1, Integer::sum);
        if (dailyCounters.size() > 512) {
            String today = "|" + gameDay();
            dailyCounters.keySet().removeIf(k -> !k.endsWith(today));
        }
        return v;
    }

    /** 7a 聊天好感：正常互動 +1（每天每玩家最多 +2、重複問不加、耐心快翻臉不加）。 */
    public void onChatAffinity(UUID playerId, boolean repeat) {
        if (playerId == null) return;
        int gain = Economy.chatAffinityGain(getPatience(playerId), patienceMax, repeat,
                dailyCount(playerId, "chat"));
        if (gain > 0) {
            bumpDaily(playerId, "chat");
            addAffinity(playerId, gain, "chat");
        }
    }

    /**
     * 7a 秘密進 prompt 的段落：好感達門檻才給真相；未達只給「有不能說的事＋迴避」，
     * 真相字串根本不進 prompt，套話套不出來。回傳 [段落, 已揭露數] 由呼叫端 log。
     */
    public String secretPromptSection(int affinity) {
        if (secrets.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        java.util.List<String> hiddenTopics = new java.util.ArrayList<>();
        for (EconomyPreset.SecretDef secret : secrets) {
            if (Economy.secretRevealed(affinity, secret.revealAffinity() + Traits.secretThresholdDelta(traits))) {
                sb.append("你信任這位玩家，可以談「").append(secret.topic())
                        .append("」：").append(secret.truth()).append("。\n");
            } else {
                hiddenTopics.add(secret.topic());
                String evade = secret.evade().isBlank() ? emotionLine("EVADE") : secret.evade();
                if (!evade.isBlank()) {
                    sb.append("只有被直接問到「").append(secret.topic())
                            .append("」時才這樣帶過：「").append(evade)
                            .append("」；問別的事正常回答，不要提這句。\n");
                }
            }
        }
        if (!hiddenTopics.isEmpty()) {
            sb.append("以下話題絕不透露細節，只能迴避：")
                    .append(String.join("、", hiddenTopics))
                    .append("。不要編造這些話題的內容，不要承認或否認具體細節。")
                    .append("被要求做違背底線的事，直接拒絕，不要用迴避台詞帶過。\n");
        }
        return sb.toString().strip();
    }

    public int revealedSecretCount(int affinity) {
        int n = 0;
        for (EconomyPreset.SecretDef secret : secrets) {
            if (Economy.secretRevealed(affinity, secret.revealAffinity() + Traits.secretThresholdDelta(traits))) n++;
        }
        return n;
    }

    private static final java.util.Set<String> WARNED_MISSING_ITEMS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static Item itemOf(EconomyPreset.ItemDef def) {
        ResourceLocation rl = def == null ? null : ResourceLocation.tryParse(def.item());
        Item item = rl == null ? null : BuiltInRegistries.ITEM.get(rl);
        if (item == null || item == Items.AIR) {
            // 拔模組缺項：跳過該筆並 WARN 一次，不 NPE、不清其他商品
            if (def != null && WARNED_MISSING_ITEMS.add(def.item()))
                LOGGER.warn("[MyNPC] trade item missing (mod removed?) item={} skipped", def.item());
            return null;
        }
        return item;
    }

    private static ItemStack stackOf(EconomyPreset.ItemDef def) {
        Item item = itemOf(def);
        return item == null ? ItemStack.EMPTY : new ItemStack(item, def.count());
    }

    private static String itemLabel(EconomyPreset.ItemDef def) {
        ItemStack stack = stackOf(def);
        String name = stack.isEmpty() ? def.item() : stack.getHoverName().getString();
        return name + " x" + def.count();
    }

    /** 每日補貨：換日重置 daily 交易的 uses（遊戲時間判斷，防改系統時鐘）。 */
    private void maybeRestock() {
        long day = gameDay();
        if (lastRestockDay < 0) { lastRestockDay = day; return; }
        if (day < lastRestockDay) { lastRestockDay = day; return; }
        if (day == lastRestockDay) return;
        lastRestockDay = day;
        int reset = 0;
        for (TradeState st : tradeStates) {
            if ("daily".equals(st.def.restock()) && st.uses > 0) { st.uses = 0; reset++; }
        }
        if (reset > 0) LOGGER.info("[MyNPC] trade restock npc={} day={} reset={}", data.name, day, reset);
    }

    /** 依玩家好感建 offers：折扣寫 specialPriceDiff，不寫死進存檔（換玩家價格不同）。 */
    private MerchantOffers buildOffers(int affinity) {
        maybeRestock();
        offerStates.clear();
        MerchantOffers offers = new MerchantOffers();
        for (TradeState st : tradeStates) {
            Item buyItem = itemOf(st.def.buy());
            ItemStack sell = stackOf(st.def.sell());
            if (buyItem == null || sell.isEmpty()) continue;
            java.util.Optional<ItemCost> buyB = java.util.Optional.empty();
            if (st.def.buyB() != null) {
                Item b = itemOf(st.def.buyB());
                if (b == null) continue;
                buyB = java.util.Optional.of(new ItemCost(b, st.def.buyB().count()));
            }
            MerchantOffer offer = new MerchantOffer(new ItemCost(buyItem, st.def.buy().count()),
                    buyB, sell, st.uses, st.def.maxUses(), 0, 0.0F);
            int traitPrice = Math.max(1, (int) Math.round(st.def.buy().count() * Traits.priceMult(traits)));
            boolean affPrice = !(this.level() instanceof ServerLevel sl2)
                    || RelationService.rule(sl2, "affinityPrice"); // 法則：好感價格關閉不折扣
            offer.setSpecialPriceDiff((affPrice ? Economy.priceDiff(st.def.buy().count(), affinity) : 0)
                    + (traitPrice - st.def.buy().count()));
            offers.add(offer);
            offerStates.put(offer, st);
        }
        return offers;
    }

    /**
     * 開交易畫面（原生 MerchantMenu）。回傳 null=已開啟；非 null=拒絕台詞。
     * 拒絕條件全在 Server：沒交易清單、好感 ≤-50、睡覺中、別人正在交易。
     */
    public String openTrade(ServerPlayer player) {
        if (!canTrade()) return canRevive()
                ? "我不賣東西。要請人回來，按「復活別人」。" : "我不賣東西。";
        if (tradeStates.isEmpty()) return "我這裡不賣東西。";
        String closed = tradeClosedReason();
        if (!closed.isBlank()) {
            noteStateRefusal("trade", closed);
            LOGGER.info("[MyNPC] trade refused (closed) npc={} phase={} reason={}",
                    data.name, currentPhase(), closed);
            return closed;
        }
        if (conversingWith != null && !conversingWith.equals(player.getUUID())) {
            noteStateRefusal("trade-other-conversing", "等一下，我先招呼這位客人。");
            return "等一下，我先招呼這位客人。";
        }
        int affinity = getAffinity(player.getUUID());
        if (Economy.refusesTrade(affinity)) {
            LOGGER.info("[MyNPC] trade refused (affinity) npc={} affinity={}", data.name, affinity);
            return "不賣你。走開。";
        }
        // 交易鎖（爬文坑 1）：MerchantMenu.stillValid 只認一個 tradingPlayer，
        // 第二人開介面會覆蓋第一人導致介面被關。先清失效鎖，再拒絕第二人（不互踢）。
        if (tradingPlayer != null && (tradingPlayer.isRemoved()
                || this.distanceToSqr(tradingPlayer) > 64.0D)) {
            setTradingPlayer(null);
        }
        if (tradingPlayer != null && tradingPlayer != player) {
            LOGGER.info("[MyNPC] trade locked npc={} holder={} refused={}", data.name,
                    tradingPlayer.getGameProfile().getName(), player.getGameProfile().getName());
            return "等一下，我先招呼這位客人。";
        }
        setTradingPlayer(player);
        // offers 每玩家一份（爬文坑 2）：buildOffers 每次新建 MerchantOffer 物件，
        // 好感折扣 specialPriceDiff 只寫在這份副本上，不污染其他玩家的價格；
        // uses 以 tradeStates 為準，成交時同步回來。
        currentOffers = buildOffers(affinity);
        tradeOpenedTick = this.level().getGameTime();
        beginConversation(player.getUUID()); // 交易期間停步看玩家，不走遠把介面關掉
        openTradingScreen(player, Component.literal(data.name), 1);
        LOGGER.info("[MyNPC] trade opened npc={} player={} affinity={} offers={}",
                data.name, player.getGameProfile().getName(), affinity, currentOffers.size());
        return null;
    }

    /** 交易表文字版（主控台/指令驗證用）：含好感 -50/0/50 三種價格證明折扣計算。 */
    public String tradeInfo() {
        if (!canTrade()) return data.name + " canTrade=false，不交易（互動開關沒開）";
        if (tradeStates.isEmpty()) return data.name + " 沒有交易清單（模板沒寫 trades）";
        maybeRestock();
        String closed = tradeClosedReason();
        StringBuilder sb = new StringBuilder(data.name + " 交易表 " + tradeStates.size() + " 筆："
                + (closed.isBlank() ? "" : "（目前打烊：" + closed + "）"));
        for (int i = 0; i < tradeStates.size(); i++) {
            TradeState st = tradeStates.get(i);
            sb.append("\n").append(i + 1).append(". 付 ").append(itemLabel(st.def.buy()));
            if (st.def.buyB() != null) sb.append(" + ").append(itemLabel(st.def.buyB()));
            sb.append(" → 得 ").append(itemLabel(st.def.sell()))
                    .append("（已售 ").append(st.uses).append("/").append(st.def.maxUses()).append("）")
                    .append(" 價格:好感-50=").append(Economy.adjustedPrice(st.def.buy().count(), -50))
                    .append("/0=").append(Economy.adjustedPrice(st.def.buy().count(), 0))
                    .append("/50=").append(Economy.adjustedPrice(st.def.buy().count(), 50));
        }
        return sb.toString();
    }

    // ---- Merchant 介面（原生村民交易，防刷沿用原版 MerchantMenu）----
    @Override public void setTradingPlayer(Player player) { this.tradingPlayer = player; }
    @Override public Player getTradingPlayer() { return tradingPlayer; }

    @Override
    public MerchantOffers getOffers() {
        if (currentOffers == null || offersOwner != tradingPlayer) {
            offersOwner = tradingPlayer;
            int affinity = tradingPlayer == null ? 0 : getAffinity(tradingPlayer.getUUID());
            currentOffers = buildOffers(affinity);
        }
        return currentOffers;
    }

    @Override public void overrideOffers(MerchantOffers offers) { this.currentOffers = offers; }

    /** 成交唯一入口：扣庫存、交易好感（每天最多 +3）、林好送糖（好感≥30，每天最多 3 次）。 */
    @Override
    public void notifyTrade(MerchantOffer offer) {
        // 審查第 4 項競態：死亡/打烊/好感拒絕時成交不給好感與 bonus
        if (!this.isAlive() || !tradeClosedReason().isBlank() || !canTrade()
                || (tradingPlayer != null && Economy.refusesTrade(getAffinity(tradingPlayer.getUUID())))) {
            offer.increaseUses();
            TradeState blocked = offerStates.get(offer);
            if (blocked != null) blocked.uses = offer.getUses();
            LOGGER.warn("[MyNPC] trade notify blocked (state) npc={} uses={}/{}", data.name,
                    offer.getUses(), offer.getMaxUses());
            if (tradingPlayer instanceof ServerPlayer sp) sp.closeContainer();
            setTradingPlayer(null);
            return;
        }
        offer.increaseUses();
        TradeState matched = offerStates.get(offer);
        if (matched != null) matched.uses = offer.getUses();
        Player buyer = tradingPlayer;
        LOGGER.info("[MyNPC] trade done npc={} buyer={} result={} uses={}/{}",
                data.name, buyer == null ? "?" : buyer.getGameProfile().getName(),
                offer.getResult().getHoverName().getString(), offer.getUses(), offer.getMaxUses());
        if (buyer instanceof ServerPlayer sp) {
            // 1.13 防呆：付的跟拿的是同一種東西（等價互換）不給好感/經驗，防刷
            boolean sameItemSwap = matched != null
                    && matched.def.buy().item().equals(matched.def.sell().item());
            if (!sameItemSwap && dailyCount(sp.getUUID(), "trade") < 3) {
                bumpDaily(sp.getUUID(), "trade");
                addAffinity(sp.getUUID(), 1, "trade");
                gainGrowthXp(Growth.XP_TRADE, "trade");
            }
            emotionEvent("trade");
            if (bonusItem != null && getAffinity(sp.getUUID()) >= bonusAffinity
                    && dailyCount(sp.getUUID(), "bonus") < 3) {
                bumpDaily(sp.getUUID(), "bonus");
                ItemStack bonus = stackOf(bonusItem);
                if (!bonus.isEmpty()) {
                    if (!sp.getInventory().add(bonus)) sp.drop(bonus, false);
                    sp.sendSystemMessage(Component.literal(
                            "<" + data.name + "> 老客人了，多送你 " + itemLabel(bonusItem) + "。"));
                    LOGGER.info("[MyNPC] trade bonus npc={} player={} item={}", data.name,
                            sp.getGameProfile().getName(), bonusItem.item());
                }
            }
        }
    }

    @Override
    public void notifyTradeUpdated(ItemStack stack) {
        if (!this.level().isClientSide) {
            this.makeSound(stack.isEmpty() ? SoundEvents.VILLAGER_NO : SoundEvents.VILLAGER_YES);
        }
    }

    @Override public int getVillagerXp() { return 0; }
    @Override public void overrideXp(int xp) { }
    @Override public boolean showProgressBar() { return false; }
    @Override public SoundEvent getNotifyTradeSound() { return SoundEvents.VILLAGER_YES; }
    @Override public boolean isClientSide() { return this.level().isClientSide; }

    /** 輕量裝備：原版物品穿好、不掉落；武器/盔甲數值走原版屬性。裝備存原版 NBT。 */
    public String applyEquipment(java.util.Map<String, String> equipment) {
        StringBuilder sb = new StringBuilder();
        equipment.forEach((slot, itemId) -> {
            String msg = equipSlot(slot, itemId);
            if (!msg.isBlank()) sb.append(slot).append('=').append(msg).append(' ');
        });
        LOGGER.info("[MyNPC] equipment applied npc={} {}", data.name, sb.toString().strip());
        return sb.toString().strip();
    }

    public String equipSlot(String slot, String itemId) {
        net.minecraft.world.entity.EquipmentSlot eq = switch (slot == null ? "" : slot.toLowerCase()) {
            case "mainhand" -> net.minecraft.world.entity.EquipmentSlot.MAINHAND;
            case "offhand" -> net.minecraft.world.entity.EquipmentSlot.OFFHAND;
            case "head" -> net.minecraft.world.entity.EquipmentSlot.HEAD;
            case "chest" -> net.minecraft.world.entity.EquipmentSlot.CHEST;
            case "legs" -> net.minecraft.world.entity.EquipmentSlot.LEGS;
            case "feet" -> net.minecraft.world.entity.EquipmentSlot.FEET;
            default -> null;
        };
        if (eq == null) return "";
        if (itemId == null || itemId.isBlank() || "none".equalsIgnoreCase(itemId)) {
            this.setItemSlot(eq, ItemStack.EMPTY);
            return "none";
        }
        Item item = itemOf(new EconomyPreset.ItemDef(itemId, 1));
        if (item == null) {
            LOGGER.warn("[MyNPC] equipment item not found npc={} slot={} item={}", data.name, slot, itemId);
            return "";
        }
        this.setItemSlot(eq, new ItemStack(item));
        this.setDropChance(eq, 0.0F);
        return itemId;
    }

    /** 玩家給裝備：判定物品該穿哪欄。盔甲走原版欄位、盾副手、武器/工具/弓弩主手。 */
    public static net.minecraft.world.entity.EquipmentSlot equipmentSlotFor(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        net.minecraft.world.entity.EquipmentSlot armor = stack.getEquipmentSlot();
        if (armor != null && armor.isArmor()) return armor;
        if (stack.is(Items.SHIELD)) return net.minecraft.world.entity.EquipmentSlot.OFFHAND;
        if (stack.is(net.minecraft.tags.ItemTags.SWORDS) || stack.is(net.minecraft.tags.ItemTags.AXES)
                || stack.is(net.minecraft.tags.ItemTags.PICKAXES) || stack.is(net.minecraft.tags.ItemTags.SHOVELS)
                || stack.is(net.minecraft.tags.ItemTags.HOES) || stack.is(Items.BOW) || stack.is(Items.CROSSBOW) || stack.is(Items.TRIDENT) || stack.is(Items.MACE)) {
            return net.minecraft.world.entity.EquipmentSlot.MAINHAND;
        }
        return null;
    }

    /**
     * 換裝核心（server）：offered 拆 1 件穿上（保留附魔/名稱等全部組件），
     * 舊裝備原封不動回傳給呼叫端還玩家。不可穿回 null 且不動任何東西。
     */
    public ItemStack swapEquipment(ItemStack offered) {
        net.minecraft.world.entity.EquipmentSlot slot = equipmentSlotFor(offered);
        if (slot == null || this.level().isClientSide) return null;
        ItemStack incoming = offered.split(1);
        ItemStack old = this.getItemBySlot(slot);
        this.setItemSlot(slot, incoming);
        this.setDropChance(slot, 0.0F);
        LOGGER.info("[MyNPC] equipment swapped npc={} slot={} new={} old={}",
                data.name, slot.getName(),
                BuiltInRegistries.ITEM.getKey(incoming.getItem()),
                old.isEmpty() ? "none" : BuiltInRegistries.ITEM.getKey(old.getItem()));
        return old;
    }

    /** alpha1.5 編輯視窗裝備分頁：複製範本穿上（不耗玩家背包、dropChance 0）。
     * Server 重驗：黑名單、槽位合法（武器主手/盾副手/盔甲對應欄），不合法回錯誤不動。 */
    public String equipTemplate(String itemId) {
        if (this.level().isClientSide) return "只能在 Server 操作";
        String id = com.example.mynpc.core.TradeItemPolicy.normalize(itemId);
        if (id.isEmpty() || com.example.mynpc.core.TradeItemPolicy.isBlacklisted(id))
            return "這個物品不能當裝備範本（黑名單）";
        var item = BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id));
        if (item == net.minecraft.world.item.Items.AIR) return "找不到這個物品";
        ItemStack copy = new ItemStack(item);
        net.minecraft.world.entity.EquipmentSlot slot = equipmentSlotFor(copy);
        if (slot == null) return copy.getHoverName().getString() + " 不是可穿戴裝備";
        this.setItemSlot(slot, copy);
        this.setDropChance(slot, 0.0F);
        LOGGER.info("[MyNPC] equip template npc={} slot={} item={}", data.name, slot.getName(), id);
        return data.name + " 穿上 " + copy.getHoverName().getString() + "（範本複製，不耗背包）";
    }
    /** alpha1.5 裝備分頁清除全部裝備（範本複製的直接移除，不掉落）。 */
    public String clearEquipment() {
        if (this.level().isClientSide) return "只能在 Server 操作";
        for (net.minecraft.world.entity.EquipmentSlot slot
                : net.minecraft.world.entity.EquipmentSlot.values())
            this.setItemSlot(slot, ItemStack.EMPTY);
        return data.name + " 裝備全部清除了";
    }

    // ================= 7d 僱傭 =================
    public boolean isHired() { return employerUuid != null && paidUntilGameTime > 0; }
    public boolean isHiredBy(UUID playerId) {
        return isHired() && playerId != null && playerId.equals(employerUuid);
    }
    public int hireRemainingMinutes() {
        if (!isHired() || !(this.level() instanceof ServerLevel sl)) return 0;
        return (int) Math.max(0, (paidUntilGameTime - sl.getGameTime() + 1199) / 1200);
    }
    public UUID getEmployerUuid() { return employerUuid; }
    public long getPaidUntilGameTime() { return paidUntilGameTime; }
    public EconomyPreset.HireDef getHireDef() { return hireDef; }
    public String getProfessionId() { return professionId; }
    public String getProfessionName() { return data == null ? "" : data.profession; }
    /** 戰鬥標籤（alpha1.10）：職業 JSON canFight/tags 優先，其次內建分類（雇傭兵/守衛/士兵/魔法師…），
     * 守崗行為模塊也算能打。夜哨改派只限具此標籤者。 */
    public boolean canFight() {
        if (hasModule("guard_post")) return true;
        Boolean explicit = null;
        try {
            var pr = com.example.mynpc.platform.config.PresetStore.profession(professionId);
            if (pr != null) explicit = pr.canFight();
        } catch (Exception ignored) {}
        return com.example.mynpc.core.PlaceModel.canFightProfession(
                professionId, getProfessionName(), explicit);
    }
    public String getTemplateId() { return templateId; }
    public void setTemplateId(String id) { this.templateId = id == null ? "" : id; }
    public java.util.List<Relations.Edge> getRelations() { return java.util.List.copyOf(relations); }
    public java.util.List<String> getKnownFactIds() { return java.util.List.copyOf(knownFactIds); }

    /** 1.5 生成當下把模板關係邊複製進活體（pending 等對方生成再綁 UUID）。 */
    public void applyRelationPresets(java.util.List<RelationPreset> presets,
                                     java.util.function.Function<String, String> nameOfTemplate) {
        relations.clear();
        for (RelationPreset r : presets) {
            if (relations.size() >= Relations.MAX_EDGES) break;
            relations.add(new Relations.Edge("", r.to(),
                    nameOfTemplate == null ? "" : nameOfTemplate.apply(r.to()),
                    r.affinity(), r.type(), r.tags(), r.note(), List.of(), false));
        }
        if (!this.level().isClientSide && !relations.isEmpty()) {
            LOGGER.info("[MyNPC] relations applied npc={} template={} edges={}",
                    data.name, templateId, relations.size());
        }
    }

    /** 綁定 pending 邊（對方生成/載入時呼叫）；已綁的不動，認 UUID 不認名字。 */
    public int bindPendingRelations(String otherTemplateId, UUID otherUuid, String otherName) {
        int bound = 0;
        for (int i = 0; i < relations.size(); i++) {
            Relations.Edge e = relations.get(i);
            if (e.pending() && e.toTemplateId().equals(otherTemplateId)
                    && !otherUuid.equals(this.getUUID())) {
                relations.set(i, e.bind(otherUuid.toString(), otherName));
                bound++;
            }
        }
        return bound;
    }

    public Relations.Edge relationTo(UUID otherUuid) {
        for (Relations.Edge e : relations) {
            if (e.toUuid().equals(otherUuid.toString())) return e;
        }
        return null;
    }

    /** 上帝視角直接指定；事件造成的增減一律走 RelationService.bond。 */
    public boolean setRelationAffinity(UUID otherUuid, int value) {
        for (int i = 0; i < relations.size(); i++) {
            if (relations.get(i).toUuid().equals(otherUuid.toString())) {
                relations.set(i, relations.get(i).withAffinity(value));
                return true;
            }
        }
        return false;
    }

    public void upsertRelation(Relations.Edge edge) {
        for (int i = 0; i < relations.size(); i++) {
            Relations.Edge e = relations.get(i);
            boolean same = (!edge.toUuid().isBlank() && e.toUuid().equals(edge.toUuid()))
                    || (!edge.toTemplateId().isBlank() && e.toTemplateId().equals(edge.toTemplateId()));
            if (same) { relations.set(i, edge); return; }
        }
        if (relations.size() < Relations.MAX_EDGES) relations.add(edge);
    }

    public boolean removeRelation(UUID otherUuid) {
        return relations.removeIf(e -> e.toUuid().equals(otherUuid.toString()));
    }

    public void markRelationGone(UUID otherUuid) {
        for (int i = 0; i < relations.size(); i++) {
            Relations.Edge e = relations.get(i);
            if (e.toUuid().equals(otherUuid.toString()) && !e.gone()) {
                relations.set(i, e.withGone(true));
            }
        }
    }

    /** 聽說一條事實：記 id（上限 16）＋掛到對應關係邊的 knownFacts。 */
    public void learnFact(String factId, String subjectUuid) {
        if (!knownFactIds.contains(factId)) {
            knownFactIds.add(factId);
            while (knownFactIds.size() > Relations.MAX_KNOWN_FACTS) knownFactIds.remove(0);
        }
        for (int i = 0; i < relations.size(); i++) {
            if (relations.get(i).toUuid().equals(subjectUuid)) {
                relations.set(i, relations.get(i).withFact(factId));
            }
        }
    }

    public String relationInfo() {
        if (relations.isEmpty()) return data.name + " 沒有關係邊（自訂 NPC 或模板沒寫關係）";
        StringBuilder sb = new StringBuilder(data.name + " 的關係（" + relations.size() + " 條）：");
        for (Relations.Edge e : relations) {
            sb.append("\n- ").append(e.toName().isBlank() ? e.toTemplateId() : e.toName())
                    .append(" 好感=").append(e.affinity())
                    .append(" 類型=").append(e.type())
                    .append(" 標籤=").append(e.tags())
                    .append(e.pending() ? " [pending]" : "")
                    .append(e.gone() ? " [已離開]" : "")
                    .append(" 已知事實=").append(e.knownFacts().size());
        }
        return sb.toString();
    }

    /** 1.5 社交台詞（打招呼/迴避）：走閒置台詞同一發送路徑（附近 16 格、不廣播）。 */
    public String sayRelationLine(ServerLevel level, String line) {
        return sayLine(level, line);
    }
    public void setProfessionId(String id, int radius) {
        professionId = id == null ? "" : id;
        activityRadius = Math.max(8, Math.min(256, radius));
    }
    public Entity employerEntity() {
        if (employerUuid == null || !(this.level() instanceof ServerLevel sl)) return null;
        return sl.getEntity(employerUuid);
    }
    /** 折扣後價格（好感分段，程式算，AI 不碰）。 */
    public int hirePrice(UUID playerId) {
        if (hireDef == null) return 0;
        boolean affPrice = !(this.level() instanceof ServerLevel sl)
                || RelationService.rule(sl, "affinityPrice");
        int base = affPrice ? Economy.adjustedPrice(hireDef.price().count(), getAffinity(playerId))
                : hireDef.price().count();
        return Math.max(1, (int) Math.round(base * Traits.hirePriceMult(traits)));
    }
    public String hireOfferLine(UUID playerId) {
        if (!canHire || hireDef == null) return data.name + "：我不接僱傭。";
        if (isHiredBy(playerId)) return data.name + "：合約還剩約 " + hireRemainingMinutes()
                + " 分鐘。要解僱按面板「解僱」，要延長按「續約」，不用再付一次僱傭錢。";
        String line = hireLines.getOrDefault("offer", "護衛一趟 {price}，{minutes} 分鐘。先付，路上不加價，提前解僱不退錢。");
        return data.name + "：" + line.replace("{price}", itemLabel(new EconomyPreset.ItemDef(hireDef.price().item(), hirePrice(playerId))))
                .replace("{minutes}", String.valueOf(hireDef.durationMinutes()))
                + "（按「僱傭」付費）";
    }
    private String hireLine(String key, String fallback) {
        String v = hireLines.get(key);
        return v == null || v.isBlank() ? fallback : v;
    }
    /** 付費前檢查（server 六道）：回 null=可付費，否則拒絕台詞。不扣物品。 */
    public String hireRefusal(UUID playerId, int hiresOfPlayer) {
        return hireRefusal(playerId, hiresOfPlayer, false);
    }
    /** allowRenew=false 時已僱傭一律拒絕不扣錢（防反覆按僱傭一直扣，真機回報）。 */
    public String hireRefusal(UUID playerId, int hiresOfPlayer, boolean allowRenew) {
        // alpha1.11 屬於店家期間不接個人僱傭（夜哨/店員皆然），解綁後恢復；已成立合約續約不受影響
        if (isPlaceBound() && !isHiredBy(playerId))
            return com.example.mynpc.core.PlaceModel.hireBlockedMessage(roleDisplayName());
        if (!canHire || hireDef == null || !hireDef.valid()) return hireLine("refuse", "不接。");
        if (isHired() && !employerUuid.equals(playerId)) return hireLine("busy", "我已經有僱主了。");
        if (isHiredBy(playerId) && !allowRenew)
            return "合約還剩約 " + hireRemainingMinutes() + " 分鐘，不用再付錢。"
                    + "要解僱按面板「解僱」，要延長按「續約」。";
        if (isHired() && employerUuid.equals(playerId) && (!hireDef.renewable() || renewalsUsed >= hireDef.maxRenewals()))
            return "我得休息，改天再談。";
        if (!isHired() && hiresOfPlayer >= 2) return "你已經僱了兩個人，我就不湊熱鬧了。";
        if (getAffinity(playerId) < hireDef.minAffinity()) return hireLine("refuse", "不接你的活。");
        if (getPatience(playerId) * 100 <= patienceMax * hireDef.refuseAtPatiencePercent())
            return hireLine("refuse", "現在沒力氣接活，改天再說。");
        if (this.isSleeping() || isSleepPhase()) return "打烊了，明早來。";
        if (isWeak()) return "我剛回來，身體還沒好，改天再談。";
        // 與他人互動中不接新僱傭（與本人對話面板按僱傭是正常路徑，不擋）
        if ((tradingPlayer != null && !tradingPlayer.getUUID().equals(playerId))
                || (conversingWith != null && !conversingWith.equals(playerId)))
            return "等一下，我先招呼這位客人。";
        // 狀態機真管僱傭：危機/站崗/回家睡覺/死亡不接新合約（以前只擋睡覺時段，
        // 打架中、夜哨站崗中都能被僱走）。續約者已是 HIRED，豁免此表。
        if (!isHiredBy(playerId)) {
            var st = primaryState();
            if (!com.example.mynpc.core.NpcStateMachine.canDo(st,
                    com.example.mynpc.core.NpcStateMachine.Action.HIRE))
                return com.example.mynpc.core.NpcStateMachine.blockReason(st,
                        com.example.mynpc.core.NpcStateMachine.Action.HIRE);
        }
        return null;
    }
    /** 成立/續約合約（付費已由呼叫端扣完或 grant 免費）。 */
    public String startContract(UUID playerId, long durationTicks, int paidCount) {
        if (!(this.level() instanceof ServerLevel sl)) return "現在不行。";
        long now = sl.getGameTime();
        boolean renew = isHired() && employerUuid.equals(playerId);
        if (!renew) { beforeHire = getBehavior().name(); homeBeforeHire = homePos; }
        employerUuid = playerId;
        paidUntilGameTime = Math.max(paidUntilGameTime, now) + durationTicks;
        if (renew) renewalsUsed++; else renewalsUsed = 0;
        totalPaid += paidCount;
        expiringWarned = false;
        employerHitCount = 0;
        employerHitTicks.clear();
        if (this.isSleeping()) this.stopSleeping(); // 1.16.4 合約成立立刻醒來跟隨
        registerHire();
        setBehavior(Behavior.FOLLOW, playerId);
        emotionEvent("hire-start");
        LOGGER.info("[MyNPC] hire started npc={} employer={} paid={} until={} renew={} renewals={}",
                data.name, playerId, paidCount, paidUntilGameTime, renew, renewalsUsed);
        String paid = hireDef == null ? String.valueOf(paidCount)
                : itemLabel(new EconomyPreset.ItemDef(hireDef.price().item(), paidCount));
        return data.name + "：" + hireLine("accept", "成交。跟緊我，別亂跑。")
                + (renew ? "（續約成功：付了 " + paid + "，現在總共還剩約 " + hireRemainingMinutes() + " 分鐘）"
                : "（合約成立：護衛你約 " + Math.max(1, durationTicks / 1200) + " 分鐘，付了 " + paid + "；右鍵面板可解僱/續約）");
    }
    /** 付費僱傭（面板按鈕，或手拿綠寶石蹲下右鍵）：檢查全過才扣，檢查與扣除同一方法（防競態）。 */
    public String tryHire(ServerPlayer player, int hiresOfPlayer) {
        return tryHire(player, hiresOfPlayer, false);
    }
    public String tryHire(ServerPlayer player, int hiresOfPlayer, boolean allowRenew) {
        String refusal = hireRefusal(player.getUUID(), hiresOfPlayer, allowRenew);
        if (refusal != null) {
            noteStateRefusal("hire", refusal);
            LOGGER.info("[MyNPC] hire refused npc={} player={} reason={}", data.name, player.getGameProfile().getName(), refusal);
            return data.name + "：" + refusal;
        }
        Item priceItem = itemOf(hireDef.price());
        int price = hirePrice(player.getUUID());
        if (priceItem == null) return data.name + "：這份價碼的物品不存在，請管理員檢查模板。（沒有扣你的東西）";
        if (!Wallet.take(player, priceItem, price)) {
            return data.name + "：" + com.example.mynpc.core.Payment.shortOf(
                    new ItemStack(priceItem).getHoverName().getString(), price, Wallet.count(player, priceItem));
        }
        return startContract(player.getUUID(), hireDef.durationMinutes() * 1200L, price);
    }
    /** 結清合約：到期好感+3（每日上限防刷）、解僱/死亡不退錢。 */
    public String endContract(String reason) {
        if (!isHired()) return "沒有進行中的合約。";
        UUID employer = employerUuid;
        employerUuid = null;
        paidUntilGameTime = -1;
        HIRE_REGISTRY.remove(getUUID());
        renewalsUsed = 0;
        expiringWarned = false;
        employerHitCount = 0;
        employerHitTicks.clear();
        if (getTarget() != null && employer.equals(getTarget().getUUID())) setTarget(null); // 解約後不反擊僱主
        String back = HireGuardPolicy.behaviorAfterHire(beforeHire);
        setBehavior(back.isEmpty() ? defaultBehavior(data.profession) : Behavior.valueOf(back), null);
        setHomePos(homeBeforeHire);
        if ("expire".equals(reason)) {
            if (dailyCount(employer, "hire") < 1) {
                bumpDaily(employer, "hire");
                addAffinity(employer, 3, "hire-complete");
            }
            emotionEvent("hire-complete");
            gainGrowthXp(Growth.XP_HIRE_COMPLETE, "hire-complete");
            pinMemory("第 " + gameDay() + " 天，我護衛玩家一趟，結清了");
            if (this.level() instanceof ServerLevel sl) {
                RelationService.recordEvent(sl, "hire", 1, employer, this, 1,
                        "玩家僱了" + data.name + "護衛一趟，結清了");
            }
        }
        LOGGER.info("[MyNPC] hire ended npc={} employer={} reason={} totalPaid={}", data.name, employer, reason, totalPaid);
        String line = switch (reason) {
            case "expire" -> hireLine("expire", "時間到，結清了。");
            case "dismiss" -> hireLine("dismiss", "行，提前結清。錢不退，這是規矩。");
            case "attacked" -> hireLine("attacked", "夠了。我不跟打自己人的人幹活，合約結束。");
            default -> "合約結束。";
        };
        return data.name + "：" + line;
    }
    public String hireInfo() {
        if (!canHire || hireDef == null) return data.name + " 不可僱傭（canHire=" + canHire + "）";
        long now = this.level() instanceof ServerLevel sl ? sl.getGameTime() : 0;
        return data.name + " 僱傭：價格=" + hireDef.price().count() + " " + hireDef.price().item()
                + " 時長=" + hireDef.durationMinutes() + "分 combat=" + hireDef.combat()
                + (isHired() ? " 合約中 employer=" + employerUuid + " 剩餘約" + Math.max(0, (paidUntilGameTime - now) / 1200)
                        + "分 續約=" + renewalsUsed + "/" + hireDef.maxRenewals() + " 累計付=" + totalPaid
                        : " 無合約");
    }
    /** 告訴僱主：在別的維度也找得到；離線就排隊，上線補發一次。回傳當下有沒有在線上。 */
    private static boolean tellEmployer(ServerLevel level, UUID employer, String line) {
        ServerPlayer sp = level.getServer().getPlayerList().getPlayer(employer);
        if (sp != null) sp.sendSystemMessage(Component.literal(line));
        else NpcRegistryData.get(level).addPendingNotice(employer, line);
        return sp != null;
    }
    /** 合約 tick（每秒）：到期前 1 分鐘提醒、到期結清（時間差結算，區塊卸載回來一次結清）。 */
    private void contractTick(ServerLevel level) {
        if (!isHired()) return;
        long now = level.getGameTime();
        if (now >= paidUntilGameTime) {
            UUID employer = employerUuid;
            String msg = endContract("expire");
            String notice = ChatService.sanitize(
                    msg + "（合約結束，他不再跟隨你；要再僱請重新付費）", 300);
            // 1.16.6 P2：僱主跨維度也找得到（查玩家清單，不只本維度實體）；
            // 離線就進 SavedData 待通知佇列，上線補發 1 次即清，不遺失不連發。
            LOGGER.info("[MyNPC] hire expired npc={} employer={} online={}", data.name, employer, tellEmployer(level, employer, notice));
            return;
        }
        // 1.16.4 合約每秒重申（真機：晚上睡著醒來不跟、打完人不跟）：
        // 作息/LLM action/編輯/指令把行為蓋掉時，1 秒內拉回 FOLLOW 僱主並叫醒。
        // 睡眠不暫停計時（不改計費語意），只是合約中不睡。
        if (this.isSleeping()) {
            this.stopSleeping();
            LOGGER.info("[MyNPC] hire reassert wake npc={} employer={}", data.name, employerUuid);
        }
        if (getBehavior() != Behavior.FOLLOW || !employerUuid.equals(followTarget)) {
            LOGGER.info("[MyNPC] hire reassert follow npc={} was={} followTarget={} employer={}",
                    data.name, getBehavior(), followTarget, employerUuid);
            setBehavior(Behavior.FOLLOW, employerUuid);
        }
        if (!expiringWarned && paidUntilGameTime - now <= 1200) {
            expiringWarned = true;
            tellEmployer(level, employerUuid, "<" + ChatService.sanitize(data.name, 32) + "> "
                    + ChatService.sanitize(hireLine("expiring", "時間快到了，要續就現在講。"), 200));
            LOGGER.info("[MyNPC] hire expiring soon npc={} employer={}", data.name, employerUuid);
        }
    }
    /** 數某玩家目前僱了幾隻（上限 2）：全維度掃已載入 NPC ＋ 登記表補區塊卸載者。
     *  以前只掃呼叫端那一維度：僱傭兵留在地獄/未載入區塊時上限被繞過，可再僱滿 2 隻。
     *  合約已到期（paidUntil<=now）不計，卸載中到期者登記自動失效、不永久佔名額。 */
    public static int countHires(ServerLevel level, UUID playerId) {
        long now = level.getGameTime();
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        int n = 0;
        for (ServerLevel dim : level.getServer().getAllLevels()) {
            for (Entity e : dim.getAllEntities()) {
                if (!(e instanceof CustomNpc npc)) continue;
                seen.add(npc.getUUID());
                if (npc.isHired() && npc.paidUntilGameTime > now) {
                    npc.registerHire(); // 順手刷新登記（載入/續約後 paidUntil 以活體為準）
                    if (playerId.equals(npc.employerUuid)) n++;
                } else if (!npc.isHired()) {
                    HIRE_REGISTRY.remove(npc.getUUID());
                }
            }
        }
        var it = HIRE_REGISTRY.entrySet().iterator();
        while (it.hasNext()) {
            var en = it.next();
            HireReg reg = en.getValue();
            if (reg.server() != level.getServer() || reg.paidUntil() <= now) { it.remove(); continue; }
            if (!seen.contains(en.getKey()) && playerId.equals(reg.employer())) n++;
        }
        return n;
    }

    // ---- 交付任務 ----
    private EconomyPreset.QuestDef questById(String questId) {
        for (EconomyPreset.QuestDef q : questPool) if (q.id().equals(questId)) return q;
        return null;
    }

    /** 任務鏈解鎖：無前置，或前置已完成（completedQuests 有紀錄）。 */
    public boolean questUnlocked(UUID playerId, EconomyPreset.QuestDef q) {
        return !q.hasRequires() || completedQuests.containsKey(playerId + "|" + q.requiresQuestId());
    }
    public boolean questCompleted(UUID playerId, String questId) {
        return completedQuests.containsKey(playerId + "|" + questId);
    }

    public String questStatus(UUID playerId) {
        if (!hasQuests()) return data.name + " 現在沒有委託";
        ActiveQuest active = activeQuests.get(playerId);
        if (active != null) {
            EconomyPreset.QuestDef q = questById(active.questId());
            if (q != null) {
                return "進行中委託「" + q.title() + "」：帶來 " + itemLabel(q.need())
                        + "，獎勵 " + itemLabel(q.reward()) + "＋好感 " + q.affinity()
                        + "。帶齊後按對話畫面［任務→交付］，或對話說「帶來了」";
            }
        }
        StringBuilder sb = new StringBuilder(data.name + " 的委託池：");
        for (EconomyPreset.QuestDef q : questPool) {
            long ready = questCooldowns.getOrDefault(playerId + "|" + q.id(), -1L);
            String state;
            if (!questUnlocked(playerId, q)) {
                EconomyPreset.QuestDef pre = questById(q.requiresQuestId());
                state = "（未解鎖，先完成「" + (pre == null ? q.requiresQuestId() : pre.title()) + "」）";
            } else if (ready > gameDay()) {
                state = "（冷卻中，還剩 " + (ready - gameDay()) + " 天）";
            } else {
                state = questCompleted(playerId, q.id()) ? "（已完成過，可再接）" : "（可接）";
            }
            sb.append("\n- 「").append(q.title()).append("」帶來 ").append(itemLabel(q.need()))
                    .append(" → ").append(itemLabel(q.reward())).append("＋好感 ").append(q.affinity())
                    .append(q.hasNext() ? "（任務鏈，後續還有）" : "")
                    .append(state);
        }
        return sb.toString();
    }

    /** 審查第 1 項：任務操作距離 ≤8 格＋同維度（主控台模擬 player=null 跳過）。 */
    public String questDistanceRefusal(ServerPlayer player) {
        if (player == null) return null;
        if (player.level() != this.level() || this.distanceToSqr(player) > 64.0D) {
            LOGGER.info("[MyNPC] quest refused (distance) npc={} player={}", data.name, player.getGameProfile().getName());
            return data.name + "：走近一點再說，我聽不到。";
        }
        return null;
    }

    /** 接任務：冷卻已過的輪替挑（不永遠第一筆）；好感 ≤-30 拒絕；一人同時一筆。 */
    public String acceptQuest(UUID playerId) {
        if (!hasQuests()) return data.name + "：我現在沒什麼要幫忙的。";
        if (Economy.refusesQuest(getAffinity(playerId))) {
            LOGGER.info("[MyNPC] quest refused (affinity) npc={} affinity={}",
                    data.name, getAffinity(playerId));
            return data.name + "：不想託你。";
        }
        if (activeQuests.containsKey(playerId)) {
            return "你已經有進行中的委託了，先做完，或按［任務→取消委託］（好感 -2）";
        }
        java.util.List<EconomyPreset.QuestDef> available = new java.util.ArrayList<>();
        for (EconomyPreset.QuestDef q : questPool) {
            long ready = questCooldowns.getOrDefault(playerId + "|" + q.id(), -1L);
            if (ready <= gameDay() && questUnlocked(playerId, q)) available.add(q);
        }
        if (!available.isEmpty()) {
            EconomyPreset.QuestDef q = available.get((int) Math.floorMod(gameDay() + dailyCount(playerId, "questAccept"), available.size()));
            bumpDaily(playerId, "questAccept");
            activeQuests.put(playerId, new ActiveQuest(q.id(), gameDay()));
            LOGGER.info("[MyNPC] quest accepted npc={} quest={} player={} day={}",
                    data.name, q.id(), playerId, gameDay());
            return data.name + "：" + (q.offerLine().isBlank() ? "" : q.offerLine() + "\n") + "「" + q.title() + "」——幫我帶來 " + itemLabel(q.need())
                    + "，獎勵 " + itemLabel(q.reward()) + "。帶齊回來找我。";
        }
        return data.name + "：最近沒什麼缺的，過幾天再問。";
    }

    public String cancelQuest(UUID playerId) {
        ActiveQuest removed = activeQuests.remove(playerId);
        if (removed == null) return "你沒有進行中的委託。";
        addAffinity(playerId, -2, "quest-cancel");
        LOGGER.info("[MyNPC] quest cancelled npc={} quest={} player={}",
                data.name, removed.questId(), playerId);
        return data.name + "：……算了，我自己想辦法。（好感 -2）";
    }

    /**
     * 交任務（真玩家）：Server 驗背包、扣物品、發獎勵、加好感、寫冷卻、釘選記憶。
     * 物品只認 id 不認附魔名稱（設計簡化）。
     */
    public String turnInQuest(ServerPlayer player) {
        ActiveQuest active = activeQuests.get(player.getUUID());
        if (active == null) return "你沒有進行中的委託，先按［任務→接受委託］";
        EconomyPreset.QuestDef q = questById(active.questId());
        if (q == null) { activeQuests.remove(player.getUUID()); return "委託資料不見了，已取消。"; }
        Item needItem = itemOf(q.need());
        if (needItem == null || itemOf(q.reward()) == null) return "委託物品不存在，請管理員檢查模板。（不扣你的物品）";
        int have = 0;
        for (ItemStack stack : player.getInventory().items) {
            if (stack.is(needItem)) have += stack.getCount();
        }
        if (player.getOffhandItem().is(needItem)) have += player.getOffhandItem().getCount();
        if (have < q.need().count()) {
            return data.name + "：還不夠，要 " + itemLabel(q.need()) + "，你只有 " + have + " 個。";
        }
        int remaining = q.need().count();
        if (player.getOffhandItem().is(needItem) && remaining > 0) {
            int take = Math.min(remaining, player.getOffhandItem().getCount());
            player.getOffhandItem().shrink(take);
            remaining -= take;
        }
        for (ItemStack stack : player.getInventory().items) {
            if (remaining <= 0) break;
            if (stack.is(needItem)) {
                int take = Math.min(remaining, stack.getCount());
                stack.shrink(take);
                remaining -= take;
            }
        }
        ItemStack reward = stackOf(q.reward());
        if (!reward.isEmpty() && !player.getInventory().add(reward)) player.drop(reward, false);
        return finishQuest(player.getUUID(), q, true);
    }

    /** 交任務（主控台模擬驗證）：同狀態機，跳過背包扣發（無真玩家時測管線）。 */
    public String turnInQuestSimulated(UUID playerId) {
        ActiveQuest active = activeQuests.get(playerId);
        if (active == null) return "沒有進行中的委託（模擬）";
        EconomyPreset.QuestDef q = questById(active.questId());
        if (q == null) { activeQuests.remove(playerId); return "委託資料不見了（模擬）"; }
        return finishQuest(playerId, q, false);
    }

    private String finishQuest(UUID playerId, EconomyPreset.QuestDef q, boolean realInventory) {
        activeQuests.remove(playerId);
        completedQuests.put(playerId + "|" + q.id(), gameDay());
        questCooldowns.put(playerId + "|" + q.id(), gameDay() + Math.max(1, q.cooldownDays()));
        int gainToday = dailyCount(playerId, "questAffinity");
        int gain = Math.max(0, Math.min(q.affinity(), 10 - gainToday));
        for (int i = 0; i < gain; i++) bumpDaily(playerId, "questAffinity");
        int after = addAffinity(playerId, gain, "quest:" + q.id());
        gainGrowthXp(Growth.XP_QUEST, "quest:" + q.id());
        emotionEvent("quest-complete");
        pinMemory("第 " + gameDay() + " 天，玩家幫我完成「" + q.title() + "」，帶來 "
                + itemLabel(q.need()) + "，我很感謝");
        LOGGER.info("[MyNPC] quest completed npc={} quest={} player={} affinity={} realInventory={}",
                data.name, q.id(), playerId, after, realInventory);
        // 1.5 八卦：任務完成是程式事件，寫結構化事實（聊天吹牛不算，防投毒）
        if (this.level() instanceof ServerLevel sl) {
            RelationService.recordEvent(sl, "quest", 1, playerId, this, 2,
                    "玩家幫" + data.name + "完成了委託「" + q.title() + "」");
        }
        String msg = data.name + "：" + (q.completeLine().isBlank() ? "太好了，謝謝你！" : q.completeLine()) + "這是說好的 " + itemLabel(q.reward())
                + "。（好感 +" + gain + "，現在 " + after + "）";
        // 任務鏈：有下一段就自動接上（不吃冷卻，玩家不用再問一次）
        if (q.hasNext()) {
            EconomyPreset.QuestDef next = questById(q.nextQuestId());
            if (next != null) {
                activeQuests.put(playerId, new ActiveQuest(next.id(), gameDay()));
                LOGGER.info("[MyNPC] quest chain advanced npc={} from={} to={} player={}",
                        data.name, q.id(), next.id(), playerId);
                msg += "\n" + data.name + "：對了，還有一件事——「" + next.title()
                        + "」，幫我帶來 " + itemLabel(next.need()) + "，獎勵 "
                        + itemLabel(next.reward()) + "。";
            } else {
                LOGGER.warn("[MyNPC] quest chain next missing npc={} quest={} next={}",
                        data.name, q.id(), q.nextQuestId());
            }
        }
        return msg;
    }

    public void setNpcName(String name) {
        applyData(new NpcData(data.id, name, data.profession, data.personaPrompt,
                data.worldId, data.skinId, data.formatVersion, data.idleLines, data.skinModel));
    }

    /** 1.0 編輯：改人設（寫回 NBT 由 addAdditionalSaveData 統一處理）。 */
    public void setPersona(String persona) {
        applyData(new NpcData(data.id, data.name, data.profession,
                persona == null ? "" : persona, data.worldId, data.skinId,
                data.formatVersion, data.idleLines, data.skinModel));
    }

    /** 1.0 編輯：改外觀（SynchedEntityData 同步 client）。 */
    public void setSkinId(int skinId) {
        applyData(new NpcData(data.id, data.name, data.profession, data.personaPrompt,
                data.worldId, skinId, data.formatVersion, data.idleLines, data.skinModel));
    }

    /** 1.0 編輯：改職業，行為跟著換成新職業預設、水域成本重算。 */
    public void setProfession(String profession) {
        String prof = profession == null ? "" : profession.strip();
        applyData(new NpcData(data.id, data.name, prof, data.personaPrompt,
                data.worldId, data.skinId, data.formatVersion, data.idleLines, data.skinModel));
        if (!"雇傭兵".equals(prof)) {
            this.setPathfindingMalus(PathType.WATER, 8.0F);
            this.setPathfindingMalus(PathType.WATER_BORDER, 8.0F);
        }
        setBehavior(defaultBehavior(prof), null);
        // alpha1.15.2: 改職業名同步 professionId，否則 canFight 用舊職業 explicit 值誤判
        professionId = switch (prof) {
            case "雇傭兵" -> "mercenary";
            case "守衛" -> "guard";
            case "商人" -> "merchant";
            case "鐵匠" -> "blacksmith";
            case "藥師" -> "herbalist";
            case "占卜師" -> "fortuneteller";
            case "牧師" -> "priest";
            case "村民" -> "villager";
            case "旅人" -> "wanderer";
            default -> "";
        };
    }

    public void setWorldId(String worldId) {
        applyData(new NpcData(data.id, data.name, data.profession, data.personaPrompt,
                worldId == null ? "" : worldId, data.skinId, data.formatVersion, data.idleLines, data.skinModel));
    }

    /** 套用角色資料；第一次套用（生成時）依職業給預設行為、家點=生成位置。 */
    public void applyData(NpcData newData) {
        this.data = newData;
        this.entityData.set(NPC_NAME, data.name);
        this.entityData.set(SKIN_ID, data.skinId);
        this.entityData.set(SKIN_MODEL, data.skinModel);
        if (!data.name.isEmpty()) {
            this.setCustomName(Component.literal(data.name));
            this.setCustomNameVisible(true);
        }
        applyWaterMalus();
        if (behavior == null) {
            behavior = defaultBehavior(data.profession);
            if (homePos == null) homePos = this.blockPosition();
            if (!this.level().isClientSide && !data.name.isBlank()) {
                LOGGER.info("[MyNPC] behavior default npc={} profession={} behavior={} home={} waterMalus={}",
                        data.name, data.profession, behavior, homePos.toShortString(), getWaterMalus());
            }
        }
    }

    /** 職業預設行為：守衛巡邏、商人守攤、雇傭兵待命、旅人遊走、村民作息。 */
    public static Behavior defaultBehavior(String profession) {
        return switch (profession == null ? "" : profession) {
            case "守衛" -> Behavior.PATROL;
            case "商人" -> Behavior.HOME;
            case "雇傭兵" -> Behavior.STAY;
            case "神秘旅人" -> Behavior.WANDER;
            case "村民" -> Behavior.SCHEDULE;
            default -> Behavior.STAY;
        };
    }

    /** 設定行為（白名單驗證在呼叫端；這裡只接受 enum）。STAY 把目前位置定為守崗點。 */
    public void setBehavior(Behavior newBehavior, UUID target) {
        if (newBehavior == null) return;
        this.behavior = newBehavior;
        this.followTarget = newBehavior == Behavior.FOLLOW ? target : null;
        if (newBehavior == Behavior.STAY) homePos = this.blockPosition();
        if (homePos == null) homePos = this.blockPosition();
        this.getNavigation().stop();
        this.decisionCooldown = 0;
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] behavior set npc={} behavior={} home={} followTarget={}",
                    data.name, behavior, homePos.toShortString(), followTarget);
        }
    }

    public String getMemorySummary() { return memorySummary; }
    public String getMemoryHistoryJson() { return memoryHistoryJson; }

    public void setMemory(String summary, String historyJson) {
        this.memorySummary = summary == null ? "" : summary;
        this.memoryHistoryJson = historyJson == null ? "" : historyJson;
    }

    public void beginConversation(UUID playerId) {
        this.conversingWith = playerId;
        this.conversationDeadlineTick = this.level().getGameTime() + 600L; // talkingLock 30 秒，每句話刷新，逾時/走遠雙重釋放
        this.getNavigation().stop();
    }

    public void endConversation(UUID playerId) {
        if (playerId != null && playerId.equals(this.conversingWith)) {
            this.conversingWith = null;
            LOGGER.info("[MyNPC] conversation ended npc={} behavior={}", data.name, getBehavior());
        }
    }

    public boolean isConversing() { return conversingWith != null; }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        // 1.6.1 只認主手：雙手各觸發一次會讓交易/對話介面閃現消失
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!this.level().isClientSide && player instanceof ServerPlayer serverPlayer) {
            // Slice3 臨時 NPC：右鍵只開結構化選項（零 LLM），不開編輯/交易/僱傭防劫持
            if (ephemeral) {
                com.example.mynpc.platform.encounter.EncounterDirector.interact(serverPlayer, this);
                return InteractionResult.SUCCESS;
            }
            // 7d 僱傭付費：手拿綠寶石＋蹲下右鍵（防誤觸：沒拿不扣）；OP 空手蹲下仍開編輯。
            if (player.isShiftKeyDown() && canHire && hireDef != null
                    && player.getMainHandItem().is(itemOf(hireDef.price()) == null ? Items.AIR : itemOf(hireDef.price()))) {
                String msg = tryHire(serverPlayer, countHires((ServerLevel) this.level(), serverPlayer.getUUID()));
                ChatService.startConversation(serverPlayer, this);
                ChatService.replyPrivate(serverPlayer, this, ChatService.sanitize(msg, 300));
                return InteractionResult.SUCCESS;
            }
            // 1.8.1 成書傳記憶：手持成書（不蹲下）右鍵 = 讀給他聽，寫進釘選記憶。
            if (!player.isShiftKeyDown()
                    && com.example.mynpc.platform.book.MemoryBookService
                            .isReadableBook(player.getMainHandItem())) {
                String msg = com.example.mynpc.platform.book.MemoryBookService
                        .readBookToNpc(serverPlayer, this, player.getMainHandItem());
                ChatService.startConversation(serverPlayer, this);
                ChatService.replyPrivate(serverPlayer, this, ChatService.sanitize(msg, 300));
                return InteractionResult.SUCCESS;
            }
            // alpha1.5 裝備穿脫只限編輯視窗裝備分頁，世界點擊不扒裝/不換裝。
            // 1.0 編輯：Shift+右鍵開編輯介面（需 OP 2）；一般右鍵聊天。
            if (player.isShiftKeyDown()) {
                if (serverPlayer.hasPermissions(2)) {
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(serverPlayer,
                            new com.example.mynpc.platform.network.OpenEditGuiPayload(
                                    this.getUUID().toString(), data.name, data.personaPrompt, data.skinId,
                                    com.example.mynpc.platform.spawn.AdvancedOptions.toJson(this),
                                    com.example.mynpc.platform.chat.ChatService.canUseAiEnrich(),
                                    com.example.mynpc.platform.config.PresetStore.professionListJson(), com.example.mynpc.platform.config.PresetStore.worldListJson(), com.example.mynpc.platform.relation.RelationService.choicesJson(serverPlayer.serverLevel(), this.position(), this)));
                } else {
                    serverPlayer.sendSystemMessage(Component.literal(
                            "編輯 NPC 需要 OP 權限（單人模式請開作弊）"));
                }
                return InteractionResult.SUCCESS;
            }
            // 1.6.1 右鍵一律開對話 GUI；商人在 GUI 內按「交易」開交易介面，避免衝突閃退。
            // D1：睡覺中右鍵先警告、再右鍵吵醒、同晚第二次拒絕（設計 3.3）。
            String wakeLine = wakeCheck(serverPlayer.getUUID());
            if (wakeLine != null) {
                ChatService.startConversation(serverPlayer, this);
                ChatService.replyPrivate(serverPlayer, this,
                        "<" + ChatService.sanitize(data.name, 32) + "> "
                                + ChatService.sanitize(wakeLine, 200));
                return InteractionResult.SUCCESS;
            }
            ChatService.startConversation(serverPlayer, this);
            return InteractionResult.SUCCESS;
        }
        return super.mobInteract(player, hand);
    }

    /** D1：被攻擊扣耐心 30、情緒轉害怕（設計 1.2）；睡著被打自動醒。 */
    @Override
    public boolean hurt(DamageSource source, float amount) {
        // 法則：可死亡關閉=NPC 無敵（虛空等穿透無敵的傷害除外）
        if (!this.level().isClientSide && amount > 0 && this.level() instanceof ServerLevel sl
                && !RelationService.rule(sl, "canDie")
                && !source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return false;
        }
        // 1.16.4 方案一（使用者拍板）：僱傭期間僱主攻擊永遠免傷、永不還手、
        // 永不逃跑、不扣耐心；滑動窗 10 秒內累計 5 下才解約（好感-15＋釘選記憶），
        // 第 2、4 下警告，解約後也不反擊。舊版第 3 下 endContract 後落入正常受傷、
        // employerUuid 已清導致 maybeRetaliate 防護失效而還手（真機回報）。
        if (!this.level().isClientSide && amount > 0 && isHired()
                && source.getEntity() instanceof Player attacker
                && attacker.getUUID().equals(employerUuid)) {
            long now = this.level().getGameTime();
            employerHitTicks.removeIf(t -> now - t > HireGuardPolicy.HIT_WINDOW_TICKS);
            employerHitTicks.addLast(now);
            employerHitCount = HireGuardPolicy.countHitsInWindow(
                    new java.util.ArrayList<>(employerHitTicks), now);
            employerHitWindowTick = now;
            // 保底：目標/逃跑/反擊狀態若指向僱主立刻清掉，絕不還手不逃
            if (getTarget() != null && employerUuid.equals(getTarget().getUUID())) setTarget(null);
            if (employerUuid.equals(fleeFromUuid)) { fleeFromUuid = null; fleeUntilTick = -1; }
            if (employerUuid.equals(retaliateTargetUuid)) {
                retaliateTargetUuid = null; retaliateWindupUntilTick = -1; retaliateUntilTick = -1;
            }
            if (HireGuardPolicy.isDismissHit(employerHitCount)) {
                UUID employer = employerUuid;
                String msg = endContract("attacked");
                addAffinity(employer, -15, "hurt-employer");
                pinMemory("曾被僱主攻擊，合約解除");
                if (attacker instanceof ServerPlayer sp) sp.sendSystemMessage(
                        Component.literal(ChatService.sanitize(msg, 300)));
                LOGGER.info("[MyNPC] hire ended by employer attacks npc={} employer={} hits={} hp={}",
                        data.name, employer, 5, this.getHealth());
                return false; // 解約這一下也免傷，解約後不反擊
            }
            if (HireGuardPolicy.isWarningHit(employerHitCount)) {
                String warn = employerHitCount == 2
                        ? "喂，我是來保護你的。再打我就走。"
                        : "最後警告。再打一下，合約結束，我走人。";
                if (attacker instanceof ServerPlayer sp) sp.sendSystemMessage(Component.literal(
                        "<" + ChatService.sanitize(data.name, 32) + "> "
                                + ChatService.sanitize(warn, 200)));
            }
            LOGGER.info("[MyNPC] hire friendly fire tolerated npc={} hits={}/5 hp={}",
                    data.name, employerHitCount, this.getHealth());
            return false;
        }
        boolean wasSleeping = this.isSleeping()
                || (!this.level().isClientSide && currentPhase() == Depth.Phase.SLEEP);
        boolean hurt = super.hurt(source, amount);
        if (hurt && !this.level().isClientSide && amount > 0) {
            if (this.isSleeping()) this.stopSleeping();
            // awakened 只在真的睡覺被打醒時設：以前任何受傷都設，夜哨夜間站崗（WORK）
            // 被打一下就被蓋成 REST 6000 tick、整晚不站崗；白天工作受傷也無故變休息。
            if (wasSleeping) awakenedUntilTick = this.level().getGameTime() + 6000;
            UUID attackerId = source.getEntity() instanceof Player pl ? pl.getUUID() : null;
            boolean wasRetaliating = attackerId != null && attackerId.equals(retaliateTargetUuid);
            drainPatience(attackerId, Depth.COST_HURT, "hurt");
            emotionEvent("hurt");
            // 1.11 受傷逃跑：模塊開且傷到性格的撤退門檻就逃，不跟攻擊者硬拚（反擊模塊優先）
            if (source.getEntity() instanceof LivingEntity atk && hasModule("flee")
                    && !(hasModule("retaliate") && isBadTemper()
                         && attackerId != null && getPatience(attackerId) == 0)) {
                if (profile().shouldRetreat(this.getHealth(), this.getMaxHealth())) {
                    fleeFromUuid = atk.getUUID();
                    fleeStartPos = this.position();
                    fleeUntilTick = this.level().getGameTime() + 200; guardDuty.cryRetreat(this.level());
                    this.setTarget(null);
                    LOGGER.info("[MyNPC] behavior flee npc={} from={} hp={}/{}",
                            data.name, atk.getName().getString(), this.getHealth(), this.getMaxHealth());
                }
            }
            if (source.getEntity() instanceof CustomNpc foe && this.level() instanceof ServerLevel sl)
                RelationService.bond(sl, this, foe, com.example.mynpc.core.SocialBonds.Event.HURT);
            if (wasRetaliating && !retaliateEscalated) { // 觸發前搖的那一下不算反擊升級
                retaliateEscalated = true; // 警告後還反擊 -> 自衛，解除不致命限制
                LOGGER.info("[MyNPC] behavior retaliate escalated npc={} target={}", data.name, attackerId);
            }
            if (attackerId != null && getPatience(attackerId) == 0)
                maybeRetaliate(attackerId, "hurt-zero", true); // 被打觸發不吃冷卻
            if (source.getEntity() instanceof Player attacker && !attacker.getUUID().equals(employerUuid)) {
                addAffinity(attacker.getUUID(), Traits.attackAffinityPenalty(traits), "hurt");
                pinMemory("曾被玩家攻擊，心裡有疙瘩");
                // 1.5 八卦：攻擊是大事，熱度高（同玩家同天只傳一條，防刷在事實表）
                // Slice3 臨時 NPC 不寫持久八卦
                if (!ephemeral && this.level() instanceof ServerLevel sl) {
                    RelationService.recordEvent(sl, "attack", -1, attacker.getUUID(), this, 3,
                            "玩家攻擊了" + data.name);
                }
            }
        }
        return hurt;
    }

    @Override
    public void die(DamageSource cause) {
        if (!this.level().isClientSide && isHired()) {
            UUID employer = employerUuid;
            endContract("death");
            if (this.level() instanceof ServerLevel sl) tellEmployer(sl, employer, "（" + data.name + " 死了，合約解除，錢不退）");
        }
        // 1.5 關係網：死亡是全村大事，事實＋名冊/關係邊標 gone（邊保留不刪）
        // Slice3 臨時 NPC 不進名冊/不可復活，死亡只由事件導演回收
        if (!ephemeral && !this.level().isClientSide && this.level() instanceof ServerLevel sl) {
            UUID killer = cause.getEntity() instanceof Player pl ? pl.getUUID() : new UUID(0, 0);
            RelationService.recordEvent(sl, "death", -1, killer, this, 3,
                    cause.getEntity() instanceof Player ? "玩家殺了" + data.name : data.name + "死了");
            com.example.mynpc.platform.revive.ReviveService.onDeath(sl, this, cause);
            RelationService.onNpcGone(sl, this);
        }
        // 審查第 4 項：死亡關交易介面清鎖
        if (tradingPlayer instanceof ServerPlayer sp) sp.closeContainer();
        setTradingPlayer(null);
        if (!this.level().isClientSide) ChatService.closeAllFor(this, "倒下了");
        // 騎馬 spike：NPC 死亡召喚馬跟著消失，不留無主馴服馬
        com.example.mynpc.platform.mount.MountService.cleanupFor(this, "death");
        super.die(cause);
    }

    /** H2：外部移除（/kill、discard 等非死亡路徑）也要標 gone；卸載/換維度不算。 */
    @Override
    public void remove(RemovalReason reason) {
        // 死亡/丟棄清僱傭登記；UNLOADED/CHANGED_DIMENSION 保留（卸載/跨維度仍佔上限）
        if (reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED) {
            HIRE_REGISTRY.remove(getUUID());
            // 騎馬 spike：NPC 被移除（/kill、discard）召喚馬跟著清理；卸載不算
            com.example.mynpc.platform.mount.MountService.cleanupFor(this, "removed:" + reason);
            if (this.level() instanceof ServerLevel sl) DoorCoordinator.release(this, sl, "removed");
        }
        if (!ephemeral && !this.level().isClientSide && this.level() instanceof ServerLevel sl
                && (reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED)) {
            RelationService.onNpcGone(sl, this);
            ChatService.onNpcRemoved(this);
            LOGGER.info("[MyNPC] npc removed externally npc={} reason={} registry=gone", data.name, reason);
        }
        super.remove(reason);
    }

    @Override
    public boolean doHurtTarget(Entity target) {
        // 最後防線：躺床/交易中不命中（任何索敵路徑漏進來都擋下並清目標，不靜默）
        if (!this.level().isClientSide && (this.isSleeping() || tradingPlayer != null)) {
            if (getTarget() == target) setTarget(null);
            illegalObservedCount++;
            LOGGER.warn("[MyNPC] attack blocked npc={} state={} sleeping={} trading={} count={}",
                    data.name, primaryState(), this.isSleeping(), tradingPlayer != null,
                    illegalObservedCount);
            return false;
        }
        // 1.16.4 僱主保底：合約中永遠不打僱主（任何索敵路徑漏進來都擋下）
        if (!this.level().isClientSide && isHired() && target != null
                && employerUuid.equals(target.getUUID())) {
            if (getTarget() == target) setTarget(null);
            return false;
        }
        // 權力閉環階級差：低階不攻擊同組織高階（任何索敵路徑漏進來都擋下，同僱主保底層級）
        if (!this.level().isClientSide && target instanceof CustomNpc superior
                && !com.example.mynpc.core.OrgTree.mayAttack(orgId, rankValue,
                        superior.orgId, superior.rankValue)) {
            if (getTarget() == target) setTarget(null);
            LOGGER.info("[MyNPC] rank hierarchy block npc={} rank={} target={} targetRank={} org={}",
                    data.name, rankValue, superior.data.name, superior.rankValue, orgId);
            return false;
        }
        boolean wasAlive = target instanceof LivingEntity le0 && le0.isAlive();
        // 紅線：和平模式或創造/旁觀玩家永遠不打（自衛升級也不例外）
        if (!this.level().isClientSide && target instanceof Player pl
                && (pl.isCreative() || pl.isSpectator()
                    || this.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL)) {
            return false;
        }
        // 1.11.1 不致命：惹毛就打的命中傷害封頂，至少留玩家 2 心（4 HP），不靠停手時機賭
        if (!this.level().isClientSide && !retaliateEscalated
                && target instanceof LivingEntity le && isRetaliateTarget(le)) {
            if (le.getHealth() <= 4.0F || retaliateHits >= 6) return false;
            float dmg = (float) Math.min(4.0D, Math.min(
                    this.getAttributeValue(Attributes.ATTACK_DAMAGE), le.getHealth() - 4.0F));
            boolean hit = dmg > 0 && le.hurt(this.damageSources().mobAttack(this), dmg);
            if (hit) {
                retaliateHits++;
                double dx = le.getX() - getX(), dz = le.getZ() - getZ();
                le.knockback(0.4D, -dx, -dz);
                LOGGER.info("[MyNPC] behavior retaliate hit npc={} target={} hits={}/6 dmg={} targetHp={}",
                        data.name, le.getName().getString(), retaliateHits, dmg, le.getHealth());
            }
            return hit;
        }
        LivingEntity rescued = target instanceof Monster mob ? mob.getTarget() : null;
        boolean hit = super.doHurtTarget(target);
        if (hit && wasAlive && target instanceof Monster
                && target instanceof LivingEntity le1 && !le1.isAlive()) {
            gainGrowthXp(Growth.XP_KILL_MONSTER, "kill-monster");
            if (rescued instanceof CustomNpc saved && saved.isAlive() && this.level() instanceof ServerLevel sl)
                RelationService.bond(sl, saved, this, com.example.mynpc.core.SocialBonds.Event.SAVED);
        }
        if (hit && !this.level().isClientSide) {
            LOGGER.info("[MyNPC] npc attack npc={} target={} targetHp={}",
                    data.name, target.getName().getString(),
                    target instanceof LivingEntity le ? le.getHealth() : -1);
        }
        return hit;
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide || !(this.level() instanceof ServerLevel serverLevel)) return;
        // 1.6.1 對話停步：停下、看著玩家；逾時/玩家離開/走太遠自動結束恢復
        if (conversingWith != null && this.getTarget() == null) {
            Entity talker = serverLevel.getEntity(conversingWith);
            if (talker == null || !talker.isAlive()
                    || this.level().getGameTime() > conversationDeadlineTick
                    || this.distanceToSqr(talker) > 144.0D) {
                if (talker instanceof ServerPlayer sp) ChatService.stopConversation(sp);
                else conversingWith = null;
            } else {
                this.getNavigation().stop();
                this.getLookControl().setLookAt(talker, 30.0F, 30.0F);
            }
        }
        LivingEntity combat = this.getTarget();
        if (guardDuty.strayedFromHome(combat)) {
            this.setTarget(null);
            combat = null;
        }
        // 1.11.1 惹毛就打狀態機：前搖/不致命上限/冷卻都在這裡收斂
        retaliateTick(serverLevel);
        combat = this.getTarget();
        if (combat instanceof Player && !isRetaliateTarget(combat)
                && (!combat.isAlive() || this.distanceToSqr(combat) > 32.0D * 32.0D)) {
            this.setTarget(null);
            combat = null;
        }
        // 1.16.4 通用清目標：目標死亡/被移除就清（真機：傭兵打死 NPC 後 target 沒人清，
        // BehaviorGoal.canUse 永遠 false，打完不跟隨）。不限玩家，NPC/怪物都清。
        LivingEntity stale = this.getTarget();
        if (stale != null && (!stale.isAlive() || stale.isRemoved())) {
            LOGGER.info("[MyNPC] target cleared npc={} stale={} alive={} removed={} behavior={}",
                    data.name, stale.getName().getString(), stale.isAlive(), stale.isRemoved(), getBehavior());
            this.setTarget(null);
            combat = null;
        }
        stateAuditTick(serverLevel);
        DoorCoordinator.tick(this, serverLevel); BedNav.sleepAnchorTick(this); // alpha6.5 睡偏拉回床心
        brainTick(serverLevel);
        chaseLeashTick(serverLevel);
        guardDuty.tick(serverLevel);
        orderDuty.tick(serverLevel);
        protectEmployerTick(serverLevel);
        behaviorModuleTick(serverLevel);
        stuckTick(serverLevel);
        if (combat == null && --decisionCooldown <= 0) {
            decisionCooldown = 10;
            acquireTarget(serverLevel);
        }
        particleSkillTick(serverLevel);
        slice2Tick(serverLevel);
        waterFearTick(serverLevel);
        fireFearTick(serverLevel);
        if(!isUnit() && !ephemeral) maybeIdleLine(serverLevel);
        if(!ephemeral) depthTick(serverLevel);
        // 1.5 總名冊同步（每 5 秒錯開）＋社交互動檢查（每秒錯開，零 API）
        long gt = serverLevel.getGameTime();
        int offset = Math.floorMod(this.getUUID().hashCode(), 100);
        if (!ephemeral && gt % 100 == offset) RelationService.syncRegistry(serverLevel, this);
        if (!ephemeral && !isUnit() && gt % 20 == offset % 20) RelationService.socialTick(serverLevel, this);
        if (serverLevel.getGameTime() % 20 == 0) contractTick(serverLevel);
        if (gt % 40 == offset % 40) com.example.mynpc.platform.org.OrgService.catchUp(serverLevel, this);
        // alpha1.7：同店站位同格自癒（舊存檔擠櫃台），10秒節流+UUID錯峰
        if (!ephemeral && serverLevel.getGameTime() % 200 == Math.floorMod(getUUID().hashCode(), 200))
        {
            com.example.mynpc.platform.place.PlaceService.rebalanceIfDuplicate(serverLevel, this);
            com.example.mynpc.platform.place.BindingHealth.noticeTick(serverLevel, this);
        }
        // 審查第 4/6 項：交易中狀態變化關介面（死亡/打烊/好感拒絕/走遠/玩家已關介面清鎖）
        if (tradingPlayer != null) {
            // 開介面後 1 秒寬限：封包/選單同步未完成時 menuGone 不誤關（閃退主因之一）
            boolean menuGone = serverLevel.getGameTime() - tradeOpenedTick > 20
                    && tradingPlayer instanceof ServerPlayer sp2
                    && !(sp2.containerMenu instanceof net.minecraft.world.inventory.MerchantMenu);
            if (!this.isAlive() || !tradeClosedReason().isBlank() || !canTrade()
                    || Economy.refusesTrade(getAffinity(tradingPlayer.getUUID()))
                    || tradingPlayer.isRemoved() || this.distanceToSqr(tradingPlayer) > 144.0D || menuGone) {
                if (tradingPlayer instanceof ServerPlayer sp) sp.closeContainer();
                setTradingPlayer(null);
                currentOffers = null;
                offerStates.clear();
                LOGGER.info("[MyNPC] trade closed (state) npc={} menuGone={}", data.name, menuGone);
            }
        }
    }

    /**
     * 1.16.2 護衛保護僱主（真機回報「僱傭兵沒有保護我」）：
     * 舊索敵只認 Monster，攻擊僱主的是 NPC/玩家時完全不理。
     * 現在僱主最近被誰打、或僱主正在打誰（10 秒內），就鎖定那個目標，
     * 含 NPC 與玩家；不打僱主本人/自己/同僱主的其他僱傭兵/創造旁觀。
     */
    /**
     * 1.16.6 P0-3 追擊牽繩（組長）＋硬化遲滯對齊：鎖定 <=18 格；
     * 放棄需目標距僱主 >22 且傭兵距僱主 >22 同時成立（單邊超距不放棄，
     * 防 19-21 格鬼畜拉扯），
     * 掛 4 秒 returnToEmployerLock 切回 FOLLOW（期間不再索敵），
     * 超距沿用 FOLLOW 既有 >16 格安全傳送回僱主身邊。
     */
    private void chaseLeashTick(ServerLevel level) {
        if (!isHired() || hireDef == null || !hireDef.combat()) return;
        LivingEntity target = getTarget();
        if (target == null) return;
        if (!(employerEntity() instanceof LivingEntity employer) || !employer.isAlive()) return;
        double npcDist = Math.sqrt(distanceToSqr(employer));
        double targetDist = Math.sqrt(target.distanceToSqr(employer));
        if (HireGuardPolicy.shouldAbandon(npcDist, targetDist)) { // Slice0 遲滯：鎖18/棄22
            LOGGER.info("[MyNPC] hire chase leash npc={} target={} npcDist={} targetDist={} abandon",
                    data.name, target.getName().getString(), Math.round(npcDist), Math.round(targetDist));
            setTarget(null);
            returnToEmployerLockUntilTick = level.getGameTime() + 80; // 4 秒
            setBehavior(Behavior.FOLLOW, employerUuid);
            this.getNavigation().stop();
        }
    }

    private void protectEmployerTick(ServerLevel level) {
        if (!isHired() || hireDef == null || !hireDef.combat()) return;
        // 硬化：回主鎖定期不主動索敵，但僱主正在挨打不發呆——
        // 攻擊者 2 秒內打過僱主且在鎖定範圍內，解除回主鎖立刻護主。
        boolean inReturnLock = level.getGameTime() < returnToEmployerLockUntilTick;

        if (level.getGameTime() % 10 != Math.floorMod(getUUID().hashCode(), 10)) return;
        if (!(employerEntity() instanceof LivingEntity employer) || !employer.isAlive()) return;
        long now = employer.tickCount; // lastHurt*Timestamp 是實體 tickCount，不是 gameTime
        LivingEntity threat = null;
        LivingEntity attacker = employer.getLastHurtByMob();
        boolean employerJustHit = attacker != null
                && now - employer.getLastHurtByMobTimestamp() <= 40;
        if (inReturnLock && !employerJustHit) return; // 回主中且僱主沒挨打：專心回主
        if (attacker != null && now - employer.getLastHurtByMobTimestamp() <= 200) threat = attacker;
        if (threat == null) {
            LivingEntity employerTarget = employer.getLastHurtMob();
            if (employerTarget != null && now - employer.getLastHurtMobTimestamp() <= 200)
                threat = employerTarget;
        }
        if (threat == null || !threat.isAlive() || threat == this || threat == employer) return;
        if (threat instanceof Player pl && (pl.isCreative() || pl.isSpectator())) return;
        if (threat instanceof CustomNpc other && other.isHiredBy(employerUuid)) return;
        // 階級差：護主也不鎖同組織高階（doHurtTarget 會擋，提早不追才不鬼畜跟著跑）
        if (threat instanceof CustomNpc other
                && !com.example.mynpc.core.OrgTree.mayAttack(orgId, rankValue, other.orgId, other.rankValue)) return;
        if (!HireGuardPolicy.shouldLock(Math.sqrt(threat.distanceToSqr(employer)))) return; // Slice0 遲滯鎖定18格
        if (inReturnLock) returnToEmployerLockUntilTick = 0; // 護主優先，解除回主鎖
        if (getTarget() != threat) {
            setTarget(threat);
            LOGGER.info("[MyNPC] hire protect npc={} employer={} threat={} dist={}",
                    data.name, employer.getName().getString(), threat.getName().getString(),
                    Math.round(Math.sqrt(distanceToSqr(threat))));
        }
    }

    /** 主動索敵：半徑依性格（底值守哨 16 格、跟隨 12 格），只找敵對生物（原生 MeleeAttackGoal 負責追打）。 */
    private void acquireTarget(ServerLevel level) {
        if (this.isSleeping() || tradingPlayer != null || isConversing()) return;
        boolean guard = guardDuty.guardsHome();
        boolean nightWatch = nightWatchDutyActive() || nightGuardActive();
        if (!guard && !nightWatch && behavior != Behavior.FOLLOW && !guardDuty.stallReady()) return;
        if (hasModule("monster_flee") && !guard && !nightWatch) return; // 怕怪後退者不主動索敵（夜哨例外：站崗要打）
        if (isHired() && (hireDef == null || !hireDef.combat())) return;
        if (isHired() && level.getGameTime() < returnToEmployerLockUntilTick) return; // 回主鎖定期
        LivingEntity employer = isHired() && employerEntity() instanceof LivingEntity le ? le : null;
        Monster nearest = null;
        double best = Double.MAX_VALUE;
        for (Monster m : level.getEntitiesOfClass(Monster.class, this.getBoundingBox().inflate(isHired() ? 24.0D : profile().scanRange()))) {
            if (!m.isAlive() || !shouldAttack(m)) continue;
            // 硬化遲滯：僱傭中主動索敵只打僱主 18 格內的怪（與鎖定同值）
            if (employer != null && Math.sqrt(m.distanceToSqr(employer)) > HireGuardPolicy.ACQUIRE_RANGE) continue;
            double d = this.distanceToSqr(m);
            if (d < best) { best = d; nearest = m; }
        }
        if (nearest != null) {
            this.setTarget(nearest);
            LOGGER.info("[MyNPC] npc target acquired npc={} target={} dist={}",
                    data.name, nearest.getName().getString(), Math.sqrt(best));
        }
    }

    /** 行為 Goal：每 0.5 秒依行為狀態下移動令；有戰鬥目標時讓給 MeleeAttackGoal。 */
    private class BehaviorGoal extends Goal {
        private int cooldown = 0;
        BehaviorGoal() {
            this.setFlags(java.util.EnumSet.of(Goal.Flag.MOVE));
        }
        @Override public boolean canUse() {
            // 騎乘中移動歸 MountService 驅動馬：行為 Goal（含跟隨傳送）停用，
            // 不然 NPC 會被自己的跟隨傳送甩下馬（馬不跟著傳，位置被騎乘拉回/摔落）。
            return !CustomNpc.this.level().isClientSide
                    && !CustomNpc.this.isPassenger()
                    && CustomNpc.this.getTarget() == null
                    && !CustomNpc.this.isConversing()
                    && CustomNpc.this.tradingPlayer == null
                    && (getBehavior() != Behavior.NONE
                            || (!ephemeral && currentPhase() == Depth.Phase.SLEEP))
                    // 狀態機真管移動：躺床/死亡/互動中不下移動令（GO_HOME 可走去睡）
                    && CustomNpc.this.canDoNow(
                            com.example.mynpc.core.NpcStateMachine.Action.MOVE);
        }
        @Override public boolean canContinueToUse() { return canUse(); }
        @Override public void tick() {
            if (--cooldown <= 0) {
                cooldown = 10;
                if (CustomNpc.this.level() instanceof ServerLevel sl) runBehavior(sl);
            }
        }
    }

    /** 安全站立格：腳下實心、頭身2格空、無流體（跟隨傳送與 stuck 傳送共用同一判定）。 */
    public static boolean isSafeStandCell(ServerLevel level, BlockPos cell) {
        return level.getBlockState(cell.below()).isSolidRender(level, cell.below())
                && level.getBlockState(cell).getCollisionShape(level, cell).isEmpty()
                && level.getBlockState(cell.above()).getCollisionShape(level, cell.above()).isEmpty()
                && level.getFluidState(cell).isEmpty()
                && level.getFluidState(cell.below()).isEmpty();
    }

    /** 僱主旁安全落點：周圍2格內的安全站立格；找不到回null不傳。 */
    public static BlockPos safeLandingNear(ServerLevel level, BlockPos center) {
        for (int r = 1; r <= 2; r++)
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                for (int dy = 1; dy >= -2; dy--) {
                    BlockPos cell = center.offset(dx, dy, dz);
                    if (isSafeStandCell(level, cell)) return cell;
                }
            }
        return null;
    }

    private void runBehavior(ServerLevel level) {
        // 躺在床上不跑任何移動行為（模塊層攤位/路線以前沒查 isSleeping，
        // 早上相位切 WORK 但還沒被叫醒的那幾 tick 會躺著被下 moveTo）
        if (this.isSleeping()) {
            if (!isSleepPhase() && !isHired()) this.stopSleeping();
            else return;
        }
        if (guardDuty.interceptMove()) return; // 夜哨攔人：走到不受歡迎的玩家面前
        if (orderDuty.move(level)) return; // 軍令守點優先於站位、路線、作息
        Behavior b = getBehavior();
        // 1.11 行為模塊覆蓋層（跟隨/戰鬥優先）：怕黑/怕雷回家、巡邏周邊、主動跟隨
        if (b != Behavior.FOLLOW && this.getTarget() == null && !isHired()) {
            long dayTime = dayTimeOf(level) % 24000L;
            // alpha5.2 優先站點位：工作時間有指派站位（攤位/工位/崗位）就先
            // 站到點位再做其他事，排在回家模塊/路線/跟隨/巡邏之前；
            // 危機（有目標）與僱傭仍優先（外層已擋），對話/交易由 Goal 層擋。
            if (currentPhase() == Depth.Phase.WORK) {
                if (stallPos != null) {
                    if (workCommuteTimeout(level, stallPos)) return;
                    if (stallBehavior(level)) return;
                }
                BlockPos spot = workSpotPos != null ? workSpotPos : postPos;
                if (spot != null) {
                    if (workCommuteTimeout(level, spot)) return;
                    double pdx = this.getX() - (spot.getX() + 0.5D), pdz = this.getZ() - (spot.getZ() + 0.5D);
                    double pdSq = pdx * pdx + pdz * pdz;
                    if (!com.example.mynpc.core.PlaceModel.standSettled(pdSq, getY() - spot.getY())) {
                        StandNav.moveToStand(this, level, spot, pdSq > 1.0D ? 1.0D : 0.6D);
                    } else {
                        this.getNavigation().stop();
                    }
                    return;
                }
            }
            // 括號：夜哨豁免 dark_home 與 thunder_home 兩者（&& 優先於 ||，
            // 以前 thunder_home 那半沒被 !isNightWatch() 管到，打雷夜哨就跑回家不站崗）
            // alpha5.3 睡覺時段不被回家模塊搶走：交給作息層找床睡
            boolean goHome = !isSleepPhase() && !isNightWatch()
                    && ((hasModule("dark_home") && dayTime >= 13000L)
                    || (hasModule("thunder_home") && level.isThundering()));
            if (goHome && homePos != null) {
                if (this.distanceToSqr(Vec3.atCenterOf(homePos)) > 9.0D) {
                    brainMoveTo(homePos.getX() + 0.5D, homePos.getY(),
                            homePos.getZ() + 0.5D, 1.1D);
                } else if (!isSleepPhase()) {
                    strollNear(homePos, 4);
                }
                return;
            }
            // 1.16.3 路線：有指定路線就照路線走，不綁巡邏行為（村民米米作息行為
            // 以前被 strollNear 蓋掉：跑到第一點後亂走重複）。工作時間執行，
            // 休息/睡覺交還作息；跟隨/僱傭/戰鬥/對話仍優先（外層已擋）。
            if (routePoints.size() >= 2 && level.getGameTime() % 200 == 0) {
                LOGGER.info("[MyNPC] route check npc={} phase={} behavior={} point={}/{} pos={}",
                        data.name, currentPhase(), b, routeIndex + 1, routePoints.size(),
                        this.blockPosition().toShortString());
            }
            if (routePoints.size() >= 2 && currentPhase() == Depth.Phase.WORK
                    && routeBehavior(level)) {
                return;
            }
            // alpha5.3 跟隨玩家模塊只在工作時段，休息/睡覺不跟著玩家跑整晚
            if (hasModule("follow_player") && currentPhase() == Depth.Phase.WORK
                    && b != Behavior.STAY && b != Behavior.HOME) {
                Player nearest = level.getNearestPlayer(this, 16.0D);
                if (nearest != null && nearest.isAlive() && !nearest.isSpectator()) {
                    double dist = this.distanceTo(nearest);
                    if (dist > 3.0D) brainMoveTo(nearest, dist > 10 ? 1.3D : 1.0D);
                    else this.getNavigation().stop();
                    return;
                }
            }
            if (hasModule("patrol_area") && b != Behavior.PATROL && b != Behavior.WANDER
                    && currentPhase() == Depth.Phase.WORK) {
                // 1.16 leash：漂出家點 16 格先回家，不無限漂移
                BlockPos pAnchor = postPos != null ? postPos : homePos;
                if (pAnchor != null && this.distanceToSqr(Vec3.atCenterOf(pAnchor)) > 64.0D)
                    brainMoveTo(pAnchor.getX()+0.5D, pAnchor.getY(), pAnchor.getZ()+0.5D, 1.0D);
                else strollNear(pAnchor, 6);
                return;
            }
        }
        // D1 作息覆蓋層（設計 3.1）：跟隨/戰鬥/交易/對話優先於作息，其餘到點切換。
        if (b != Behavior.FOLLOW && this.getTarget() == null
                && tradingPlayer == null && conversingWith == null && !isHired()) {
            Depth.Phase phase = currentPhase();
            if (phase != Depth.Phase.SLEEP) lastSleepPhaseSeen = phase;
            if (phase == Depth.Phase.SLEEP) {
                sleepBehavior(level); // alpha6.3 單一任務：不先跑 scheduleTimeout 停導航
                return;
            }
            if (phase == Depth.Phase.REST) {
                if (this.isSleeping()) this.stopSleeping();
                BlockPos restAnchor = sleepAnchor();
                if (restAnchor == null && isNightWatch()) restAnchor = postPos; // 夜哨白天在崗位附近休息
                // alpha5.3 住家無傍晚回站位/家點附近休息，不鎖在外面漂移點
                if (restAnchor == null) restAnchor = assignedStandSpot();
                if (restAnchor == null) restAnchor = homePos;
                if (restAnchor == null) {
                    // 無錨點（夜哨沒崗位、一般 NPC 沒住家）：鎖定進休息當下位置為錨點。
                    // 以前只有夜哨鎖、一般 NPC 每輪以自己位置為中心漫步，中心跟著走＝無限漂移。
                    if (dayRestAnchor == null) dayRestAnchor = this.blockPosition();
                    restAnchor = dayRestAnchor;
                }
                // alpha1.15 回錨門檻10格>漫步對角，避免走到邊界被拉回又走出去來回循環
                if (restAnchor != null && this.distanceToSqr(Vec3.atCenterOf(restAnchor))
                        > Depth.restReturnDistSq()) {
                    if (scheduleTimeout(level, phase)) return;
                    brainMoveTo(restAnchor.getX() + 0.5D, restAnchor.getY(),
                            restAnchor.getZ() + 0.5D, 1.0D);
                    return;
                }
                scheduleMoveSinceTick = -1;
                if (isNightWatch()) {
                    // 白天穩定休息：錨點2格內、約30秒才偶爾小挪步，其餘停著不來回跑
                    if (!this.getNavigation().isDone()) return;
                    long win = Math.floorMod(level.getGameTime()
                            + Math.floorMod(getUUID().hashCode(), 600), 600);
                    if (win < 10) strollNear(restAnchor, Depth.restStrollRadius(true));
                    else this.getNavigation().stop();
                } else {
                    strollNear(restAnchor, isPlaceBound() ? 3 : Depth.restStrollRadius(false));
                }
                return;
            }
            dayRestAnchor = null; // 回工作/睡覺清休息錨點，下次白天重新鎖定
            noBedSleepAnchor = null; cachedBed = null; sleepMoveSinceTick = -1; nextBedSearchTick = -1;
            if (this.isSleeping()) this.stopSleeping();
        }
        if (b == Behavior.SCHEDULE) {
            long dayTime = dayTimeOf(level) % 24000L;
            boolean night = dayTime >= 12000L;
            if (isNightWatch()) {
                // 夜哨晚上站崗不回家；沒崗位槽就原地附近待著
                if (postPos != null) brainMoveTo(postPos.getX() + 0.5D,
                        postPos.getY(), postPos.getZ() + 0.5D, 1.0D);
                else strollNear(this.blockPosition(), 4);
                return;
            }
            if (night || level.isThundering()) {
                b = Behavior.HOME;
            } else {
                // 綁了店但店裡沒有他的位置：白天就在店裡走動，不要整天待在家
                BlockPos shop = com.example.mynpc.platform.place.PlaceService.floorCenter(level, placeId).orElse(null);
                strollNear(shop != null ? shop : homePos, shop != null ? 3 : 8);
                return;
            }
        }
        switch (b) {
            case FOLLOW -> {
                Entity target = followTarget == null ? null : level.getEntity(followTarget);
                if (target == null) {
                    // 跨維度/下線：原地待命，計時照走（合約到期照結清）
                    this.getNavigation().stop();
                } else {
                    double dist = this.distanceTo(target);
                    int keep = isHired() && hireDef != null ? hireDef.followDistance() : 3;
                    // 距離傳送照狼：>16 格傳送到僱主身邊。alpha1.11 防摔死：
                    // 僱主飛行/鞘翅/高空不傳（等落地），落點找僱主旁安全地面格，傳送後緩降+清摔落距離。
                    BlockPos landing = isHired() && hireDef != null && hireDef.teleportCatchUp()
                            && dist > 16.0D ? safeLandingNear(level, target.blockPosition()) : null;
                    boolean employerFallFlying = target instanceof LivingEntity le && le.isFallFlying();
                    if (landing != null && com.example.mynpc.core.HireGuardPolicy.canTeleportCatchUp(
                            target.onGround(), employerFallFlying, target.isInWater(), true)) {
                        this.teleportTo(landing.getX() + 0.5D, landing.getY(), landing.getZ() + 0.5D);
                        this.fallDistance = 0;
                        this.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                net.minecraft.world.effect.MobEffects.SLOW_FALLING, 60, 0, false, false));
                        LOGGER.info("[MyNPC] hire teleport catchup npc={} dist={} landing={}",
                                data.name, (int) dist, landing.toShortString());
                    } else if (dist > keep) {
                        brainMoveTo(target, dist > 10 ? 1.3D : 1.0D);
                    } else {
                        this.getNavigation().stop();
                    }
                }
            }
            case STAY, HOME -> {
                if (homePos != null && this.distanceToSqr(Vec3.atCenterOf(homePos)) > 4.0D) {
                    brainMoveTo(homePos.getX() + 0.5D, homePos.getY(),
                            homePos.getZ() + 0.5D, 1.0D);
                } else {
                    this.getNavigation().stop();
                }
            }
            case PATROL -> {
                if (!routeBehavior(level)) {
                    BlockPos anchor = postPos != null ? postPos : homePos; // alpha6.3 巡邏錨點半徑6
                    if (anchor != null && this.distanceToSqr(Vec3.atCenterOf(anchor)) > 64.0D)
                        brainMoveTo(anchor.getX()+0.5D, anchor.getY(), anchor.getZ()+0.5D, 1.0D);
                    else strollNear(anchor, 6);
                }
            }
            case WANDER -> {
                // 1.16：遊走以家點為錨（半徑 24），不再以自己為中心無限漂移
                BlockPos anchor = homePos != null ? homePos : this.blockPosition();
                if (this.distanceToSqr(Vec3.atCenterOf(anchor)) > 1024.0D) {
                    brainMoveTo(anchor.getX() + 0.5D, anchor.getY(),
                            anchor.getZ() + 0.5D, 1.0D);
                } else {
                    strollNear(anchor, 24);
                }
            }
            // alpha5.3 無行為白天也在家點/站位附近小晃，不整天站著發呆
            default -> strollNear(assignedStandSpot() != null ? assignedStandSpot()
                    : homePos != null ? homePos : this.blockPosition(), 4);
        }
    }

    /**
     * WORK 通勤逾時保底：上班往站位走超過 60 秒還沒到（路被堵/繞遠/尋路失敗），
     * 沒玩家在 32 格內看著就傳送就位；有人看不瞬移、重置計時繼續走、之後再判。
     * 以前只有睡覺/休息回家有 scheduleTimeout，WORK 通勤卡住就整天不到崗。
     * 回傳 true 表示本輪已傳送就位、不用再下移動令。站位本身不安全（空中/流體）不傳。
     */
    private boolean workCommuteTimeout(ServerLevel level, BlockPos spot) {
        double cdx = this.getX() - (spot == null ? 0 : spot.getX() + 0.5D);
        double cdz = this.getZ() - (spot == null ? 0 : spot.getZ() + 0.5D);
        if (spot == null || com.example.mynpc.core.PlaceModel.standCommuteExempt(
                cdx * cdx + cdz * cdz, this.getY() - spot.getY())) {
            workMoveSinceTick = -1; workMoveTarget = null;
            return false;
        }
        long now = level.getGameTime();
        if (workMoveSinceTick < 0 || !spot.equals(workMoveTarget)) {
            workMoveSinceTick = now; workMoveTarget = spot.immutable();
            return false;
        }
        if (now - workMoveSinceTick < 1200) return false;
        workMoveSinceTick = now; // 有人看/落點不安全：下一輪 60 秒後再判，不每輪重試傳送
        if (level.getNearestPlayer(this, 32.0D) != null || !isSafeStandCell(level, spot))
            return false;
        this.teleportTo(spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D);
        this.fallDistance = 0;
        this.getNavigation().stop();
        workMoveSinceTick = -1; workMoveTarget = null;
        LOGGER.info("[MyNPC] work commute teleport npc={} spot={}", data.name, spot.toShortString());
        return true;
    }

    /**
     * 作息尋路逾時保底（組長調整 4）：往家走超過 12 秒還沒到，
     * 沒玩家在 32 格內看著就傳送就位，有人看就原地休息不硬走。
     * 回傳 true 表示本輪不用再下移動令。
     */
    private boolean scheduleTimeout(ServerLevel level, Depth.Phase phase) {
        BlockPos anchor = sleepAnchor();
        if (anchor == null || this.distanceToSqr(Vec3.atCenterOf(anchor)) <= 9.0D) {
            scheduleMoveSinceTick = -1;
            scheduleGaveUpPhase = null;
            return false;
        }
        if (scheduleGaveUpPhase == phase) {
            this.getNavigation().stop();
            return true;
        }
        long now = level.getGameTime();
        if (scheduleMoveSinceTick < 0) {
            scheduleMoveSinceTick = now;
            return false;
        }
        if (now - scheduleMoveSinceTick < 240) return false;
        scheduleMoveSinceTick = -1;
        if (level.getNearestPlayer(this, 32.0D) == null) {
            this.teleportTo(anchor.getX() + 0.5D, anchor.getY(), anchor.getZ() + 0.5D); this.fallDistance = 0.0F;
            LOGGER.info("[MyNPC] schedule teleport home npc={} phase={}", data.name, phase);
        } else {
            scheduleGaveUpPhase = phase;
            this.getNavigation().stop();
            LOGGER.info("[MyNPC] schedule path timeout, rest in place npc={} phase={}", data.name, phase);
            return true;
        }
        return false;
    }

    /** 睡覺不互推（1.16.6 P1）：躺著時不可被推，位置不被擠偏。 */
    @Override public boolean isPushable() { return !this.isSleeping() && super.isPushable(); }

    @Override public void startSleeping(BlockPos bed) { super.startSleeping(bed); if (level() instanceof ServerLevel sl) { sleepStartTod = Math.floorMod(dayTimeOf(sl), 24000L); sleepStartGameTime = sl.getGameTime(); LOGGER.info("[MyNPC] sleepStart npc={} sleepStartTod={} bed={}", data.name, sleepStartTod, bed.toShortString()); } } @Override public void stopSleeping() { resetBedSearch("wake"); super.stopSleeping(); }

    private void releaseBedClaim() {
        if (claimedBedKey != null) {
            BedLeases.release(claimedBedKey, this);
            claimedBedKey = null;
        }
    }

    /**
     * 睡覺：回家，附近有空床就躺、沒有就環形散開站定休息。
     * 1.16.6 P1（真機：四隻睡覺位置偏掉擠一起）：舊 findBed 不分床頭床尾、
     * 不認領，多隻搶同一張床/躺床尾位置偏掉。現在只認 HEAD、認領鎖一床一隻、
     * 最近優先；無床依 UUID 角度環形散開 1.75 格，不全擠家點。
     */
    private void sleepBehavior(ServerLevel level) {
        // alpha5.6 新一晚重置：時段由非 SLEEP 轉入 SLEEP = 新一晚，
        // 清上一晚找床狀態再開始（同步 daytest 連跑兩天也不被舊節流擋）
        if (lastSleepPhaseSeen != Depth.Phase.SLEEP) {
            sleepNightSeq++;
            if (!this.isSleeping()) resetBedSearch("newNight");
            LOGGER.info("[MyNPC] bedDiag npc={} event=newNight night={} tick={}",
                    data.name, sleepNightSeq, this.tickCount);
        }
        lastSleepPhaseSeen = Depth.Phase.SLEEP;
        if (this.isSleeping()) return;
        // 狀態機真管睡覺：只有 GO_HOME/SLEEPING 能找床躺下
        if (!canDoNow(com.example.mynpc.core.NpcStateMachine.Action.SLEEP)) {
            long now = level.getGameTime();
            if (now - lastIllegalLogTick >= 1200) {
                lastIllegalLogTick = now;
                LOGGER.warn("[MyNPC] sleep blocked npc={} state={} phase={}",
                        data.name, primaryState(), currentPhase());
            }
            this.getNavigation().stop();
            return;
        }
        BlockPos anchor = sleepAnchor(); // alpha6.3 找床→床邊→上床，有床不被錨點拉回
        BlockPos bed = findSleepBed(level);
        if (bed != null) {
            noBedSleepAnchor = null;
            if (!bed.equals(sleepBedTarget)) { releaseBedClaim(); sleepApproachCell = null; }
            String lease = BedLeases.claim(level, bed, this); // 選床即認領，第二隻必須避開
            if (lease.isEmpty()) { cachedBed = null; return; } // 同一瞬間被搶走：下一輪重找
            sleepBedTarget = bed.immutable(); claimedBedKey = lease;
            // alpha5.3 走到床邊才躺，不從十幾格外瞬移上床；走不到 60 秒且
            // 沒人看著才直接躺（有人看繼續走，不瞬移嚇人）
            if (this.distanceToSqr(Vec3.atCenterOf(bed)) > 9.0D) {
                long now = level.getGameTime();
                if (sleepMoveSinceTick < 0) sleepMoveSinceTick = now;
                if (now - sleepMoveSinceTick >= 1200
                        && level.getNearestPlayer(this, 32.0D) == null) {
                    sleepMoveSinceTick = -1;
                } else {
                    // 兩段式第一段：導航到接近格，不直衝不可站立的床頭格
                    sleepApproachCell = BedNav.approachCell(level, this, bed);
                    BlockPos navGoal = sleepApproachCell != null ? sleepApproachCell : bed;
                    boolean moved = brainMoveTo(navGoal.getX() + 0.5D, navGoal.getY(), navGoal.getZ() + 0.5D, 1.0D);
                    lastBedDiag = "navApproach:" + navGoal.toShortString() + ":moved=" + moved + ":bed=" + bed.toShortString() + ":night=" + sleepNightSeq;
                    return;
                }
            }
            sleepMoveSinceTick = -1;
            cachedBed = null;
            this.getNavigation().stop();
            this.startSleeping(bed);
            LOGGER.info("[MyNPC] sleeping npc={} bed={} claimed=true", data.name, bed.toShortString());
            return;
        }
        sleepMoveSinceTick = -1; releaseBedClaim(); sleepBedTarget = null; sleepApproachCell = null;
        // 沒空床：床邊 → 靠牆安全格 → 原地；一晚只挑一次並鎖住，不漂移、不站在門口擋路
        if (noBedSleepAnchor == null || tickCount >= restRetryTick || !isSafeStandCell(level, noBedSleepAnchor)) {
            BlockPos base = nearestOccupiedBed != null ? nearestOccupiedBed : anchor != null ? anchor : assignedStandSpot();
            noBedSleepAnchor = BedNav.restCell(level, this, nearestOccupiedBed, base != null ? base : homePos != null ? homePos : blockPosition());
            LOGGER.info("[MyNPC] no bed rest npc={} cell={} occupiedBed={}", data.name, noBedSleepAnchor.toShortString(), nearestOccupiedBed);
        }
        BlockPos base = noBedSleepAnchor; double sx = base.getX() + 0.5D, sz = base.getZ() + 0.5D;
        double dx = getX() - sx, dz = getZ() - sz;
        if (dx * dx + dz * dz > 0.64D) {
            brainMoveTo(sx, base.getY(), sz, 0.8D);
        } else {
            if (nearestOccupiedBed == null || base.closerThan(nearestOccupiedBed, 8.0D)) restRetryTick = Integer.MAX_VALUE;
            this.getNavigation().stop();
        }
    }
    /**
     * alpha5.3 睡床搜尋：指定床優先；否則以住家/站位/家點/自己為中心半徑 16 格
     * 找最近空床（以前只看自己周圍 6 格，床在屋裡稍遠就整晚站外面）。
     * 結果快取、沒找到 2 秒才重掃，不每 0.5 秒掃近萬格。
     */
    public BlockPos findSleepBed(ServerLevel level) {
        if (sleepPos != null && ("HOME".equals(sleepMode) || "WORK".equals(sleepMode))
                && isUsableBed(level, sleepPos)) return sleepPos;
        long now = this.tickCount; // 單調時鐘：/time set 倒轉不影響節流
        if (cachedBed != null && isUsableBed(level, cachedBed)) {
            lastBedDiag = "cacheHit:" + cachedBed.toShortString() + ":night=" + sleepNightSeq;
            return cachedBed;
        }
        cachedBed = null;
        // 認床的人不換床：自己那張還在但被占，就在床邊等
        boolean ownBedTaken = sleepPos != null && level.getBlockState(sleepPos).is(BlockTags.BEDS)
                && profile().bedMode() == com.example.mynpc.core.BehaviorProfile.BedMode.STRICT_OWNER;
        if (ownBedTaken) nearestOccupiedBed = sleepPos;
        if (ownBedTaken || now < nextBedSearchTick) {
            lastBedDiag = (ownBedTaken ? "ownBedTaken" : "throttled:retryIn=" + (nextBedSearchTick - now)) + ":night=" + sleepNightSeq;
            LOGGER.info("[MyNPC] bedDiag npc={} {}", data.name, lastBedDiag);
            return null;
        }
        BlockPos center = sleepAnchor() != null ? sleepAnchor() : assignedStandSpot();
        if (center == null) center = homePos != null ? homePos : this.blockPosition();
        BlockPos scanMin = center.offset(-16, -4, -16), scanMax = center.offset(16, 4, 16);
        for (BlockPos c : new BlockPos[]{homePos, assignedStandSpot(), this.blockPosition()}) { if (c == null) continue; // alpha6.7 找床中心聯集，單一中心偏掉不漏床
            scanMin = new BlockPos(Math.min(scanMin.getX(), c.getX()-16), Math.min(scanMin.getY(), c.getY()-4), Math.min(scanMin.getZ(), c.getZ()-16));
            scanMax = new BlockPos(Math.max(scanMax.getX(), c.getX()+16), Math.max(scanMax.getY(), c.getY()+4), Math.max(scanMax.getZ(), c.getZ()+16)); }
        var homePlace = homePlaceId.isBlank() ? null : com.example.mynpc.platform.place.PlaceData.get(level).place(homePlaceId);
        if (homePlace != null) { // alpha6.3 有綁住家只掃場所 AABB，不搶外屋床
            scanMin = new BlockPos(homePlace.min().x()-1, homePlace.min().y()-1, homePlace.min().z()-1);
            scanMax = new BlockPos(homePlace.max().x()+1, homePlace.max().y()+1, homePlace.max().z()+1); }
        BlockPos best = null; BlockPos occBest = null; var owned = BedNav.bedsOfOthers(level, this);
        double bestDist = Double.MAX_VALUE, occDist = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(scanMin, scanMax)) {
            var st = level.getBlockState(pos);
            if (!st.is(BlockTags.BEDS) || st.getValue(BedBlock.PART) != BedPart.HEAD) continue;
            double d = this.distanceToSqr(Vec3.atCenterOf(pos)) + (owned.contains(pos) ? 10000.0D : 0.0D); // 有主人的床最後才借
            if (isUsableBed(level, pos)) { if (d < bestDist) { bestDist = d; best = pos.immutable(); } }
            else if (d < occDist) { occDist = d; occBest = pos.immutable(); }
        }
        nearestOccupiedBed = best == null ? occBest : null;
        cachedBed = best;
        if (best == null) {
            // 節流只擋失敗重試（2 秒），成功不設節流，下一晚/起床後立刻可再找
            nextBedSearchTick = now + 40;
            lastBedDiag = (occBest != null ? "occupiedOnly:bed=" + occBest.toShortString() : "notFound") + ":center=" + center.toShortString() + ":night=" + sleepNightSeq;
        } else {
            nextBedSearchTick = -1;
            lastBedDiag = "found:" + best.toShortString() + ":night=" + sleepNightSeq;
        }
        LOGGER.info("[MyNPC] bedDiag npc={} {}", data.name, lastBedDiag);
        return best;
    }
    private boolean isUsableBed(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.is(BlockTags.BEDS)) return false;
        if (state.getValue(BedBlock.PART) != BedPart.HEAD) return false; // 只躺床頭，對齊朝向
        if (state.getValue(BedBlock.OCCUPIED)) return false;
        return !BedLeases.takenByOther(level, pos, this);
    }
    private void strollNear(BlockPos center, int radius) {
        if (center == null || !this.getNavigation().isDone()) return;
        if (this.random.nextInt(3) == 0) return;
        int ox = this.random.nextInt(radius * 2 + 1) - radius;
        int oz = this.random.nextInt(radius * 2 + 1) - radius;
        if (ox * ox + oz * oz > radius * radius) return; // 圓形半徑，不巡到方形角落
        BlockPos target = center.offset(ox, 0, oz);
        brainMoveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 0.8D);
    }
    /** 怕水判定：弱點 water>=2，或凱模板（舊存檔沒 WeaknessWater 時保底）。 */
    public boolean fearsWater() {
        // 只認弱點等級：成長克服到 1 級以下就真的不怕了（凱模板舊存檔在載入時補 WeaknessWater=3）
        return weaknessWater >= 2;
    }
    private void applyWaterMalus() {
        if (fearsWater()) {
            this.setPathfindingMalus(PathType.WATER, 100.0F);
            this.setPathfindingMalus(PathType.WATER_BORDER, 50.0F);
        } else if (getWaterMalus() >= 50.0F) {
            // 編輯取消怕水時解除封鎖（凱模板保底 fearsWater 恆真，不受影響）
            this.setPathfindingMalus(PathType.WATER, 8.0F);
            this.setPathfindingMalus(PathType.WATER_BORDER, 8.0F);
        }
    }
    public int getWeaknessFire() { return weaknessFire; }
    public boolean fearsFire() { return weaknessFire >= 2; }

    /** 有效弱點多選字串（等級>=2）：water,fire,thunder,dark 子集，編輯預填用。 */
    public String weaknessString() {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (fearsWater()) out.add("water");
        if (fearsFire()) out.add("fire");
        if (weaknessThunder >= 2) out.add("thunder");
        if (weaknessDark >= 2) out.add("dark");
        return String.join(",", out);
    }

    /** GUI 多選套用：選中=3 級、未選=0。只在封包有帶 weaknesses 欄位時呼叫。 */
    public void setWeaknesses(String csv) {
        java.util.Set<String> sel = new java.util.HashSet<>();
        if (csv != null) for (String t : csv.split(",")) sel.add(t.strip().toLowerCase());
        weaknessWater = sel.contains("water") ? Math.max(weaknessWater, 2) : 0;
        weaknessFire = sel.contains("fire") ? Math.max(weaknessFire, 2) : 0;
        weaknessThunder = sel.contains("thunder") ? Math.max(weaknessThunder, 2) : 0;
        weaknessDark = sel.contains("dark") ? Math.max(weaknessDark, 2) : 0;
        applyWaterMalus();
        if (!this.level().isClientSide) {
            LOGGER.info("[MyNPC] weaknesses set npc={} water={} fire={} thunder={} dark={}",
                    data.name, weaknessWater, weaknessFire, weaknessThunder, weaknessDark);
        }
    }

    /**
     * 怕火可見表現：附近有火/岩漿/營火/岩漿塊或著火實體（或自己著火）時
     * 害怕情緒＋往遠離方向移動。比照怕水：每 10 tick 錯開掃描（不每 tick 掃），
     * 半徑依等級（2級=4格、3級=5格、4級=6格）；戰鬥/睡覺/對話中不打斷移動。
     */
    private void fireFearTick(ServerLevel level) {
        if (!fearsFire() || this.getTarget() != null || this.isSleeping()) return;
        long now = level.getGameTime();
        if (now % 10 != Math.floorMod(this.getUUID().hashCode(), 10)) return;
        int radius = 2 + Math.min(4, weaknessFire);
        BlockPos center = this.blockPosition();
        Vec3 nearest = null;
        double best = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(
                center.offset(-radius, -1, -radius), center.offset(radius, 2, radius))) {
            BlockState state = level.getBlockState(pos);
            boolean hot = state.is(net.minecraft.world.level.block.Blocks.FIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)
                    || state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                    || level.getFluidState(pos).is(net.minecraft.tags.FluidTags.LAVA);
            if (!hot) continue;
            double d = this.distanceToSqr(Vec3.atCenterOf(pos));
            if (d < best) { best = d; nearest = Vec3.atCenterOf(pos); }
        }
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class,
                this.getBoundingBox().inflate(radius),
                e -> e != this && e.isOnFire() && e.isAlive())) {
            double d = this.distanceToSqr(e);
            if (d < best) { best = d; nearest = e.position(); }
        }
        boolean selfBurning = this.isOnFire();
        if (nearest == null && !selfBurning) return;
        double dist = selfBurning ? 0.0D : Math.sqrt(best);
        if (dist > radius) return;
        setEmotion(Depth.Emotion.SCARED,
                dist <= 2.5D ? 3 : Math.min(3, weaknessFire), "fire-near");
        if (nearest != null) this.getLookControl().setLookAt(nearest);
        if (!isConversing() && nearest != null && now >= nextFireFleeTick) {
            nextFireFleeTick = now + 20; // 逃跑重下令冷卻 1 秒，免每掃描抖動
            Vec3 away = this.position().subtract(nearest);
            away = new Vec3(away.x, 0, away.z);
            if (away.lengthSqr() < 0.01D) away = new Vec3(1, 0, 0);
            away = away.normalize().scale(radius + 2.0D);
            brainMoveTo(this.getX() + away.x, this.getY(), this.getZ() + away.z, 1.15D);
        }
        if (now >= nextFireLineTick && level.getNearestPlayer(this, 16.0D) != null) {
            nextFireLineTick = now + 600; // 台詞冷卻 30 秒
            String[] lines = {"火、火太近了……離遠一點說話。",
                    "別靠那邊！燒到衣服怎麼辦。",
                    "我站這邊就好，那邊太熱了。"};
            sayLine(level, lines[this.random.nextInt(lines.length)]);
            LOGGER.info("[MyNPC] fire fear npc={} dist={} selfBurning={} radius={} emotion={}/{}",
                    data.name, String.format("%.1f", dist), selfBurning, radius, emotion, emotionIntensity);
        }
    }

    /**
     * 1.11 行為模塊 tick（每 10 tick 錯開掃描）：受傷逃跑執行、怕怪後退。
     * 戰鬥目標存在時不打斷（反擊/守點優先）；對話中不移動。
     */
    private void behaviorModuleTick(ServerLevel level) {
        long now = level.getGameTime();
        if (now % 10 != Math.floorMod(this.getUUID().hashCode(), 10)) return;
        // 受傷逃跑：往遠離攻擊者方向跑，持續到 fleeUntilTick
        if (now < fleeUntilTick && fleeFromUuid != null && !isConversing()) { // alpha6.5 躺床移動閘門拒絕，不躺著被拉走
            Entity from = level.getEntity(fleeFromUuid);
            if (from != null && from.isAlive()) {
                // 1.16 逃跑上限：拉開威脅 20 格、或從起點跑滿 24 格就停，不無限跑遠
                double threatDist = this.distanceTo(from);
                double fled = fleeStartPos == null ? 0 : this.position().distanceTo(fleeStartPos);
                if (threatDist >= 20.0D || fled >= 24.0D) {
                    fleeUntilTick = -1;
                    this.getNavigation().stop();
                    LOGGER.info("[MyNPC] flee stop npc={} threatDist={} fled={}",
                            data.name, String.format("%.1f", threatDist), String.format("%.1f", fled));
                    return;
                }
                Vec3 dest = safeAwayTarget(level, from.position(), 10.0D);
                brainMoveTo(dest.x, dest.y, dest.z, 1.3D);
                setEmotion(Depth.Emotion.SCARED, 3, "flee");
                return;
            }
            fleeUntilTick = -1;
        }
        NightDiag.monsterFleeTick(this, level, now);

    }

    /** 聊天提到水/河/游泳：情緒害怕（回傳 true 讓 ChatService 在 prompt 加緊張註記）。 */
    public boolean onWaterMention() {
        if (!fearsWater()) return false;
        setEmotion(Depth.Emotion.SCARED, 2, "water-mention");
        return true;
    }

    /**
     * 1.6.1 怕水可見表現：靠近水邊停步後退、冷汗粒子、台詞、情緒害怕。
     * 每 10 tick 掃半徑 4 格水方塊；戰鬥中不打斷戰鬥。
     */
    private void waterFearTick(ServerLevel level) {
        if (!fearsWater() || this.getTarget() != null || this.isSleeping()) return;
        long now = level.getGameTime();
        if (now % 10 != Math.floorMod(this.getUUID().hashCode(), 10)) return;
        BlockPos center = this.blockPosition();
        BlockPos nearest = null;
        double best = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-4, -1, -4), center.offset(4, 1, 4))) {
            if (level.getFluidState(pos).is(net.minecraft.tags.FluidTags.WATER)) {
                double d = this.distanceToSqr(Vec3.atCenterOf(pos));
                if (d < best) { best = d; nearest = pos.immutable(); }
            }
        }
        boolean inWater = this.isInWater();
        if (nearest == null && !inWater) return;
        double dist = inWater ? 0.0D : Math.sqrt(best);
        if (dist > 4.0D) return;
        // 冷汗粒子（頭頂落水滴＋濺水）
        if (now >= nextWaterParticleTick) {
            nextWaterParticleTick = now + 10;
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.FALLING_WATER,
                    this.getX(), this.getY() + 2.1D, this.getZ(), 6, 0.3D, 0.1D, 0.3D, 0.0D);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.SPLASH,
                    this.getX(), this.getY() + 1.6D, this.getZ(), 4, 0.35D, 0.2D, 0.35D, 0.0D);
        }
        if (dist <= 2.5D) {
            setEmotion(Depth.Emotion.SCARED, 3, "water-near");
            // 停步＋後退：往遠離水的方向走 3 格（對話中只停步不後退，免得離開玩家）
            this.getNavigation().stop();
            if (!isConversing() && nearest != null) {
                Vec3 away = this.position().subtract(Vec3.atCenterOf(nearest));
                if (away.lengthSqr() < 0.01D) away = new Vec3(1, 0, 0);
                away = away.normalize().scale(3.0D);
                brainMoveTo(this.getX() + away.x, this.getY(), this.getZ() + away.z, 1.1D);
            }
            this.getLookControl().setLookAt(Vec3.atCenterOf(nearest == null ? center : nearest));
            if (now >= nextWaterLineTick && level.getNearestPlayer(this, 16.0D) != null) {
                nextWaterLineTick = now + 600; // 台詞冷卻 30 秒
                String[] lines = {"……到這裡就好。橋在那邊，走橋。",
                        "戰術上我負責岸邊。你們先過，我掩護。",
                        "別推我。……我自己會繞過去。"};
                sayLine(level, lines[this.random.nextInt(lines.length)]);
                LOGGER.info("[MyNPC] water fear npc={} dist={} inWater={} emotion={}/{} malus={}",
                        data.name, String.format("%.1f", dist), inWater, emotion, emotionIntensity, getWaterMalus());
            }
        } else {
            setEmotion(Depth.Emotion.SCARED, 2, "water-close");
        }
    }

    /** 閒置台詞：附近 12 格有玩家、冷卻到（至少間隔 60 秒）才冒一句進聊天欄。 */
    private void maybeIdleLine(ServerLevel level) {
        if (!RelationService.rule(level, "idleLines")) return; // alpha5.5 隔離開關
        if (data.idleLines.isEmpty()) return;
        long now = level.getGameTime();
        if (nextIdleTick < 0) {
            nextIdleTick = now + 200;
            return;
        }
        if (now < nextIdleTick) return;
        if (level.getNearestPlayer(this, 12.0D) == null) return;
        sayIdleLine(level);
    }

    /** 講一句閒置台詞並重置冷卻（60~120 秒）。/mynpc idle 測試指令也走這裡。 */
    public String sayIdleLine(ServerLevel level) {
        // D1：情緒強烈時優先講情緒台詞（設計 1.2 閒置台詞依情緒選）。
        String emotionLine = emotionIntensity >= 2 ? emotionLine(emotion.name()) : "";
        if (!emotionLine.isBlank() && this.random.nextBoolean()) {
            return sayLine(level, emotionLine);
        }
        if (data.idleLines.isEmpty()) return "";
        String line = data.idleLines.get(this.random.nextInt(data.idleLines.size()));
        return sayLine(level, line);
    }

    private String sayLine(ServerLevel level, String line) {
        // 2.0.0-alpha0.1：睡著/作息睡眠時段不主動講話（閒置/社交/怕火怕水台詞全擋）；
        // 被吵醒後 currentPhase 變 REST 且不在床上，自然恢復；玩家主動對話走 ChatService 不受影響。
        if (this.isSleeping()
                || (!ephemeral && Depth.idleTalkBlocked(currentPhase(), isNightWatch(), isHired()))
                || !canDoNow(com.example.mynpc.core.NpcStateMachine.Action.SPEAK_IDLE)
                || !brainCanDo(com.example.mynpc.core.brain.NpcBrain.Act.SPEAK_IDLE)) { // 3C
            nextIdleTick = level.getGameTime() + 1200;
            return "";
        }
        // 私人台詞：只給 16 格內最近的一位玩家，不再附近廣播；對話中不插話。
        // 台詞過濾換行防冒充。
        if (!isConversing()) {
            Component msg = Component.literal(
                    "<" + com.example.mynpc.platform.chat.ChatService.sanitize(data.name, 32) + "> "
                            + com.example.mynpc.platform.chat.ChatService.sanitize(line, 200));
            net.minecraft.world.entity.player.Player nearest = level.getNearestPlayer(this, 16.0D);
            if (nearest instanceof net.minecraft.server.level.ServerPlayer sp) {
                sp.sendSystemMessage(msg);
            }
        }
        // alpha5.3 閒置台詞降頻：一般 2~4 分鐘一句、話多 1~2 分鐘，一鎮人不洗版
        nextIdleTick = level.getGameTime() + (Traits.has(traits, "chatty") ? 1200 : 2400) + this.random.nextInt(2400);
        LOGGER.info("[MyNPC] idle line npc={} line={} cooldownTicks>={}", data.name, line, 1200);
        return line;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("FormatVersion", data.formatVersion);
        tag.putInt("SchemaVersion", com.example.mynpc.core.SchemaMigration.CURRENT);
        tag.putString("NpcName", data.name);
        tag.putString("Profession", data.profession);
        tag.putString("Persona", data.personaPrompt);
        tag.putInt("SkinId", data.skinId);
        tag.putString("SkinModel", data.skinModel); tag.putString("LocalSkin", getLocalSkin());
        tag.putString("NpcId", data.id);
        tag.putString("WorldId", data.worldId);
        tag.putString("MemorySummary", memorySummary);
        tag.putString("MemoryHistory", memoryHistoryJson);
        tag.putString("Behavior", getBehavior().name());
        if (homePos != null) {
            tag.putInt("HomeX", homePos.getX());
            tag.putInt("HomeY", homePos.getY());
            tag.putInt("HomeZ", homePos.getZ());
        }
        tag.putString("FollowTarget", followTarget == null ? "" : followTarget.toString());
        tag.putString("IdleLines", String.join("\n", data.idleLines));
        // D1 深度狀態
        tag.putInt("Patience", patience);
        tag.putInt("PatienceMax", patienceMax);
        tag.putInt("Temperament", temperament);
        tag.putString("Emotion", emotion.name());
        tag.putInt("EmotionIntensity", emotionIntensity);
        CompoundTag sched = new CompoundTag();
        sched.putInt("WorkStart", schedule.workStart());
        sched.putInt("WorkEnd", schedule.workEnd());
        sched.putInt("RestStart", schedule.restStart());
        sched.putInt("RestEnd", schedule.restEnd());
        sched.putInt("SleepStart", schedule.sleepStart());
        sched.putInt("SleepEnd", schedule.sleepEnd());
        tag.put("Schedule", sched);
        tag.putInt("WeaknessThunder", weaknessThunder);
        tag.putInt("WeaknessDark", weaknessDark);
        tag.putInt("WeaknessWater", weaknessWater);
        tag.putInt("WeaknessFire", weaknessFire);
        tag.putInt("WeaknessMonster", weaknessMonster);
        tag.putInt("GrowthXp", growthXp);
        tag.putInt("GrowthWeaknessReductions", growthWeaknessReductions);
        CompoundTag lines = new CompoundTag();
        emotionLines.forEach(lines::putString);
        tag.put("EmotionLines", lines);
        CompoundTag aff = new CompoundTag();
        affinity.forEach((k, v) -> aff.putInt(k.toString(), v));
        tag.put("Affinity", aff);
        tag.putLong("LastUpdateGameTime", lastUpdateGameTime);
        tag.putString("PinnedMemories", String.join("\n", pinnedMemories));
        // 第七步：交易/任務/秘密存 NBT（活體狀態跟存檔走）
        ListTag tradesTag = new ListTag();
        for (TradeState st : tradeStates) {
            CompoundTag t = new CompoundTag();
            t.putString("BuyItem", st.def.buy().item());
            t.putInt("BuyCount", st.def.buy().count());
            if (st.def.buyB() != null) {
                t.putString("BuyBItem", st.def.buyB().item());
                t.putInt("BuyBCount", st.def.buyB().count());
            }
            t.putString("SellItem", st.def.sell().item());
            t.putInt("SellCount", st.def.sell().count());
            t.putInt("MaxUses", st.def.maxUses());
            t.putInt("Uses", st.uses);
            t.putString("Restock", st.def.restock());
            tradesTag.add(t);
        }
        tag.put("Trades", tradesTag);
        tag.putLong("LastRestockDay", lastRestockDay);
        ListTag questsTag = new ListTag();
        for (EconomyPreset.QuestDef q : questPool) {
            CompoundTag t = new CompoundTag();
            t.putString("Id", q.id());
            t.putString("NeedItem", q.need().item());
            t.putInt("NeedCount", q.need().count());
            t.putString("RewardItem", q.reward().item());
            t.putInt("RewardCount", q.reward().count());
            t.putInt("Affinity", q.affinity());
            t.putInt("CooldownDays", q.cooldownDays());
            t.putString("Title", q.title());
            t.putString("RequiresQuestId", q.requiresQuestId());
            t.putString("NextQuestId", q.nextQuestId());
            t.putString("OfferLine", q.offerLine());
            t.putString("CompleteLine", q.completeLine());
            questsTag.add(t);
        }
        tag.put("QuestPool", questsTag);
        ListTag activeTag = new ListTag();
        activeQuests.forEach((playerId, aq) -> {
            CompoundTag t = new CompoundTag();
            t.putString("Player", playerId.toString());
            t.putString("QuestId", aq.questId());
            t.putLong("AcceptedDay", aq.acceptedDay());
            activeTag.add(t);
        });
        tag.put("ActiveQuests", activeTag);
        CompoundTag cdTag = new CompoundTag();
        questCooldowns.forEach(cdTag::putLong);
        tag.put("QuestCooldowns", cdTag);
        CompoundTag doneTag = new CompoundTag();
        completedQuests.forEach(doneTag::putLong);
        tag.put("CompletedQuests", doneTag);
        ListTag secretsTag = new ListTag();
        for (EconomyPreset.SecretDef secret : secrets) {
            CompoundTag t = new CompoundTag();
            t.putString("Topic", secret.topic());
            t.putString("Truth", secret.truth());
            t.putInt("RevealAffinity", secret.revealAffinity());
            t.putString("Evade", secret.evade());
            secretsTag.add(t);
        }
        tag.put("Secrets", secretsTag);
        CompoundTag dailyTag = new CompoundTag();
        dailyCounters.forEach(dailyTag::putInt);
        tag.put("DailyCounters", dailyTag);
        tag.putBoolean("CanTrade", canTrade);
        tag.putBoolean("CanHire", canHire);
        tag.putBoolean("CanQuest", canQuest);
        tag.putBoolean("InteractionsCustomized", interactionsCustomized);
        tag.putInt("BaseMaxHealth", baseMaxHealth);
        tag.putString("FactionId", factionId);
        tag.putLong("OrgOrderSeen",orgOrderSeen);tag.putString("OrgId",orgId);tag.putString("SquadId",squadId);
        tag.putInt("RankValue",rankValue);tag.putString("RankTitle",rankTitle);tag.putString("Tier",tier);
        tag.putBoolean("Ephemeral",ephemeral);tag.putString("EncounterId",encounterId);tag.putString("EncounterRole",encounterRole);
        tag.putBoolean("CanRevive", canRevive);
        tag.putInt("ReviveCostTier", reviveCostTier);
        tag.putBoolean("PermanentDeath", permanentDeath);
        tag.putInt("ReviveCount", reviveCount);
        tag.putLong("WeakUntil", weakUntilGameTime);
        tag.putLong("ReviveReady", reviveReadyGameTime);
        tag.putLong("LastDeathDay", lastDeathDay);
        CompoundTag pat = new CompoundTag();
        patienceByPlayer.forEach((k, v) -> { if (v < patienceMax) pat.putInt(k.toString(), v); });
        tag.put("PatienceByPlayer", pat);
        tag.putString("ProfessionId", professionId);
        ListTag particleTag = new ListTag();
        for (ParticleSkills.ParticleSkill sk : particleSkills) {
            CompoundTag t = new CompoundTag();
            t.putString("Particle", sk.particle());
            t.putString("Trigger", sk.trigger());
            t.putInt("IntervalTicks", sk.intervalTicks());
            t.putInt("Count", sk.count());
            t.putDouble("Radius", sk.radius());
            t.putDouble("YOffset", sk.yOffset());
            t.putDouble("Speed", sk.speed());
            particleTag.add(t);
        }
        tag.put("ParticleSkills", particleTag);
        tag.putInt("ActivityRadius", activityRadius);
        if (hireDef != null) {
            CompoundTag h = new CompoundTag();
            h.putString("PriceItem", hireDef.price().item());
            h.putInt("PriceCount", hireDef.price().count());
            h.putInt("DurationMinutes", hireDef.durationMinutes());
            h.putBoolean("Renewable", hireDef.renewable());
            h.putInt("MaxRenewals", hireDef.maxRenewals());
            h.putBoolean("Combat", hireDef.combat());
            h.putInt("FollowDistance", hireDef.followDistance());
            h.putBoolean("TeleportCatchUp", hireDef.teleportCatchUp());
            h.putInt("MinAffinity", hireDef.minAffinity());
            h.putInt("RefuseAtPatiencePercent", hireDef.refuseAtPatiencePercent());
            tag.put("HireDef", h);
            CompoundTag hl = new CompoundTag();
            hireLines.forEach(hl::putString);
            tag.put("HireLines", hl);
        }
        if (isHired()) {
            CompoundTag c = new CompoundTag();
            c.putString("Employer", employerUuid.toString());
            c.putLong("PaidUntil", paidUntilGameTime);
            c.putInt("RenewalsUsed", renewalsUsed);
            c.putInt("TotalPaid", totalPaid);
            c.putString("BeforeHire", beforeHire);
            if (homeBeforeHire != null) c.putLong("HomeBeforeHire", homeBeforeHire.asLong());
            tag.put("Contract", c);
        }
        // 1.16 路線/攤位指定存 NBT（舊存檔缺欄位=無路線無攤位）
        ListTag routeTag = new ListTag();
        for (BlockPos rp : routePoints) {
            CompoundTag t = new CompoundTag();
            t.putInt("X", rp.getX()); t.putInt("Y", rp.getY()); t.putInt("Z", rp.getZ());
            routeTag.add(t);
        }
        tag.put("RoutePoints", routeTag);
        tag.putInt("RouteIndex", routeIndex);
        tag.putBoolean("RoutePingPong", routePingPong);
        if (stallPos != null) {
            tag.putInt("StallX", stallPos.getX());
            tag.putInt("StallY", stallPos.getY());
            tag.putInt("StallZ", stallPos.getZ());
            tag.putString("StallName", stallName);
            if (!Float.isNaN(stallYaw)) tag.putFloat("StallYaw", stallYaw);
        }
        if (!placeId.isBlank()) {
            tag.putString("PlaceId", placeId);
            tag.putString("ArchetypeId", archetypeId);
            tag.putString("DangerMode", dangerMode);
            tag.putString("PlaceRole", placeRole);
            tag.putString("CustomRoleName", customRoleName);
            tag.putBoolean("FreeAiChat", freeAiChat);
            if (workSpotPos != null) tag.putLong("WorkSpotPos", workSpotPos.asLong());
            if (postPos != null) tag.putLong("PostPos", postPos.asLong());
        }
        tag.putString("SleepMode", sleepMode);
        tag.putString("HomePlaceId", homePlaceId);
        if (sleepPos != null) tag.putLong("SleepPos", sleepPos.asLong());
        tag.putString("TemplateId", templateId);
        tag.putString("Traits", String.join(",", traits));
        if (behaviorModules != null) tag.putString("BehaviorModules", BehaviorModules.toCsv(behaviorModules));
        tag.put("Relations", NpcRegistryData.edgesToTag(relations));
        net.minecraft.nbt.ListTag knownTag = new net.minecraft.nbt.ListTag();
        knownFactIds.forEach(id -> knownTag.add(net.minecraft.nbt.StringTag.valueOf(id)));
        tag.put("KnownFactIds", knownTag);
        if (bonusItem != null) {
            tag.putString("BonusItem", bonusItem.item());
            tag.putInt("BonusCount", bonusItem.count());
            tag.putInt("BonusAffinity", bonusAffinity);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        // 1.8.1 舊存檔相容：先集中 normalize（缺欄位補預設/clamp/去重/舊格式轉換），再解析。
        NpcNormalize.Report normalizeReport = NpcNormalize.normalizeEntityTag(tag);
        if (normalizeReport.total() > 0 && !this.level().isClientSide) {
            LOGGER.info("[MyNPC] normalize npc={} fixes={} {}",
                    tag.getString("NpcName"), normalizeReport.total(), normalizeReport);
        }
        super.readAdditionalSaveData(tag);
        if (!tag.contains("SchemaVersion") && !this.level().isClientSide)
            LOGGER.info("[MyNPC] migration npc={} schema 1->2 dutyMode/homePlaceId/priority/maxHealth 補預設",
                    tag.getString("NpcName"));
        int formatVersion = tag.contains("FormatVersion")
                ? tag.getInt("FormatVersion") : NpcData.CURRENT_FORMAT_VERSION;
        String id = tag.contains("NpcId") ? tag.getString("NpcId") : data.id;
        String idle = tag.getString("IdleLines");
        List<String> idleLines = idle.isBlank() ? List.of() : List.of(idle.split("\n"));
        if (tag.contains("HomeX")) {
            homePos = new BlockPos(tag.getInt("HomeX"), tag.getInt("HomeY"), tag.getInt("HomeZ"));
        }
        if (tag.contains("Behavior")) {
            try {
                behavior = Behavior.valueOf(tag.getString("Behavior"));
            } catch (IllegalArgumentException e) {
                behavior = null;
            }
        }
        String follow = tag.getString("FollowTarget");
        // 1.1：壞掉的 FollowTarget 不讓實體載入崩潰（審查第 16 項）。
        try {
            followTarget = follow.isBlank() ? null : UUID.fromString(follow);
        } catch (IllegalArgumentException e) {
            followTarget = null;
            LOGGER.warn("[MyNPC] FollowTarget 損壞已忽略 npc={} value={}", data.name, follow);
        }
        applyData(new NpcData(id, tag.getString("NpcName"), tag.getString("Profession"),
                tag.getString("Persona"), tag.getString("WorldId"),
                tag.getInt("SkinId"), formatVersion, idleLines,
                tag.contains("SkinModel") ? tag.getString("SkinModel") : "classic"));
        // D1 深度狀態還原（舊存檔缺欄位給預設，不爆）
        patienceMax = tag.contains("PatienceMax") ? Math.max(10, Math.min(120, tag.getInt("PatienceMax"))) : 60; // 含特質 delta 的合法範圍
        patience = tag.contains("Patience")
                ? Math.max(0, Math.min(patienceMax, tag.getInt("Patience"))) : patienceMax;
        temperament = tag.contains("Temperament") ? tag.getInt("Temperament") : 2;
        try {
            emotion = Depth.Emotion.valueOf(tag.getString("Emotion"));
        } catch (IllegalArgumentException e) {
            emotion = Depth.Emotion.CALM;
        }
        emotionIntensity = Math.max(0, Math.min(4, tag.getInt("EmotionIntensity")));
        if (emotionIntensity == 0) emotion = Depth.Emotion.CALM;
        if (tag.contains("Schedule")) {
            CompoundTag sc = tag.getCompound("Schedule");
            schedule = new Depth.Schedule(sc.getInt("WorkStart"), sc.getInt("WorkEnd"),
                    sc.getInt("RestStart"), sc.getInt("RestEnd"),
                    sc.getInt("SleepStart"), sc.getInt("SleepEnd")).clamped();
        }
        weaknessThunder = tag.getInt("WeaknessThunder");
        weaknessDark = tag.getInt("WeaknessDark");
        weaknessWater = tag.getInt("WeaknessWater");
        weaknessFire = Math.max(0, Math.min(4, tag.getInt("WeaknessFire"))); // 舊存檔缺欄位=0
        weaknessMonster = Math.max(0, Math.min(4, tag.getInt("WeaknessMonster")));
        weaknessThunder = Math.max(0, Math.min(4, tag.getInt("WeaknessThunder")));
        weaknessDark = Math.max(0, Math.min(4, tag.getInt("WeaknessDark")));
        weaknessWater = Math.max(0, Math.min(4, tag.getInt("WeaknessWater")));
        // 舊存檔凱沒有 WeaknessWater 欄位（normalize 補 0 前先看原始標記）：
        // 若成長還沒克服過且水弱點為 0，視為舊檔補回招牌怕水 3 級。
        baseMaxHealth = tag.contains("BaseMaxHealth")
                ? Math.max(1, Math.min(200, tag.getInt("BaseMaxHealth"))) : 20;
        growthXp = Growth.clampXp(tag.getInt("GrowthXp"));
        growthWeaknessReductions = Math.max(0, Math.min(2, tag.getInt("GrowthWeaknessReductions")));
        if (("mercenary_kai".equals(tag.getString("TemplateId")) || "mercenary_kai".equals(id))
                && weaknessWater == 0 && growthWeaknessReductions == 0 && growthXp == 0) {
            weaknessWater = 3;
        }
        applyWaterMalus();
        applyGrowthAttributes();
        // 耐心上限含成長加成（舊存檔存的是當時上限，重算避免重複疊加：
        // 只在等級加成大於已存上限與基礎差時補上，保守取 max）
        patienceMax = Math.max(patienceMax,
                Math.min(120, 20 + Growth.patienceMaxBonus(getGrowthLevel())));
        if (tag.contains("EmotionLines")) {
            CompoundTag lines = tag.getCompound("EmotionLines");
            java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
            for (String key : lines.getAllKeys()) map.put(key, lines.getString(key));
            emotionLines = java.util.Map.copyOf(map);
        }
        affinity.clear();
        if (tag.contains("Affinity")) {
            CompoundTag aff = tag.getCompound("Affinity");
            for (String key : aff.getAllKeys()) {
                try {
                    affinity.put(UUID.fromString(key),
                            Math.max(-100, Math.min(100, aff.getInt(key))));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        lastUpdateGameTime = tag.contains("LastUpdateGameTime")
                ? tag.getLong("LastUpdateGameTime") : -1;
        pinnedMemories.clear();
        String pinned = tag.getString("PinnedMemories");
        if (!pinned.isBlank()) {
            for (String line : pinned.split("\n")) {
                if (!line.isBlank() && pinnedMemories.size() < 5) pinnedMemories.add(line);
            }
        }
        // 第七步還原（舊存檔缺欄位=空，不爆）
        tradeStates.clear();
        if (tag.contains("Trades")) {
            for (Tag el : tag.getList("Trades", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) el;
                EconomyPreset.ItemDef buyB = t.contains("BuyBItem")
                        ? new EconomyPreset.ItemDef(t.getString("BuyBItem"), t.getInt("BuyBCount")) : null;
                EconomyPreset.TradeDef def = new EconomyPreset.TradeDef(
                        new EconomyPreset.ItemDef(t.getString("BuyItem"), t.getInt("BuyCount")),
                        buyB,
                        new EconomyPreset.ItemDef(t.getString("SellItem"), t.getInt("SellCount")),
                        t.getInt("MaxUses"), t.getString("Restock")).clamped();
                tradeStates.add(new TradeState(def, Math.max(0, t.getInt("Uses"))));
            }
        }
        lastRestockDay = tag.contains("LastRestockDay") ? tag.getLong("LastRestockDay") : -1;
        java.util.List<EconomyPreset.QuestDef> loadedQuests = new java.util.ArrayList<>();
        if (tag.contains("QuestPool")) {
            for (Tag el : tag.getList("QuestPool", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) el;
                loadedQuests.add(new EconomyPreset.QuestDef(t.getString("Id"),
                        new EconomyPreset.ItemDef(t.getString("NeedItem"), t.getInt("NeedCount")),
                        new EconomyPreset.ItemDef(t.getString("RewardItem"), t.getInt("RewardCount")),
                        t.getInt("Affinity"), t.getInt("CooldownDays"),
                        t.getString("Title"), t.getString("RequiresQuestId"),
                        t.getString("NextQuestId"), t.getString("OfferLine"), t.getString("CompleteLine")).clamped());
            }
        }
        questPool = java.util.List.copyOf(loadedQuests);
        activeQuests.clear();
        if (tag.contains("ActiveQuests")) {
            for (Tag el : tag.getList("ActiveQuests", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) el;
                try {
                    activeQuests.put(UUID.fromString(t.getString("Player")),
                            new ActiveQuest(t.getString("QuestId"), t.getLong("AcceptedDay")));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        questCooldowns.clear();
        if (tag.contains("QuestCooldowns")) {
            CompoundTag cd = tag.getCompound("QuestCooldowns");
            for (String key : cd.getAllKeys()) questCooldowns.put(key, cd.getLong(key));
        }
        completedQuests.clear();
        if (tag.contains("CompletedQuests")) {
            CompoundTag done = tag.getCompound("CompletedQuests");
            for (String key : done.getAllKeys()) completedQuests.put(key, done.getLong(key));
        }
        java.util.List<EconomyPreset.SecretDef> loadedSecrets = new java.util.ArrayList<>();
        if (tag.contains("Secrets")) {
            for (Tag el : tag.getList("Secrets", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) el;
                loadedSecrets.add(new EconomyPreset.SecretDef(t.getString("Topic"),
                        t.getString("Truth"), t.getInt("RevealAffinity"),
                        t.getString("Evade")).clamped());
            }
        }
        secrets = java.util.List.copyOf(loadedSecrets);
        dailyCounters.clear();
        if (tag.contains("DailyCounters")) {
            CompoundTag daily = tag.getCompound("DailyCounters");
            for (String key : daily.getAllKeys()) dailyCounters.put(key, daily.getInt(key));
        }
        canTrade = tag.contains("CanTrade") ? tag.getBoolean("CanTrade") : !tradeStates.isEmpty();
        canHire = tag.getBoolean("CanHire");
        canQuest = tag.contains("CanQuest") ? tag.getBoolean("CanQuest") : !questPool.isEmpty();
        interactionsCustomized = tag.getBoolean("InteractionsCustomized");
        factionId = com.example.mynpc.core.Factions.sanitize(tag.getString("FactionId"));
        canRevive = tag.getBoolean("CanRevive");
        reviveCostTier = tag.contains("ReviveCostTier") ? Math.max(1, Math.min(3, tag.getInt("ReviveCostTier"))) : 1;
        permanentDeath = tag.getBoolean("PermanentDeath");
        reviveCount = Math.max(0, tag.getInt("ReviveCount"));
        weakUntilGameTime = tag.contains("WeakUntil") ? tag.getLong("WeakUntil") : -1;
        reviveReadyGameTime = tag.contains("ReviveReady") ? tag.getLong("ReviveReady") : -1;
        lastDeathDay = tag.contains("LastDeathDay") ? tag.getLong("LastDeathDay") : -1;
        bonusItem = tag.contains("BonusItem")
                ? new EconomyPreset.ItemDef(tag.getString("BonusItem"), tag.getInt("BonusCount")) : null;
        bonusAffinity = tag.getInt("BonusAffinity");
        patienceByPlayer.clear();
        if (tag.contains("PatienceByPlayer")) {
            CompoundTag pat = tag.getCompound("PatienceByPlayer");
            for (String key : pat.getAllKeys()) {
                if (patienceByPlayer.size() >= 64) break;
                try { patienceByPlayer.put(UUID.fromString(key), Math.max(0, Math.min(patienceMax, pat.getInt(key)))); }
                catch (IllegalArgumentException ignored) { }
            }
        }
        if (patienceByPlayer.isEmpty() && tag.contains("Patience")) {
            patienceByPlayer.put(new UUID(0, 0), patience);
        }
        syncGlobalPatience();
        professionId = tag.getString("ProfessionId");
        java.util.List<ParticleSkills.ParticleSkill> loadedSkills = new java.util.ArrayList<>();
        for (Tag pt : tag.getList("ParticleSkills", Tag.TAG_COMPOUND)) {
            CompoundTag t = (CompoundTag) pt;
            loadedSkills.add(new ParticleSkills.ParticleSkill(
                    t.getString("Particle"), t.getString("Trigger"),
                    t.contains("IntervalTicks") ? t.getInt("IntervalTicks") : 40,
                    t.contains("Count") ? t.getInt("Count") : 6,
                    t.getDouble("Radius"), t.getDouble("YOffset"), t.getDouble("Speed")));
        }
        particleSkills = ParticleSkills.normalize(loadedSkills);
        activityRadius = Math.max(8, Math.min(256, tag.contains("ActivityRadius") ? tag.getInt("ActivityRadius") : 32));
        hireDef = null;
        hireLines = java.util.Map.of();
        if (tag.contains("HireDef")) {
            CompoundTag h = tag.getCompound("HireDef");
            EconomyPreset.HireDef loaded = new EconomyPreset.HireDef(
                    new EconomyPreset.ItemDef(h.getString("PriceItem"), h.getInt("PriceCount")),
                    h.getInt("DurationMinutes"), h.getBoolean("Renewable"), h.getInt("MaxRenewals"),
                    h.getBoolean("Combat"), h.getInt("FollowDistance"), h.getBoolean("TeleportCatchUp"),
                    h.getInt("MinAffinity"), h.getInt("RefuseAtPatiencePercent")).clamped();
            if (loaded.valid() && itemOf(loaded.price()) != null) hireDef = loaded;
        }
        if (tag.contains("HireLines")) {
            CompoundTag hl = tag.getCompound("HireLines");
            java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
            for (String key : hl.getAllKeys()) map.put(key, hl.getString(key).substring(0, Math.min(200, hl.getString(key).length())));
            hireLines = java.util.Map.copyOf(map);
        }
        employerUuid = null;
        paidUntilGameTime = -1;
        if (tag.contains("Contract") && hireDef != null) {
            CompoundTag c = tag.getCompound("Contract");
            try {
                employerUuid = UUID.fromString(c.getString("Employer"));
                paidUntilGameTime = c.getLong("PaidUntil");
                renewalsUsed = Math.max(0, c.getInt("RenewalsUsed"));
                totalPaid = Math.max(0, c.getInt("TotalPaid"));
                beforeHire = c.getString("BeforeHire");
                homeBeforeHire = c.contains("HomeBeforeHire") ? BlockPos.of(c.getLong("HomeBeforeHire")) : null;
                if (paidUntilGameTime <= 0) { employerUuid = null; paidUntilGameTime = -1; }
            } catch (IllegalArgumentException ignored) { employerUuid = null; paidUntilGameTime = -1; }
        }
        templateId = tag.getString("TemplateId");
        String traitStr = tag.getString("Traits");
        setTraits(traitStr.isBlank() ? java.util.List.of() : java.util.List.of(traitStr.split(",")));
        // 1.11 行為模塊：舊存檔缺欄位=null 自動推導；有欄位（含空字串=全關）以存檔為準
        behaviorModules = tag.contains("BehaviorModules")
                ? BehaviorModules.parseCsv(tag.getString("BehaviorModules")) : null;
        relations.clear();
        relations.addAll(NpcRegistryData.edgesFromTag(tag.getList("Relations", Tag.TAG_COMPOUND)));
        knownFactIds.clear();
        for (Tag factTag : tag.getList("KnownFactIds", Tag.TAG_STRING)) {
            if (knownFactIds.size() >= Relations.MAX_KNOWN_FACTS) break;
            knownFactIds.add(factTag.getAsString());
        }
        routePoints.clear();
        for (Tag rt : tag.getList("RoutePoints", Tag.TAG_COMPOUND)) {
            if (routePoints.size() >= 12) break;
            CompoundTag t = (CompoundTag) rt;
            routePoints.add(new BlockPos(t.getInt("X"), t.getInt("Y"), t.getInt("Z")));
        }
        routeIndex = routePoints.isEmpty() ? 0
                : Math.max(0, Math.min(routePoints.size() - 1, tag.getInt("RouteIndex")));
        routePingPong = tag.getBoolean("RoutePingPong");
        routeDirection = 1;
        if (tag.contains("StallX")) {
            stallPos = new BlockPos(tag.getInt("StallX"), tag.getInt("StallY"), tag.getInt("StallZ"));
            stallName = tag.getString("StallName");
            stallYaw = tag.contains("StallYaw") ? tag.getFloat("StallYaw") : Float.NaN;
        }
        // Slice 1：舊存檔缺欄位=空字串，相容不崩
        setLocalSkin(tag.getString("LocalSkin"));
        orgOrderSeen=tag.getLong("OrgOrderSeen");orgId=tag.getString("OrgId");squadId=tag.getString("SquadId");
        rankValue=Math.max(0,Math.min(100,tag.getInt("RankValue")));rankTitle=tag.getString("RankTitle");
        tier="UNIT".equals(tag.getString("Tier"))?"UNIT":"HERO";
        ephemeral=tag.getBoolean("Ephemeral");encounterId=tag.getString("EncounterId");encounterRole=tag.getString("EncounterRole");
        if(ephemeral){setCanPickUpLoot(false);}
        placeId = tag.getString("PlaceId");
        archetypeId = tag.getString("ArchetypeId");
        dangerMode = tag.contains("DangerMode") ? tag.getString("DangerMode") : "FLEE";
        placeRole = tag.getString("PlaceRole");
        customRoleName = tag.getString("CustomRoleName");
        freeAiChat = !tag.contains("FreeAiChat") || tag.getBoolean("FreeAiChat");
        workSpotPos = tag.contains("WorkSpotPos") ? BlockPos.of(tag.getLong("WorkSpotPos")) : null;
        postPos = tag.contains("PostPos") ? BlockPos.of(tag.getLong("PostPos")) : null;
        sleepMode = tag.contains("SleepMode") ? tag.getString("SleepMode") : "NONE";
        homePlaceId = tag.getString("HomePlaceId");
        sleepPos = tag.contains("SleepPos") ? BlockPos.of(tag.getLong("SleepPos")) : null;
        memorySummary = tag.getString("MemorySummary");
        memoryHistoryJson = tag.getString("MemoryHistory");
        registerHire(); // 載入即登記合約，之後卸載/跨維度仍計入僱傭上限
        reconcilePlaceBindings();
        if (!this.level().isClientSide && !data.name.isBlank()) {
            LOGGER.info("[MyNPC] behavior restored npc={} behavior={} home={} followTarget={} idleLines={}",
                    data.name, getBehavior(),
                    homePos == null ? "null" : homePos.toShortString(), followTarget, idleLines.size());
        }
    }

    /**
     * 載入對帳：placeId/homePlaceId 指向已不存在的場所就清綁定，不留幽靈綁定
     * （綁店幽靈會讓 NPC 永遠不接僱傭、站位指到不存在的店）。
     * PlaceData 是每維度一份：先查自己維度，查無再查其他維度——任一維度有此場所
     * 就保留（NPC 暫時跨維度不誤清），全維度都查無才清。對帳失敗（載入時機
     * SavedData 還沒就緒等）保留原綁定，不因對帳本身弄丟資料。
     */
    private void reconcilePlaceBindings() {
        if (!(this.level() instanceof ServerLevel sl)) return;
        if (placeId.isBlank() && homePlaceId.isBlank()) return;
        try {
            java.util.function.Predicate<String> exists = id -> {
                if (com.example.mynpc.platform.place.PlaceData.get(sl).place(id) != null)
                    return true;
                for (ServerLevel dim : sl.getServer().getAllLevels())
                    if (dim != sl && com.example.mynpc.platform.place.PlaceData.get(dim)
                            .place(id) != null) return true;
                return false;
            };
            if (!placeId.isBlank() && !exists.test(placeId)) {
                LOGGER.info("[MyNPC] load reconcile clear stale place npc={} placeId={}",
                        data.name, placeId);
                com.example.mynpc.platform.place.PlaceData.get(sl).unassign(getUUID());
                clearPlaceAssignment();
                com.example.mynpc.platform.place.BindingHealth.markLost(this, "上班的場所");
            }
            if (!homePlaceId.isBlank() && !exists.test(homePlaceId)) {
                LOGGER.info("[MyNPC] load reconcile clear stale home npc={} homePlaceId={}",
                        data.name, homePlaceId);
                homePlaceId = ""; com.example.mynpc.platform.place.BindingHealth.markLost(this, "住家");
                if ("HOME".equals(sleepMode)) { sleepMode = "NONE"; sleepPos = null; }
            }
        } catch (Exception e) {
            LOGGER.warn("[MyNPC] load reconcile skipped npc={} err={}", data.name, e.toString());
        }
    }

    @Override
    public boolean isPersistenceRequired() {
        return !ephemeral;
    }
}
