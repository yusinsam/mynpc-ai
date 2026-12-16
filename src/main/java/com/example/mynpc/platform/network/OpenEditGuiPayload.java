package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server → Client：Shift+右鍵 NPC 時，帶現有名稱/人設/外觀叫 Client 開編輯介面（預填）。 */
public record OpenEditGuiPayload(String npcUuid, String name, String persona, int skinId, String extra, boolean canUseAi)
        implements CustomPacketPayload {
    public static final Type<OpenEditGuiPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "open_edit_gui"));

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenEditGuiPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.stringUtf8(36), OpenEditGuiPayload::npcUuid,
                    ByteBufCodecs.stringUtf8(64), OpenEditGuiPayload::name,
                    ByteBufCodecs.stringUtf8(1024), OpenEditGuiPayload::persona,
                    ByteBufCodecs.VAR_INT, OpenEditGuiPayload::skinId,
                    ByteBufCodecs.stringUtf8(1024), OpenEditGuiPayload::extra,
                    ByteBufCodecs.BOOL, OpenEditGuiPayload::canUseAi,
                    OpenEditGuiPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
