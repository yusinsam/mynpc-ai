package com.example.mynpc.core.brain;

import com.example.mynpc.core.NpcStateMachine.PrimaryState;
import com.example.mynpc.core.ResourceLeases;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FakeWorld 物理模擬（N2 行為層，純 Java）：Brain 決策 → 意圖 →
 * 位置移動／租約 claim／躺床對帳，逐 tick 驗不變量。
 * 這是 Phase 3 接真 Minecraft 前的物理真值預演：禁傳送、真走路、
 * 真搶床／門／站位，daytest 不再只驗狀態標籤。
 */
public final class FakeWorld {

    /** 實例配置：座標只住世界層，不進 Profile 定義。 */
    public record AgentConfig(NpcBrain.Profile profile, double startX, double standX,
                              String slotKey, double bedX, String bedKey, double postX) {}

    public record Result(boolean ok, List<String> failures, String timeline,
                         int waves, int sleeps, EventTrace trace) {}

    private static final class Agent {
        final AgentConfig cfg;
        final NpcBrain brain;
        double x;
        boolean inBed;
        boolean holdsBed;
        boolean holdsSlot;
        PrimaryState state = PrimaryState.IDLE;
        Agent(AgentConfig cfg) {
            this.cfg = cfg;
            this.brain = new NpcBrain(cfg.profile());
            this.x = cfg.startX();
        }
    }

    private final int ticksPerHour;
    private final double speedPerTick;
    private final ResourceLeases leases = new ResourceLeases();
    private final Map<String, Agent> agents = new LinkedHashMap<>();
    private final EventTrace trace = new EventTrace(2000);
    private boolean playerNear;

    public FakeWorld(int ticksPerHour, double speedPerTick) {
        if (ticksPerHour <= 0 || speedPerTick <= 0)
            throw new IllegalArgumentException("ticksPerHour/speed 必須 > 0");
        this.ticksPerHour = ticksPerHour;
        this.speedPerTick = speedPerTick;
    }

    public void add(AgentConfig cfg) { agents.put(cfg.profile().id(), new Agent(cfg)); }
    public void setPlayerNear(boolean near) { this.playerNear = near; }
    public EventTrace trace() { return trace; }

    private static boolean near(double a, double b) { return Math.abs(a - b) <= 0.35; }

    /** 跑 days 天（每小時 ticksPerHour tick），逐 tick 驗不變量。 */
    public Result run(int days) {
        List<String> failures = new ArrayList<>();
        StringBuilder timeline = new StringBuilder();
        int waves = 0, sleeps = 0;
        long totalTicks = (long) days * 24 * ticksPerHour;
        Map<String, PrimaryState> prev = new LinkedHashMap<>();

        for (long tick = 0; tick < totalTicks; tick++) {
            int hour = (int) ((tick / ticksPerHour) % 24);
            for (Agent a : agents.values()) {
                String id = a.cfg.profile().id();
                // atSpot 以「當前勤務目標」算，不用舊狀態：剛上班人在床邊
                // 不算到點位，否則會沒站到櫃台就招手（CI 抓到的真 bug）。
                var prof = a.cfg.profile();
                boolean sleepHour = prof.seeksBed()
                        && (hour >= prof.sleepStartHour() || hour < prof.workStartHour());
                double targetX = prof.archetype() == NpcBrain.Archetype.NIGHT_WATCH
                        ? a.cfg.postX()
                        : sleepHour ? a.cfg.bedX() : a.cfg.standX();
                boolean atSpot = near(a.x, targetX);
                var snap = new NpcBrain.Snapshot(tick, hour, true, false, false, false,
                        atSpot, a.inBed, playerNear, false);
                NpcBrain.Decision d = a.brain.decide(snap);
                a.state = d.state();
                if (prev.get(id) != d.state()) {
                    timeline.append(id).append('@').append(hour).append('=')
                            .append(d.state()).append(' ');
                    trace.log(tick, id, "STATE", "", d.state().name());
                    prev.put(id, d.state());
                }
                for (NpcBrain.Intent intent : d.intents()) {
                    switch (intent.kind()) {
                        case GO_STAND -> {
                            var claim = leases.claim(ResourceLeases.Kind.SLOT, a.cfg.slotKey(),
                                    id, tick, ticksPerHour * 2L, a.cfg.profile().slotPriority());
                            if (claim.granted()) {
                                a.holdsSlot = true;
                                if (!claim.evictedOwner().isEmpty()) {
                                    Agent evicted = agents.get(claim.evictedOwner());
                                    if (evicted != null) evicted.holdsSlot = false;
                                    trace.log(tick, id, "SLOT_EVICT", a.cfg.slotKey(),
                                            claim.evictedOwner());
                                }
                                a.x = moveToward(a.x, a.cfg.standX());
                            } else {
                                trace.log(tick, id, "SLOT_BLOCKED", a.cfg.slotKey(), claim.holder());
                            }
                        }
                        case GO_BED -> {
                            var claim = leases.claim(ResourceLeases.Kind.BED, a.cfg.bedKey(),
                                    id, tick, ticksPerHour * 12L, 0);
                            if (claim.granted()) {
                                a.holdsBed = true;
                                a.x = moveToward(a.x, a.cfg.bedX());
                                if (near(a.x, a.cfg.bedX()) && !a.inBed) {
                                    a.inBed = true;
                                    sleeps++;
                                    trace.log(tick, id, "SLEEP", a.cfg.bedKey(),
                                            "cycle=" + d.sleepCycleId());
                                }
                            } else {
                                trace.log(tick, id, "NO_FREE_BED", a.cfg.bedKey(), claim.holder());
                            }
                        }
                        case GO_POST -> a.x = moveToward(a.x, a.cfg.postX());
                        case WAVE -> {
                            waves++;
                            if (!near(a.x, a.cfg.standX()))
                                failures.add(id + " 沒到點位就招手 tick=" + tick);
                            if (a.cfg.profile().archetype() == NpcBrain.Archetype.NIGHT_WATCH)
                                failures.add(id + " 夜哨招手 tick=" + tick);
                            trace.log(tick, id, "WAVE", "", "");
                        }
                        default -> { /* STAY/TRADE_READY/FOLLOW/FIGHT：原地 */ }
                    }
                }
                // 起床對帳：不在睡覺狀態卻躺著 → 釋放床租約（對稱清理）
                if (a.inBed && d.state() != PrimaryState.SLEEPING
                        && d.state() != PrimaryState.GO_HOME) {
                    a.inBed = false;
                    if (a.holdsBed) {
                        leases.release(ResourceLeases.Kind.BED, a.cfg.bedKey(), id,
                                tick, ticksPerHour);
                        a.holdsBed = false;
                        trace.log(tick, id, "WAKE_RELEASE", a.cfg.bedKey(), "");
                    }
                }
                // 不變量：宣稱睡必真躺；夜哨永不躺；躺著不招手（WAVE 已驗）
                if (d.state() == PrimaryState.SLEEPING && !a.inBed)
                    failures.add(id + " 宣稱 SLEEPING 卻沒躺床 tick=" + tick);
                if (a.cfg.profile().archetype() == NpcBrain.Archetype.NIGHT_WATCH && a.inBed)
                    failures.add(id + " 夜哨躺床 tick=" + tick);
            }
            // 不變量：同一張床同時最多一人躺
            Map<String, Integer> bedUsers = new LinkedHashMap<>();
            for (Agent a : agents.values())
                if (a.inBed) bedUsers.merge(a.cfg.bedKey(), 1, Integer::sum);
            final long tickNow = tick;
            bedUsers.forEach((bed, n) -> {
                if (n > 1) failures.add("床 " + bed + " 同時 " + n + " 人躺 tick=" + tickNow);
            });
        }
        return new Result(failures.isEmpty(), List.copyOf(failures),
                timeline.toString().trim(), waves, sleeps, trace);
    }

    private double moveToward(double x, double target) {
        if (Math.abs(target - x) <= speedPerTick) return target;
        return x + Math.signum(target - x) * speedPerTick;
    }

    /** 測試探針：某 NPC 目前位置／狀態。 */
    public double xOf(String id) { return agents.get(id).x; }
    public boolean inBedOf(String id) { return agents.get(id).inBed; }
}
