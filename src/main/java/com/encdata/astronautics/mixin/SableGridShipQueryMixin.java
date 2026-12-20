package com.encdata.astronautics.mixin;

import com.encdata.astronautics.space.SpaceGrids;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.ryanhcode.sable.ActiveSableCompanion;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.mixinterface.clip_overwrite.LevelPoseProviderExtension;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ActiveSableCompanion.class, remap = false)
public abstract class SableGridShipQueryMixin {
    @ModifyReturnValue(
            method = "getAllIntersecting(Lnet/minecraft/world/level/Level;Ldev/ryanhcode/sable/companion/math/BoundingBox3dc;)Ljava/lang/Iterable;",
            at = @At("RETURN"),
            require = 1
    )
    private Iterable<SubLevel> astronautics$sameGridShips(Iterable<SubLevel> ships,
                                                          @Local(argsOnly = true) Level level) {
        return SpaceGrids.isMainSpace(level) ? SpaceGrids.sameGridShips((ServerLevel) level, ships) : ships;
    }

    @WrapOperation(
            method = {
                    "projectOutOfSubLevel(Lnet/minecraft/world/level/Level;Lorg/joml/Vector3dc;Lorg/joml/Vector3d;)Lorg/joml/Vector3d;",
                    "projectOutOfSubLevel(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/Position;)Lnet/minecraft/world/phys/Vec3;"
            },
            at = @At(value = "INVOKE",
                    target = "Ldev/ryanhcode/sable/mixinterface/clip_overwrite/LevelPoseProviderExtension;sable$getPose(Ldev/ryanhcode/sable/sublevel/SubLevel;)Ldev/ryanhcode/sable/companion/math/Pose3dc;"),
            require = 2
    )
    private Pose3dc astronautics$poseOffRenderThread(LevelPoseProviderExtension extension, SubLevel subLevel,
                                                     Operation<Pose3dc> original) {
        return "Render thread".equals(Thread.currentThread().getName())
                ? original.call(extension, subLevel) : subLevel.logicalPose();
    }
}
