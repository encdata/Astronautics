package com.encdata.astronautics.content.items;

import com.encdata.astronautics.registry.AstronauticsDataComponents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

public final class AstraComputerItem extends BlockItem {
    public AstraComputerItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        return super.getName(stack).copy().withStyle(ChatFormatting.GOLD);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.astronautics.astra_computer.description",
                Component.literal("Astronautics Space Technology and Research Array").withStyle(ChatFormatting.GOLD)));
        int id = stack.getOrDefault(AstronauticsDataComponents.ASTRA_COMPUTER_ID.get(), 0);
        if (id > 0) tooltip.add(Component.translatable("item.astronautics.astra_computer.computer_id", id + "#"));
    }
}
