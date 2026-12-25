package com.example.mynpc.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 權力閉環 core：組織樹模型（勢力/組織→小隊→階級層→成員，零 Minecraft import，L1 可測）。
 * 上帝視角組織樹分頁與 OrgService 下令共用同一份分層/選人/階級差政策，
 * 不在 UI 或行為層各自重算，避免「畫面看到的階級」與「實際聽令/挨打規則」不一致。
 */
public final class OrgTree {
    private OrgTree() {}

    /** 成員快照：state 為白話狀態（行為/時段/血量由 platform 層組好，core 不解讀）。 */
    public record Member(String uuid, String name, String orgId, String squadId,
                         int rank, String title, String factionId, String state) {
        public Member {
            uuid = uuid == null ? "" : uuid;
            name = name == null ? "" : name;
            orgId = orgId == null ? "" : orgId;
            squadId = squadId == null ? "" : squadId;
            rank = Math.max(0, Math.min(100, rank));
            title = title == null ? "" : title;
            factionId = factionId == null || factionId.isBlank() ? "none" : factionId;
            state = state == null ? "" : state;
        }
    }

    /** 階級層：依 rank 分層顯示，高階在上。 */
    public record RankTier(String label, int minRank, List<Member> members) {}

    public record SquadNode(OrgModel.Squad squad, List<RankTier> tiers, int memberCount) {}

    /** unassigned：有組織但沒編入任何已知小隊的成員（舊資料/手動指派），一樣依階級分層。 */
    public record OrgNode(OrgModel.Org org, List<SquadNode> squads, List<RankTier> unassigned,
                          int memberCount, Map<String, Integer> factionCounts) {}

    /** 階級層定義（高→低）：門檻與 OrgModel.isLeaderRank(60)/auraRadius(60,80) 對齊。 */
    private static final String[] TIER_LABELS = {"統帥", "幹部", "精英", "成員", "無階級"};
    private static final int[] TIER_MIN = {80, 60, 40, 1, 0};

    public static String tierLabel(int rank) {
        for (int i = 0; i < TIER_MIN.length; i++) if (rank >= TIER_MIN[i]) return TIER_LABELS[i];
        return TIER_LABELS[TIER_LABELS.length - 1];
    }

    private static List<RankTier> tierize(List<Member> members) {
        List<Member> sorted = new ArrayList<>(members);
        sorted.sort(Comparator.comparingInt(Member::rank).reversed()
                .thenComparing(Member::name).thenComparing(Member::uuid));
        List<RankTier> out = new ArrayList<>();
        for (int i = 0; i < TIER_MIN.length; i++) {
            List<Member> in = new ArrayList<>();
            for (Member m : sorted) if (tierLabel(m.rank()).equals(TIER_LABELS[i])) in.add(m);
            if (!in.isEmpty()) out.add(new RankTier(TIER_LABELS[i], TIER_MIN[i], List.copyOf(in)));
        }
        return List.copyOf(out);
    }

    /**
     * 建樹：組織依名稱排序；成員 orgId 不在組織表（舊資料）自動補一個同名組織節點，
     * 不讓人從樹上消失；無組織成員不入樹（上帝視角詳情頁仍看得到）。
     * 小隊依名稱排序，空小隊也保留（下令對象還在，只是沒人）。
     */
    public static List<OrgNode> build(List<OrgModel.Org> orgs, List<OrgModel.Squad> squads,
                                      List<Member> members) {
        Map<String, OrgModel.Org> orgById = new LinkedHashMap<>();
        if (orgs != null) for (OrgModel.Org o : orgs) if (o != null && !o.id().isBlank()) orgById.put(o.id(), o);
        List<Member> inOrg = new ArrayList<>();
        if (members != null) for (Member m : members) {
            if (m == null || m.orgId().isBlank()) continue;
            inOrg.add(m);
            orgById.putIfAbsent(m.orgId(), new OrgModel.Org(m.orgId(), m.orgId(), "", 0));
        }
        Map<String, List<OrgModel.Squad>> squadsByOrg = new LinkedHashMap<>();
        if (squads != null) for (OrgModel.Squad q : squads) {
            if (q == null || q.id().isBlank()) continue;
            orgById.putIfAbsent(q.orgId(), new OrgModel.Org(q.orgId(), q.orgId(), "", 0));
            squadsByOrg.computeIfAbsent(q.orgId(), k -> new ArrayList<>()).add(q);
        }
        List<OrgModel.Org> sortedOrgs = new ArrayList<>(orgById.values());
        sortedOrgs.sort(Comparator.comparing(OrgModel.Org::name).thenComparing(OrgModel.Org::id));

        List<OrgNode> out = new ArrayList<>();
        for (OrgModel.Org org : sortedOrgs) {
            List<Member> mine = new ArrayList<>();
            for (Member m : inOrg) if (org.id().equals(m.orgId())) mine.add(m);
            List<OrgModel.Squad> mySquads = new ArrayList<>(
                    squadsByOrg.getOrDefault(org.id(), List.of()));
            mySquads.sort(Comparator.comparing(OrgModel.Squad::name).thenComparing(OrgModel.Squad::id));
            List<SquadNode> squadNodes = new ArrayList<>();
            List<Member> assigned = new ArrayList<>();
            for (OrgModel.Squad q : mySquads) {
                List<Member> in = new ArrayList<>();
                for (Member m : mine) if (q.id().equals(m.squadId())) in.add(m);
                assigned.addAll(in);
                squadNodes.add(new SquadNode(q, tierize(in), in.size()));
            }
            List<Member> rest = new ArrayList<>(mine);
            rest.removeAll(assigned);
            Map<String, Integer> factions = new LinkedHashMap<>();
            for (Member m : mine) factions.merge(m.factionId(), 1, Integer::sum);
            out.add(new OrgNode(org, List.copyOf(squadNodes), tierize(rest), mine.size(),
                    Map.copyOf(factions)));
        }
        return List.copyOf(out);
    }

    // ---- 階級差行為政策 ----

    /**
     * 低階不攻擊同組織高階（權力閉環）：同組織且對方 rank 嚴格高於自己就不得出手。
     * 同階/低階、不同組織、任一方無組織不在此規則擋（其他友軍/魔法豁免規則另管）。
     */
    public static boolean mayAttack(String attackerOrg, int attackerRank,
                                    String targetOrg, int targetRank) {
        if (attackerOrg == null || attackerOrg.isBlank()) return true;
        if (!attackerOrg.equals(targetOrg)) return true;
        return targetRank <= attackerRank;
    }

    /** 光環只給同組織低階：發光環者須達光環門檻，且受惠者同組織且 rank 嚴格較低。 */
    public static boolean auraApplies(String leaderOrg, int leaderRank,
                                      String allyOrg, int allyRank) {
        if (OrgModel.auraRadius(leaderRank) <= 0) return false;
        if (leaderOrg == null || leaderOrg.isBlank() || !leaderOrg.equals(allyOrg)) return false;
        return allyRank < leaderRank;
    }

    // ---- 上帝下令 ----

    /**
     * 合法命令：FOLLOW=召集（跟隨下令者）、STAY=待命（守在現在站的地方）、PATROL=在附近巡邏、
     * MOVE=去指定地點列隊守著（要附地點）、REST=解散照作息。未知命令不靜默當 FOLLOW。
     */
    public static boolean validOrder(String order) {
        return "FOLLOW".equals(order) || "STAY".equals(order) || "PATROL".equals(order)
                || "MOVE".equals(order) || "REST".equals(order);
    }

    /** 這個命令要人留在位子上：日夜都守，不照作息去睡。 */
    public static boolean holdsPosition(String order) {
        return "STAY".equals(order) || "MOVE".equals(order);
    }

    public static String orderLabel(String order) {
        return switch (order == null ? "" : order) {
            case "FOLLOW" -> "召集";
            case "STAY" -> "待命";
            case "PATROL" -> "巡邏";
            case "MOVE" -> "守點";
            case "REST" -> "解散";
            default -> "未下令";
        };
    }

    /**
     * 下令選人：squadId 空=整個組織（所有小隊＋未編隊），非空=只該小隊。
     * orgId 空回空清單（不誤傷全世界）。
     */
    public static List<Member> orderTargets(List<Member> members, String orgId, String squadId) {
        List<Member> out = new ArrayList<>();
        if (members == null || orgId == null || orgId.isBlank()) return out;
        boolean wholeOrg = squadId == null || squadId.isBlank();
        for (Member m : members) {
            if (m == null || !orgId.equals(m.orgId())) continue;
            if (wholeOrg || squadId.equals(m.squadId())) out.add(m);
        }
        return out;
    }
}
