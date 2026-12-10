package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.content.items.HeatShieldGlueItem;
import dev.ryanhcode.sable.Sable;
import dev.simulated_team.simulated.index.SimSpecialTextures;
import dev.simulated_team.simulated.util.SimColors;
import net.createmod.catnip.outliner.Outliner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.List;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT)
public final class HeatShieldGlueClient {
    private static final int ACTIVE = 0xFFD9B3FF;
    private static final int PASSIVE = 0xFFC08CF0;
    private static List<BoundingBox> zones = List.of();

    private HeatShieldGlueClient() {}

    public static void setZones(List<BoundingBox> received) {
        zones = List.copyOf(received);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ItemStack stack = player == null ? null : HeatShieldGlueItem.held(player);
        if (stack == null) return;
        BlockHitResult hit = minecraft.hitResult instanceof BlockHitResult blockHit
                && blockHit.getType() == HitResult.Type.BLOCK ? blockHit : null;
        BlockPos first = HeatShieldGlueItem.firstCorner(stack);
        if (first != null) {
            if (hit == null || Sable.HELPER.getContainingClient(hit.getBlockPos())
                    != Sable.HELPER.getContainingClient(first)) return;
            boolean fits = HeatShieldGlueItem.fits(BoundingBox.fromCorners(first, hit.getBlockPos()));
            int color = fits && !player.isShiftKeyDown() ? ACTIVE : SimColors.DISCARDABLE_ORANGE;
            Outliner.getInstance().showAABB("HeatShieldGlue", AABB.encapsulatingFullBlocks(first, hit.getBlockPos()))
                    .colored(color)
                    .withFaceTexture(SimSpecialTextures.HONEY_GLUE)
                    .disableLineNormals()
                    .lineWidth(1 / 16f);
            Component text = !fits ? Component.translatable("create.super_glue.too_far")
                    : player.isShiftKeyDown() ? Component.translatable("create.super_glue.click_to_discard").append(".")
                    : Component.translatable("create.super_glue.click_to_confirm");
            player.displayClientMessage(text.copy().withColor(color & 0xFFFFFF), true);
            return;
        }
        boolean highlighted = false;
        for (BoundingBox zone : zones) {
            AABB box = new AABB(zone.minX(), zone.minY(), zone.minZ(), zone.maxX() + 1, zone.maxY() + 1, zone.maxZ() + 1);
            if (!highlighted && hit != null && zone.isInside(hit.getBlockPos())) {
                highlighted = true;
                Outliner.getInstance().chaseAABB("HeatShieldGlueActive", box)
                        .colored(ACTIVE)
                        .withFaceTexture(SimSpecialTextures.HONEY_GLUE)
                        .highlightFace(hit.getDirection())
                        .disableLineNormals()
                        .lineWidth(1 / 16f);
            } else {
                Outliner.getInstance().showAABB("HeatShieldGluePassive" + zone, box)
                        .colored(PASSIVE)
                        .disableLineNormals()
                        .lineWidth(1 / 64f);
            }
        }
    }
}
