package com.example.mynpc.core;

import java.util.ArrayDeque;

/**
 * 指著一格就把整棟房子找出來。先順著「蓋出來的方塊」往外連；連不成一棟（天然石頭蓋的、
 * 跟隔壁黏在一起）就改看指的那一面前方是不是一個封閉房間，是就圈那一間。
 */
public final class BuildingFinder {
    private BuildingFinder() {}

    /** OPEN 走得過去的空間；BUILT 蓋出來的方塊（門窗也算）；NATURAL 地形和樹；UNKNOWN 還沒載入。 */
    public enum Cell { OPEN, BUILT, NATURAL, UNKNOWN }
    public interface World { Cell at(int x, int y, int z); }

    public enum Outcome { HOUSE, ROOM, TOO_BIG, NOT_A_HOUSE }
    /** TOO_BIG／NOT_A_HOUSE 時 box 只有指的那一格。 */
    public record Found(Outcome outcome, ClaimBox box) {
        public boolean ok() { return outcome == Outcome.HOUSE || outcome == Outcome.ROOM; }
    }

    /** front 是指到的那一面外側那格。 */
    public static Found find(World world, int x, int y, int z, int frontX, int frontY, int frontZ) {
        Flood house = new Flood(world, x, y, z, Cell.BUILT);
        boolean whole = house.run(true);
        if (whole && house.sizeX() >= 3 && house.sizeZ() >= 3 && house.sizeY() >= 2) {
            ClaimBox b = house.box(0);
            return new Found(Outcome.HOUSE, ClaimBox.corners(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        }
        Flood room = new Flood(world, frontX, frontY, frontZ, Cell.OPEN);
        if (room.run(false) && room.sizeY() >= 2) {
            ClaimBox b = room.box(1);
            if (!b.tooBig()) return new Found(Outcome.ROOM, b);
        }
        return new Found(whole ? Outcome.NOT_A_HOUSE : Outcome.TOO_BIG, ClaimBox.of(x, y, z, x, y, z));
    }

    /** 從一格往外找同類的格子；範圍一超過認領上限就停，所以最多只看一小塊。 */
    private static final class Flood {
        private static final int RX = PlaceModel.MAX_X + 1, RY = PlaceModel.MAX_Y + 1, RZ = PlaceModel.MAX_Z + 1;
        private static final int WX = RX * 2 + 1, WY = RY * 2 + 1, WZ = RZ * 2 + 1;
        private final World world;
        private final int x0, y0, z0;
        private final Cell want;
        private final java.util.BitSet seen = new java.util.BitSet(WX * WY * WZ);
        private int loX, loY, loZ, hiX, hiY, hiZ;

        Flood(World world, int x, int y, int z, Cell want) {
            this.world = world; this.want = want;
            x0 = x; y0 = y; z0 = z;
        }
        int sizeX() { return hiX - loX + 1; }
        int sizeY() { return hiY - loY + 1; }
        int sizeZ() { return hiZ - loZ + 1; }
        ClaimBox box(int grow) {
            return new ClaimBox(x0 + loX - grow, y0 + loY - grow, z0 + loZ - grow,
                    x0 + hiX + grow, y0 + hiY + grow, z0 + hiZ + grow);
        }

        /** diagonal＝斜著碰到也算連著（樓梯屋頂就是這樣接的）。回 false＝大到超過上限；起點就不對則是一格大小。 */
        boolean run(boolean diagonal) {
            if (world.at(x0, y0, z0) != want) return true;
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            queue.add(new int[]{0, 0, 0});
            seen.set(index(0, 0, 0));
            while (!queue.isEmpty()) {
                int[] c = queue.poll();
                loX = Math.min(loX, c[0]); hiX = Math.max(hiX, c[0]);
                loY = Math.min(loY, c[1]); hiY = Math.max(hiY, c[1]);
                loZ = Math.min(loZ, c[2]); hiZ = Math.max(hiZ, c[2]);
                if (sizeX() > PlaceModel.MAX_X || sizeY() > PlaceModel.MAX_Y || sizeZ() > PlaceModel.MAX_Z) return false;
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    int steps = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                    if (steps == 0 || !diagonal && steps > 1) continue;
                    int x = c[0] + dx, y = c[1] + dy, z = c[2] + dz, i = index(x, y, z);
                    if (seen.get(i)) continue;
                    seen.set(i);
                    if (world.at(x0 + x, y0 + y, z0 + z) == want) queue.add(new int[]{x, y, z});
                }
            }
            return true;
        }
        private static int index(int x, int y, int z) { return ((x + RX) * WY + y + RY) * WZ + z + RZ; }
    }
}
