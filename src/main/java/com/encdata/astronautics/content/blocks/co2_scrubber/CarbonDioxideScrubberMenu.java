package com.encdata.astronautics.content.blocks.co2_scrubber;

import com.encdata.astronautics.registry.AstronauticsBlocks;
import com.encdata.astronautics.registry.AstronauticsItems;
import com.encdata.astronautics.registry.AstronauticsMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class CarbonDioxideScrubberMenu extends AbstractContainerMenu {
    private static final int FILTER_SLOT = 0;
    private static final int PLAYER_INVENTORY_START = 1;
    private static final int FILTER_CONDITION_CAPACITY = 1_000;

    private final CarbonDioxideScrubberBlockEntity scrubber;
    private final DataSlot filterConditionData;

    public CarbonDioxideScrubberMenu(int id, Inventory inventory, FriendlyByteBuf buffer) {
        this(id, inventory, resolve(inventory, buffer.readBlockPos()));
    }

    public CarbonDioxideScrubberMenu(int id, Inventory inventory, CarbonDioxideScrubberBlockEntity scrubber) {
        super(AstronauticsMenus.CO2_SCRUBBER.get(), id);
        this.scrubber = scrubber;
        addSlot(new Slot(scrubber, FILTER_SLOT, 26, 38) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return stack.is(AstronauticsItems.CO2_FILTER.get());
            }
        });
        filterConditionData = addDataSlot(DataSlot.standalone());
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot(new Slot(inventory, column + row * 9 + 9,
                        8 + column * 18, 94 + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) {
            addSlot(new Slot(inventory, column, 8 + column * 18, 152));
        }
    }

    @Override
    public void broadcastChanges() {
        if (scrubber.getLevel() != null && !scrubber.getLevel().isClientSide) {
            filterConditionData.set(scrubber.filterCondition());
        }
        super.broadcastChanges();
    }

    public int filterCondition() {
        return filterConditionData.get();
    }

    public int filterConditionCapacity() {
        return FILTER_CONDITION_CAPACITY;
    }

    @Override
    public boolean stillValid(Player player) {
        return scrubber.stillValid(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;

        ItemStack source = slot.getItem();
        ItemStack copy = source.copy();
        boolean moved = index == FILTER_SLOT
                ? moveItemStackTo(source, PLAYER_INVENTORY_START, slots.size(), true)
                : source.is(AstronauticsItems.CO2_FILTER.get())
                        && moveItemStackTo(source, FILTER_SLOT, PLAYER_INVENTORY_START, false);
        if (!moved) return ItemStack.EMPTY;

        if (source.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        return copy;
    }

    private static CarbonDioxideScrubberBlockEntity resolve(Inventory inventory, BlockPos pos) {
        if (inventory.player.level().getBlockEntity(pos) instanceof CarbonDioxideScrubberBlockEntity scrubber) {
            return scrubber;
        }
        return new CarbonDioxideScrubberBlockEntity(pos,
                AstronauticsBlocks.CO2_SCRUBBER.get().defaultBlockState());
    }
}
