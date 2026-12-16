package com.example.mynpc.platform.client;

import com.example.mynpc.platform.entity.CustomNpc;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

public class CustomNpcRenderer extends HumanoidMobRenderer<CustomNpc, PlayerModel<CustomNpc>> {
    // 內建 20 張原創手繪貼圖（第一彈 6＋第二彈 8＋廢土 6），依 skinId 切換，不做動態 Skin。
    // 換自己的皮膚圖只要覆蓋同名 PNG，程式不用改。
    private static final ResourceLocation[] TEXTURES = {
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_0.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_1.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_2.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_3.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_4.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_5.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_6.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_7.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_8.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_9.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_10.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_11.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_12.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_13.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_14.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_15.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_16.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_17.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_18.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_19.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_20.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_21.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_22.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_23.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_24.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_25.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_26.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_27.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_28.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_29.png"),
            ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_30.png"),
    };

    public CustomNpcRenderer(EntityRendererProvider.Context context) {
        // 1.6.1：PlayerModel(wide) 才會渲染帽子/外套/袖子/褲管 overlay；HumanoidModel 會讓手腳看起來斷掉。
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
        // 裝備渲染：盔甲層（武器/盾走 HumanoidMobRenderer 內建手持層）
        this.addLayer(new net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager()));
    }

    @Override
    public ResourceLocation getTextureLocation(CustomNpc entity) {
        return TEXTURES[Math.max(0, Math.min(TEXTURES.length - 1, entity.getSkinId()))];
    }
}
