package com.example.mynpc.platform.registry;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.item.PlaceWandItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(BuiltInRegistries.ITEM, MyNpcMod.MOD_ID);
    public static final DeferredHolder<Item, PlaceWandItem> PLACE_WAND = ITEMS.register("place_wand",
            () -> new PlaceWandItem(new Item.Properties().stacksTo(1).rarity(net.minecraft.world.item.Rarity.EPIC)));
    public static final DeferredHolder<Item, com.example.mynpc.platform.item.CommandBatonItem> COMMAND_BATON = ITEMS.register("command_baton",
            () -> new com.example.mynpc.platform.item.CommandBatonItem(new Item.Properties().stacksTo(1).rarity(net.minecraft.world.item.Rarity.RARE)));
}
