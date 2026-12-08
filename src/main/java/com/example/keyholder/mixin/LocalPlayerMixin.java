package com.example.keyholder.mixin;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Blocks dropping emeralds with the drop key (Q / Ctrl+Q) from the hotbar. */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
    @Inject(method = "drop", at = @At("HEAD"), cancellable = true)
    private void keyholder$noDropEmeralds(boolean fullStack, CallbackInfoReturnable<Boolean> cir) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        if (self.getInventory().getSelectedItem().is(Items.EMERALD)) {
            self.displayClientMessage(Component.literal("Emeralds can't be dropped"), true);
            cir.setReturnValue(false);
        }
    }
}
