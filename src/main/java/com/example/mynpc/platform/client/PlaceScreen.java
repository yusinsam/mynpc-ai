package com.example.mynpc.platform.client;

import com.example.mynpc.core.PlaceModel;
import com.example.mynpc.core.RoleArchetype;
import com.example.mynpc.core.TradeCsvPolicy;
import com.example.mynpc.platform.network.PlacePayloads;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

/** Slice 1 認領建築＋四張積木空白精靈（beta，真人 GUI 未驗）。
 * 流程：掃描勾槽位套用 -> 精靈4步（身分/積木/細項/生成）。空白優先，預設折疊為參考。 */
public class PlaceScreen extends Screen {
    private final int minX, minY, minZ, maxX, maxY, maxZ;
    private int step = 0; // 0認領 1身分 2積木 3細項 4生成
    private String status = "按掃描，看看建築裡有什麼";
    private String placeId = "", placeName = "我的建築";
    private boolean placeHasCounter = false;
    private final List<JsonObject> candidates = new ArrayList<>();
    private final List<Boolean> checked = new ArrayList<>();
    private int scroll = 0;
    private EditBox nameBox, personaBox, tradeCsvBox, currencyBox, priceBox;
    private String tradeCsv = "", currency = RoleArchetype.DEFAULT_CURRENCY, appendPrice = "1";
    private String npcName = "", persona = "";
    private int skinId = 0;
    private final EnumSet<RoleArchetype.Card> cards = EnumSet.of(RoleArchetype.Card.COUNTER,
            RoleArchetype.Card.NIGHT_REST);
    private RoleArchetype.DangerMode danger = RoleArchetype.DangerMode.FLEE;
    private boolean freeAi = true;
    private boolean showPresets = false;

    public PlaceScreen(PlacePayloads.Open o) {
        super(Component.translatable("screen.mynpc.place.title"));
        minX = o.minX(); minY = o.minY(); minZ = o.minZ();
        maxX = o.maxX(); maxY = o.maxY(); maxZ = o.maxZ();
    }
    private int pw() { return Math.min(430, width - 16); }
    private int rowH() { return height >= 340 ? 20 : height >= 240 ? 17 : 14; }
    private int visibleRows() { return Math.max(3, Math.min(10, (height - 182) / (rowH() + 2))); }

    @Override protected void init() {
        clearWidgets();
        int cx = width / 2, x = cx - pw() / 2 + 10, w = pw() - 20, y = 34;
        if (step == 0) {
            nameBox = new EditBox(font, x, y, w - 110, rowH(), Component.literal("場所名字"));
            nameBox.setValue(placeName); nameBox.setMaxLength(32);
            addRenderableWidget(nameBox);
            addRenderableWidget(Button.builder(Component.translatable("screen.mynpc.place.scan"), b -> {
                placeName = nameBox.getValue();
                send("scan", boundsJson());
                status = "掃描中…";
            }).bounds(x + w - 104, y, 104, rowH()).build());
            y += rowH() + 6;
            // 手動槽位：站在想要的位置按，空建築（掃不到家具）也能綁櫃台/崗位
            addRenderableWidget(Button.builder(Component.literal("手動櫃台（我的站位）"),
                    b -> addManualCandidate("COUNTER", "手動櫃台"))
                    .bounds(x, y, w / 2 - 4, rowH()).build());
            addRenderableWidget(Button.builder(Component.literal("手動崗位（我的站位）"),
                    b -> addManualCandidate("POST", "手動崗位"))
                    .bounds(x + w / 2, y, w / 2, rowH()).build());
            y += rowH() + 6;
            int vis = visibleRows();
            for (int i = scroll; i < Math.min(candidates.size(), scroll + vis); i++) {
                final int idx = i;
                JsonObject c = candidates.get(i);
                String label = (checked.get(i) ? "☑ " : "☐ ") + slotLabel(c.get("type").getAsString())
                        + " " + c.get("label").getAsString() + " @"
                        + c.get("x").getAsInt() + "," + c.get("y").getAsInt() + "," + c.get("z").getAsInt();
                addRenderableWidget(Button.builder(Component.literal(label), b -> {
                    checked.set(idx, !checked.get(idx)); init();
                }).bounds(x, y, w, rowH()).build());
                y += rowH() + 2;
            }
            addRenderableWidget(Button.builder(Component.translatable("screen.mynpc.place.apply"), b -> {
                placeName = nameBox.getValue();
                JsonObject o = boundsJson();
                o.addProperty("name", placeName);
                JsonArray slots = new JsonArray();
                for (int i = 0; i < candidates.size(); i++) if (checked.get(i)) slots.add(candidates.get(i));
                // POST 手動：沒勾任何槽位也能認領空建築
                o.add("slots", slots);
                send("apply_place", o);
                status = "認領中…";
            }).bounds(x, height - 52, w - 110, rowH()).build());
            addRenderableWidget(Button.builder(Component.literal("取消"), b -> onClose())
                    .bounds(x + w - 104, height - 52, 104, rowH()).build());
        } else if (step == 1) {
            String[] skeletons = {"空白居民", "空白店主", "空白工匠"};
            for (int i = 0; i < skeletons.length; i++) {
                final int idx = i;
                addRenderableWidget(Button.builder(Component.literal(skeletons[i]), b -> {
                    cards.clear();
                    if (idx == 1) cards.addAll(EnumSet.of(RoleArchetype.Card.COUNTER, RoleArchetype.Card.NIGHT_REST));
                    if (idx == 2) cards.addAll(EnumSet.of(RoleArchetype.Card.WORK_SPOT, RoleArchetype.Card.NIGHT_REST));
                    status = "骨架套好了，名字自己取";
                }).bounds(x + i * (w / 3), y, w / 3 - 4, rowH()).build());
            }
            y += rowH() + 6;
            nameBox = new EditBox(font, x, y, w, rowH(), Component.literal("居民名字"));
            nameBox.setValue(npcName); nameBox.setMaxLength(32); nameBox.setHint(Component.literal("居民名字（必填）"));
            addRenderableWidget(nameBox); y += rowH() + 6;
            personaBox = new EditBox(font, x, y, w, rowH(), Component.literal("一句人設"));
            personaBox.setValue(persona); personaBox.setMaxLength(200);
            personaBox.setHint(Component.literal("一句人設（可空白）"));
            addRenderableWidget(personaBox); y += rowH() + 6;
            addRenderableWidget(Button.builder(Component.literal("外觀 " + (skinId + 1) + "（點我換）"), b -> {
                skinId = (skinId + 1) % 31; saveIdentity(); init();
            }).bounds(x, y, w / 2 - 4, rowH()).build());
            addRenderableWidget(Button.builder(Component.literal(showPresets ? "收起參考範例" : "參考範例套件（折疊）"), b -> {
                showPresets = !showPresets; saveIdentity(); init();
            }).bounds(x + w / 2, y, w / 2, rowH()).build());
            navButtons(x, w, () -> { saveIdentity(); if (npcName.isBlank()) { status = "先取名字"; return false; } return true; });
        } else if (step == 2) {
            for (RoleArchetype.Card c : RoleArchetype.Card.values()) {
                addRenderableWidget(Button.builder(Component.literal(
                        (cards.contains(c) ? "☑ " : "☐ ") + RoleArchetype.cardLabel(c)), b -> {
                    if (!cards.remove(c)) cards.add(c);
                    init();
                }).bounds(x, y, w, rowH()).build());
                y += rowH() + 4;
            }
            if (cards.contains(RoleArchetype.Card.DANGER)) {
                addRenderableWidget(Button.builder(Component.literal(
                        "遇險方式：" + RoleArchetype.dangerLabel(danger) + "（點我換）"), b -> {
                    danger = RoleArchetype.DangerMode.values()[
                            (danger.ordinal() + 1) % RoleArchetype.DangerMode.values().length];
                    init();
                }).bounds(x, y, w, rowH()).build());
                y += rowH() + 4;
            }
            addRenderableWidget(Button.builder(Component.literal(
                    (freeAi ? "☑ " : "☐ ") + "允許自由 AI 對話（沒金鑰用簡易模式）"), b -> {
                freeAi = !freeAi; init();
            }).bounds(x, y, w, rowH()).build());
            navButtons(x, w, () -> true);
        } else if (step == 3) {
            if (cards.contains(RoleArchetype.Card.COUNTER)) {
                if (tradeCsv.isBlank()) tradeCsv = heldItemId() + ":1:1";
                // 多筆交易 CSV：namespace:item:價格:數量，逗號分隔（TradeCsvPolicy 格式）
                tradeCsvBox = new EditBox(font, x, y, w, rowH(), Component.literal("賣什麼（多筆）"));
                tradeCsvBox.setValue(tradeCsv); tradeCsvBox.setMaxLength(512);
                tradeCsvBox.setHint(Component.literal("如 minecraft:bread:1:1,minecraft:cake:3:1"));
                tradeCsvBox.setResponder(s -> tradeCsv = s);
                addRenderableWidget(tradeCsvBox);
                y += rowH() + 6;
                currencyBox = new EditBox(font, x, y, w - 190, rowH(), Component.literal("貨幣"));
                currencyBox.setValue(currency); currencyBox.setMaxLength(80);
                currencyBox.setHint(Component.literal("貨幣，如 minecraft:emerald"));
                currencyBox.setResponder(s -> currency = s);
                addRenderableWidget(currencyBox);
                priceBox = new EditBox(font, x + w - 184, y, 54, rowH(), Component.literal("價格"));
                priceBox.setValue(appendPrice);
                priceBox.setResponder(s -> appendPrice = s);
                addRenderableWidget(priceBox);
                // 手持加入：把手持物品以目前價格 append 進 CSV，不覆蓋既有筆數
                addRenderableWidget(Button.builder(Component.literal("手持加入"), b -> {
                    String held = heldItemIdOrNull();
                    if (held == null) { status = "手上沒拿東西，先拿著要賣的物品"; init(); return; }
                    int price = 1;
                    try { price = Math.max(1, Math.min(64,
                            Integer.parseInt(priceBox.getValue().strip()))); }
                    catch (Exception ignored) { }
                    String entry = held + ":" + price + ":1";
                    String cur = tradeCsvBox.getValue().strip();
                    tradeCsv = cur.isEmpty() ? entry
                            : cur.endsWith(",") ? cur + entry : cur + "," + entry;
                    status = "已加入 " + entry;
                    init();
                }).bounds(x + w - 124, y, 124, rowH()).build());
                y += rowH() + 8;
            }
            if (cards.isEmpty()) status = "沒勾積木也可以生成，就是個普通居民";
            navButtons(x, w, this::validateTrades);
        } else {
            addRenderableWidget(Button.builder(Component.translatable("screen.mynpc.place.spawn"), b -> {
                JsonObject o = new JsonObject();
                o.addProperty("placeId", placeId);
                o.add("archetype", JsonParser.parseString(RoleArchetype.toJson(archetype())));
                send("spawn_resident", o);
                status = "生成中…";
            }).bounds(x, height - 52, w - 110, rowH()).build());
            addRenderableWidget(Button.builder(Component.literal("上一步"), b -> { step--; init(); })
                    .bounds(x + w - 104, height - 52, 104, rowH()).build());
        }
    }
    /** 以玩家目前座標加手動 candidate（manual 標記、預設勾、穩定 id）。
     * 站位不在圈選範圍內直接擋下講明，不讓 server 靜默丟掉。 */
    private void addManualCandidate(String type, String label) {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        int px = mc.player.blockPosition().getX();
        int py = mc.player.blockPosition().getY();
        int pz = mc.player.blockPosition().getZ();
        if (px < minX || px > maxX || py < minY || py > maxY || pz < minZ || pz > maxZ) {
            status = "你的站位不在圈選範圍內，站進建築裡再按";
            init();
            return;
        }
        for (int i = 0; i < candidates.size(); i++) {
            JsonObject c = candidates.get(i);
            if (type.equals(c.get("type").getAsString())
                    && c.get("x").getAsInt() == px && c.get("y").getAsInt() == py
                    && c.get("z").getAsInt() == pz) {
                checked.set(i, true);
                status = "這裡已經有" + label + "了，已幫你勾上";
                init();
                return;
            }
        }
        JsonObject c = new JsonObject();
        c.addProperty("id", PlaceModel.sanitizeId("manual_" + type.toLowerCase(Locale.ROOT)
                + "_" + px + "_" + py + "_" + pz));
        c.addProperty("type", type);
        c.addProperty("x", px); c.addProperty("y", py); c.addProperty("z", pz);
        c.addProperty("label", label);
        c.addProperty("checked", true);
        c.addProperty("manual", true);
        candidates.add(0, c);
        checked.add(0, true);
        scroll = 0;
        status = label + "加好了 @" + px + "," + py + "," + pz + "（重掃不會被洗掉）";
        init();
    }
    private void navButtons(int x, int w, java.util.function.BooleanSupplier ok) {
        if (step > 1) addRenderableWidget(Button.builder(Component.literal("上一步"), b -> { step--; init(); })
                .bounds(x, height - 52, 100, rowH()).build());
        addRenderableWidget(Button.builder(Component.literal("下一步"), b -> {
            if (ok.getAsBoolean()) { step++; init(); } else init();
        }).bounds(x + w - 104, height - 52, 104, rowH()).build());
    }
    private void saveIdentity() {
        if (nameBox != null) npcName = nameBox.getValue().strip();
        if (personaBox != null) persona = personaBox.getValue().strip();
    }
    /** 第 3 步下一步前驗證：CSV 有拒收筆或貨幣格式壞就擋下講明，不靜默吞。 */
    private boolean validateTrades() {
        if (!cards.contains(RoleArchetype.Card.COUNTER)) return true;
        if (RoleArchetype.sanitizeCurrency(currency) == null) {
            status = "貨幣格式不對，如 minecraft:emerald（他牌貨幣也可以）";
            return false;
        }
        var parsed = TradeCsvPolicy.parse(tradeCsv, PlaceScreen::maxStackOf);
        if (!parsed.rejected().isEmpty()) {
            status = "交易表有問題：" + parsed.rejected().get(0);
            return false;
        }
        String cur = RoleArchetype.sanitizeCurrency(currency);
        if (parsed.entries().stream().anyMatch(e -> e.item().equals(cur))) {
            status = "貨幣不能跟販售物一樣，會變套利";
            return false;
        }
        if (parsed.entries().isEmpty()) {
            status = "交易表是空的，至少寫一筆或按手持加入";
            return false;
        }
        if (!parsed.warnings().isEmpty()) status = parsed.warnings().get(0);
        return true;
    }
    private static int maxStackOf(String itemId) {
        var rl = net.minecraft.resources.ResourceLocation.tryParse(itemId);
        if (rl == null || !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl))
            return -1;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.get(rl)
                .getDefaultInstance().getMaxStackSize();
    }
    private String heldItemIdOrNull() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getMainHandItem().isEmpty()) return null;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getKey(mc.player.getMainHandItem().getItem()).toString();
    }
    private String heldItemId() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getMainHandItem().isEmpty()) return "minecraft:bread";
        return net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getKey(mc.player.getMainHandItem().getItem()).toString();
    }
    private RoleArchetype.Archetype archetype() {
        List<RoleArchetype.Trade> trades = new ArrayList<>();
        if (cards.contains(RoleArchetype.Card.COUNTER)) {
            String cur = RoleArchetype.sanitizeCurrency(currency);
            if (cur == null) cur = RoleArchetype.DEFAULT_CURRENCY;
            var parsed = TradeCsvPolicy.parse(tradeCsv, PlaceScreen::maxStackOf);
            for (var e : parsed.entries())
                trades.add(new RoleArchetype.Trade(e.item(), e.price(), e.count(), cur));
            if (trades.isEmpty())
                trades.add(new RoleArchetype.Trade("minecraft:bread", 1, 1, cur));
        }
        String id = PlaceModel.sanitizeId(npcName);
        if (id.isBlank()) id = "resident_" + Math.abs(npcName.hashCode() % 100000);
        return RoleArchetype.sanitize(new RoleArchetype.Archetype(id, npcName, persona, skinId,
                cards, danger, freeAi, trades, ""));
    }
    private JsonObject boundsJson() {
        JsonObject o = new JsonObject();
        o.addProperty("minX", minX); o.addProperty("minY", minY); o.addProperty("minZ", minZ);
        o.addProperty("maxX", maxX); o.addProperty("maxY", maxY); o.addProperty("maxZ", maxZ);
        return o;
    }
    private void send(String action, JsonObject o) {
        PacketDistributor.sendToServer(new PlacePayloads.Action(action, o.toString()));
    }
    private static String slotLabel(String type) {
        return switch (type) {
            case "COUNTER" -> "櫃台"; case "WORK_SPOT" -> "工位";
            case "BED" -> "床"; default -> "崗位";
        };
    }
    public void applyResult(PlacePayloads.Result r) {
        switch (r.kind()) {
            case "scan" -> {
                // 相容新舊格式：新 {candidates:[],skipped:n}，舊純陣列
                JsonElement root = JsonParser.parseString(r.json());
                JsonArray arr;
                int skipped = 0;
                if (root.isJsonObject()) {
                    JsonObject o = root.getAsJsonObject();
                    arr = o.has("candidates") && o.get("candidates").isJsonArray()
                            ? o.getAsJsonArray("candidates") : new JsonArray();
                    if (o.has("skipped")) skipped = o.get("skipped").getAsInt();
                } else {
                    arr = root.getAsJsonArray();
                }
                // 重掃不洗掉手動加的 candidate（server 合併是第二道防線）
                List<JsonObject> manual = new ArrayList<>();
                List<Boolean> manualChecked = new ArrayList<>();
                for (int i = 0; i < candidates.size(); i++)
                    if (candidates.get(i).has("manual")
                            && candidates.get(i).get("manual").getAsBoolean()) {
                        manual.add(candidates.get(i));
                        manualChecked.add(checked.get(i));
                    }
                candidates.clear(); checked.clear(); scroll = 0;
                candidates.addAll(manual); checked.addAll(manualChecked);
                arr.forEach(e -> {
                    JsonObject c = e.getAsJsonObject();
                    boolean dup = candidates.stream().anyMatch(m ->
                            m.get("type").getAsString().equals(c.get("type").getAsString())
                            && m.get("x").getAsInt() == c.get("x").getAsInt()
                            && m.get("y").getAsInt() == c.get("y").getAsInt()
                            && m.get("z").getAsInt() == c.get("z").getAsInt());
                    if (!dup) {
                        candidates.add(c);
                        checked.add(c.has("checked") && c.get("checked").getAsBoolean());
                    }
                });
                String base = candidates.isEmpty() ? "沒掃到家具，也能直接認領空建築"
                        : "掃到 " + candidates.size() + " 個位置，勾好按認領（滾輪捲動）";
                status = skipped > 0
                        ? base + "；有 " + skipped + " 格區塊未載入被略過，靠近一點再掃"
                        : base;
                init();
            }
            case "place" -> {
                JsonObject o = JsonParser.parseString(r.json()).getAsJsonObject();
                placeId = o.get("id").getAsString();
                placeName = o.get("name").getAsString();
                placeHasCounter = false;
                if (o.has("slots")) for (JsonElement e : o.getAsJsonArray("slots"))
                    if ("COUNTER".equals(e.getAsJsonObject().get("type").getAsString())) placeHasCounter = true;
                step = 1; status = "認領好了：" + placeName + "。現在拼第 1 隻居民";
                init();
            }
            case "spawned" -> { status = r.json() + " 住進來了，右鍵跟他說話"; }
            case "error" -> status = r.json();
            default -> { }
        }
    }
    @Override public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (step == 0 && candidates.size() > visibleRows()) {
            scroll = Math.max(0, Math.min(candidates.size() - visibleRows(),
                    scroll + (sy < 0 ? 1 : -1)));
            init();
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }
    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        int cx = width / 2, x = cx - pw() / 2;
        g.fill(x, 8, x + pw(), height - 8, 0xC0000000);
        super.render(g, mouseX, mouseY, pt);
        String title = switch (step) {
            case 0 -> "認領建築"; case 1 -> "精靈 1/4 身分"; case 2 -> "精靈 2/4 勾積木";
            case 3 -> "精靈 3/4 細項"; default -> "精靈 4/4 生成";
        };
        g.drawCenteredString(font, title + "（beta）", cx, 16, 0xFFFFFF);
        g.drawString(font, font.plainSubstrByWidth(status, pw() - 20), x + 10, height - 68, 0xFFD75E);
        if (step >= 2) {
            var arch = archetype();
            if (arch != null) {
                g.drawString(font, font.plainSubstrByWidth(RoleArchetype.summary(arch), pw() - 20),
                        x + 10, height - 82, 0xA0FFA0);
                if (RoleArchetype.needsCounterWarning(arch, placeHasCounter))
                    g.drawString(font, "提醒：這棟建築還沒有櫃台，他沒地方站著賣", x + 10, height - 96, 0xFFFF55);
            }
        }
        if (step == 3 && cards.contains(RoleArchetype.Card.COUNTER)) {
            g.drawString(font, "交易表格式：物品:價格:數量，多筆用逗號分開", x + 10, height - 110, 0xA0A0A0);
            g.drawString(font, "左下是貨幣（預設綠寶石，可改他牌貨幣）；價格欄給手持加入用", x + 10, height - 122, 0xA0A0A0);
        }
        if (step == 1 && showPresets)
            g.drawString(font, "參考：商人/鐵匠/守衛等預設在創建選單，這裡不靠預設", x + 10, height - 82, 0xA0A0A0);
    }
    @Override public boolean isPauseScreen() { return false; }
}
