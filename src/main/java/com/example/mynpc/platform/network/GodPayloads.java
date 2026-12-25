package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 1.6 上帝視角封包：快照 S2C（JSON 字串，硬上限）、請求/操作 C2S。 */
public final class GodPayloads {
    private GodPayloads() {}

    /** Server→Client 快照。seq 防舊快照覆蓋新畫面；json 上限 60000 字。 */
    public record Snapshot(String json) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "god_snapshot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> STREAM_CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(60000), Snapshot::json, Snapshot::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Client→Server 兩段式拉取：kind 0=總覽+法則 1=詳情+關係圖 2=年表。 */
    public record Request(int kind, int page, String selected, String center, String search, int seq)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "god_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> STREAM_CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.VAR_INT, Request::kind,
                        ByteBufCodecs.VAR_INT, Request::page,
                        ByteBufCodecs.stringUtf8(36), Request::selected,
                        ByteBufCodecs.stringUtf8(36), Request::center,
                        ByteBufCodecs.stringUtf8(32), Request::search,
                        ByteBufCodecs.VAR_INT, Request::seq,
                        Request::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Client→Server 操作：teleport/edit/rule/close，value 為法則名或空。 */
    public record Action(String action, String uuid, String value, int seq) implements CustomPacketPayload {
        public static final Type<Action> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "god_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Action> STREAM_CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.stringUtf8(16), Action::action,
                        ByteBufCodecs.stringUtf8(36), Action::uuid,
                        ByteBufCodecs.stringUtf8(96), Action::value,
                        ByteBufCodecs.VAR_INT, Action::seq,
                        Action::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
