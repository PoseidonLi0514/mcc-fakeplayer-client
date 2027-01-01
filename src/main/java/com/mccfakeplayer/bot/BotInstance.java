package com.mccfakeplayer.bot;

import com.google.gson.JsonObject;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runtime state and handle for a single bot managed inside the shared {@code Mcc.BotServer} daemon.
 */
public final class BotInstance {
    public final String name;
    public final String serverAddress;
    public final AtomicBoolean tpHerePending;
    public final AtomicBoolean restorePending = new AtomicBoolean(false);

    public volatile String restoreAttackMode = "stopped";
    public volatile String restoreUseMode = "stopped";
    public volatile boolean restoreSneaking = false;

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
    public volatile boolean sneaking = false;
    public volatile String attackMode = "stopped";
    public volatile String useMode = "stopped";
    public volatile String lastAttack = "idle";
    public volatile String lastUse = "idle";
    public volatile String lastRespawn = "none";
    public volatile String lastError = "";
    public volatile int openContainerWindowId = 0;
    public volatile String openContainerTitle = "";
    public volatile BotInventoryData lastInventory = BotInventoryData.empty();
    public volatile BotContainerData lastContainer = BotContainerData.closed();

    public BotInstance(String name, String serverAddress, boolean tpHereOnJoin) {
        this.name = name;
        this.serverAddress = serverAddress;
        this.tpHerePending = new AtomicBoolean(tpHereOnJoin);
    }

    public void setPendingRestore(SavedBotRoster.SavedBotEntry entry) {
        if (entry == null || !entry.hasActionsToRestore()) {
            this.restorePending.set(false);
            this.restoreAttackMode = "stopped";
            this.restoreUseMode = "stopped";
            this.restoreSneaking = false;
            return;
        }
        this.restoreAttackMode = entry.attackMode;
        this.restoreUseMode = entry.useMode;
        this.restoreSneaking = entry.sneaking;
        this.restorePending.set(true);
    }

    public boolean isDisconnected() {
        return "DISCONNECTED".equalsIgnoreCase(status);
    }

    public boolean isAlive() {
        return BotManager.get().isDaemonConnected()
                && !"STOPPED".equalsIgnoreCase(status)
                && !"REMOVED".equalsIgnoreCase(status)
                && !"EXITED".equalsIgnoreCase(status);
    }

    public BotControlClient daemon() {
        return BotManager.get().daemon();
    }

    public boolean isConnected() {
        BotControlClient client = daemon();
        return client != null && client.isConnected();
    }

    public CompletableFuture<JsonObject> refreshStatus() {
        BotControlClient client = daemon();
        if (client == null || !client.isConnected()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Daemon not connected."));
        }
        return client.status(name).thenApply(json -> {
            updateFromStatus(json);
            return json;
        });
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
        if (data.has("sneaking") && data.get("sneaking").isJsonPrimitive()) this.sneaking = data.get("sneaking").getAsBoolean();
        if (data.has("attackMode") && data.get("attackMode").isJsonPrimitive()) this.attackMode = data.get("attackMode").getAsString();
        if (data.has("useMode") && data.get("useMode").isJsonPrimitive()) this.useMode = data.get("useMode").getAsString();
        if (data.has("lastAttack") && data.get("lastAttack").isJsonPrimitive()) this.lastAttack = data.get("lastAttack").getAsString();
        if (data.has("lastUse") && data.get("lastUse").isJsonPrimitive()) this.lastUse = data.get("lastUse").getAsString();
        if (data.has("lastRespawn") && data.get("lastRespawn").isJsonPrimitive()) this.lastRespawn = data.get("lastRespawn").getAsString();
        if (data.has("lastError") && data.get("lastError").isJsonPrimitive()) this.lastError = data.get("lastError").getAsString();
        if (data.has("openContainerWindowId") && data.get("openContainerWindowId").isJsonPrimitive()) {
            this.openContainerWindowId = data.get("openContainerWindowId").getAsInt();
        }
        if (data.has("openContainerTitle") && data.get("openContainerTitle").isJsonPrimitive()) {
            this.openContainerTitle = data.get("openContainerTitle").getAsString();
        }
    }

    public void updateFromInventory(BotInventoryData inv) {
        this.lastInventory = inv;
        this.heldSlot = inv.heldSlot;
        this.attackMode = inv.attackMode;
        this.useMode = inv.useMode;
        this.sneaking = inv.sneaking;
    }

    public void updateFromContainer(BotContainerData container) {
        this.lastContainer = container;
        this.heldSlot = container.heldSlot;
        this.attackMode = container.attackMode;
        this.useMode = container.useMode;
        this.sneaking = container.sneaking;
        this.openContainerWindowId = container.open ? container.windowId : 0;
        this.openContainerTitle = container.open ? container.title : "";
    }

    public String formattedPosition() {
        if (!hasSpawned) {
            return "-";
        }
        return String.format("%.1f, %.1f, %.1f", x, y, z);
    }
}
