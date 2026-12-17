package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client → Server：GUI 按下確認時，把名稱、人設、skinId 傳給 Server 生成 NPC。
 * 長度上限在這裡先擋一層（codec），Server 端 NpcSpawner 再驗證一次，
 * 不能只信 Client 傳來的東西。
 */
public record CreateNpcPayload(String name, String persona, int skinId, String extra) implements CustomPacketPayload {
    public static final Type<CreateNpcPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "create_npc"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateNpcPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.stringUtf8(64), CreateNpcPayload::name,
                    ByteBufCodecs.stringUtf8(1024), CreateNpcPayload::persona,
                    ByteBufCodecs.VAR_INT, CreateNpcPayload::skinId,
                    ByteBufCodecs.stringUtf8(8192), CreateNpcPayload::extra,
                    CreateNpcPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
