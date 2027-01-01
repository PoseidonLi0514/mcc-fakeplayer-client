package com.mccfakeplayer.bot;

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
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Thread-safe loopback JSON-lines TCP client communicating with MCC 2.0's {@code BotControlServer}.
 */
public final class BotControlClient implements Closeable {
    private final int port;
    private final String token;
    private final Consumer<String> statusListener;
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Object writeLock = new Object();

    private Socket socket;
    private BufferedWriter writer;
    private Thread readerThread;

    public BotControlClient(int port, String token, Consumer<String> statusListener) {
        this.port = port;
        this.token = token == null ? "" : token;
        this.statusListener = statusListener;
    }

    public boolean isConnected() {
        return !closed.get() && socket != null && socket.isConnected() && !socket.isClosed();
    }

    /**
     * Attempts to connect and authenticate with the MCC control server.
     */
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

            this.readerThread = new Thread(() -> readLoop(reader), "mcc-control-" + port);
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
            return CompletableFuture.failedFuture(new IOException("Not connected to MCC control server."));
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

    public CompletableFuture<JsonObject> status() {
        return request(op("status"));
    }

    public CompletableFuture<JsonObject> inventory() {
        return request(op("inventory"));
    }

    public CompletableFuture<JsonObject> invClick(int slot, boolean rightClick) {
        JsonObject req = op("inv_click");
        req.addProperty("slot", slot);
        req.addProperty("button", rightClick ? "right" : "left");
        return request(req);
    }

    public CompletableFuture<JsonObject> invQuickMove(int slot) {
        JsonObject req = op("inv_quick_move");
        req.addProperty("slot", slot);
        return request(req);
    }

    public CompletableFuture<JsonObject> invSwapHotbar(int slot, int hotbar) {
        JsonObject req = op("inv_swap_hotbar");
        req.addProperty("slot", slot);
        req.addProperty("hotbar", hotbar);
        return request(req);
    }

    public CompletableFuture<JsonObject> invDrop(int slot, boolean whole) {
        JsonObject req = op("inv_drop");
        req.addProperty("slot", slot);
        req.addProperty("whole", whole);
        return request(req);
    }

    public CompletableFuture<JsonObject> invSelectSlot(int hotbarSlot) {
        JsonObject req = op("inv_select_slot");
        req.addProperty("slot", hotbarSlot);
        return request(req);
    }

    public CompletableFuture<JsonObject> look(float yaw, float pitch) {
        JsonObject req = op("look");
        req.addProperty("yaw", yaw);
        req.addProperty("pitch", pitch);
        return request(req);
    }

    public CompletableFuture<JsonObject> lookAt(double x, double y, double z) {
        JsonObject req = op("look_at");
        req.addProperty("x", x);
        req.addProperty("y", y);
        req.addProperty("z", z);
        return request(req);
    }

    public CompletableFuture<JsonObject> lookEntity(String typeFilter, double radius) {
        JsonObject req = op("look_entity");
        if (typeFilter != null && !typeFilter.isBlank()) {
            req.addProperty("type", typeFilter.trim());
        }
        req.addProperty("radius", radius);
        return request(req);
    }

    public CompletableFuture<JsonObject> attack(String mode, int intervalTicks) {
        JsonObject req = op("attack");
        req.addProperty("mode", mode);
        req.addProperty("intervalTicks", intervalTicks);
        return request(req);
    }

    public CompletableFuture<JsonObject> use(String mode, int intervalTicks) {
        JsonObject req = op("use");
        req.addProperty("mode", mode);
        req.addProperty("intervalTicks", intervalTicks);
        return request(req);
    }

    public CompletableFuture<JsonObject> stopAll() {
        return request(op("stop_all"));
    }

    public CompletableFuture<JsonObject> sendCommand(String command) {
        JsonObject req = op("cmd");
        req.addProperty("command", command);
        return request(req);
    }

    public CompletableFuture<JsonObject> quit() {
        return request(op("quit"));
    }

    private static JsonObject op(String name) {
        JsonObject obj = new JsonObject();
        obj.addProperty("op", name);
        return obj;
    }

    private void readLoop(BufferedReader reader) {
        try {
            String line;
            while (!closed.get() && (line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonObject obj = JsonParser.parseString(line).getAsJsonObject();

                if (obj.has("event") && obj.get("event").isJsonPrimitive()) {
                    String evt = obj.get("event").getAsString();
                    if ("status".equals(evt) && obj.has("state")) {
                        statusListener.accept(obj.get("state").getAsString());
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
        IOException ex = new IOException("MCC control connection closed.");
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
