package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

/** 1.7 按鍵 N 開 MyNPC 選單（免指令入口，可在設定改鍵）。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientKeys {
    public static final KeyMapping MENU = new KeyMapping(
            "key.mynpc.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, "key.categories.mynpc");

    private ClientKeys() {}

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(MENU);
    }

    @EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
    public static final class Tick {
        private Tick() {}

        @SubscribeEvent
        public static void onClientTick(ClientTickEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            while (MENU.consumeClick()) {
                if (mc.screen == null && mc.player != null) {
                    mc.setScreen(new MenuScreen());
                }
            }
        }
    }
}
