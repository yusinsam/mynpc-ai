package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** 指揮棒／兵團畫面封包。Client 只送意圖，權限、距離、對象都由 Server 重驗。 */
public final class BatonPayloads {
    private BatonPayloads() {}

    /**
     * C2S：act = state／cycle／select／order／go／attack／pick／form／take。
     * entity 是指到的實體編號，pos 是指到的格子，value 依 act 而定。
     */
    public record Act(String act, int entity, BlockPos pos, String value) implements CustomPacketPayload {
        public static final Type<Act> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "baton_act"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Act> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(16), Act::act, ByteBufCodecs.VAR_INT, Act::entity,
                BlockPos.STREAM_CODEC, Act::pos, ByteBufCodecs.stringUtf8(128), Act::value, Act::new);
        public static Act of(String act, String value) { return new Act(act, 0, BlockPos.ZERO, value); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 一列可以指揮的對象；squadId 空＝整個組織。count／hp 只算目前載入的人。 */
    public record Row(String orgId, String squadId, String label, String order, int count, int hp) {
        static final StreamCodec<RegistryFriendlyByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Row::orgId, ByteBufCodecs.STRING_UTF8, Row::squadId,
                ByteBufCodecs.STRING_UTF8, Row::label, ByteBufCodecs.STRING_UTF8, Row::order,
                ByteBufCodecs.VAR_INT, Row::count, ByteBufCodecs.VAR_INT, Row::hp, Row::new);
    }

    /** S2C：目前選的隊與整份名單。members＝要描邊的人，marks＝剛指定的守點格子（沒有就空）。 */
    public record State(int selected, String formation, String message, List<Row> rows,
                        List<Integer> members, List<BlockPos> marks) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "baton_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, State> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, State::selected, ByteBufCodecs.STRING_UTF8, State::formation,
                ByteBufCodecs.STRING_UTF8, State::message,
                Row.STREAM_CODEC.apply(ByteBufCodecs.collection(ArrayList::new)), State::rows,
                ByteBufCodecs.VAR_INT.<RegistryFriendlyByteBuf>cast().apply(ByteBufCodecs.collection(ArrayList::new)), State::members,
                BlockPos.STREAM_CODEC.<RegistryFriendlyByteBuf>cast().apply(ByteBufCodecs.collection(ArrayList::new)), State::marks,
                State::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
