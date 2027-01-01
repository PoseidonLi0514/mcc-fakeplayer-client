package com.mccfakeplayer.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Thread-safe loopback JSON-lines TCP client communicating with the slim multi-bot
 * {@code Mcc.BotServer} daemon.
 */
public final class BotControlClient implements Closeable {
    private final int port;
    private final String token;
    private final Consumer<JsonObject> eventListener;
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Object writeLock = new Object();

    private Socket socket;
    private BufferedWriter writer;
    private Thread readerThread;

    public BotControlClient(int port, String token, Consumer<JsonObject> eventListener) {
        this.port = port;
        this.token = token == null ? "" : token;
        this.eventListener = eventListener;
    }

    public boolean isConnected() {
        return !closed.get() && socket != null && socket.isConnected() && !socket.isClosed();
    }

    public boolean connect(int timeoutMs) {
        if (closed.get()) {
            return false;
        }
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
            s.setTcpNoDelay(true);
            this.socket = s;
            this.writer = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));

            this.readerThread = new Thread(() -> readLoop(reader), "mcc-daemon-control-" + port);
            this.readerThread.setDaemon(true);
            this.readerThread.start();

            if (!token.isEmpty()) {
                JsonObject auth = new JsonObject();
                auth.addProperty("op", "auth");
                auth.addProperty("token", token);
                request(auth).get(3, TimeUnit.SECONDS);
            }
            return true;
        } catch (Exception ignored) {
            closeSocketOnly();
            return false;
        }
    }

    public CompletableFuture<JsonObject> request(JsonObject req) {
        if (!isConnected()) {
            return CompletableFuture.failedFuture(new IOException("Not connected to Mcc.BotServer daemon."));
        }
        int id = nextId.getAndIncrement();
        req.addProperty("id", id);
        if (!token.isEmpty() && !req.has("token")) {
            req.addProperty("token", token);
        }

        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        pending.put(id, future);

        try {
            String line = req.toString();
            synchronized (writeLock) {
                writer.write(line);
                writer.write('\n');
                writer.flush();
            }
        } catch (IOException ex) {
            pending.remove(id);
            future.completeExceptionally(ex);
        }
        return future;
    }

    // ---- Daemon-level operations ----

    public CompletableFuture<JsonObject> ping() {
        return request(op("ping"));
    }

    public CompletableFuture<JsonObject> listBots() {
        return request(op("list_bots"));
    }

    public CompletableFuture<JsonObject> spawnBot(
            String botName,
            String serverAddress,
            boolean autoAcceptTpa,
            boolean acceptTpahere,
            List<String> tpaAllowList,
            List<String> tpahereAllowList,
            boolean autoReconnect) {
        JsonObject req = op("spawn_bot");
        req.addProperty("bot", botName);
        req.addProperty("server", serverAddress);
        req.addProperty("autoAcceptTpa", autoAcceptTpa);
        req.addProperty("acceptTpahere", acceptTpahere);
        req.addProperty("tpaDelayMs", 0);
        req.addProperty("autoReconnect", autoReconnect);
        req.addProperty("autoRespawn", true);
        req.add("tpaAllowList", toJsonStringArray(tpaAllowList));
        if (tpahereAllowList != null) {
            req.add("tpahereAllowList", toJsonStringArray(tpahereAllowList));
        }
        return request(req);
    }

    public CompletableFuture<JsonObject> setTpaConfig(
            boolean autoAcceptTpa,
            boolean acceptTpahere,
            List<String> tpaAllowList,
            List<String> tpahereAllowList) {
        JsonObject req = op("set_tpa_config");
        req.addProperty("autoAcceptTpa", autoAcceptTpa);
        req.addProperty("acceptTpahere", acceptTpahere);
        req.addProperty("tpaDelayMs", 0);
        req.add("tpaAllowList", toJsonStringArray(tpaAllowList));
        if (tpahereAllowList != null) {
            req.add("tpahereAllowList", toJsonStringArray(tpahereAllowList));
        }
        return request(req);
    }

    private static JsonArray toJsonStringArray(List<String> items) {
        JsonArray arr = new JsonArray();
        if (items != null) {
            for (String s : items) {
                if (s != null && !s.isBlank()) {
                    arr.add(s.trim());
                }
            }
        }
        return arr;
    }

    public CompletableFuture<JsonObject> killBot(String botName) {
        return request(botOp("kill_bot", botName));
    }

    public CompletableFuture<JsonObject> killAll() {
        return request(op("kill_all"));
    }

    public CompletableFuture<JsonObject> shutdown() {
        return request(op("shutdown"));
    }

    // ---- Per-bot status, look & Carpet actions ----

    public CompletableFuture<JsonObject> status(String botName) {
        return request(botOp("status", botName));
    }

    public CompletableFuture<JsonObject> look(String botName, float yaw, float pitch) {
        JsonObject req = botOp("look", botName);
        req.addProperty("yaw", yaw);
        req.addProperty("pitch", pitch);
        return request(req);
    }

    public CompletableFuture<JsonObject> lookDir(String botName, String direction) {
        JsonObject req = botOp("look_dir", botName);
        req.addProperty("direction", direction);
        return request(req);
    }

    public CompletableFuture<JsonObject> lookAt(String botName, double x, double y, double z) {
        JsonObject req = botOp("look_at", botName);
        req.addProperty("x", x);
        req.addProperty("y", y);
        req.addProperty("z", z);
        return request(req);
    }

    public CompletableFuture<JsonObject> lookEntity(String botName, String typeFilter, double radius) {
        JsonObject req = botOp("look_entity", botName);
        if (typeFilter != null && !typeFilter.isBlank()) {
            req.addProperty("type", typeFilter.trim());
        }
        req.addProperty("radius", radius);
        return request(req);
    }

    public CompletableFuture<JsonObject> attack(String botName, String mode, int intervalTicks) {
        return attack(botName, mode, intervalTicks, 0);
    }

    public CompletableFuture<JsonObject> attack(String botName, String mode, int intervalTicks, int offsetTicks) {
        JsonObject req = botOp("attack", botName);
        req.addProperty("mode", mode);
        req.addProperty("intervalTicks", intervalTicks);
        if (offsetTicks > 0) {
            req.addProperty("offsetTicks", offsetTicks);
        }
        return request(req);
    }

    public CompletableFuture<JsonObject> use(String botName, String mode, int intervalTicks) {
        return use(botName, mode, intervalTicks, 0);
    }

    public CompletableFuture<JsonObject> use(String botName, String mode, int intervalTicks, int offsetTicks) {
        JsonObject req = botOp("use", botName);
        req.addProperty("mode", mode);
        req.addProperty("intervalTicks", intervalTicks);
        if (offsetTicks > 0) {
            req.addProperty("offsetTicks", offsetTicks);
        }
        return request(req);
    }

    public CompletableFuture<JsonObject> sneak(String botName, Boolean enabled) {
        JsonObject req = botOp("sneak", botName);
        if (enabled != null) {
            req.addProperty("enabled", enabled);
        }
        return request(req);
    }

    public CompletableFuture<JsonObject> stopAll(String botName) {
        return request(botOp("stop_all", botName));
    }

    public CompletableFuture<JsonObject> sendCommand(String botName, String command) {
        JsonObject req = botOp("cmd", botName);
        req.addProperty("command", command);
        return request(req);
    }

    // ---- GCA Player Inventory (Window 0) ----

    public CompletableFuture<JsonObject> inventory(String botName) {
        return request(botOp("inventory", botName));
    }

    public CompletableFuture<JsonObject> invClick(String botName, int slot, boolean rightClick) {
        JsonObject req = botOp("inv_click", botName);
        req.addProperty("slot", slot);
        req.addProperty("button", rightClick ? "right" : "left");
        return request(req);
    }

    public CompletableFuture<JsonObject> invPickupAll(String botName, int slot, boolean rightClick) {
        JsonObject req = botOp("inv_pickup_all", botName);
        req.addProperty("slot", slot);
        req.addProperty("button", rightClick ? "right" : "left");
        return request(req);
    }

    public CompletableFuture<JsonObject> invDrag(String botName, boolean rightClick, List<Integer> slots, int maxStackSize) {
        JsonObject req = botOp("inv_drag", botName);
        req.addProperty("button", rightClick ? "right" : "left");
        if (maxStackSize > 0) {
            req.addProperty("maxStackSize", maxStackSize);
        }
        JsonArray arr = new JsonArray();
        for (int s : slots) {
            arr.add(s);
        }
        req.add("slots", arr);
        return request(req);
    }

    public CompletableFuture<JsonObject> invQuickMove(String botName, int slot) {
        JsonObject req = botOp("inv_quick_move", botName);
        req.addProperty("slot", slot);
        return request(req);
    }

    public CompletableFuture<JsonObject> invSwapHotbar(String botName, int slot, int hotbar) {
        JsonObject req = botOp("inv_swap_hotbar", botName);
        req.addProperty("slot", slot);
        req.addProperty("hotbar", hotbar);
        return request(req);
    }

    public CompletableFuture<JsonObject> invDrop(String botName, int slot, boolean whole) {
        JsonObject req = botOp("inv_drop", botName);
        req.addProperty("slot", slot);
        req.addProperty("whole", whole);
        return request(req);
    }

    public CompletableFuture<JsonObject> invSelectSlot(String botName, int hotbarSlot) {
        JsonObject req = botOp("inv_select_slot", botName);
        req.addProperty("slot", hotbarSlot);
        return request(req);
    }

    public CompletableFuture<JsonObject> invSwapHands(String botName) {
        return request(botOp("inv_swap_hands", botName));
    }

    // ---- GCA Ender Chest / Open Container ----

    public CompletableFuture<JsonObject> containerOpen(String botName, String command, boolean forceReopen) {
        JsonObject req = botOp("container_open", botName);
        req.addProperty("command", command);
        req.addProperty("forceReopen", forceReopen);
        return request(req);
    }

    public CompletableFuture<JsonObject> containerSnapshot(String botName) {
        return request(botOp("container_snapshot", botName));
    }

    public CompletableFuture<JsonObject> containerClick(String botName, int slot, boolean rightClick) {
        JsonObject req = botOp("container_click", botName);
        req.addProperty("slot", slot);
        req.addProperty("button", rightClick ? "right" : "left");
        return request(req);
    }

    public CompletableFuture<JsonObject> containerPickupAll(String botName, int slot, boolean rightClick) {
        JsonObject req = botOp("container_pickup_all", botName);
        req.addProperty("slot", slot);
        req.addProperty("button", rightClick ? "right" : "left");
        return request(req);
    }

    public CompletableFuture<JsonObject> containerDrag(String botName, boolean rightClick, List<Integer> slots, int maxStackSize) {
        JsonObject req = botOp("container_drag", botName);
        req.addProperty("button", rightClick ? "right" : "left");
        if (maxStackSize > 0) {
            req.addProperty("maxStackSize", maxStackSize);
        }
        JsonArray arr = new JsonArray();
        for (int s : slots) {
            arr.add(s);
        }
        req.add("slots", arr);
        return request(req);
    }

    public CompletableFuture<JsonObject> containerQuickMove(String botName, int slot) {
        JsonObject req = botOp("container_quick_move", botName);
        req.addProperty("slot", slot);
        return request(req);
    }

    public CompletableFuture<JsonObject> containerSwapHotbar(String botName, int slot, int hotbar) {
        JsonObject req = botOp("container_swap_hotbar", botName);
        req.addProperty("slot", slot);
        req.addProperty("hotbar", hotbar);
        return request(req);
    }

    public CompletableFuture<JsonObject> containerDrop(String botName, int slot, boolean whole) {
        JsonObject req = botOp("container_drop", botName);
        req.addProperty("slot", slot);
        req.addProperty("whole", whole);
        return request(req);
    }

    public CompletableFuture<JsonObject> containerClose(String botName) {
        return request(botOp("container_close", botName));
    }

    private static JsonObject op(String name) {
        JsonObject obj = new JsonObject();
        obj.addProperty("op", name);
        return obj;
    }

    private static JsonObject botOp(String name, String botName) {
        JsonObject obj = op(name);
        obj.addProperty("bot", botName);
        return obj;
    }

    private void readLoop(BufferedReader reader) {
        try {
            String line;
            while (!closed.get() && (line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonObject obj = JsonParser.parseString(line).getAsJsonObject();

                if (obj.has("event") && obj.get("event").isJsonPrimitive()) {
                    if (eventListener != null) {
                        eventListener.accept(obj);
                    }
                    continue;
                }

                if (obj.has("id") && obj.get("id").isJsonPrimitive()) {
                    int id = obj.get("id").getAsInt();
                    CompletableFuture<JsonObject> future = pending.remove(id);
                    if (future == null) continue;
                    boolean ok = obj.has("ok") && obj.get("ok").getAsBoolean();
                    if (ok) {
                        JsonObject data = obj.has("data") && obj.get("data").isJsonObject()
                                ? obj.getAsJsonObject("data")
                                : new JsonObject();
                        future.complete(data);
                    } else {
                        String err = obj.has("error") ? obj.get("error").getAsString() : "Unknown error";
                        future.completeExceptionally(new IOException(err));
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            failAllPending();
        }
    }

    private void failAllPending() {
        IOException ex = new IOException("Mcc.BotServer control connection closed.");
        pending.values().forEach(f -> f.completeExceptionally(ex));
        pending.clear();
    }

    private void closeSocketOnly() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        socket = null;
        writer = null;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            closeSocketOnly();
            failAllPending();
        }
    }
}
