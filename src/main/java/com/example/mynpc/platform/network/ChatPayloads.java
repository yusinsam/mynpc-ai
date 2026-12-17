package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 1.6.1 對話 GUI 封包：右鍵直接開輸入框，不用手動開聊天欄。 */
public final class ChatPayloads {
    private ChatPayloads() {}

    /** Server → Client：開對話 GUI。 */
    public record Open(String npcUuid, String npcName, boolean canTrade, boolean canHire, boolean canRevive, int hirePrice, String tradeClosedReason) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "open_chat_gui"));
        // 7 欄超過 StreamCodec.composite 上限（6），手寫 codec
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> STREAM_CODEC =
                new StreamCodec<>() {
                    @Override
                    public Open decode(RegistryFriendlyByteBuf buf) {
                        return new Open(buf.readUtf(36), buf.readUtf(64),
                                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(),
                                buf.readVarInt(), buf.readUtf(128));
                    }
                    @Override
                    public void encode(RegistryFriendlyByteBuf buf, Open o) {
                        buf.writeUtf(o.npcUuid, 36);
                        buf.writeUtf(o.npcName, 64);
                        buf.writeBoolean(o.canTrade);
                        buf.writeBoolean(o.canHire);
                        buf.writeBoolean(o.canRevive);
                        buf.writeVarInt(o.hirePrice);
                        buf.writeUtf(o.tradeClosedReason == null ? "" : o.tradeClosedReason, 128);
                    }
                };
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Server → Client：強關對話 GUI（惹毛前搖紅線：不讓玩家卡在視窗裡被打）。 */
    public record Close(String npcUuid) implements CustomPacketPayload {
        public static final Type<Close> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "close_chat_gui"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Close> STREAM_CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(36), Close::npcUuid, Close::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Client → Server：kind=0 送出一句話，kind=1 關閉 GUI，kind=2 開交易介面（商人）。 */
    public record Send(String npcUuid, int kind, String text) implements CustomPacketPayload {
        public static final Type<Send> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "chat_gui_send"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Send> STREAM_CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.stringUtf8(36), Send::npcUuid,
                        ByteBufCodecs.VAR_INT, Send::kind,
                        ByteBufCodecs.stringUtf8(512), Send::text,
                        Send::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Server → Client：NPC 回覆/提示顯示在對話 GUI 內。 */
    public record Reply(String npcUuid, String line) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "chat_gui_reply"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Reply> STREAM_CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.stringUtf8(36), Reply::npcUuid,
                        ByteBufCodecs.stringUtf8(1024), Reply::line,
                        Reply::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
