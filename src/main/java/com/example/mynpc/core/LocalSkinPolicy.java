package com.example.mynpc.core;

/**
 * 本機皮膚的檢查規則（純 Java）：檔名能不能用、檔案是不是 64×64 的 PNG。
 * INVARIANT 存檔與封包裡只有「檔名」，不含路徑；要讀檔的一方只准到指定資料夾裡找這個名字。
 */
public final class LocalSkinPolicy {
    public static final int SIZE = 64;
    public static final int MAX_NAME = 64;
    public static final int MAX_BYTES = 1 << 20;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    private LocalSkinPolicy() {}

    /** 合格的檔名原樣回傳；帶路徑、隱藏檔、怪符號、不是 .png 一律回空字串（＝用內建外觀）。 */
    public static String safeName(String raw) {
        if (raw == null || raw.length() > MAX_NAME || !raw.toLowerCase(java.util.Locale.ROOT).endsWith(".png")) return "";
        if (raw.startsWith(".") || raw.length() <= 4 || !raw.equals(raw.strip())) return "";
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isISOControl(c) || "/\\:*?\"<>|§".indexOf(c) >= 0) return "";
        }
        return raw;
    }

    /** 檔案哪裡不對，用玩家看得懂的話說；沒問題回空字串。 */
    public static String problem(byte[] file) {
        if (file == null || file.length == 0) return "檔案是空的";
        if (file.length > MAX_BYTES) return "檔案太大（上限 1 MB）";
        if (file.length < 24) return "不是 PNG 圖片";
        for (int i = 0; i < PNG.length; i++) if (file[i] != PNG[i]) return "不是 PNG 圖片";
        long w = int32(file, 16), h = int32(file, 20);
        return w == SIZE && h == SIZE ? "" : "尺寸是 " + w + "×" + h + "，要 64×64";
    }

    private static long int32(byte[] b, int at) {
        return (b[at] & 0xFFL) << 24 | (b[at + 1] & 0xFFL) << 16 | (b[at + 2] & 0xFFL) << 8 | b[at + 3] & 0xFFL;
    }
}
