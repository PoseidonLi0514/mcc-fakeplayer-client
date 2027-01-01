package com.mccfakeplayer.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Arrays;

/**
 * Parsed snapshot of a headless MCC bot's player inventory (46 slots + cursor + held hotbar slot).
 */
public final class BotInventoryData {
    public static final int SLOT_COUNT = 46;

    public final int stateId;
    public final int heldSlot;
    public final ItemStack cursor;
    public final ItemStack[] slots;
    public final String attackMode;
    public final String useMode;

    public BotInventoryData(int stateId, int heldSlot, ItemStack cursor, ItemStack[] slots, String attackMode, String useMode) {
        this.stateId = stateId;
        this.heldSlot = heldSlot;
        this.cursor = cursor;
        this.slots = slots;
        this.attackMode = attackMode;
        this.useMode = useMode;
    }

    public static BotInventoryData empty() {
        ItemStack[] arr = new ItemStack[SLOT_COUNT];
        Arrays.fill(arr, ItemStack.EMPTY);
        return new BotInventoryData(0, 0, ItemStack.EMPTY, arr, "stopped", "stopped");
    }

    public ItemStack getSlot(int index) {
        if (index < 0 || index >= slots.length) {
            return ItemStack.EMPTY;
        }
        return slots[index];
    }

    public static BotInventoryData fromJson(JsonObject data) {
        int stateId = getInt(data, "stateId", 0);
        int heldSlot = Math.max(0, Math.min(8, getInt(data, "heldSlot", 0)));
        ItemStack cursor = data.has("cursor") && data.get("cursor").isJsonObject()
                ? parseStack(data.getAsJsonObject("cursor"))
                : ItemStack.EMPTY;
        String attackMode = getString(data, "attackMode", "stopped");
        String useMode = getString(data, "useMode", "stopped");

        ItemStack[] slots = new ItemStack[SLOT_COUNT];
        Arrays.fill(slots, ItemStack.EMPTY);
        if (data.has("slots") && data.get("slots").isJsonArray()) {
            JsonArray arr = data.getAsJsonArray("slots");
            for (JsonElement elem : arr) {
                if (!elem.isJsonObject()) continue;
                JsonObject obj = elem.getAsJsonObject();
                int slot = getInt(obj, "slot", -1);
                if (slot >= 0 && slot < SLOT_COUNT) {
                    slots[slot] = parseStack(obj);
                }
            }
        }
        return new BotInventoryData(stateId, heldSlot, cursor, slots, attackMode, useMode);
    }

    private static ItemStack parseStack(JsonObject obj) {
        if (getBoolean(obj, "isEmpty", true)) {
            return ItemStack.EMPTY;
        }
        String itemId = getString(obj, "itemId", "");
        int count = Math.max(1, getInt(obj, "count", 1));
        if (itemId.isEmpty()) {
            return ItemStack.EMPTY;
        }

        Item item;
        try {
            Identifier id = Identifier.parse(itemId);
            item = BuiltInRegistries.ITEM.getValue(id);
        } catch (Exception ignored) {
            return ItemStack.EMPTY;
        }
        if (item == null || item == Items.AIR) {
            return ItemStack.EMPTY;
        }

        ItemStack stack = new ItemStack(item, count);
        int damage = getInt(obj, "damage", 0);
        if (damage > 0 && stack.isDamageableItem()) {
            stack.setDamageValue(damage);
        }
        String customName = getString(obj, "customName", "");
        if (!customName.isEmpty()) {
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(customName));
        }
        return stack;
    }

    private static int getInt(JsonObject obj, String key, int fallback) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsInt() : fallback;
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean fallback) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsBoolean() : fallback;
    }

    private static String getString(JsonObject obj, String key, String fallback) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : fallback;
    }
}
