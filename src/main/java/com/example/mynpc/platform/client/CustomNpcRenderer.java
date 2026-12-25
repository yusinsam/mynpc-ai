package com.example.mynpc.platform.client;

import com.example.mynpc.platform.entity.CustomNpc;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;

/**
 * 1.13a 內建換皮：31 張原創貼圖依 skinId 切換，skinModel classic（4px 臂）/
 * slim（3px 臂）雙模型＋對應盔甲層。
 * 玩家自己的 PNG 見 LocalSkins（只讀本機資料夾，不從網路下載）。
 */
public class CustomNpcRenderer extends HumanoidMobRenderer<CustomNpc, PlayerModel<CustomNpc>> {
    private static final ResourceLocation[] TEXTURES = new ResourceLocation[31];
    static {
        for (int i = 0; i < TEXTURES.length; i++) {
            TEXTURES[i] = ResourceLocation.fromNamespaceAndPath("mynpc", "textures/entity/npc_" + i + ".png");
        }
    }
    private final PlayerModel<CustomNpc> classicModel;
    private final PlayerModel<CustomNpc> slimModel;

    public CustomNpcRenderer(EntityRendererProvider.Context context) {
        super(context, new PoseModel(context.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
        this.classicModel = this.model;
        this.slimModel = new PoseModel(context.bakeLayer(ModelLayers.PLAYER_SLIM), true);
        // 盔甲層各一份：classic 用 PLAYER 盔甲、slim 用 PLAYER_SLIM 盔甲，只渲染符合的那份
        this.addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager()) {
            @Override public void render(PoseStack ps, MultiBufferSource buf, int light, CustomNpc e,
                    float ls, float lsa, float pt, float age, float yaw, float pitch) {
                if (!e.isSlimSkin()) super.render(ps, buf, light, e, ls, lsa, pt, age, yaw, pitch);
            }
        });
        this.addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_SLIM_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_SLIM_OUTER_ARMOR)),
                context.getModelManager()) {
            @Override public void render(PoseStack ps, MultiBufferSource buf, int light, CustomNpc e,
                    float ls, float lsa, float pt, float age, float yaw, float pitch) {
                if (e.isSlimSkin()) super.render(ps, buf, light, e, ls, lsa, pt, age, yaw, pitch);
            }
        });
    }

    @Override
    public void render(CustomNpc entity, float yaw, float partialTicks, PoseStack poseStack,
                       MultiBufferSource buffer, int packedLight) {
        // 每隻依 skinModel 換模型；手持層/盔甲層讀 getModel()，跟著切換不殘留
        this.model = entity.isSlimSkin() ? slimModel : classicModel;
        super.render(entity, yaw, partialTicks, poseStack, buffer, packedLight);
    }

    @Override
    public ResourceLocation getTextureLocation(CustomNpc entity) {
        // 缺圖/越界 fallback 第 0 張，不出紫黑塊
        int id = entity.getSkinId();
        return LocalSkins.textureOr(entity.getLocalSkin(), TEXTURES[id < 0 || id >= TEXTURES.length ? 0 : id]);
    }

    /** Slice2 4組姿態：雙手施法/舉盾/工作擺臂/點頭。 */
    static class PoseModel extends PlayerModel<CustomNpc> {
        PoseModel(net.minecraft.client.model.geom.ModelPart root, boolean slim) { super(root, slim); }
        @Override public void setupAnim(CustomNpc e, float limbSwing, float limbSwingAmount,
                float ageInTicks, float netHeadYaw, float headPitch) {
            super.setupAnim(e, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
            switch (e.getNpcPose()) {
                case 1 -> { rightArm.xRot = -2.4F; leftArm.xRot = -2.4F; rightArm.zRot = -0.3F; leftArm.zRot = 0.3F; }
                case 2 -> { leftArm.xRot = -1.2F; leftArm.yRot = 0.4F; }
                // alpha5.2 招手小幅慢擺：以前 -1.0±0.7 快速大擺，手臂穿櫃台/身體；
                // 現在只抬到胸前小幅晃，外張一點避開身體
                case 3 -> { // 4A: 統一經PoseComposer合成，禁硬覆寫（持武器降級點頭）
                            var item = e.getMainHandItem().getItem();
                            boolean weapon = item instanceof net.minecraft.world.item.SwordItem
                                || item instanceof net.minecraft.world.item.AxeItem
                                || item instanceof net.minecraft.world.item.BowItem
                                || item instanceof net.minecraft.world.item.CrossbowItem
                                || item instanceof net.minecraft.world.item.TridentItem;
                            var pose = com.example.mynpc.core.brain.PoseComposer.wavePose(
                                1.0, ageInTicks * 0.18, weapon);
                            rightArm.xRot = (float) pose.xRot();
                            rightArm.yRot = 0.0F; rightArm.zRot = (float) pose.zRot();
                            head.xRot += (float) pose.headPitch(); }
                case 4 -> { head.xRot += (float)Math.sin(ageInTicks * 0.25F) * 0.18F; }
                default -> { }
            }
            // alpha5.2 穿模根因：super.setupAnim 已把袖子/帽子複製成舊姿勢，
            // 之後改手臂/頭，袖子帽子沒跟上就穿模；改完同步複製一次
            rightSleeve.copyFrom(rightArm);
            leftSleeve.copyFrom(leftArm);
            hat.copyFrom(head);
        }
    }
}
