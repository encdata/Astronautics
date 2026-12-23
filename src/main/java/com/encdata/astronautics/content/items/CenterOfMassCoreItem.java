package com.encdata.astronautics.content.items;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

public final class CenterOfMassCoreItem extends BlockItem {
    public CenterOfMassCoreItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        return super.getName(stack).copy().withStyle(ChatFormatting.GOLD);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.astronautics.center_of_mass_core.description",
                Component.literal("Sable").withStyle(ChatFormatting.GOLD),
                Component.literal("Center of mass").withStyle(ChatFormatting.GOLD),
                Component.literal("powered by redstone").withStyle(ChatFormatting.RED)));
    }
}
