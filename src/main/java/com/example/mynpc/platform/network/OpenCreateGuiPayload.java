package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server → Client：叫 Client 打開創建 NPC 的 GUI（/mynpc create 觸發）。
 * 帶職業清單與可設關係的 NPC 名單（RelationService.choicesJson）。
 */
public record OpenCreateGuiPayload(boolean canUseAi, String professionsJson, String worldsJson, String relationsJson)
        implements CustomPacketPayload {
    public static final Type<OpenCreateGuiPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "open_create_gui"));

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenCreateGuiPayload> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.BOOL, OpenCreateGuiPayload::canUseAi,
                    ByteBufCodecs.stringUtf8(8192), OpenCreateGuiPayload::professionsJson,
                    ByteBufCodecs.stringUtf8(8192), OpenCreateGuiPayload::worldsJson,
                    ByteBufCodecs.stringUtf8(32767), OpenCreateGuiPayload::relationsJson,
                    OpenCreateGuiPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
