package com.example.mynpc.platform.client;

import com.example.mynpc.core.PlaceModel;
import com.example.mynpc.core.RoleArchetype;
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
    private EditBox nameBox, personaBox, tradeItemBox, priceBox;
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
    private int visibleRows() { return Math.max(3, Math.min(10, (height - 150) / (rowH() + 2))); }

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
                tradeItemBox = new EditBox(font, x, y, w - 120, rowH(), Component.literal("賣什麼"));
                tradeItemBox.setValue(heldItemId()); tradeItemBox.setMaxLength(80);
                tradeItemBox.setHint(Component.literal("物品編號，如 minecraft:bread"));
                addRenderableWidget(tradeItemBox);
                priceBox = new EditBox(font, x + w - 114, y, 54, rowH(), Component.literal("價格"));
                priceBox.setValue("1"); addRenderableWidget(priceBox);
                addRenderableWidget(Button.builder(Component.literal("手持"), b -> {
                    tradeItemBox.setValue(heldItemId());
                }).bounds(x + w - 56, y, 56, rowH()).build());
                y += rowH() + 8;
            }
            if (cards.isEmpty()) status = "沒勾積木也可以生成，就是個普通居民";
            navButtons(x, w, () -> true);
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
    private String heldItemId() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getMainHandItem().isEmpty()) return "minecraft:bread";
        return net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getKey(mc.player.getMainHandItem().getItem()).toString();
    }
    private RoleArchetype.Archetype archetype() {
        List<RoleArchetype.Trade> trades = new ArrayList<>();
        if (cards.contains(RoleArchetype.Card.COUNTER)) {
            String item = tradeItemBox != null && !tradeItemBox.getValue().isBlank()
                    ? tradeItemBox.getValue().strip() : "minecraft:bread";
            int price = 1;
            try { price = Integer.parseInt(priceBox.getValue().strip()); } catch (Exception ignored) {}
            trades.add(new RoleArchetype.Trade(item, price, 1));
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
                candidates.clear(); checked.clear(); scroll = 0;
                JsonParser.parseString(r.json()).getAsJsonArray().forEach(e -> {
                    JsonObject c = e.getAsJsonObject();
                    candidates.add(c);
                    checked.add(c.has("checked") && c.get("checked").getAsBoolean());
                });
                status = candidates.isEmpty() ? "沒掃到家具，也能直接認領空建築"
                        : "掃到 " + candidates.size() + " 個位置，勾好按認領（滾輪捲動）";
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
        if (step == 1 && showPresets)
            g.drawString(font, "參考：商人/鐵匠/守衛等預設在創建選單，這裡不靠預設", x + 10, height - 82, 0xA0A0A0);
    }
    @Override public boolean isPauseScreen() { return false; }
}
