package com.example.mynpc.core;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;

/** 權力閉環：組織樹分層/階級差/上帝下令選人（core 純邏輯）。 */
class OrgTreeTest {
    private static OrgTree.Member m(String name, String org, String squad, int rank, String faction) {
        return new OrgTree.Member(name + "-uuid", name, org, squad, rank, "", faction, "待命");
    }

    @Test void treeLayersByRankHighToLow() {
        var orgs = List.of(new OrgModel.Org("kingdom", "王國兵團", "", 0));
        var squads = List.of(new OrgModel.Squad("k_1", "kingdom", "第一小隊", "cap-uuid", "STAY"));
        var members = List.of(
                m("士兵甲", "kingdom", "k_1", 20, "kingdom"),
                m("隊長", "kingdom", "k_1", 70, "kingdom"),
                m("統帥", "kingdom", "k_1", 85, "holy_church"),
                m("精英", "kingdom", "k_1", 40, "kingdom"),
                m("無名", "kingdom", "k_1", 0, "none"));
        var tree = OrgTree.build(orgs, squads, members);
        assertEquals(1, tree.size());
        var node = tree.get(0);
        assertEquals(5, node.memberCount());
        assertEquals(3, node.factionCounts().get("kingdom"));
        assertEquals(1, node.factionCounts().get("holy_church"));
        var tiers = node.squads().get(0).tiers();
        assertEquals(List.of("統帥", "幹部", "精英", "成員", "無階級"),
                tiers.stream().map(OrgTree.RankTier::label).toList());
        assertEquals("統帥", tiers.get(0).members().get(0).name());
        assertEquals("隊長", tiers.get(1).members().get(0).name());
        assertTrue(node.unassigned().isEmpty());
    }

    @Test void unknownOrgAndSquadDoNotVanish() {
        // 舊資料：成員組織不在組織表、小隊 id 對不上 → 補組織節點＋未編隊，不從樹上消失
        var tree = OrgTree.build(List.of(), List.of(),
                List.of(m("孤兒", "ghost_org", "ghost_squad", 30, "none"),
                        m("路人", "", "", 10, "none")));
        assertEquals(1, tree.size());
        assertEquals("ghost_org", tree.get(0).org().id());
        assertEquals(1, tree.get(0).memberCount());
        assertEquals("孤兒", tree.get(0).unassigned().get(0).members().get(0).name());
    }

    @Test void emptySquadKeptAsOrderTarget() {
        var tree = OrgTree.build(
                List.of(new OrgModel.Org("guild", "商會護衛", "", 0)),
                List.of(new OrgModel.Squad("g_1", "guild", "護衛隊", "", "PATROL")),
                List.of());
        assertEquals(1, tree.get(0).squads().size());
        assertEquals(0, tree.get(0).squads().get(0).memberCount());
        assertEquals("PATROL", tree.get(0).squads().get(0).squad().order());
    }

    @Test void lowerRankMustNotAttackSameOrgSuperior() {
        assertFalse(OrgTree.mayAttack("kingdom", 20, "kingdom", 70)); // 士兵打隊長：擋
        assertTrue(OrgTree.mayAttack("kingdom", 70, "kingdom", 20));  // 隊長打士兵：此規則不擋
        assertTrue(OrgTree.mayAttack("kingdom", 20, "kingdom", 20));  // 同階：不擋
        assertTrue(OrgTree.mayAttack("kingdom", 20, "guild", 70));    // 不同組織：不擋
        assertTrue(OrgTree.mayAttack("", 0, "kingdom", 70));          // 無組織：不擋
        assertTrue(OrgTree.mayAttack("kingdom", 20, "", 70));
    }

    @Test void auraOnlySameOrgLowerRank() {
        assertTrue(OrgTree.auraApplies("kingdom", 70, "kingdom", 20));
        assertFalse(OrgTree.auraApplies("kingdom", 70, "kingdom", 70)); // 同階不受惠
        assertFalse(OrgTree.auraApplies("kingdom", 70, "kingdom", 85)); // 高階不受惠
        assertFalse(OrgTree.auraApplies("kingdom", 70, "guild", 20));   // 不同組織
        assertFalse(OrgTree.auraApplies("kingdom", 20, "kingdom", 10)); // 未達光環門檻
        assertFalse(OrgTree.auraApplies("", 85, "", 20));               // 無組織
    }

    @Test void orderTargetsWholeOrgVsSquad() {
        var members = List.of(
                m("甲", "kingdom", "k_1", 70, "kingdom"),
                m("乙", "kingdom", "k_2", 20, "kingdom"),
                m("丙", "kingdom", "", 20, "kingdom"),
                m("丁", "guild", "g_1", 20, "guild"));
        assertEquals(3, OrgTree.orderTargets(members, "kingdom", "").size());   // 全組織含未編隊
        assertEquals(1, OrgTree.orderTargets(members, "kingdom", "k_1").size());
        assertEquals("甲", OrgTree.orderTargets(members, "kingdom", "k_1").get(0).name());
        assertTrue(OrgTree.orderTargets(members, "", "").isEmpty());           // 空組織不誤傷全世界
        assertTrue(OrgTree.validOrder("FOLLOW"));
        assertTrue(OrgTree.validOrder("STAY"));
        assertTrue(OrgTree.validOrder("PATROL"));
        assertFalse(OrgTree.validOrder("ATTACK"));
        assertFalse(OrgTree.validOrder(null));
        assertEquals("召集", OrgTree.orderLabel("FOLLOW"));
        assertEquals("待命", OrgTree.orderLabel("STAY"));
        assertEquals("巡邏", OrgTree.orderLabel("PATROL"));
    }

    @Test void tierBoundariesAlignWithAuraAndLeader() {
        assertEquals("統帥", OrgTree.tierLabel(80));
        assertEquals("幹部", OrgTree.tierLabel(79));
        assertEquals("幹部", OrgTree.tierLabel(60)); // isLeaderRank 門檻
        assertEquals("精英", OrgTree.tierLabel(59));
        assertEquals("成員", OrgTree.tierLabel(1));
        assertEquals("無階級", OrgTree.tierLabel(0));
    }
}
