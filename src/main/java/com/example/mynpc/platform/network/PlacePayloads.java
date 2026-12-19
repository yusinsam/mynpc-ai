package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Slice 1 Place/精靈/診斷封包。C2S 一律 OP2 在 Server 重驗。 */
public final class PlacePayloads {
    private PlacePayloads() {}
    /** S2C 開認領介面（帶圈選邊界）。 */
    public record Open(int minX, int minY, int minZ, int maxX, int maxY, int maxZ)
            implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "place_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Open::minX, ByteBufCodecs.VAR_INT, Open::minY,
                ByteBufCodecs.VAR_INT, Open::minZ, ByteBufCodecs.VAR_INT, Open::maxX,
                ByteBufCodecs.VAR_INT, Open::maxY, ByteBufCodecs.VAR_INT, Open::maxZ, Open::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    /** C2S 動作：scan / apply_place / spawn_resident / diagnose，json 帶參數。 */
    public record Action(String action, String json) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "place_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Action> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(24), Action::action,
                ByteBufCodecs.stringUtf8(262144), Action::json, Action::new); // 256KB：apply slots/快照不再 16KB 爆
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    /** S2C 掃描結果/場所建立結果/診斷一行。kind=scan|place|diagnosis|error */
    public record Result(String kind, String json) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "place_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(16), Result::kind,
                ByteBufCodecs.stringUtf8(262144), Result::json, Result::new); // 256KB：bindable 快照成員多也不爆
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
