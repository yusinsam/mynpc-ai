package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client → Server：編輯介面按確認，更新同一隻 NPC（不生成新的）。 */
public record EditNpcPayload(String npcUuid, String name, String persona, int skinId, String extra)
        implements CustomPacketPayload {
    public static final Type<EditNpcPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "edit_npc"));

    public static final StreamCodec<RegistryFriendlyByteBuf, EditNpcPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.stringUtf8(36), EditNpcPayload::npcUuid,
                    ByteBufCodecs.stringUtf8(64), EditNpcPayload::name,
                    ByteBufCodecs.stringUtf8(1024), EditNpcPayload::persona,
                    ByteBufCodecs.VAR_INT, EditNpcPayload::skinId,
                    ByteBufCodecs.stringUtf8(1024), EditNpcPayload::extra,
                    EditNpcPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
