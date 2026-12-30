package com.encdata.astronautics.content.blocks.astra_computer;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import com.encdata.astronautics.api.astra.AstraScriptExecutionContext;
import com.encdata.astronautics.api.astra.AstraScriptModule;
import com.encdata.astronautics.api.astra.AstraScriptModuleBuilder;
import com.encdata.astronautics.api.astra.AstraScriptType;
import com.encdata.astronautics.api.astra.AstraScriptValues;
import com.encdata.astronautics.content.blocks.ship_computation_module.ShipComputationModuleBlockEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.joml.Vector3d;

public final class ShipModuleScriptModule implements AstraScriptModule {
    @Override
    public void register(AstraScriptModuleBuilder builder) {
        builder.registerFunction("SetVelocity", "SetVelocity(x: number, y: number, z: number) -> boolean",
                this::setVelocity, AstraScriptType.BOOLEAN);
        builder.registerFunction("SetWorldVelocity",
                "SetWorldVelocity(x: number, y: number, z: number) -> boolean", this::setWorldVelocity,
                AstraScriptType.BOOLEAN);
        builder.registerFunction("GetVelocity", "GetVelocity() -> number, number, number", this::getVelocity,
                AstraScriptType.NUMBER, AstraScriptType.NUMBER, AstraScriptType.NUMBER);
        builder.registerFunction("GetTargetVelocity", "GetTargetVelocity() -> number, number, number",
                this::getTargetVelocity, AstraScriptType.NUMBER, AstraScriptType.NUMBER, AstraScriptType.NUMBER);
        builder.registerFunction("HasVelocityTarget", "HasVelocityTarget() -> boolean", this::hasVelocityTarget,
                AstraScriptType.BOOLEAN);
        builder.registerFunction("ClearVelocity", "ClearVelocity() -> boolean", this::clearVelocity,
                AstraScriptType.BOOLEAN);
        builder.registerFunction("SetRotationVelocity",
                "SetRotationVelocity(x: number, y: number, z: number) -> boolean", this::setRotationVelocity,
                AstraScriptType.BOOLEAN);
        builder.registerFunction("GetRotationVelocity",
                "GetRotationVelocity() -> number, number, number", this::getRotationVelocity,
                AstraScriptType.NUMBER, AstraScriptType.NUMBER, AstraScriptType.NUMBER);
        builder.registerFunction("GetTargetRotationVelocity",
                "GetTargetRotationVelocity() -> number, number, number",
                this::getTargetRotationVelocity, AstraScriptType.NUMBER, AstraScriptType.NUMBER,
                AstraScriptType.NUMBER);
        builder.registerFunction("HasRotationVelocityTarget", "HasRotationVelocityTarget() -> boolean",
                this::hasRotationVelocityTarget, AstraScriptType.BOOLEAN);
        builder.registerFunction("ClearRotationVelocity", "ClearRotationVelocity() -> boolean",
                this::clearRotationVelocity, AstraScriptType.BOOLEAN);
    }

    private Object setVelocity(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        double x = context.numberArgument(arguments, 0, "ShipModule:SetVelocity expects x y z");
        double y = context.numberArgument(arguments, 1, "ShipModule:SetVelocity expects x y z");
        double z = context.numberArgument(arguments, 2, "ShipModule:SetVelocity expects x y z");
        resolve(context).module().setTargetLocalVelocity(x, y, z);
        return true;
    }

    private Object setWorldVelocity(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        double x = context.numberArgument(arguments, 0, "ShipModule:SetWorldVelocity expects x y z");
        double y = context.numberArgument(arguments, 1, "ShipModule:SetWorldVelocity expects x y z");
        double z = context.numberArgument(arguments, 2, "ShipModule:SetWorldVelocity expects x y z");
        resolve(context).module().setTargetVelocity(x, y, z);
        return true;
    }

    private Object clearVelocity(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        resolve(context).module().clearTargetVelocity();
        return true;
    }

    private Object getVelocity(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        ResolvedModule resolved = resolve(context);
        RigidBodyHandle handle = RigidBodyHandle.of(resolved.ship());
        if (!handle.isValid()) throw new IOException("ship physics body is not available");
        Vector3d velocity = resolved.ship().logicalPose().orientation()
                .transformInverse(handle.getLinearVelocity(new Vector3d()));
        return AstraScriptValues.of(velocity.x, velocity.y, velocity.z);
    }

    private Object getTargetVelocity(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        ResolvedModule resolved = resolve(context);
        if (!resolved.module().hasTargetVelocity()) return AstraScriptValues.of(0.0, 0.0, 0.0);
        Vector3d velocity = resolved.module().targetVelocity();
        if (resolved.module().targetVelocityWorld()) {
            resolved.ship().logicalPose().orientation().transformInverse(velocity, velocity);
        }
        return AstraScriptValues.of(velocity.x, velocity.y, velocity.z);
    }

    private Object hasVelocityTarget(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        return resolve(context).module().hasTargetVelocity();
    }

    private Object getRotationVelocity(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        ResolvedModule resolved = resolve(context);
        RigidBodyHandle handle = RigidBodyHandle.of(resolved.ship());
        if (!handle.isValid()) throw new IOException("ship physics body is not available");
        Vector3d velocity = resolved.ship().logicalPose().orientation()
                .transformInverse(handle.getAngularVelocity(new Vector3d()));
        return AstraScriptValues.of(velocity.x, velocity.y, velocity.z);
    }

    private Object getTargetRotationVelocity(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        Vector3d velocity = resolve(context).module().targetRotationVelocity();
        return AstraScriptValues.of(velocity.x, velocity.y, velocity.z);
    }

    private Object hasRotationVelocityTarget(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        return resolve(context).module().hasTargetRotationVelocity();
    }

    private Object setRotationVelocity(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        double x = context.numberArgument(arguments, 0, "ShipModule:SetRotationVelocity expects x y z");
        double y = context.numberArgument(arguments, 1, "ShipModule:SetRotationVelocity expects x y z");
        double z = context.numberArgument(arguments, 2, "ShipModule:SetRotationVelocity expects x y z");
        resolve(context).module().setTargetRotationVelocity(x, y, z);
        return true;
    }

    private Object clearRotationVelocity(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        resolve(context).module().clearTargetRotationVelocity();
        return true;
    }

    private ResolvedModule resolve(AstraScriptExecutionContext context) throws IOException {
        ServerLevel level = context.computer().level();
        BlockPos computerPosition = context.computer().computerPosition();
        if (!level.hasChunkAt(computerPosition)
                || !(level.getBlockEntity(computerPosition) instanceof AstraComputerBlockEntity computer)
                || computer.computerId() != context.computer().computerId()) {
            throw new IOException("A.S.T.R.A. computer is not loaded");
        }

        if (!(Sable.HELPER.getContaining(level, computerPosition) instanceof ServerSubLevel ship)) {
            throw new IOException("ShipModule requires an A.S.T.R.A. computer on a ship");
        }

        UUID moduleId = computer.shipModuleId();
        if (moduleId == null) {
            ShipComputationModuleBlockEntity primary = ShipComputationModuleBlockEntity.primaryComputer(ship);
            if (primary == null) throw new IOException("ship has no Ship Computation Module");
            computer.attachShipModule(primary.moduleId());
            return new ResolvedModule(ship, primary);
        }

        for (var actor : ship.getPlot().getBlockEntityActors()) {
            if (actor instanceof ShipComputationModuleBlockEntity module && moduleId.equals(module.moduleId())) {
                return new ResolvedModule(ship, module);
            }
        }
        throw new IOException("attached Ship Computation Module is not on this ship");
    }

    private record ResolvedModule(ServerSubLevel ship, ShipComputationModuleBlockEntity module) {}
}
