package com.mccfakeplayer.bot;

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
 * Manages spawned offline headless MCC 2.0 bot processes, batch {@code /tpahere},
 * status syncing, and clean shutdown.
 */
public final class BotManager {
    private static final BotManager INSTANCE = new BotManager();

    private final Map<String, BotInstance> bots = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "mcc-fakeplayer-manager");
        t.setDaemon(true);
        return t;
    });
    private final Path botsRoot = FabricLoader.getInstance().getGameDir().resolve("mcc-bots");

    private BotManager() {
        scheduler.scheduleAtFixedRate(this::pollAliveBots, 2, 2, TimeUnit.SECONDS);
    }

    public static BotManager get() {
        return INSTANCE;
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
     * Spawns an offline headless MCC bot connected to the current server.
     *
     * @param rawName       bot username (prefix from config applied if set)
     * @param tpHereOnJoin  if true, automatically sends {@code /tpahere <bot>} when the bot joins
     * @return error message if spawn failed synchronously, or null on success
     */
    public String spawn(String rawName, boolean tpHereOnJoin) {
        ModConfig cfg = ModConfig.get();
        List<String> launchPrefix = cfg.resolveLaunchPrefix();
        if (launchPrefix.isEmpty() || !cfg.isMccPathValid()) {
            return "MCC path is not configured or file does not exist. Open /cbot config first.";
        }

        String serverAddress = resolveCurrentServerAddress();
        if (serverAddress == null) {
            return "Not connected to a multiplayer server (or open LAN world).";
        }

        String botName = resolveFullName(rawName);
        if (!botName.matches("[A-Za-z0-9_]{1,16}")) {
            return "Invalid offline bot name (use 1-16 chars: letters, digits, underscore).";
        }

        String key = botName.toLowerCase();
        BotInstance existing = bots.get(key);
        if (existing != null && existing.isAlive()) {
            if (tpHereOnJoin) {
                sendTpHere(botName);
            }
            return "Bot '" + botName + "' is already running.";
        }

        int port = findFreePort();
        if (port <= 0) {
            return "Failed to allocate local control port.";
        }

        String token = UUID.randomUUID().toString().replace("-", "");
        Path configDir = botsRoot.resolve(botName);
        try {
            Files.createDirectories(configDir);
        } catch (IOException ex) {
            return "Failed to create bot config directory: " + ex.getMessage();
        }

        Minecraft mc = Minecraft.getInstance();
        String ownerName = mc.player != null ? mc.player.getGameProfile().name() : "";

        List<String> cmd = new ArrayList<>(launchPrefix);
        cmd.add(botName);
        cmd.add("-");
        cmd.add(serverAddress);
        cmd.add("--auth");
        cmd.add("offline");
        cmd.add("--configurations");
        cmd.add(configDir.toAbsolutePath().toString());
        cmd.add("--console.general.consolemode=classic");
        cmd.add("--console.autotpaccept.enabled=" + cfg.autoAcceptTpa);
        cmd.add("--console.autotpaccept.accepttpahere=" + cfg.autoAcceptTpa);
        if (!ownerName.isBlank()) {
            cmd.add("--console.autotpaccept.allowlist=" + ownerName);
        }
        cmd.add("--console.autotpaccept.delayms=0");
        if (cfg.autoReconnect) {
            cmd.add("--reconnect.enabled=true");
        }
        if (!cfg.extraArgs.isBlank()) {
            for (String extra : cfg.extraArgs.trim().split("\\s+")) {
                if (!extra.isBlank()) {
                    cmd.add(extra);
                }
            }
        }

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(configDir.toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(configDir.resolve("mcc-process.log").toFile());
        Map<String, String> env = pb.environment();
        env.put("MCC_FILE_INPUT", "1");
        env.put("MCC_INPUT_FILE", configDir.resolve("mcc_input.txt").toAbsolutePath().toString());
        env.put("MCC_BOT_CONTROL_PORT", String.valueOf(port));
        env.put("MCC_BOT_CONTROL_TOKEN", token);

        try {
            // Ensure input file exists so MCC file-input driver starts cleanly.
            Path inputFile = configDir.resolve("mcc_input.txt");
            if (!Files.exists(inputFile)) {
                Files.createFile(inputFile);
            }

            Process process = pb.start();
            BotInstance[] ref = new BotInstance[1];
            BotControlClient control = new BotControlClient(port, token, state -> {
                BotInstance b = ref[0];
                if (b == null) return;
                b.status = state.toUpperCase();
                if ("PLAYING".equalsIgnoreCase(state)) {
                    b.hasSpawned = true;
                    if (b.tpHerePending.compareAndSet(true, false)) {
                        scheduler.schedule(() -> sendTpHere(b.name), 500, TimeUnit.MILLISECONDS);
                    }
                    b.control.status().thenAccept(b::updateFromStatus).exceptionally(e -> null);
                }
            });

            BotInstance instance = new BotInstance(botName, serverAddress, configDir, process, control, tpHereOnJoin);
            ref[0] = instance;
            bots.put(key, instance);

            // Connect asynchronously as soon as MCC's loopback listener comes up.
            CompletableFuture.runAsync(() -> connectWithRetry(instance));

            notifyPlayer("§a[MCCBot] §f正在启动离线假人 §e" + botName
                    + (tpHereOnJoin ? " §7(进服后自动 /tpahere)" : " §7(保持在出生点/路标模式)"));
            return null;
        } catch (IOException ex) {
            return "Failed to launch MCC process: " + ex.getMessage();
        }
    }

    private void connectWithRetry(BotInstance bot) {
        long deadline = System.currentTimeMillis() + 30_000L;
        while (bot.isAlive() && System.currentTimeMillis() < deadline) {
            if (bot.control.connect(1000)) {
                bot.control.status().thenAccept(bot::updateFromStatus).exceptionally(e -> null);
                return;
            }
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                return;
            }
        }
        if (!bot.isAlive()) {
            bot.status = "EXITED";
        }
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
        stopBot(bot);
        bots.remove(bot.name.toLowerCase());
        notifyPlayer("§e[MCCBot] §f已关闭假人 §e" + bot.name);
    }

    public void killAll() {
        List<BotInstance> all = new ArrayList<>(bots.values());
        bots.clear();
        for (BotInstance bot : all) {
            stopBot(bot);
        }
        notifyPlayer("§e[MCCBot] §f已关闭全部假人 (" + all.size() + ")。");
    }

    public void shutdownAll() {
        List<BotInstance> all = new ArrayList<>(bots.values());
        bots.clear();
        for (BotInstance bot : all) {
            stopBot(bot);
        }
        scheduler.shutdownNow();
    }

    private void stopBot(BotInstance bot) {
        bot.status = "STOPPING";
        if (bot.control.isConnected()) {
            try {
                bot.control.quit().get(800, TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
        }
        bot.control.close();
        if (bot.process != null && bot.process.isAlive()) {
            bot.process.destroy();
            try {
                if (!bot.process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    bot.process.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                bot.process.destroyForcibly();
            }
        }
        bot.status = "STOPPED";
    }

    private void pollAliveBots() {
        for (BotInstance bot : bots.values()) {
            if (!bot.isAlive()) {
                bot.status = "EXITED";
                bot.control.close();
                continue;
            }
            if (bot.control.isConnected()) {
                bot.control.status().thenAccept(bot::updateFromStatus).exceptionally(e -> null);
            }
        }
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
