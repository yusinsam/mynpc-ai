package com.example.mynpc.platform.entity;

import com.example.mynpc.core.ResourceLeases;
import com.example.mynpc.core.ResourceLeases.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Set;
import java.util.UUID;

/**
 * ANCHOR 床位登記，全遊戲只有這一本（底層是 core/ResourceLeases，和門共用同一套規則）。
 * 一床一人；走向床鋪時就登記，起床、換床、死亡、離開都放掉。
 * 登記的人不在了（死亡、卸載、改去別張床）就當場收回，不會讓床卡死。
 */
public final class BedLeases {
    private static final ResourceLeases BOOK = new ResourceLeases();
    /** 保險期限：正常情況起床就會放掉，這裡只防漏網之魚。 */
    private static final long TTL_TICKS = 24000L;

    private BedLeases() {}

    /** 換世界時清空，不把上一個世界的登記帶過去。 */
    public static void clearStaticState() { BOOK.reconcile(Set.of(), 0L, TTL_TICKS); }

    private static String key(ServerLevel level, BlockPos pos) {
        return level.dimension().location() + "@" + pos.asLong();
    }

    /** 登記或續約；回傳登記用的 key，搶輸了回空字串。 */
    static String claim(ServerLevel level, BlockPos pos, CustomNpc npc) {
        String key = key(level, pos);
        return BOOK.claim(Kind.BED, key, npc.getStringUUID(), level.getGameTime(), TTL_TICKS, 0).granted() ? key : "";
    }

    static void release(String key, CustomNpc npc) {
        BOOK.release(Kind.BED, key, npc.getStringUUID(), npc.level().getGameTime(), TTL_TICKS);
    }

    /** 這張床現在是不是別人的：登記者活著，而且正躺著或正走去這張床才算。 */
    static boolean takenByOther(ServerLevel level, BlockPos pos, CustomNpc me) {
        String key = key(level, pos);
        String owner = BOOK.ownerOf(Kind.BED, key).orElse("");
        if (owner.isEmpty() || owner.equals(me.getStringUUID())) return false;
        if (level.getEntity(UUID.fromString(owner)) instanceof CustomNpc npc && npc.isAlive()
                && (npc.isSleeping() || pos.equals(npc.sleepBedTarget()))) return true;
        BOOK.release(Kind.BED, key, owner, level.getGameTime(), TTL_TICKS);
        return false;
    }
}
