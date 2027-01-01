package com.mccfakeplayer.bot;

import com.google.gson.JsonObject;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runtime state and handle for a single spawned headless MCC 2.0 bot process.
 */
public final class BotInstance {
    public final String name;
    public final String serverAddress;
    public final Path configDir;
    public final Process process;
    public final BotControlClient control;
    public final AtomicBoolean tpHerePending;

    public volatile String status = "STARTING";
    public volatile boolean hasSpawned = false;
    public volatile double x = 0;
    public volatile double y = 0;
    public volatile double z = 0;
    public volatile float yaw = 0;
    public volatile float pitch = 0;
    public volatile float health = 20;
    public volatile int food = 20;
    public volatile int heldSlot = 0;
    public volatile String attackMode = "stopped";
    public volatile String useMode = "stopped";
    public volatile String lastAttack = "idle";
    public volatile String lastUse = "idle";
    public volatile BotInventoryData lastInventory = BotInventoryData.empty();

    public BotInstance(
            String name,
            String serverAddress,
            Path configDir,
            Process process,
            BotControlClient control,
            boolean tpHereOnJoin) {
        this.name = name;
        this.serverAddress = serverAddress;
        this.configDir = configDir;
        this.process = process;
        this.control = control;
        this.tpHerePending = new AtomicBoolean(tpHereOnJoin);
    }

    public boolean isAlive() {
        return process != null && process.isAlive();
    }

    public void updateFromStatus(JsonObject data) {
        if (data.has("status") && data.get("status").isJsonPrimitive()) {
            this.status = data.get("status").getAsString().toUpperCase();
        }
        if (data.has("hasSpawned") && data.get("hasSpawned").isJsonPrimitive()) {
            this.hasSpawned = data.get("hasSpawned").getAsBoolean();
        }
        if (data.has("x") && data.get("x").isJsonPrimitive()) this.x = data.get("x").getAsDouble();
        if (data.has("y") && data.get("y").isJsonPrimitive()) this.y = data.get("y").getAsDouble();
        if (data.has("z") && data.get("z").isJsonPrimitive()) this.z = data.get("z").getAsDouble();
        if (data.has("yaw") && data.get("yaw").isJsonPrimitive()) this.yaw = data.get("yaw").getAsFloat();
        if (data.has("pitch") && data.get("pitch").isJsonPrimitive()) this.pitch = data.get("pitch").getAsFloat();
        if (data.has("health") && data.get("health").isJsonPrimitive()) this.health = data.get("health").getAsFloat();
        if (data.has("food") && data.get("food").isJsonPrimitive()) this.food = data.get("food").getAsInt();
        if (data.has("heldSlot") && data.get("heldSlot").isJsonPrimitive()) this.heldSlot = data.get("heldSlot").getAsInt();
        if (data.has("attackMode") && data.get("attackMode").isJsonPrimitive()) this.attackMode = data.get("attackMode").getAsString();
        if (data.has("useMode") && data.get("useMode").isJsonPrimitive()) this.useMode = data.get("useMode").getAsString();
        if (data.has("lastAttack") && data.get("lastAttack").isJsonPrimitive()) this.lastAttack = data.get("lastAttack").getAsString();
        if (data.has("lastUse") && data.get("lastUse").isJsonPrimitive()) this.lastUse = data.get("lastUse").getAsString();
    }

    public void updateFromInventory(BotInventoryData inv) {
        this.lastInventory = inv;
        this.heldSlot = inv.heldSlot;
        this.attackMode = inv.attackMode;
        this.useMode = inv.useMode;
    }

    public String formattedPosition() {
        if (!hasSpawned) {
            return "-";
        }
        return String.format("%.1f, %.1f, %.1f", x, y, z);
    }
}
