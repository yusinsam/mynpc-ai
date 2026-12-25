package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server → Client：Shift+右鍵 NPC 時，帶現有名稱/人設/外觀叫 Client 開編輯介面（預填）。
 * 1.16.3 加 professionsJson（Server 職業清單含自訂職業，GUI 不再寫死 9 種）；
 * 欄位 7 個超過 StreamCodec.composite 上限 6，改手寫 codec。 */
public record OpenEditGuiPayload(String npcUuid, String name, String persona, int skinId, String extra,
                                 boolean canUseAi, String professionsJson, String worldsJson, String relationsJson)
        implements CustomPacketPayload {
    public static final Type<OpenEditGuiPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MyNpcMod.MOD_ID, "open_edit_gui"));

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenEditGuiPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public OpenEditGuiPayload decode(RegistryFriendlyByteBuf buf) {
                    return new OpenEditGuiPayload(
                            buf.readUtf(36), buf.readUtf(64), buf.readUtf(1024),
                            buf.readVarInt(), buf.readUtf(8192), buf.readBoolean(),
                            buf.readUtf(8192), buf.readUtf(8192), buf.readUtf(32767));
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, OpenEditGuiPayload p) {
                    buf.writeUtf(p.npcUuid(), 36);
                    buf.writeUtf(p.name(), 64);
                    buf.writeUtf(p.persona(), 1024);
                    buf.writeVarInt(p.skinId());
                    buf.writeUtf(p.extra(), 8192);
                    buf.writeBoolean(p.canUseAi());
                    buf.writeUtf(p.professionsJson() == null ? "[]" : p.professionsJson(), 8192);
                    buf.writeUtf(p.worldsJson(), 8192);
                    buf.writeUtf(p.relationsJson() == null ? "[]" : p.relationsJson(), 32767);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
