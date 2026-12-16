package com.encdata.astronautics.api.atmosphere;

import com.encdata.astronautics.content.misc.ShipAtmosphereSystem;
import com.encdata.astronautics.content.misc.OxygenStorage;
import com.encdata.astronautics.content.items.SpaceSuitItem;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class AstronauticsAtmosphereApi {
    public static final int SUIT_CAPACITY = OxygenStorage.SUIT_CAPACITY;
    public static final double MOLES_PER_UNIT = OxygenStorage.MOLES_PER_UNIT;
    public static final double BREATHING_MOLES_PER_SECOND = OxygenStorage.BREATHING_MOLES_PER_SECOND;
    public static final double TARGET_OXYGEN_PRESSURE_PA = OxygenStorage.TARGET_OXYGEN_PRESSURE_PA;
    public static final double GAS_CONSTANT = OxygenStorage.GAS_CONSTANT;
    public static final double ROOM_TEMPERATURE_K = OxygenStorage.ROOM_TEMPERATURE_K;
    public static final ResourceLocation OXYGEN =
            ResourceLocation.fromNamespaceAndPath("astronautics", "oxygen");
    public static final ResourceLocation CARBON_DIOXIDE =
            ResourceLocation.fromNamespaceAndPath("astronautics", "carbon_dioxide");

    private AstronauticsAtmosphereApi() {}

    public static void registerOxygenProvider(OxygenProvider provider) {
        registerAtmosphereUnit(provider);
    }

    public static void registerAtmosphereUnit(AtmosphereUnit unit) {
        Objects.requireNonNull(unit, "unit");
        Level level = unit.getLevel();
        if (level == null || level.isClientSide || unit.isRemoved()) return;
        var subLevel = Sable.HELPER.getContaining(level, unit.getBlockPos());
        if (subLevel instanceof ServerSubLevel serverSubLevel) {
            registerAtmosphereUnit(unit, serverSubLevel);
        } else {
            ShipAtmosphereSystem.registerWorld(unit);
        }
    }

    public static void registerOxygenProvider(OxygenProvider provider, ServerSubLevel subLevel) {
        registerAtmosphereUnit(provider, subLevel);
    }

    public static void registerAtmosphereUnit(AtmosphereUnit unit, ServerSubLevel subLevel) {
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(subLevel, "subLevel");
        Level level = unit.getLevel();
        if (level == null || level.isClientSide || unit.isRemoved()) return;
        if (subLevel.getLevel() != level || subLevel.isRemoved()) {
            throw new IllegalArgumentException("unit and sublevel must belong to the same live server level");
        }
        if (Sable.HELPER.getContaining(level, unit.getBlockPos()) != subLevel) {
            throw new IllegalArgumentException("unit must be inside the registered sublevel");
        }
        ShipAtmosphereSystem.register(unit, subLevel);
    }

    public static void unregisterOxygenProvider(OxygenProvider provider) {
        unregisterAtmosphereUnit(provider);
    }

    public static void unregisterAtmosphereUnit(AtmosphereUnit unit) {
        ShipAtmosphereSystem.unregister(Objects.requireNonNull(unit, "unit"));
    }

    public static void requestAtmosphereRescan(OxygenProvider provider) {
        requestAtmosphereRescan((AtmosphereUnit) provider);
    }

    public static void requestAtmosphereRescan(AtmosphereUnit unit) {
        ShipAtmosphereSystem.requestRescan(Objects.requireNonNull(unit, "unit"));
    }

    public static boolean canBreathe(Player player) {
        return ShipAtmosphereSystem.canBreathe(Objects.requireNonNull(player, "player"));
    }

    public static boolean isInPressurizedRoom(LivingEntity entity) {
        return ShipAtmosphereSystem.isInPressurizedRoom(Objects.requireNonNull(entity, "entity"));
    }

    public static Optional<OxygenRoomState> oxygenAt(LivingEntity entity) {
        return ShipAtmosphereSystem.oxygenAt(Objects.requireNonNull(entity, "entity"));
    }

    public static Optional<AtmosphereState> atmosphereAt(LivingEntity entity) {
        return oxygenAt(entity).map(room -> atmosphereState(room,
                ShipAtmosphereSystem.carbonDioxideAt(entity).orElse(GasSpeciesState.ZERO)));
    }

    public static Optional<AtmosphereState> atmosphereAt(Level level, BlockPos position) {
        return ShipAtmosphereSystem.oxygenAt(Objects.requireNonNull(level, "level"),
                        Objects.requireNonNull(position, "position"))
                .map(room -> atmosphereState(room,
                        ShipAtmosphereSystem.carbonDioxideAt(level, position).orElse(GasSpeciesState.ZERO)));
    }

    private static AtmosphereState atmosphereState(OxygenRoomState room, GasSpeciesState carbonDioxide) {
        return new AtmosphereState(room.freeVolumeM3(), OxygenStorage.ROOM_TEMPERATURE_K,
                room.sealed(), room.leaking(), Map.of(
                OXYGEN, new GasSpeciesState(room.oxygenMoles(), room.oxygenPartialPressurePa()),
                CARBON_DIOXIDE, carbonDioxide));
    }

    public static int getStoredOxygen(ItemStack stack) {
        return OxygenStorage.get(Objects.requireNonNull(stack, "stack"));
    }

    public static void setStoredOxygen(ItemStack stack, int amount) {
        OxygenStorage.set(Objects.requireNonNull(stack, "stack"), amount);
    }

    public static int extractOxygen(ItemStack stack, int amount) {
        return OxygenStorage.extract(Objects.requireNonNull(stack, "stack"), amount);
    }

    public static int insertOxygen(ItemStack stack, int amount, int capacity) {
        return OxygenStorage.insert(Objects.requireNonNull(stack, "stack"), amount, capacity);
    }

    public static boolean hasSealedSuit(LivingEntity entity) {
        return SpaceSuitItem.hasSealedSuit(Objects.requireNonNull(entity, "entity"));
    }

    public static boolean consumeSuitOxygen(LivingEntity entity) {
        return SpaceSuitItem.consumeBreathableAir(Objects.requireNonNull(entity, "entity"));
    }
}
