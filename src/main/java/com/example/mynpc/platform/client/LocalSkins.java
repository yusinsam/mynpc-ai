package com.example.mynpc.platform.client;

import com.example.mynpc.core.LocalSkinPolicy;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 本機皮膚（只在自己的電腦上讀）：config/mynpc/skins/ 裡的 64×64 PNG。
 * 伺服器與其他玩家只會收到檔名；他們沒有同名檔案時看到的是內建外觀。
 * INVARIANT 只讀這個資料夾裡的一般檔案：檔名先過 LocalSkinPolicy，再確認不是捷徑、也沒跑出資料夾。
 */
public final class LocalSkins {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_LISTED = 200;
    private static final Map<String, Skin> CACHE = new HashMap<>();

    /** texture 是 null 時 problem 一定有字。 */
    public record Skin(String name, ResourceLocation texture, String problem) {}

    private LocalSkins() {}

    public static Path folder() { return FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("skins"); }

    /** 資料夾裡所有 PNG（含壞掉的，讓玩家看得到原因）。資料夾不存在會先建好。 */
    public static List<Skin> list() {
        List<Skin> out = new ArrayList<>();
        try {
            Files.createDirectories(folder());
            try (var files = Files.list(folder())) {
                files.map(p -> p.getFileName().toString()).filter(n -> !n.startsWith(".")
                                && n.toLowerCase(java.util.Locale.ROOT).endsWith(".png"))
                        .sorted().limit(MAX_LISTED).forEach(n -> out.add(LocalSkinPolicy.safeName(n).isEmpty()
                                ? new Skin(n, null, "檔名太長或有特殊符號") : get(n)));
            }
        } catch (IOException e) {
            LOGGER.warn("[MyNPC] skins folder unreadable: {}", e.toString());
        }
        return out;
    }

    /** 重新讀檔：玩家換了圖或補了檔案之後按。 */
    public static void reload() {
        for (Skin s : CACHE.values())
            if (s.texture() != null) Minecraft.getInstance().getTextureManager().release(s.texture());
        CACHE.clear();
    }

    public static Skin get(String name) { return CACHE.computeIfAbsent(name, LocalSkins::load); }

    /** 畫 NPC 用：沒選、找不到、壞掉都回 fallback（內建外觀）。 */
    static ResourceLocation textureOr(String name, ResourceLocation fallback) {
        if (name.isEmpty()) return fallback;
        boolean first = !CACHE.containsKey(name);
        Skin s = get(name);
        if (first && s.texture() == null) {
            var mc = Minecraft.getInstance(); // 多人連線時少檔案很正常，只在自己的世界提醒
            if (mc.hasSingleplayerServer() && mc.player != null) mc.player.displayClientMessage(Component.literal(
                    "皮膚「" + name + "」用不了：" + s.problem() + "。先顯示內建外觀；把檔案放回 config/mynpc/skins，"
                            + "再到編輯畫面的「我的皮膚」按重新讀取。"), false);
        }
        return s.texture() == null ? fallback : s.texture();
    }

    private static Skin load(String raw) {
        String name = LocalSkinPolicy.safeName(raw);
        if (name.isEmpty()) return new Skin(raw, null, "檔名不合規定");
        Path dir = folder(), file = dir.resolve(name);
        try {
            if (Files.isSymbolicLink(file)) return new Skin(name, null, "這是捷徑，請放真正的圖檔");
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return new Skin(name, null, "資料夾裡沒有這個檔案");
            if (!file.toRealPath().getParent().equals(dir.toRealPath())) return new Skin(name, null, "檔案不在皮膚資料夾裡");
            if (Files.size(file) > LocalSkinPolicy.MAX_BYTES) return new Skin(name, null, "檔案太大（上限 1 MB）");
            byte[] bytes = Files.readAllBytes(file);
            String problem = LocalSkinPolicy.problem(bytes);
            if (!problem.isEmpty()) return new Skin(name, null, problem);
            NativeImage img = NativeImage.read(new java.io.ByteArrayInputStream(bytes));
            solid(img, 0, 0, 32, 16);
            solid(img, 0, 16, 64, 32);
            solid(img, 16, 48, 48, 64);
            var id = ResourceLocation.fromNamespaceAndPath("mynpc",
                    "local_skin/" + UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)));
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(img));
            return new Skin(name, id, "");
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[MyNPC] local skin unreadable name={} err={}", name, e.toString());
            return new Skin(name, null, "圖片壞掉了，讀不出來");
        }
    }

    /** 身體底層一律不透明（和原版玩家皮膚同樣處理），免得透明底圖讓人看穿。 */
    private static void solid(NativeImage img, int x0, int y0, int x1, int y1) {
        for (int x = x0; x < x1; x++) for (int y = y0; y < y1; y++)
            img.setPixelRGBA(x, y, img.getPixelRGBA(x, y) | 0xFF000000);
    }
}
