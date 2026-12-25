package com.example.mynpc.core;

/**
 * 兵團守點的隊形與命令附帶的地點（零 Minecraft import，Server 站位與 Client 預覽共用同一份算式，
 * 畫面上看到的格子就是他們會站的格子）。第 0 格永遠是隊長的位置。
 */
public final class Formation {
    private Formation() {}

    public enum Kind {
        RING("圓陣"), LINE("橫排"), COLUMN("縱隊");
        public final String label;
        Kind(String label) { this.label = label; }
        public static Kind of(String name) {
            for (Kind k : values()) if (k.name().equals(name)) return k;
            return RING;
        }
    }

    /** 相對中心的整數格位移。 */
    public record Slot(int dx, int dz) {}

    private static final int LINE_WIDTH = 9;
    /** 面向 0=南 1=西 2=北 3=東（同 Minecraft 的水平方向編號）。 */
    private static final int[][] FORWARD = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};

    public static int facing(float yaw) {
        return Math.floorMod(Math.round(yaw / 90.0F), 4);
    }

    public static Slot forward(int facing) {
        int[] f = FORWARD[Math.floorMod(facing, 4)];
        return new Slot(f[0], f[1]);
    }

    public static Slot slot(Kind kind, int index, int facing) {
        int i = Math.max(0, index);
        if (kind == Kind.RING) return ring(i);
        int right, back;
        if (kind == Kind.LINE) {
            int col = i % LINE_WIDTH; // 由中間往兩側排，人少也置中
            right = (col % 2 == 0 ? -1 : 1) * ((col + 1) / 2) * 2;
            back = (i / LINE_WIDTH) * 2;
        } else {
            right = i % 2 * 2;
            back = i / 2 * 2;
        }
        Slot f = forward(facing);
        return new Slot(-f.dz() * right - f.dx() * back, f.dx() * right - f.dz() * back);
    }

    private static final int[] SPREAD = {0, 4, 2, 6, 1, 5, 3, 7};

    /** 隊長在中間，外圈半徑 3、6、9…，每圈 8、16、24… 人。 */
    private static Slot ring(int i) {
        if (i == 0) return new Slot(0, 0);
        int ring = 1, first = 1;
        while (i >= first + ring * 8) { first += ring * 8; ring++; }
        int k = i - first; // 先站對面、再補空檔，人少也不會擠在同一邊
        double a = 2 * Math.PI * (SPREAD[k % 8] * ring + k / 8) / (ring * 8);
        return new Slot((int) Math.round(Math.cos(a) * ring * 3), (int) Math.round(Math.sin(a) * ring * 3));
    }

    /** 守點命令的地點；存在小隊的最後命令裡，不在場的隊員回來後也找得到位置。 */
    public record Post(String dim, int x, int y, int z, int facing, Kind kind) {
        public String encode() {
            return dim + ";" + x + ";" + y + ";" + z + ";" + facing + ";" + kind.name();
        }
    }

    /** 壞資料回 empty，呼叫端當成沒有地點。 */
    public static java.util.Optional<Post> parsePost(String s) {
        String[] p = s == null ? new String[0] : s.split(";", -1);
        if (p.length != 6 || p[0].isBlank()) return java.util.Optional.empty();
        for (int i = 1; i <= 4; i++) if (!p[i].matches("-?\\d{1,9}")) return java.util.Optional.empty();
        return java.util.Optional.of(new Post(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                Integer.parseInt(p[3]), Math.floorMod(Integer.parseInt(p[4]), 4), Kind.of(p[5])));
    }
}
