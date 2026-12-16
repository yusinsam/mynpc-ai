package com.example.mynpc.platform.client;

import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** 1.7a seenTips：新手提示看過就不再跳（client 本地檔案，不進存檔）。 */
public final class SeenTips {
    private static Set<String> seen;

    private SeenTips() {}

    private static Path file() {
        return Minecraft.getInstance().gameDirectory.toPath()
                .resolve("config").resolve("mynpc-seen-tips.txt");
    }

    private static synchronized Set<String> load() {
        if (seen != null) return seen;
        seen = new HashSet<>();
        try {
            if (Files.exists(file())) seen.addAll(Files.readAllLines(file()));
        } catch (Exception ignored) { }
        return seen;
    }

    public static boolean hasSeen(String tip) {
        return load().contains(tip);
    }

    public static void markSeen(String tip) {
        if (!load().add(tip)) return;
        try {
            Files.createDirectories(file().getParent());
            Files.write(file(), seen);
        } catch (Exception ignored) { }
    }
}
