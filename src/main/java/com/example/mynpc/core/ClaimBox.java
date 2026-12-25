package com.example.mynpc.core;

/** 認領魔杖圈的範圍（含頭含尾的方塊座標）。Client 預覽和 Server 判定共用同一份，看到什麼就圈到什麼。 */
public record ClaimBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    /** 兩個角都點在地板上時，高度自動補到這麼多格；不然只會圈到一片地板。 */
    public static final int FLOOR_HEIGHT = 5;

    public static ClaimBox of(int ax, int ay, int az, int bx, int by, int bz) {
        return new ClaimBox(Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz),
                Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz));
    }
    /** 點兩個對角圈出來的範圍；太扁（不到 3 格高）就往上補成一層樓。 */
    public static ClaimBox corners(int ax, int ay, int az, int bx, int by, int bz) {
        ClaimBox b = of(ax, ay, az, bx, by, bz);
        return b.sizeY() >= 3 ? b : new ClaimBox(b.minX, b.minY, b.minZ, b.maxX, b.minY + FLOOR_HEIGHT - 1, b.maxZ);
    }

    public int sizeX() { return maxX - minX + 1; }
    public int sizeY() { return maxY - minY + 1; }
    public int sizeZ() { return maxZ - minZ + 1; }
    public boolean tooBig() {
        return sizeX() > PlaceModel.MAX_X || sizeY() > PlaceModel.MAX_Y || sizeZ() > PlaceModel.MAX_Z;
    }
    public String size() { return "寬" + sizeX() + "×高" + sizeY() + "×深" + sizeZ(); }

    /** grow 是往外多留幾格也算；0 就是剛好在範圍裡。 */
    public boolean contains(int x, int y, int z, int grow) {
        return x >= minX - grow && x <= maxX + grow && y >= minY - grow && y <= maxY + grow
                && z >= minZ - grow && z <= maxZ + grow;
    }
    public boolean overlaps(ClaimBox o) {
        return minX <= o.maxX && maxX >= o.minX && minY <= o.maxY && maxY >= o.minY && minZ <= o.maxZ && maxZ >= o.minZ;
    }

    /** 準星（起點＋方向）對到哪一面：人在外面是先碰到的那面，在裡面是正前方那面；沒對到回 -1。 */
    public int aimedFace(double ex, double ey, double ez, double dx, double dy, double dz) {
        double[] eye = {ey, ez, ex}, dir = {dy, dz, dx};
        double[] lo = {minY, minZ, minX}, hi = {maxY + 1, maxZ + 1, maxX + 1};
        double in = Double.NEGATIVE_INFINITY, out = Double.POSITIVE_INFINITY;
        int inFace = -1, outFace = -1;
        for (int i = 0; i < 3; i++) {
            if (Math.abs(dir[i]) < 1.0E-9D) {
                if (eye[i] < lo[i] || eye[i] > hi[i]) return -1;
                continue;
            }
            boolean up = dir[i] > 0;
            double near = ((up ? lo[i] : hi[i]) - eye[i]) / dir[i], far = ((up ? hi[i] : lo[i]) - eye[i]) / dir[i];
            if (near > in) { in = near; inFace = i * 2 + (up ? 0 : 1); }
            if (far < out) { out = far; outFace = i * 2 + (up ? 1 : 0); }
        }
        return in > out || out < 0 ? -1 : in > 0 ? inFace : outFace;
    }

    /** 把一面往外推（by 正）或往內收（by 負）。face 照 Minecraft 順序：下上北南西東。到上限或剩一格就停。 */
    public ClaimBox push(int face, int by) {
        int room = switch (face) {
            case 0, 1 -> PlaceModel.MAX_Y - sizeY();
            case 2, 3 -> PlaceModel.MAX_Z - sizeZ();
            default -> PlaceModel.MAX_X - sizeX();
        };
        int left = switch (face) { case 0, 1 -> sizeY(); case 2, 3 -> sizeZ(); default -> sizeX(); };
        int n = Math.max(1 - left, Math.min(Math.max(0, room), by));
        return switch (face) {
            case 0 -> new ClaimBox(minX, minY - n, minZ, maxX, maxY, maxZ);
            case 1 -> new ClaimBox(minX, minY, minZ, maxX, maxY + n, maxZ);
            case 2 -> new ClaimBox(minX, minY, minZ - n, maxX, maxY, maxZ);
            case 3 -> new ClaimBox(minX, minY, minZ, maxX, maxY, maxZ + n);
            case 4 -> new ClaimBox(minX - n, minY, minZ, maxX, maxY, maxZ);
            case 5 -> new ClaimBox(minX, minY, minZ, maxX + n, maxY, maxZ);
            default -> this;
        };
    }
}
