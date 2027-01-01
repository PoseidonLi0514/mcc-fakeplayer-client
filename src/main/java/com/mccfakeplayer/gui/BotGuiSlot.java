package com.mccfakeplayer.gui;

import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.Equippable;

/**
 * Custom vanilla {@link Slot} representing either a GCA control button or a live bot server slot,
 * optionally enforcing equipment-slot placement rules and displaying vanilla empty-slot icons
 * (helmet / chestplate / leggings / boots / shield silhouettes).
 */
public final class BotGuiSlot extends Slot {
    public final boolean isButton;
    public final boolean isArmorSlot;
    private final EquipmentSlot requiredEquipmentSlot;
    private int serverSlot;
    private final Identifier emptyIcon;

    public BotGuiSlot(
            Container container,
            int containerIndex,
            int x,
            int y,
            boolean isButton,
            EquipmentSlot requiredEquipmentSlot,
            int serverSlot,
            Identifier emptyIcon) {
        super(container, containerIndex, x, y);
        this.isButton = isButton;
        this.requiredEquipmentSlot = requiredEquipmentSlot;
        this.isArmorSlot = requiredEquipmentSlot != null;
        this.serverSlot = serverSlot;
        this.emptyIcon = emptyIcon;
    }

    public int getServerSlot() {
        return this.serverSlot;
    }

    public void setServerSlot(int serverSlot) {
        this.serverSlot = serverSlot;
    }

    @Override
    public int getMaxStackSize() {
        return this.isArmorSlot ? 1 : super.getMaxStackSize();
    }

    @Override
    public boolean mayPlace(ItemStack stack) {
        if (this.isButton || this.serverSlot < 0) {
            return false;
        }
        if (this.requiredEquipmentSlot != null) {
            Equippable eq = stack.get(DataComponents.EQUIPPABLE);
            return eq != null && eq.slot() == this.requiredEquipmentSlot;
        }
        return true;
    }

    @Override
    public boolean mayPickup(Player player) {
        return !this.isButton && this.serverSlot >= 0;
    }

    @Override
    public Identifier getNoItemIcon() {
        return this.emptyIcon;
    }
}
