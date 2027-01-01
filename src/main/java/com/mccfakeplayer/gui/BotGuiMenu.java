package com.mccfakeplayer.gui;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Purely client-side {@link AbstractContainerMenu} backing the bot inventory and ender chest screens.
 * Detached from the local player's server menu (containerId = -1) so closing never affects the real player.
 */
public final class BotGuiMenu extends AbstractContainerMenu {
    public BotGuiMenu() {
        super(null, -1);
    }

    public BotGuiSlot addBotSlot(BotGuiSlot slot) {
        this.addSlot(slot);
        return slot;
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public void removed(Player player) {
        // Intentionally empty: never drop the bot's carried stack into the real player's inventory.
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return !(slot instanceof BotGuiSlot bs && bs.isButton);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return !(slot instanceof BotGuiSlot bs && bs.isButton);
    }
}
