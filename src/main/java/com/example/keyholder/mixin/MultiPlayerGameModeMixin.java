package com.example.keyholder.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Blocks dropping emeralds from inventories/GUIs (Q on a slot, clicking outside the window). */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
    @Inject(method = "handleInventoryMouseClick", at = @At("HEAD"), cancellable = true)
    private void keyholder$noDropEmeralds(int containerId, int slotId, int buttonNum,
                                          ClickType clickType, Player player, CallbackInfo ci) {
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null) return;

        boolean blocked = false;

        // Q / Ctrl+Q over a slot
        if (clickType == ClickType.THROW && slotId >= 0 && slotId < menu.slots.size()) {
            ItemStack stack = menu.getSlot(slotId).getItem();
            blocked = stack.is(Items.EMERALD);
        }

        // Clicking outside the window while holding emeralds on the cursor
        if (clickType == ClickType.PICKUP && slotId == -999) {
            blocked = menu.getCarried().is(Items.EMERALD);
        }

        if (blocked) {
            Minecraft.getInstance().player.displayClientMessage(
                    Component.literal("Emeralds can't be dropped"), true);
            ci.cancel();
        }
    }
}
