package com.mccfakeplayer.bot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mccfakeplayer.config.ModConfig;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Manages the single shared lightweight {@code Mcc.BotServer} multi-bot daemon process
 * and all active offline fake players hosted inside it.
 */
public final class BotManager {
    private static final BotManager INSTANCE = new BotManager();

    private final Map<String, BotInstance> bots = new ConcurrentHashMap<>();
    private final Object daemonLock = new Object();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "mcc-fakeplayer-manager");
        t.setDaemon(true);
        return t;
    });
    private final Path botsRoot = FabricLoader.getInstance().getGameDir().resolve("mcc-bots");

    private volatile Process daemonProcess;
    private volatile BotControlClient daemonClient;

    private BotManager() {
        scheduler.scheduleAtFixedRate(this::pollAliveBots, 2, 2, TimeUnit.SECONDS);
    }

    public static BotManager get() {
        return INSTANCE;
    }

    public BotControlClient daemon() {
        return daemonClient;
    }

    public boolean isDaemonRunning() {
        Process p = daemonProcess;
        return p != null && p.isAlive();
    }

    public boolean isDaemonConnected() {
        BotControlClient c = daemonClient;
        return isDaemonRunning() && c != null && c.isConnected();
    }

    public Collection<BotInstance> allBots() {
        return Collections.unmodifiableCollection(bots.values());
    }

    public BotInstance getBot(String name) {
        if (name == null) return null;
        BotInstance direct = bots.get(name.toLowerCase());
        if (direct != null) return direct;
        ModConfig cfg = ModConfig.get();
        if (!cfg.botPrefix.isEmpty()) {
            return bots.get((cfg.botPrefix + name).toLowerCase());
        }
        return null;
    }

    public String resolveFullName(String rawName) {
        String trimmed = rawName.trim();
        ModConfig cfg = ModConfig.get();
        if (!cfg.botPrefix.isEmpty() && !trimmed.startsWith(cfg.botPrefix)) {
            return cfg.botPrefix + trimmed;
        }
        return trimmed;
    }

    public String resolveCurrentServerAddress() {
        Minecraft mc = Minecraft.getInstance();
        ServerData server = mc.getCurrentServer();
        if (server != null && server.ip != null && !server.ip.isBlank()) {
            return server.ip.trim();
        }
        if (mc.isLocalServer() && mc.getSingleplayerServer() != null) {
            int port = mc.getSingleplayerServer().getPort();
            if (port > 0) {
                return "127.0.0.1:" + port;
            }
        }
        return null;
    }

    /**
     * Ensures the shared single-process {@code Mcc.BotServer} daemon is started and connected.
     *
     * @return error message if starting failed, or null on success
     */
    private String ensureDaemonConnected() {
        synchronized (daemonLock) {
            if (isDaemonConnected()) {
                return null;
            }

            stopDaemonLocked();

            ModConfig cfg = ModConfig.get();
            List<String> launchPrefix = cfg.resolveLaunchPrefix();
            if (launchPrefix.isEmpty() || !cfg.isMccPathValid()) {
                return "Mcc.BotServer 路径未配置或文件不存在，请先打开 /cbot config 配置。";
            }

            int port = findFreePort();
            if (port <= 0) {
                return "无法分配本地控制端口。";
            }

            String token = UUID.randomUUID().toString().replace("-", "");
            try {
                Files.createDirectories(botsRoot);
            } catch (IOException ex) {
                return "创建日志目录失败: " + ex.getMessage();
            }

            List<String> cmd = new ArrayList<>(launchPrefix);
            cmd.add("--port");
            cmd.add(String.valueOf(port));
            cmd.add("--token");
            cmd.add(token);
            if (!cfg.extraArgs.isBlank()) {
                for (String extra : cfg.extraArgs.trim().split("\\s+")) {
                    if (!extra.isBlank()) {
                        cmd.add(extra);
                    }
                }
            }

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(botsRoot.toFile());
            pb.redirectErrorStream(true);
            pb.redirectOutput(botsRoot.resolve("bot-server.log").toFile());
            Map<String, String> env = pb.environment();
            env.put("MCC_BOT_CONTROL_PORT", String.valueOf(port));
            env.put("MCC_BOT_CONTROL_TOKEN", token);

            try {
                Process proc = pb.start();
                BotControlClient client = new BotControlClient(port, token, this::handleDaemonEvent);
                this.daemonProcess = proc;
                this.daemonClient = client;

                long deadline = System.currentTimeMillis() + 10_000L;
                while (proc.isAlive() && System.currentTimeMillis() < deadline) {
                    if (client.connect(500)) {
                        return null;
                    }
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }

                stopDaemonLocked();
                return "Mcc.BotServer 启动超时或异常退出，请查看 .minecraft/mcc-bots/bot-server.log";
            } catch (IOException ex) {
                stopDaemonLocked();
                return "启动 Mcc.BotServer 失败: " + ex.getMessage();
            }
        }
    }

    private void handleDaemonEvent(JsonObject evt) {
        String eventName = evt.has("event") && evt.get("event").isJsonPrimitive()
                ? evt.get("event").getAsString()
                : "";
        String botName = evt.has("bot") && evt.get("bot").isJsonPrimitive()
                ? evt.get("bot").getAsString()
                : "";
        if (botName.isEmpty()) return;

        BotInstance bot = bots.get(botName.toLowerCase());
        if (bot == null) return;

        switch (eventName) {
            case "status" -> {
                String state = evt.has("state") ? evt.get("state").getAsString() : "";
                bot.status = state.toUpperCase();
                if (evt.has("detail") && evt.get("detail").isJsonPrimitive()) {
                    bot.lastError = evt.get("detail").getAsString();
                }
                if ("PLAYING".equalsIgnoreCase(state)) {
                    bot.hasSpawned = true;
                    if (bot.tpHerePending.compareAndSet(true, false)) {
                        scheduler.schedule(() -> sendTpHere(bot.name), 500, TimeUnit.MILLISECONDS);
                    }
                    bot.refreshStatus().exceptionally(e -> null);
                }
            }
            case "container_opened" -> {
                if (evt.has("windowId") && evt.get("windowId").isJsonPrimitive()) {
                    bot.openContainerWindowId = evt.get("windowId").getAsInt();
                }
            }
            case "container_closed" -> {
                bot.openContainerWindowId = 0;
                bot.openContainerTitle = "";
                bot.lastContainer = BotContainerData.closed();
            }
            case "bot_removed" -> {
                bot.status = "STOPPED";
                bots.remove(botName.toLowerCase());
            }
            default -> {
            }
        }
    }

    /**
     * Spawns an offline headless bot inside the shared {@code Mcc.BotServer} daemon.
     *
     * @param rawName       bot username (prefix from config applied if set)
     * @param tpHereOnJoin  if true, automatically sends {@code /tpahere <bot>} when the bot joins
     * @return error message if spawn failed synchronously, or null on success
     */
    public String spawn(String rawName, boolean tpHereOnJoin) {
        ModConfig cfg = ModConfig.get();
        if (!cfg.isMccPathValid()) {
            return "Mcc.BotServer 路径未配置或文件不存在，请先打开 /cbot config 配置。";
        }

        String serverAddress = resolveCurrentServerAddress();
        if (serverAddress == null) {
            return "当前未连接到多人服务器（或局域网世界）。";
        }

        String botName = resolveFullName(rawName);
        if (!botName.matches("[A-Za-z0-9_]{1,16}")) {
            return "假人名不合法（仅支持 1-16 位字母、数字、下划线）。";
        }

        String key = botName.toLowerCase();
        BotInstance existing = bots.get(key);
        if (existing != null && existing.isAlive()) {
            if (tpHereOnJoin) {
                sendTpHere(botName);
            }
            return "假人 '" + botName + "' 已在运行中。";
        }

        Minecraft mc = Minecraft.getInstance();
        String ownerName = mc.player != null ? mc.player.getGameProfile().name() : "";
        List<String> allowList = ownerName.isBlank() ? List.of() : List.of(ownerName);

        BotInstance instance = new BotInstance(botName, serverAddress, tpHereOnJoin);
        bots.put(key, instance);

        notifyPlayer("§a[MCCBot] §f正在启动离线假人 §e" + botName
                + (tpHereOnJoin ? " §7(进服后自动 /tpahere)" : " §7(路标模式/原地驻留)"));

        CompletableFuture.runAsync(() -> {
            String daemonErr = ensureDaemonConnected();
            if (daemonErr != null) {
                bots.remove(key, instance);
                instance.status = "EXITED";
                notifyPlayer("§c[MCCBot] §f" + daemonErr);
                return;
            }

            BotControlClient client = daemonClient;
            if (client == null || !client.isConnected()) {
                bots.remove(key, instance);
                instance.status = "EXITED";
                notifyPlayer("§c[MCCBot] §f守护进程未连接。");
                return;
            }

            client.spawnBot(
                    botName,
                    serverAddress,
                    cfg.autoAcceptTpa,
                    cfg.autoAcceptTpa,
                    allowList,
                    cfg.autoReconnect
            ).whenComplete((json, err) -> {
                if (err != null) {
                    bots.remove(key, instance);
                    instance.status = "EXITED";
                    notifyPlayer("§c[MCCBot] §f启动假人 " + botName + " 失败: " + err.getMessage());
                } else if (json != null) {
                    instance.updateFromStatus(json);
                }
            });
        });

        return null;
    }

    public void sendTpHere(String botName) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            LocalPlayer player = mc.player;
            if (player != null && player.connection != null) {
                player.connection.sendCommand("tpahere " + botName);
                notifyPlayer("§b[MCCBot] §f已发送 §e/tpahere " + botName);
            }
        });
    }

    public void sendTpHereAll() {
        List<String> names = new ArrayList<>();
        for (BotInstance bot : bots.values()) {
            if (bot.isAlive()) {
                names.add(bot.name);
            }
        }
        if (names.isEmpty()) {
            notifyPlayer("§e[MCCBot] §f当前没有运行中的假人。");
            return;
        }

        int delay = ModConfig.get().tpHereDelayMs;
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            scheduler.schedule(() -> sendTpHere(name), (long) i * delay, TimeUnit.MILLISECONDS);
        }
        notifyPlayer("§a[MCCBot] §f正在批量发送 /tpahere 给 §e" + names.size() + " §f个假人...");
    }

    public void kill(String rawName) {
        BotInstance bot = getBot(rawName);
        if (bot == null) {
            notifyPlayer("§c[MCCBot] §f未找到假人: " + rawName);
            return;
        }
        bots.remove(bot.name.toLowerCase());
        bot.status = "STOPPED";
        BotControlClient client = daemonClient;
        if (client != null && client.isConnected()) {
            client.killBot(bot.name).exceptionally(e -> null);
        }
        notifyPlayer("§e[MCCBot] §f已下线假人 §e" + bot.name);
    }

    public void killAll() {
        int count = bots.size();
        for (BotInstance bot : bots.values()) {
            bot.status = "STOPPED";
        }
        bots.clear();
        BotControlClient client = daemonClient;
        if (client != null && client.isConnected()) {
            client.killAll().exceptionally(e -> null);
        }
        notifyPlayer("§e[MCCBot] §f已下线全部假人 (" + count + ")。");
    }

    public void shutdownAll() {
        for (BotInstance bot : bots.values()) {
            bot.status = "STOPPED";
        }
        bots.clear();
        synchronized (daemonLock) {
            stopDaemonLocked();
        }
        scheduler.shutdownNow();
    }

    private void stopDaemonLocked() {
        BotControlClient client = daemonClient;
        daemonClient = null;
        if (client != null) {
            if (client.isConnected()) {
                try {
                    client.shutdown().get(800, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                }
            }
            client.close();
        }

        Process proc = daemonProcess;
        daemonProcess = null;
        if (proc != null && proc.isAlive()) {
            proc.destroy();
            try {
                if (!proc.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                proc.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }
    }

    private void pollAliveBots() {
        if (bots.isEmpty()) {
            return;
        }
        if (!isDaemonConnected()) {
            if (!isDaemonRunning()) {
                for (BotInstance bot : bots.values()) {
                    bot.status = "EXITED";
                }
            }
            return;
        }

        BotControlClient client = daemonClient;
        if (client == null) return;

        client.listBots().thenAccept(data -> {
            if (!data.has("bots") || !data.get("bots").isJsonArray()) return;
            for (JsonElement elem : data.getAsJsonArray("bots")) {
                if (!elem.isJsonObject()) continue;
                JsonObject obj = elem.getAsJsonObject();
                String name = obj.has("bot") && obj.get("bot").isJsonPrimitive()
                        ? obj.get("bot").getAsString()
                        : "";
                BotInstance bot = bots.get(name.toLowerCase());
                if (bot != null) {
                    bot.updateFromStatus(obj);
                }
            }
        }).exceptionally(e -> null);
    }

    private static int findFreePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        } catch (IOException ex) {
            return -1;
        }
    }

    public static void notifyPlayer(String message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.sendSystemMessage(Component.literal(message));
            }
        });
    }
}
