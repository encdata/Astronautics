package com.encdata.astronautics.content.blocks.ship_computation_module;

import java.util.UUID;

import org.joml.Vector3d;

import com.encdata.astronautics.registry.AstronauticsBlockEntities;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class ShipComputationModuleBlockEntity extends BlockEntity implements BlockEntitySubLevelActor {
    private UUID moduleId;
    private ShipComputationModuleMode mode = ShipComputationModuleMode.BOTH;
    private ResourceLocation targetBody;
    private int targetAltitude = 100;
    private boolean hasTargetVelocity;
    private boolean targetVelocityWorld = true;
    private final Vector3d targetVelocity = new Vector3d();
    private boolean hasTargetRotationVelocity;
    private final Vector3d targetRotationVelocity = new Vector3d();

    public ShipComputationModuleBlockEntity(BlockPos pos, BlockState state) {
        super(AstronauticsBlockEntities.SHIP_COMPUTATION_MODULE.get(), pos, state);
    }

    public ShipComputationModuleMode mode() {
        return mode;
    }

    public UUID moduleId() {
        if (moduleId == null) {
            moduleId = UUID.randomUUID();
            setChanged();
        }
        return moduleId;
    }

    public boolean hasTargetVelocity() {
        return hasTargetVelocity;
    }

    public Vector3d targetVelocity() {
        return new Vector3d(targetVelocity);
    }

    public boolean targetVelocityWorld() {
        return targetVelocityWorld;
    }

    public boolean hasTargetRotationVelocity() {
        return hasTargetRotationVelocity;
    }

    public Vector3d targetRotationVelocity() {
        return new Vector3d(targetRotationVelocity);
    }

    public ResourceLocation targetBody() {
        return targetBody;
    }

    public int targetAltitude() {
        return targetAltitude;
    }

    public BlockPos computerPos() {
        return worldPosition;
    }

    public static ShipComputationModuleBlockEntity primaryComputer(SubLevel subLevel) {
        ShipComputationModuleBlockEntity primary = null;
        for (var actor : subLevel.getPlot().getBlockEntityActors()) {
            if (actor instanceof ShipComputationModuleBlockEntity computer
                    && (primary == null || computer.getBlockPos().asLong() < primary.getBlockPos().asLong())) {
                primary = computer;
            }
        }
        return primary;
    }

    public static int computerCount(SubLevel subLevel) {
        int count = 0;
        for (var actor : subLevel.getPlot().getBlockEntityActors()) {
            if (actor instanceof ShipComputationModuleBlockEntity) count++;
        }
        return count;
    }

    public void setMode(ShipComputationModuleMode mode) {
        if (this.mode == mode) return;
        this.mode = mode;
        if (mode == ShipComputationModuleMode.ORBIT && hasTargetVelocity) {
            hasTargetVelocity = false;
            targetVelocity.zero();
        }
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public void setOrbitTarget(ResourceLocation body, int altitude) {
        targetBody = body;
        targetAltitude = Math.clamp(altitude, 10, 30_000);
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public void setTargetVelocity(double x, double y, double z) {
        setTargetVelocity(x, y, z, true);
    }

    public void setTargetLocalVelocity(double x, double y, double z) {
        setTargetVelocity(x, y, z, false);
    }

    private void setTargetVelocity(double x, double y, double z, boolean worldSpace) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("target velocity must be finite");
        }
        targetVelocity.set(x, y, z);
        hasTargetVelocity = true;
        targetVelocityWorld = worldSpace;
        if (mode == ShipComputationModuleMode.ORBIT) mode = ShipComputationModuleMode.BOTH;
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public void setTargetRotationVelocity(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("target rotation velocity must be finite");
        }
        targetRotationVelocity.set(x, y, z);
        hasTargetRotationVelocity = true;
        if (mode == ShipComputationModuleMode.ORBIT) mode = ShipComputationModuleMode.BOTH;
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public void clearTargetVelocity() {
        if (!hasTargetVelocity) return;
        hasTargetVelocity = false;
        targetVelocityWorld = true;
        targetVelocity.zero();
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public void clearTargetRotationVelocity() {
        if (!hasTargetRotationVelocity) return;
        hasTargetRotationVelocity = false;
        targetRotationVelocity.zero();
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public boolean stillValid(Player player) {
        return level != null && level.getBlockEntity(worldPosition) == this
                && player.distanceToSqr(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5,
                worldPosition.getZ() + 0.5) <= 64.0;
    }

    @Override
    public void sable$physicsTick(ServerSubLevel subLevel, RigidBodyHandle handle, double timeStep) {}

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (moduleId != null) tag.putUUID("ModuleId", moduleId);
        tag.putInt("Mode", mode.ordinal());
        if (targetBody != null) tag.putString("TargetBody", targetBody.toString());
        tag.putInt("TargetAltitude", targetAltitude);
        tag.putBoolean("HasTargetVelocity", hasTargetVelocity);
        tag.putBoolean("TargetVelocityWorld", targetVelocityWorld);
        tag.putDouble("TargetVelocityX", targetVelocity.x);
        tag.putDouble("TargetVelocityY", targetVelocity.y);
        tag.putDouble("TargetVelocityZ", targetVelocity.z);
        tag.putBoolean("HasTargetRotationVelocity", hasTargetRotationVelocity);
        tag.putDouble("TargetRotationVelocityX", targetRotationVelocity.x);
        tag.putDouble("TargetRotationVelocityY", targetRotationVelocity.y);
        tag.putDouble("TargetRotationVelocityZ", targetRotationVelocity.z);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.hasUUID("ModuleId")) moduleId = tag.getUUID("ModuleId");
        mode = ShipComputationModuleMode.byId(tag.getInt("Mode"));
        targetBody = ResourceLocation.tryParse(tag.getString("TargetBody"));
        targetAltitude = Math.clamp(tag.contains("TargetAltitude") ? tag.getInt("TargetAltitude") : 100,
                10, 30_000);
        double velocityX = tag.getDouble("TargetVelocityX");
        double velocityY = tag.getDouble("TargetVelocityY");
        double velocityZ = tag.getDouble("TargetVelocityZ");
        hasTargetVelocity = tag.getBoolean("HasTargetVelocity")
                && Double.isFinite(velocityX) && Double.isFinite(velocityY) && Double.isFinite(velocityZ);
        targetVelocityWorld = !tag.contains("TargetVelocityWorld") || tag.getBoolean("TargetVelocityWorld");
        targetVelocity.set(hasTargetVelocity ? velocityX : 0.0,
                hasTargetVelocity ? velocityY : 0.0, hasTargetVelocity ? velocityZ : 0.0);
        double rotationVelocityX = tag.getDouble("TargetRotationVelocityX");
        double rotationVelocityY = tag.getDouble("TargetRotationVelocityY");
        double rotationVelocityZ = tag.getDouble("TargetRotationVelocityZ");
        hasTargetRotationVelocity = tag.getBoolean("HasTargetRotationVelocity")
                && Double.isFinite(rotationVelocityX) && Double.isFinite(rotationVelocityY)
                && Double.isFinite(rotationVelocityZ);
        targetRotationVelocity.set(hasTargetRotationVelocity ? rotationVelocityX : 0.0,
                hasTargetRotationVelocity ? rotationVelocityY : 0.0,
                hasTargetRotationVelocity ? rotationVelocityZ : 0.0);
    }
}
