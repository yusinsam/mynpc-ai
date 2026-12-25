package com.example.mynpc.platform.org;

import com.example.mynpc.core.Formation;
import com.example.mynpc.core.OrgModel;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.network.BatonPayloads;
import com.example.mynpc.platform.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 指揮棒與兵團畫面的 Server 端：記住每個玩家正在指揮哪一隊、用什麼隊形；下令一律走 OrgService.order。 */
public final class BatonService {
    private BatonService() {}

    /** 準星最遠 64 格，多留 16 格給移動中的延遲。 */
    private static final double REACH = 80.0D;

    private record Session(String orgId, String squadId, Formation.Kind kind) {
        static final Session NONE = new Session("", "", Formation.Kind.RING);
    }
    private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();

    private static Session session(UUID player) { return SESSIONS.getOrDefault(player, Session.NONE); }

    /** 選定指揮對象，隊形沿用。 */
    public static void remember(UUID player, String orgId, String squadId) {
        SESSIONS.put(player, new Session(orgId, squadId, session(player).kind()));
    }

    public static void forget(UUID player) { SESSIONS.remove(player); }

    /** 名單順序＝建立順序；組織有兩隊以上才多一列「整個組織」。 */
    private static List<BatonPayloads.Row> rows(ServerPlayer player) {
        var level = player.serverLevel();
        OrgData data = OrgData.get(level);
        List<BatonPayloads.Row> out = new ArrayList<>();
        for (OrgModel.Org org : data.orgs()) {
            List<OrgModel.Squad> squads = data.squads().stream().filter(q -> org.id().equals(q.orgId())).toList();
            for (OrgModel.Squad q : squads)
                out.add(row(org.id(), q.id(), org.name() + "・" + q.name(), doing(q.order()),
                        OrgService.membersOf(level, org.id(), q.id())));
            if (squads.size() > 1)
                out.add(row(org.id(), "", org.name() + "・全員", squads.stream().map(OrgModel.Squad::order).distinct().count() == 1
                        ? doing(squads.get(0).order()) : "各隊不同", OrgService.membersOf(level, org.id(), "")));
        }
        return out;
    }

    /** 名單上寫「正在做什麼」，跟按鈕的說法對得起來。 */
    private static String doing(String order) {
        return switch (order) {
            case "FOLLOW" -> "跟著你";
            case "STAY" -> "待命中";
            case "PATROL" -> "巡邏中";
            case "MOVE" -> "守點中";
            case "REST" -> "照作息";
            default -> "沒有命令";
        };
    }

    private static BatonPayloads.Row row(String orgId, String squadId, String label, String order, List<CustomNpc> members) {
        double hp = 0, max = 0;
        for (CustomNpc n : members) { hp += n.getHealth(); max += n.getMaxHealth(); }
        return new BatonPayloads.Row(orgId, squadId, label, order, members.size(), max <= 0 ? 0 : (int) Math.ceil(hp * 100 / max));
    }

    private static int selected(ServerPlayer player, List<BatonPayloads.Row> rows) {
        Session s = session(player.getUUID());
        for (int i = 0; i < rows.size(); i++)
            if (rows.get(i).orgId().equals(s.orgId()) && rows.get(i).squadId().equals(s.squadId())) return i;
        if (!rows.isEmpty()) remember(player.getUUID(), rows.get(0).orgId(), rows.get(0).squadId());
        return rows.isEmpty() ? -1 : 0;
    }

    public static void send(ServerPlayer player, String message, List<BlockPos> marks) {
        List<BatonPayloads.Row> rows = rows(player);
        int at = selected(player, rows);
        List<Integer> ids = new ArrayList<>();
        if (at >= 0) for (CustomNpc n : OrgService.membersOf(player.serverLevel(), rows.get(at).orgId(), rows.get(at).squadId()))
            if (n.level() == player.level()) ids.add(n.getId());
        PacketDistributor.sendToPlayer(player, new BatonPayloads.State(at, session(player.getUUID()).kind().name(),
                message, rows, ids, marks));
    }

    public static void handle(ServerPlayer player, BatonPayloads.Act act) {
        if (!player.hasPermissions(2)) {
            PacketDistributor.sendToPlayer(player, new BatonPayloads.State(-2, "RING", // -2＝沒權限，畫面會說明
                    act.act().equals("state") ? "" : "指揮兵團需要 OP 權限。單人模式請開作弊。", List.of(), List.of(), List.of()));
            return;
        }
        UUID id = player.getUUID();
        switch (act.act()) {
            case "state" -> send(player, "", List.of());
            case "cycle" -> {
                List<BatonPayloads.Row> rows = rows(player);
                if (rows.isEmpty()) { send(player, NO_SQUAD, List.of()); return; }
                var next = rows.get(Math.floorMod(selected(player, rows) + (act.value().startsWith("-") ? -1 : 1), rows.size()));
                remember(id, next.orgId(), next.squadId());
                send(player, "現在指揮：" + next.label(), List.of());
            }
            case "select" -> {
                String[] p = act.value().split("\\|", -1);
                if (p.length == 2) remember(id, p[0], p[1]);
                send(player, "", List.of());
            }
            case "form" -> {
                Session s = session(id);
                SESSIONS.put(id, new Session(s.orgId(), s.squadId(), Formation.Kind.of(act.value())));
                send(player, "隊形：" + session(id).kind().label + "（下次指定地點時使用）", List.of());
            }
            case "take" -> take(player);
            case "order" -> order(player, act.value(), null);
            case "go" -> go(player, act.pos());
            case "attack" -> attack(player, act.entity());
            case "pick" -> {
                if (player.level().getEntity(act.entity()) instanceof CustomNpc n) {
                    if (n.getSquadId().isBlank()) { send(player, n.getNpcName() + " 不在任何小隊裡。", List.of()); return; }
                    remember(id, n.getOrgId(), n.getSquadId());
                    send(player, "現在指揮：" + n.getNpcName() + " 那一隊", List.of());
                }
            }
            default -> { }
        }
    }

    private static final String NO_SQUAD = "還沒有小隊：Shift+右鍵開兵團畫面，先造兵。";

    private static void order(ServerPlayer player, String order, Formation.Post post) {
        List<BatonPayloads.Row> rows = rows(player);
        int at = selected(player, rows);
        if (at < 0) { send(player, NO_SQUAD, List.of()); return; }
        var target = rows.get(at);
        var done = OrgService.order(player.serverLevel(), target.orgId(), target.squadId(), order, player.getUUID(), post);
        if (done.ok()) click(player);
        String what = switch (order) {
            case "FOLLOW" -> "跟我來";
            case "STAY" -> "原地待命";
            case "PATROL" -> "在附近巡邏";
            case "MOVE" -> "去那裡守著（" + session(player.getUUID()).kind().label + "）";
            default -> "解散，照自己的作息";
        };
        int missing = target.count() - done.count();
        send(player, !done.ok() ? done.message() : done.count() == 0 ? target.label() + "：附近沒有人，他們回來後會照做"
                : target.label() + " " + done.count() + " 人：" + what + (missing > 0 ? "（另外 " + missing + " 人受僱中）" : ""), done.cells());
    }

    private static void go(ServerPlayer player, BlockPos at) {
        var level = player.serverLevel();
        if (!at.closerToCenterThan(player.position(), REACH) || !level.isLoaded(at)) {
            send(player, "太遠了，走近一點再指。", List.of());
            return;
        }
        BlockPos ground = OrgService.ground(level, at);
        if (ground == null) { send(player, "那裡沒有平地可以站。", List.of()); return; }
        order(player, "MOVE", new Formation.Post(level.dimension().location().toString(), ground.getX(), ground.getY(), ground.getZ(),
                Formation.facing(player.getYRot()), session(player.getUUID()).kind()));
    }

    /** 只能指定怪物：玩家、動物、村民、別的 NPC 一律不打（敵對勢力要不要開打由專案擁有者決定）。 */
    private static void attack(ServerPlayer player, int entityId) {
        var level = player.serverLevel();
        if (!(level.getEntity(entityId) instanceof LivingEntity target) || !(target instanceof Enemy) || !target.isAlive()
                || target.distanceToSqr(player) > REACH * REACH) {
            send(player, "指揮棒只能叫他們打怪物。", List.of());
            return;
        }
        List<BatonPayloads.Row> rows = rows(player);
        int at = selected(player, rows);
        if (at < 0) { send(player, NO_SQUAD, List.of()); return; }
        int sent = 0, spared = 0;
        for (CustomNpc n : OrgService.membersOf(level, rows.get(at).orgId(), rows.get(at).squadId())) {
            if (n.level() != level || n.isHired()) continue;
            // 拿近戰武器去砍苦力怕等於送死；弓弩和魔法師照打
            if (target instanceof Creeper && !n.hasRangedWeapon()) { spared++; continue; }
            n.orderAttack(target);
            sent++;
        }
        if (sent > 0) click(player);
        send(player, sent > 0 ? rows.get(at).label() + " " + sent + " 人：打 " + target.getName().getString()
                + (spared > 0 ? "（" + spared + " 個拿近戰武器的不靠近苦力怕）" : "")
                : spared > 0 ? "苦力怕會炸，拿近戰武器的人不去。發弓或弩給他們再下令。" : rows.get(at).label() + "：附近沒有能派的人。", List.of());
    }

    private static void take(ServerPlayer player) {
        boolean has = player.getInventory().hasAnyMatching(s -> s.is(ModItems.COMMAND_BATON.get()));
        if (!has) {
            ItemStack baton = new ItemStack(ModItems.COMMAND_BATON.get());
            if (!player.getInventory().add(baton)) player.drop(baton, false);
        }
        send(player, has ? "指揮棒已經在你身上了。" : "拿到指揮棒了：左鍵跟我來，右鍵指地點或怪物。", List.of());
    }

    private static void click(ServerPlayer player) {
        player.level().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_SNARE.value(), SoundSource.PLAYERS, 0.5F, 1.2F);
    }
}
