package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 1.7 AI 幫我完善：Client 送草稿 JSON，Server 呼叫 AI（金鑰不下放），結果回填。 */
public final class PersonaPayloads {
    private PersonaPayloads() {}

    /** C2S：draftJson = {name,profession,persona,secretTopic,traits,patience} */
    public record Request(String draftJson) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "persona_refine_req"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> STREAM_CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(2048), Request::draftJson, Request::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** S2C：ok=false 時 resultJson 放 {"error":"白話原因"}。 */
    public record Result(String resultJson, boolean ok) implements CustomPacketPayload {
        public static final Type<Result> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "persona_refine_res"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> STREAM_CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(4096), Result::resultJson,
                        ByteBufCodecs.BOOL, Result::ok, Result::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
