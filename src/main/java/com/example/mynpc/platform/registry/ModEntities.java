package com.example.mynpc.platform.registry;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.entity.CustomNpc;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModEntities {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(BuiltInRegistries.ENTITY_TYPE, MyNpcMod.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<CustomNpc>> NPC = ENTITIES.register("npc",
            () -> EntityType.Builder.of(CustomNpc::new, MobCategory.CREATURE)
                    .sized(0.6F, 1.95F)
                    .clientTrackingRange(8)
                    .build("npc"));
}
