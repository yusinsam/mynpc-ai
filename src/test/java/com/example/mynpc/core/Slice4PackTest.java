package com.example.mynpc.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Slice4 賽博試金石 L1：包 JSON 可解析、id 齊、台詞覆寫解析與壞檔 fallback。 */
class Slice4PackTest {

    private static String resource(String path) throws Exception {
        try (InputStream in = Slice4PackTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "jar 內找不到 " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json(String path) throws Exception {
        return JsonParser.parseString(resource(path)).getAsJsonObject();
    }

    @Test
    void packManifestCompleteAndUnique() {
        ContentPack.Pack pack = ContentPack.pack("cyberpunk");
        assertNotNull(pack);
        assertNull(ContentPack.pack("nope"));
        assertNull(ContentPack.pack(null));
        Set<String> paths = new HashSet<>();
        Set<String> subdirs = Set.of("worlds", "professions", "npcs", "archetypes", "encounters");
        for (ContentPack.Entry e : pack.entries()) {
            assertTrue(paths.add(e.configPath()), "安裝路徑重複 " + e.configPath());
            assertTrue(subdirs.contains(e.configSubdir()), e.configPath());
            assertTrue(e.resourcePath().startsWith("/mynpc-presets/cyberpunk/"), e.resourcePath());
            assertTrue(e.fileName().endsWith(".json"), e.fileName());
        }
        assertEquals(10, pack.entries().size());
    }

    @Test
    void allBundledJsonParses() throws Exception {
        for (ContentPack.Entry e : ContentPack.CYBERPUNK.entries()) {
            JsonObject root = json(e.resourcePath());
            assertTrue(root.has("id"), e.resourcePath() + " 缺 id");
            assertFalse(root.get("id").getAsString().isBlank(), e.resourcePath());
        }
    }

    @Test
    void worldAndTemplates() throws Exception {
        WorldData world = WorldData.fromJson(
                resource("/mynpc-presets/cyberpunk/worlds/cyber_neon.json"));
        assertEquals("cyber_neon", world.id);
        assertFalse(world.worldPrompt.isBlank());

        String[][] templates = {
                {"cyber_clerk", "cyber_vendor"},
                {"cyber_captain", "cyber_security"},
                {"cyber_street_hacker", "cyber_hacker"}};
        for (String[] t : templates) {
            String text = resource("/mynpc-presets/cyberpunk/npcs/" + t[0] + ".json");
            NpcData npc = NpcData.fromJson(text);
            assertEquals(t[0], npc.id);
            assertFalse(npc.name.isBlank(), t[0]);
            assertEquals("cyber_neon", npc.worldId, t[0] + " 世界觀要指向 cyber_neon");
            assertFalse(npc.personaPrompt.isBlank(), t[0]);
            assertEquals(t[1], JsonParser.parseString(text).getAsJsonObject()
                    .get("professionId").getAsString(), t[0]);
        }
    }

    @Test
    void professionsValid() throws Exception {
        Set<String> behaviors = Set.of("STAY", "PATROL", "WANDER", "HOME", "SCHEDULE");
        String[][] expected = {
                {"cyber_vendor", "false"}, {"cyber_security", "true"}, {"cyber_hacker", "false"}};
        for (String[] e : expected) {
            JsonObject root = json("/mynpc-presets/cyberpunk/professions/" + e[0] + ".json");
            assertEquals(e[0], root.get("id").getAsString());
            int v = root.get("formatVersion").getAsInt();
            assertTrue(v >= 1 && v <= 3, e[0] + " formatVersion 要在 PresetStore 接受範圍");
            assertTrue(behaviors.contains(root.get("defaultBehavior").getAsString()), e[0]);
            assertEquals(Boolean.parseBoolean(e[1]), root.get("canFight").getAsBoolean(),
                    e[0] + " canFight");
            assertFalse(root.get("name").getAsString().isBlank(), e[0]);
        }
        // 櫃台交易：綠寶石（信用點）換紅石晶片/螢光石燈管
        JsonObject vendor = json("/mynpc-presets/cyberpunk/professions/cyber_vendor.json");
        assertTrue(vendor.get("canTrade").getAsBoolean());
        String vendorTrades = vendor.getAsJsonArray("trades").toString();
        assertTrue(vendorTrades.contains("minecraft:redstone"));
        assertTrue(vendorTrades.contains("minecraft:glowstone"));
        assertTrue(vendorTrades.contains("minecraft:emerald"));
        // 保全可僱傭：hire 價格綠寶石、戰鬥合約
        JsonObject security = json("/mynpc-presets/cyberpunk/professions/cyber_security.json");
        assertTrue(security.get("canHire").getAsBoolean());
        JsonObject hire = security.getAsJsonObject("hire");
        assertEquals("minecraft:emerald",
                hire.getAsJsonObject("price").get("item").getAsString());
        assertTrue(hire.get("combat").getAsBoolean());
        int minutes = hire.get("durationMinutes").getAsInt();
        assertTrue(minutes >= 1 && minutes <= 480);
    }

    @Test
    void archetypesParse() throws Exception {
        var clerk = RoleArchetype.fromJson(
                resource("/mynpc-presets/cyberpunk/archetypes/cyber_counter_clerk.json"));
        assertNotNull(clerk);
        assertEquals("cyber_counter_clerk", clerk.id());
        assertTrue(clerk.cards().contains(RoleArchetype.Card.COUNTER));
        assertFalse(clerk.trades().isEmpty());
        var guard = RoleArchetype.fromJson(
                resource("/mynpc-presets/cyberpunk/archetypes/cyber_security_guard.json"));
        assertNotNull(guard);
        assertEquals("cyber_security_guard", guard.id());
        assertEquals(RoleArchetype.DangerMode.HOLD, guard.dangerMode());
    }

    @Test
    void encounterOverrideParses() throws Exception {
        EncounterLines lines = EncounterLines.parse(
                resource("/mynpc-presets/cyberpunk/encounters/cyberpunk.json"));
        assertTrue(lines.isOverride());
        assertEquals("cyberpunk", lines.packId());
        for (EncounterPolicy.Skeleton s : EncounterPolicy.Skeleton.values()) {
            assertFalse(lines.opening(s).isBlank(), s.name());
            assertNotEquals(EncounterLines.DEFAULT.opening(s), lines.opening(s),
                    s + " 開場白要被賽博台詞覆寫");
        }
        assertEquals("幫派打手甲", lines.name(EncounterPolicy.Skeleton.AMBUSH_RESCUE, "robber", 0));
        assertEquals("幫派打手乙", lines.name(EncounterPolicy.Skeleton.AMBUSH_RESCUE, "robber", 1));
        assertEquals("街頭幫派", lines.profession(EncounterPolicy.Skeleton.AMBUSH_RESCUE, "robber"));
        assertTrue(lines.option("pay", "預設").contains("信用點"));
        assertTrue(lines.line("ambush_pay_done", "預設").contains("信用點"));
        assertEquals("預設", lines.line("no_such_key", "預設"));
        assertEquals("預設", lines.option("no_such_key", "預設"));
    }

    @Test
    void encounterBadFileFallsBackToDefault() {
        for (String bad : new String[]{null, "", "  ", "not json{{{", "[1,2,3]", "42"}) {
            EncounterLines lines = EncounterLines.parse(bad);
            assertFalse(lines.isOverride(), String.valueOf(bad));
            assertEquals(EncounterLines.DEFAULT.opening(EncounterPolicy.Skeleton.DISPUTE),
                    lines.opening(EncounterPolicy.Skeleton.DISPUTE));
            assertEquals("攤販阿福", lines.name(EncounterPolicy.Skeleton.DISPUTE, "vendor", 0));
        }
        // 部分覆寫＋壞槽位：好的照用，壞的逐項 fallback
        EncounterLines partial = EncounterLines.parse(
                "{\"id\":\"x\",\"skeletons\":{\"dispute\":{\"opening\":\"賽博吵架！\","
                        + "\"names\":{\"vendor\":[]}}},\"lines\":{\"k\":123,\"ok\":\"好\"}}");
        assertEquals("賽博吵架！", partial.opening(EncounterPolicy.Skeleton.DISPUTE));
        assertEquals(EncounterLines.DEFAULT.opening(EncounterPolicy.Skeleton.AMBUSH_RESCUE),
                partial.opening(EncounterPolicy.Skeleton.AMBUSH_RESCUE));
        assertEquals("攤販阿福", partial.name(EncounterPolicy.Skeleton.DISPUTE, "vendor", 0));
        assertEquals("好", partial.line("ok", "預設"));
    }
}
