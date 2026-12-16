package com.encdata.astronautics.content.blocks.co2_scrubber;

import com.encdata.astronautics.api.atmosphere.AstronauticsAtmosphereApi;
import com.encdata.astronautics.api.atmosphere.CarbonDioxideScrubber;
import com.encdata.astronautics.registry.AstronauticsBlockEntities;
import com.encdata.astronautics.registry.AstronauticsItems;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

public final class CarbonDioxideScrubberBlockEntity extends KineticBlockEntity
        implements CarbonDioxideScrubber, BlockEntitySubLevelActor, Container {
    private static final int FILTER_SLOT = 0;
    private static final String FILTER_TAG = "Filter";
    private static final String FILTER_USE_TAG = "FilterCo2Use";
    private static final float MINIMUM_POWER_SPEED = 1.0F;
    private static final double MAX_CO2_REMOVAL_MOLES_PER_TICK = 0.01 / 20.0;
    private static final double FILTER_MOLES_PER_DAMAGE = 0.005;
    private static final double MAX_INTERACTION_DISTANCE_SQUARED = 64.0;

    private ItemStack filter = ItemStack.EMPTY;
    private double partialFilterUseMoles;

    public CarbonDioxideScrubberBlockEntity(BlockPos pos, BlockState state) {
        super(AstronauticsBlockEntities.CO2_SCRUBBER.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state,
                                  CarbonDioxideScrubberBlockEntity scrubber) {
        scrubber.tick();
        boolean powered = scrubber.isPowered();
        if (state.getValue(CarbonDioxideScrubberBlock.POWERED) != powered) {
            level.setBlock(pos, state.setValue(CarbonDioxideScrubberBlock.POWERED, powered), 3);
        }
        AstronauticsAtmosphereApi.registerAtmosphereUnit(scrubber);
    }

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double timeStep) {
        AstronauticsAtmosphereApi.registerAtmosphereUnit(this, subLevel);
    }

    @Override
    public boolean isPowered() {
        return level != null && !level.isClientSide
                && Math.abs(getSpeed()) >= MINIMUM_POWER_SPEED && !isOverStressed();
    }

    @Override
    public double scrubCarbonDioxide(double requestedMoles) {
        if (!isPowered() || filter.isEmpty() || !filter.is(AstronauticsItems.CO2_FILTER.get())
                || !Double.isFinite(requestedMoles) || requestedMoles <= 0.0) return 0.0;

        int maxDamage = filter.getMaxDamage();
        double remainingMoles = (maxDamage - filter.getDamageValue()) * FILTER_MOLES_PER_DAMAGE
                - partialFilterUseMoles;
        double removed = Math.min(requestedMoles,
                Math.min(MAX_CO2_REMOVAL_MOLES_PER_TICK, remainingMoles));
        if (removed <= 0.0) return 0.0;

        partialFilterUseMoles += removed;
        int damage = (int) Math.floor((partialFilterUseMoles + 1.0e-12) / FILTER_MOLES_PER_DAMAGE);
        if (damage > 0) {
            int remainingDamage = maxDamage - filter.getDamageValue();
            int appliedDamage = Math.min(damage, remainingDamage);
            filter.setDamageValue(filter.getDamageValue() + appliedDamage);
            partialFilterUseMoles = Math.max(0.0,
                    partialFilterUseMoles - appliedDamage * FILTER_MOLES_PER_DAMAGE);
            if (filter.getDamageValue() >= maxDamage) {
                filter = ItemStack.EMPTY;
                partialFilterUseMoles = 0.0;
            }
        }
        setChanged();
        return removed;
    }

    public ItemStack filter() {
        return filter;
    }

    public int filterCondition() {
        if (filter.isEmpty()) return 0;
        double remaining = filter.getMaxDamage() - filter.getDamageValue()
                - partialFilterUseMoles / FILTER_MOLES_PER_DAMAGE;
        return (int) Math.clamp(remaining * 1_000.0 / filter.getMaxDamage(), 0.0, 1_000.0);
    }

    @Override
    public int getContainerSize() {
        return 1;
    }

    @Override
    public boolean isEmpty() {
        return filter.isEmpty();
    }

    @Override
    public ItemStack getItem(int slot) {
        return slot == FILTER_SLOT ? filter : ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        if (slot != FILTER_SLOT) return ItemStack.EMPTY;
        applyPartialFilterWear();
        ItemStack removed = filter.split(amount);
        if (filter.isEmpty()) partialFilterUseMoles = 0.0;
        setChanged();
        return removed;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        if (slot != FILTER_SLOT) return ItemStack.EMPTY;
        applyPartialFilterWear();
        ItemStack removed = filter;
        filter = ItemStack.EMPTY;
        partialFilterUseMoles = 0.0;
        setChanged();
        return removed;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        if (slot != FILTER_SLOT || !stack.isEmpty() && !canPlaceItem(slot, stack)) return;
        filter = stack.copyWithCount(Math.min(1, stack.getCount()));
        partialFilterUseMoles = 0.0;
        setChanged();
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return slot == FILTER_SLOT && filter.isEmpty() && stack.is(AstronauticsItems.CO2_FILTER.get())
                && stack.getDamageValue() < stack.getMaxDamage();
    }

    @Override
    public boolean stillValid(Player player) {
        return level != null && player.distanceToSqr(worldPosition.getCenter())
                <= MAX_INTERACTION_DISTANCE_SQUARED;
    }

    @Override
    public void clearContent() {
        filter = ItemStack.EMPTY;
        partialFilterUseMoles = 0.0;
        setChanged();
    }

    private void applyPartialFilterWear() {
        if (filter.isEmpty() || partialFilterUseMoles <= 0.0) return;
        int damage = (int) Math.ceil(partialFilterUseMoles / FILTER_MOLES_PER_DAMAGE);
        int maxDamage = filter.getMaxDamage();
        filter.setDamageValue(Math.min(maxDamage, filter.getDamageValue() + damage));
        partialFilterUseMoles = 0.0;
        if (filter.getDamageValue() >= maxDamage) filter = ItemStack.EMPTY;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        if (!filter.isEmpty()) tag.put(FILTER_TAG, filter.save(registries));
        if (partialFilterUseMoles > 0.0) tag.putDouble(FILTER_USE_TAG, partialFilterUseMoles);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        filter = tag.contains(FILTER_TAG)
                ? ItemStack.parseOptional(registries, tag.getCompound(FILTER_TAG)) : ItemStack.EMPTY;
        partialFilterUseMoles = Math.clamp(tag.getDouble(FILTER_USE_TAG), 0.0, FILTER_MOLES_PER_DAMAGE);
    }

    @Override
    public float calculateStressApplied() {
        return 4.0F;
    }
}
