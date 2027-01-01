package com.mccfakeplayer.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;

/**
 * Parsed snapshot of an open server container window (e.g. from {@code /enderchest}) on a bot.
 */
public final class BotContainerData {
    public final boolean open;
    public final int windowId;
    public final int stateId;
    public final String title;
    public final String menuType;
    public final int containerSlotCount;
    public final int heldSlot;
    public final ItemStack cursor;
    public final ItemStack[] slots;
    public final String attackMode;
    public final String useMode;
    public final boolean sneaking;

    public BotContainerData(
            boolean open,
            int windowId,
            int stateId,
            String title,
            String menuType,
            int containerSlotCount,
            int heldSlot,
            ItemStack cursor,
            ItemStack[] slots,
            String attackMode,
            String useMode,
            boolean sneaking) {
        this.open = open;
        this.windowId = windowId;
        this.stateId = stateId;
        this.title = title;
        this.menuType = menuType;
        this.containerSlotCount = containerSlotCount;
        this.heldSlot = heldSlot;
        this.cursor = cursor;
        this.slots = slots;
        this.attackMode = attackMode;
        this.useMode = useMode;
        this.sneaking = sneaking;
    }

    public static BotContainerData closed() {
        return new BotContainerData(false, 0, 0, "", "", 27, 0, ItemStack.EMPTY, new ItemStack[0], "stopped", "stopped", false);
    }

    public ItemStack getSlot(int index) {
        if (index < 0 || index >= slots.length) {
            return ItemStack.EMPTY;
        }
        return slots[index];
    }

    public static BotContainerData fromJson(JsonObject data) {
        boolean open = BotInventoryData.getBoolean(data, "open", false);
        int windowId = BotInventoryData.getInt(data, "windowId", 0);
        int stateId = BotInventoryData.getInt(data, "stateId", 0);
        String title = BotInventoryData.getString(data, "title", "");
        String menuType = BotInventoryData.getString(data, "menuType", "");
        int heldSlot = Math.max(0, Math.min(8, BotInventoryData.getInt(data, "heldSlot", 0)));
        String attackMode = BotInventoryData.getString(data, "attackMode", "stopped");
        String useMode = BotInventoryData.getString(data, "useMode", "stopped");
        boolean sneaking = BotInventoryData.getBoolean(data, "sneaking", false);

        if (!open) {
            return new BotContainerData(false, 0, stateId, "", "", 27, heldSlot, ItemStack.EMPTY, new ItemStack[0], attackMode, useMode, sneaking);
        }

        int slotCount = Math.max(0, BotInventoryData.getInt(data, "slotCount", 63));
        int containerSlotCount = Math.max(0, BotInventoryData.getInt(data, "containerSlotCount", Math.max(0, slotCount - 36)));
        ItemStack cursor = data.has("cursor") && data.get("cursor").isJsonObject()
                ? BotInventoryData.parseStack(data.getAsJsonObject("cursor"))
                : ItemStack.EMPTY;

        ItemStack[] slots = new ItemStack[slotCount];
        Arrays.fill(slots, ItemStack.EMPTY);
        if (data.has("slots") && data.get("slots").isJsonArray()) {
            JsonArray arr = data.getAsJsonArray("slots");
            for (JsonElement elem : arr) {
                if (!elem.isJsonObject()) continue;
                JsonObject obj = elem.getAsJsonObject();
                int slot = BotInventoryData.getInt(obj, "slot", -1);
                if (slot >= 0 && slot < slots.length) {
                    slots[slot] = BotInventoryData.parseStack(obj);
                }
            }
        }

        return new BotContainerData(
                true, windowId, stateId, title, menuType, containerSlotCount,
                heldSlot, cursor, slots, attackMode, useMode, sneaking);
    }
}
