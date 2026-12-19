package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 1.7 免指令入口：按鍵 N 開 MyNPC 選單（創建/上帝視角/復活/說明），
 * 復活選單挑選也走這裡。Server 權威驗證，Client 只送意圖。
 */
public final class MenuPayloads {
    private MenuPayloads() {}

    /** C2S：action = create / god / revive_list / revive_pick / help，value = 目標 uuid 或空。 */
    public record Action(String action, String value) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "menu_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Action> STREAM_CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(24), Action::action,
                        ByteBufCodecs.stringUtf8(512), Action::value, Action::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** S2C：開復活選單，json = {priestName, entries:[{uuid,name,profession,deathDay,cause,cost}]} */
    public record ReviveList(String json) implements CustomPacketPayload {
        public static final Type<ReviveList> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "revive_list"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ReviveList> STREAM_CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(8192), ReviveList::json, ReviveList::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
