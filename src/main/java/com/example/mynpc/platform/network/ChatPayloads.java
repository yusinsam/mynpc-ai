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
    public record Open(String npcUuid, String npcName, boolean canTrade, boolean canHire, boolean canRevive, int hirePrice, String tradeClosedReason, boolean hasQuests, boolean questActive, boolean hiredByMe, int hireRemainingMin) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "open_chat_gui"));
        // 7 欄超過 StreamCodec.composite 上限（6），手寫 codec
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> STREAM_CODEC =
                new StreamCodec<>() {
                    @Override
                    public Open decode(RegistryFriendlyByteBuf buf) {
                        return new Open(buf.readUtf(36), buf.readUtf(64),
                                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(),
                                buf.readVarInt(), buf.readUtf(128),
                                buf.readBoolean(), buf.readBoolean(),
                                buf.readBoolean(), buf.readVarInt());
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
                        buf.writeBoolean(o.hasQuests);
                        buf.writeBoolean(o.questActive);
                        buf.writeBoolean(o.hiredByMe);
                        buf.writeVarInt(o.hireRemainingMin);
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

    /** Client → Server：0 說話 1 關閉 2 交易 3 僱傭（不續約） 4 復活 5 贈書 6 任務 7 解僱 8 續約。 */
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
    /** questState：-1 不變 0 無委託 1 可接 2 進行中。hireState：-1 不變 0 未僱傭 ≥1 已僱傭我、剩幾分鐘。 */
    public record Reply(String npcUuid, String line, int questState, int hireState) implements CustomPacketPayload {
        public Reply(String npcUuid, String line) { this(npcUuid, line, -1, -1); }
        public Reply(String npcUuid, String line, int questState) { this(npcUuid, line, questState, -1); }
        public static final Type<Reply> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "chat_gui_reply"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Reply> STREAM_CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.stringUtf8(36), Reply::npcUuid,
                        ByteBufCodecs.stringUtf8(1024), Reply::line,
                        ByteBufCodecs.VAR_INT, Reply::questState,
                        ByteBufCodecs.VAR_INT, Reply::hireState,
                        Reply::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
