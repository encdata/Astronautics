package com.encdata.astronautics.mixin;

import com.encdata.astronautics.client.SpaceTransitionWarmup;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.GameNarrator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientPacketListener.class)
public abstract class SeatTransferOverlayMixin {
    @WrapWithCondition(method = "handleSetEntityPassengersPacket", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Gui;setOverlayMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private boolean astronautics$quietSeatAfterTransfer(Gui gui, Component message, boolean animate) {
        if (!SpaceTransitionWarmup.justTransferred()) return true;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) SpaceTransitionWarmup.restoreSeatView(player);
        return false;
    }

    @WrapWithCondition(method = "handleSetEntityPassengersPacket", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/GameNarrator;sayNow(Lnet/minecraft/network/chat/Component;)V"))
    private boolean astronautics$quietSeatNarrationAfterTransfer(GameNarrator narrator, Component message) {
        return !SpaceTransitionWarmup.justTransferred();
    }
}
