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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Manages the single shared lightweight {@code Mcc.BotServer} multi-bot daemon process,
 * all active offline fake players hosted inside it, and the persisted per-server bot roster
 * used for one-click offline / one-click in-place restore.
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
    private final ExecutorService daemonExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcc-fakeplayer-daemon");
        t.setDaemon(true);
        return t;
    });
    private final Path botsRoot = FabricLoader.getInstance().getGameDir().resolve("mcc-bots");
    private final SavedBotRoster roster = new SavedBotRoster();
    private final Set<String> restoredServersThisSession = ConcurrentHashMap.newKeySet();
    private final AtomicLong batchGeneration = new AtomicLong(0);
    private final AtomicInteger pendingBatchSpawns = new AtomicInteger(0);

    private volatile Process daemonProcess;
    private volatile BotControlClient daemonClient;
    private volatile int autoImportedFromLogCount = 0;

    private BotManager() {
        roster.load();
        if (!roster.existsOnDisk()) {
            // Migrate bots from the previous session's bot-server.log BEFORE any new daemon overwrites it.
            this.autoImportedFromLogCount = roster.importFromBotServerLog(botsRoot.resolve("bot-server.log"), false);
        }
        scheduler.scheduleAtFixedRate(this::pollAliveBots, 2, 2, TimeUnit.SECONDS);
    }

    public static BotManager get() {
        return INSTANCE;
    }

    public SavedBotRoster roster() {
        return roster;
    }

    public int getAutoImportedFromLogCount() {
        return autoImportedFromLogCount;
    }

    public void clearAutoImportedNotice() {
        this.autoImportedFromLogCount = 0;
    }

    public int getPendingBatchSpawns() {
        return pendingBatchSpawns.get();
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

    public List<BotInstance> sortedBots() {
        List<BotInstance> list = new ArrayList<>(bots.values());
        list.sort(Comparator.comparing(b -> b.name.toLowerCase(Locale.ROOT)));
        return list;
    }

    public BotInstance getBot(String name) {
        if (name == null) return null;
        BotInstance direct = bots.get(name.toLowerCase(Locale.ROOT));
        if (direct != null) return direct;
        ModConfig cfg = ModConfig.get();
        if (!cfg.botPrefix.isEmpty()) {
            return bots.get((cfg.botPrefix + name).toLowerCase(Locale.ROOT));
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

    public List<SavedBotRoster.SavedBotEntry> getSavedBotsForCurrentServer() {
        String addr = resolveCurrentServerAddress();
        return addr == null ? List.of() : roster.getForServer(addr);
    }

    public List<SavedBotRoster.SavedBotEntry> getOfflineSavedBotsForCurrentServer() {
        List<SavedBotRoster.SavedBotEntry> saved = getSavedBotsForCurrentServer();
        if (saved.isEmpty()) {
            return List.of();
        }
        ModConfig cfg = ModConfig.get();
        List<SavedBotRoster.SavedBotEntry> offline = new ArrayList<>();
        for (SavedBotRoster.SavedBotEntry entry : saved) {
            BotInstance live = bots.get(entry.name.toLowerCase(Locale.ROOT));
            if (live == null || !live.isAlive() || (live.isDisconnected() && !cfg.autoReconnect)) {
                offline.add(entry);
            }
        }
        return offline;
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

        BotInstance bot = bots.get(botName.toLowerCase(Locale.ROOT));
        if (bot == null) return;

        switch (eventName) {
            case "status" -> {
                String state = evt.has("state") ? evt.get("state").getAsString() : "";
                bot.status = state.toUpperCase(Locale.ROOT);
                if (evt.has("detail") && evt.get("detail").isJsonPrimitive()) {
                    bot.lastError = evt.get("detail").getAsString();
                }
                if ("PLAYING".equalsIgnoreCase(state)) {
                    bot.hasSpawned = true;
                    triggerPostJoinActions(bot);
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
                bots.remove(botName.toLowerCase(Locale.ROOT), bot);
            }
            default -> {
            }
        }
    }

    private void triggerPostJoinActions(BotInstance bot) {
        if (bot.tpHerePending.compareAndSet(true, false)) {
            scheduler.schedule(() -> sendTpHere(bot.name), 500, TimeUnit.MILLISECONDS);
        }
        if (bot.restorePending.compareAndSet(true, false)) {
            String atk = bot.restoreAttackMode;
            String use = bot.restoreUseMode;
            boolean sneak = bot.restoreSneaking;
            scheduler.schedule(() -> applyRestoredActions(bot, atk, use, sneak), 600, TimeUnit.MILLISECONDS);
        }
    }

    private void applyRestoredActions(BotInstance bot, String attackMode, String useMode, boolean sneaking) {
        if (!bot.isAlive() || bot.isDisconnected()) {
            return;
        }
        BotControlClient client = daemonClient;
        if (client == null || !client.isConnected()) {
            return;
        }

        List<String> restored = new ArrayList<>(3);
        if (sneaking) {
            client.sneak(bot.name, true).exceptionally(e -> null);
            restored.add("潜行");
        }
        SavedBotRoster.ActionSpec atk = SavedBotRoster.parseActionSpec(attackMode);
        if (atk != null) {
            client.attack(bot.name, atk.mode(), atk.intervalTicks(), atk.offsetTicks()).exceptionally(e -> null);
            restored.add("attack:" + attackMode);
        }
        SavedBotRoster.ActionSpec use = SavedBotRoster.parseActionSpec(useMode);
        if (use != null) {
            client.use(bot.name, use.mode(), use.intervalTicks(), use.offsetTicks()).exceptionally(e -> null);
            restored.add("use:" + useMode);
        }
        if (!restored.isEmpty()) {
            bot.refreshStatus().exceptionally(e -> null);
            notifyPlayer("§b[MCCBot] §f已恢复 §e" + bot.name + " §f动作: §7" + String.join(", ", restored));
        }
    }

    /**
     * Spawns an offline headless bot inside the shared {@code Mcc.BotServer} daemon.
     *
     * @param rawName      bot username (prefix from config applied if set)
     * @param tpHereOnJoin if true, automatically sends {@code /tpahere <bot>} when the bot joins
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

        return spawnValidated(botName, serverAddress, tpHereOnJoin, null, -1L, true);
    }

    /**
     * Spawns a single bot from the current server's saved roster in waypoint/stay mode
     * (never sends {@code /tpahere}) and restores its saved Carpet runtime actions.
     *
     * @return error message on synchronous failure, or null on success
     */
    public String onlineSingleSaved(String rawName) {
        ModConfig cfg = ModConfig.get();
        if (!cfg.isMccPathValid()) {
            return "Mcc.BotServer 路径未配置或文件不存在，请先打开 /cbot config 配置。";
        }

        String serverAddress = resolveCurrentServerAddress();
        if (serverAddress == null) {
            return "当前未连接到多人服务器（或局域网世界）。";
        }

        SavedBotRoster.SavedBotEntry entry = roster.findForServer(serverAddress, rawName);
        if (entry == null) {
            return "已保存名单中未找到假人: " + rawName;
        }
        return spawnValidated(entry.name, serverAddress, false, entry, -1L, true);
    }

    private String spawnValidated(
            String botName,
            String serverAddress,
            boolean tpHereOnJoin,
            SavedBotRoster.SavedBotEntry restoreEntry,
            long expectedBatchGen,
            boolean notifyStart) {
        ModConfig cfg = ModConfig.get();
        String key = botName.toLowerCase(Locale.ROOT);
        BotInstance existing = bots.get(key);
        boolean replaceDisconnected = false;
        if (existing != null && existing.isAlive()) {
            if (existing.isDisconnected() && !cfg.autoReconnect) {
                replaceDisconnected = true;
            } else {
                if (tpHereOnJoin) {
                    sendTpHere(botName);
                }
                return "假人 '" + botName + "' 已在运行中。";
            }
        }

        List<String> tpaAllowList = resolveTpaAllowList(cfg);
        List<String> tpahereAllowList = resolveTpahereAllowList(cfg);

        BotInstance instance = new BotInstance(botName, serverAddress, tpHereOnJoin);
        if (restoreEntry != null) {
            instance.setPendingRestore(restoreEntry);
        }
        bots.put(key, instance);

        if (notifyStart) {
            String suffix = tpHereOnJoin
                    ? " §7(进服后自动 /tpahere)"
                    : (restoreEntry != null && restoreEntry.hasActionsToRestore()
                    ? " §7(原地恢复 + " + restoreEntry.actionSummary() + ")"
                    : " §7(路标模式/原地驻留)");
            notifyPlayer("§a[MCCBot] §f正在启动离线假人 §e" + botName + suffix);
        }

        boolean killOldFirst = replaceDisconnected;
        daemonExecutor.execute(() -> {
            if (expectedBatchGen >= 0 && batchGeneration.get() != expectedBatchGen) {
                bots.remove(key, instance);
                instance.status = "STOPPED";
                return;
            }

            String daemonErr = ensureDaemonConnected();
            if (daemonErr != null) {
                bots.remove(key, instance);
                instance.status = "EXITED";
                notifyPlayer("§c[MCCBot] §f" + daemonErr);
                return;
            }

            if (expectedBatchGen >= 0 && batchGeneration.get() != expectedBatchGen) {
                bots.remove(key, instance);
                instance.status = "STOPPED";
                return;
            }

            BotControlClient client = daemonClient;
            if (client == null || !client.isConnected()) {
                bots.remove(key, instance);
                instance.status = "EXITED";
                notifyPlayer("§c[MCCBot] §f守护进程未连接。");
                return;
            }

            if (killOldFirst) {
                try {
                    client.killBot(botName).get(1500, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                }
            }

            client.spawnBot(
                    botName,
                    serverAddress,
                    cfg.autoAcceptTpa,
                    cfg.autoAcceptTpahere,
                    tpaAllowList,
                    tpahereAllowList,
                    cfg.autoReconnect
            ).whenComplete((json, err) -> {
                if (err != null) {
                    bots.remove(key, instance);
                    instance.status = "EXITED";
                    notifyPlayer("§c[MCCBot] §f启动假人 " + botName + " 失败: " + err.getMessage());
                } else if (json != null) {
                    instance.updateFromStatus(json);
                    if ("PLAYING".equalsIgnoreCase(instance.status) && instance.hasSpawned) {
                        triggerPostJoinActions(instance);
                    }
                }
            });
        });

        return null;
    }

    /**
     * Live-updates TPA / TPAHERE allowlists and toggles on all currently running bots.
     */
    public void pushTpaConfigToDaemon() {
        BotControlClient client = daemonClient;
        if (client == null || !client.isConnected()) {
            return;
        }
        ModConfig cfg = ModConfig.get();
        client.setTpaConfig(
                cfg.autoAcceptTpa,
                cfg.autoAcceptTpahere,
                resolveTpaAllowList(cfg),
                resolveTpahereAllowList(cfg)
        ).exceptionally(e -> null);
    }

    private static List<String> buildTrustedTpaNames(ModConfig cfg) {
        Map<String, String> dedup = new LinkedHashMap<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            String owner = mc.player.getGameProfile().name();
            if (owner != null && !owner.isBlank()) {
                dedup.put(owner.toLowerCase(Locale.ROOT), owner);
            }
        }
        for (String extra : cfg.parseExtraTpaAllowList()) {
            if (!"*".equals(extra)) {
                dedup.putIfAbsent(extra.toLowerCase(Locale.ROOT), extra);
            }
        }
        return new ArrayList<>(dedup.values());
    }

    private static List<String> resolveTpaAllowList(ModConfig cfg) {
        if (cfg.allowAllTpa || cfg.isWildcardTpaAllowList()) {
            return List.of();
        }
        return buildTrustedTpaNames(cfg);
    }

    private static List<String> resolveTpahereAllowList(ModConfig cfg) {
        if (cfg.isWildcardTpaAllowList()) {
            return List.of();
        }
        return buildTrustedTpaNames(cfg);
    }

    /**
     * Saves all currently running bots into {@code config/mccfakeplayer-bots.json}
     * without disconnecting them.
     *
     * @return number of bots saved
     */
    public int saveCurrentRoster() {
        List<BotInstance> active = collectActiveBots();
        if (active.isEmpty()) {
            String addr = resolveCurrentServerAddress();
            int existing = addr == null ? 0 : roster.countForServer(addr);
            notifyPlayer("§e[MCCBot] §f当前没有运行中的假人（当前服务器已保留 §e" + existing + " §f个已保存假人）。");
            return 0;
        }

        boolean wasRestoring = pendingBatchSpawns.get() > 0;
        int saved = persistBotsGroupedByServer(active, !wasRestoring);
        notifyPlayer("§a[MCCBot] §f已保存 §e" + saved + " §f个假人到名单（config/mccfakeplayer-bots.json）。");
        return saved;
    }

    /**
     * One-click offline: saves all currently running bots (names, coordinates, and active Carpet actions),
     * disconnects every bot cleanly, and shuts down {@code Mcc.BotServer} so the executable is unlocked
     * for updates.
     *
     * @return number of bots taken offline
     */
    public int offlineAll() {
        boolean wasRestoring = pendingBatchSpawns.get() > 0;
        long gen = cancelPendingBatch();

        List<BotInstance> active = collectActiveBots();
        int offlineCount = bots.size();
        int savedCount = 0;
        if (!active.isEmpty()) {
            savedCount = persistBotsGroupedByServer(active, !wasRestoring);
        }

        for (BotInstance bot : bots.values()) {
            bot.status = "STOPPED";
        }
        bots.clear();

        String currentAddr = resolveCurrentServerAddress();
        int preservedForServer = currentAddr == null ? roster.totalCount() : roster.countForServer(currentAddr);
        int finalSavedCount = savedCount;

        if (offlineCount > 0) {
            notifyPlayer("§e[MCCBot] §f已保存 §e" + finalSavedCount + " §f个假人，正在全部下线并停止 Mcc.BotServer...");
        } else if (isDaemonRunning()) {
            notifyPlayer("§e[MCCBot] §f正在停止 Mcc.BotServer（保留当前服务器 §e" + preservedForServer + " §f个已保存假人）...");
        } else {
            notifyPlayer("§e[MCCBot] §f当前没有运行中的假人（已保留 §e" + preservedForServer + " §f个已保存假人）。");
            return 0;
        }

        daemonExecutor.execute(() -> {
            if (batchGeneration.get() != gen) {
                return;
            }
            synchronized (daemonLock) {
                stopDaemonLocked();
            }
            if (offlineCount > 0) {
                notifyPlayer("§a[MCCBot] §f全部假人已下线且 Mcc.BotServer 已停止。可直接替换更新文件，后续点击「一键上线」或输入 §e/cbot all online §f即可原地恢复。");
            } else {
                notifyPlayer("§a[MCCBot] §fMcc.BotServer 已停止（保留 §e" + preservedForServer + " §f个已保存假人）。");
            }
        });

        return offlineCount;
    }

    /**
     * One-click online: restores all saved (currently offline) bots for the current server
     * in waypoint/stay mode (never sends {@code /tpahere}) with staggered login delay,
     * and restores their saved {@code sneaking}/{@code attack}/{@code use} actions.
     *
     * @return error message if nothing could be started, or null on success
     */
    public String onlineAll() {
        ModConfig cfg = ModConfig.get();
        if (!cfg.isMccPathValid()) {
            return "Mcc.BotServer 路径未配置或文件不存在，请先打开 /cbot config 配置。";
        }

        String serverAddress = resolveCurrentServerAddress();
        if (serverAddress == null) {
            return "当前未连接到多人服务器（或局域网世界）。";
        }

        List<SavedBotRoster.SavedBotEntry> saved = roster.getForServer(serverAddress);
        if (saved.isEmpty()) {
            int otherTotal = roster.totalCount();
            if (otherTotal > 0) {
                return "当前服务器 (" + serverAddress + ") 暂无已保存假人（其他服务器共有 " + otherTotal + " 个）。";
            }
            return "当前没有已保存的假人名单。请先召唤假人后点击「一键下线」或「保存名单」。";
        }

        List<SavedBotRoster.SavedBotEntry> toSpawn = getOfflineSavedBotsForCurrentServer();
        if (toSpawn.isEmpty()) {
            return "已保存的 " + saved.size() + " 个假人已全部在线。";
        }

        restoredServersThisSession.add(SavedBotRoster.normalizeServerKey(serverAddress));
        long gen = batchGeneration.incrementAndGet();
        pendingBatchSpawns.set(toSpawn.size());

        int delayMs = Math.max(0, cfg.batchSpawnDelayMs);
        notifyPlayer("§a[MCCBot] §f正在一键恢复上线 §e" + toSpawn.size()
                + " §f个假人 §7(原地路标模式，间隔 " + delayMs + "ms)...");

        for (int i = 0; i < toSpawn.size(); i++) {
            SavedBotRoster.SavedBotEntry entry = toSpawn.get(i);
            long scheduledDelay = (long) i * delayMs;
            scheduler.schedule(() -> {
                if (batchGeneration.get() != gen) {
                    return;
                }
                pendingBatchSpawns.updateAndGet(v -> Math.max(0, v - 1));
                spawnValidated(entry.name, serverAddress, false, entry, gen, false);
            }, scheduledDelay, TimeUnit.MILLISECONDS);
        }

        return null;
    }

    /**
     * Imports active bots from {@code .minecraft/mcc-bots/bot-server.log} into the saved roster.
     */
    public int importFromLog() {
        int count = roster.importFromBotServerLog(botsRoot.resolve("bot-server.log"), true);
        if (count > 0) {
            this.autoImportedFromLogCount = 0;
            notifyPlayer("§a[MCCBot] §f已从 bot-server.log 导入 §e" + count + " §f个假人到保存名单。");
        } else {
            notifyPlayer("§e[MCCBot] §f未在 bot-server.log 中找到可导入的假人记录。");
        }
        return count;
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
        for (BotInstance bot : sortedBots()) {
            if (bot.isAlive() && !bot.isDisconnected()) {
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
        bots.remove(bot.name.toLowerCase(Locale.ROOT));
        bot.status = "STOPPED";
        BotControlClient client = daemonClient;
        if (client != null && client.isConnected()) {
            client.killBot(bot.name).exceptionally(e -> null);
        }
        notifyPlayer("§e[MCCBot] §f已下线假人 §e" + bot.name);
    }

    /**
     * Disconnects all running bots and stops {@code Mcc.BotServer} without overwriting the saved roster.
     */
    public void killAll() {
        long gen = cancelPendingBatch();
        int count = bots.size();
        for (BotInstance bot : bots.values()) {
            bot.status = "STOPPED";
        }
        bots.clear();
        notifyPlayer("§e[MCCBot] §f已下线全部假人 (" + count + ")，正在停止 Mcc.BotServer...");

        daemonExecutor.execute(() -> {
            if (batchGeneration.get() != gen) {
                return;
            }
            synchronized (daemonLock) {
                stopDaemonLocked();
            }
        });
    }

    public void shutdownAll() {
        boolean wasRestoring = pendingBatchSpawns.get() > 0;
        cancelPendingBatch();

        List<BotInstance> active = collectActiveBots();
        if (!active.isEmpty()) {
            persistBotsOnShutdown(active, wasRestoring);
        }

        for (BotInstance bot : bots.values()) {
            bot.status = "STOPPED";
        }
        bots.clear();
        synchronized (daemonLock) {
            stopDaemonLocked();
        }
        daemonExecutor.shutdownNow();
        scheduler.shutdownNow();
    }

    private long cancelPendingBatch() {
        long gen = batchGeneration.incrementAndGet();
        pendingBatchSpawns.set(0);
        return gen;
    }

    private List<BotInstance> collectActiveBots() {
        List<BotInstance> list = new ArrayList<>();
        for (BotInstance bot : sortedBots()) {
            if (!"STOPPED".equalsIgnoreCase(bot.status) && !"EXITED".equalsIgnoreCase(bot.status)) {
                list.add(bot);
            }
        }
        return list;
    }

    private int persistBotsGroupedByServer(List<BotInstance> active, boolean replace) {
        Map<String, String> keyToRawAddr = new LinkedHashMap<>();
        Map<String, List<SavedBotRoster.SavedBotEntry>> grouped = new LinkedHashMap<>();
        for (BotInstance bot : active) {
            String addr = bot.serverAddress != null && !bot.serverAddress.isBlank()
                    ? bot.serverAddress
                    : resolveCurrentServerAddress();
            if (addr == null || addr.isBlank()) continue;
            String key = SavedBotRoster.normalizeServerKey(addr);
            if (key.isEmpty()) continue;
            keyToRawAddr.putIfAbsent(key, addr);
            grouped.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(SavedBotRoster.SavedBotEntry.fromInstance(bot));
        }

        int total = 0;
        for (Map.Entry<String, List<SavedBotRoster.SavedBotEntry>> entry : grouped.entrySet()) {
            String rawAddr = keyToRawAddr.get(entry.getKey());
            if (replace) {
                total += roster.replaceServerBots(rawAddr, entry.getValue());
            } else {
                total += roster.mergeServerBots(rawAddr, entry.getValue());
            }
        }
        return total;
    }

    private void persistBotsOnShutdown(List<BotInstance> active, boolean wasRestoring) {
        Map<String, String> keyToRawAddr = new LinkedHashMap<>();
        Map<String, List<SavedBotRoster.SavedBotEntry>> grouped = new LinkedHashMap<>();
        for (BotInstance bot : active) {
            String addr = bot.serverAddress;
            if (addr == null || addr.isBlank()) continue;
            String key = SavedBotRoster.normalizeServerKey(addr);
            if (key.isEmpty()) continue;
            keyToRawAddr.putIfAbsent(key, addr);
            grouped.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(SavedBotRoster.SavedBotEntry.fromInstance(bot));
        }

        for (Map.Entry<String, List<SavedBotRoster.SavedBotEntry>> entry : grouped.entrySet()) {
            String key = entry.getKey();
            String rawAddr = keyToRawAddr.get(key);
            boolean shouldReplace = !wasRestoring
                    && (!roster.hasServer(rawAddr) || restoredServersThisSession.contains(key));
            if (shouldReplace) {
                roster.replaceServerBots(rawAddr, entry.getValue());
            } else {
                roster.mergeServerBots(rawAddr, entry.getValue());
            }
        }
    }

    private void stopDaemonLocked() {
        BotControlClient client = daemonClient;
        daemonClient = null;
        boolean shutdownSent = false;
        if (client != null) {
            if (client.isConnected()) {
                try {
                    client.shutdown().get(800, TimeUnit.MILLISECONDS);
                    shutdownSent = true;
                } catch (Exception ignored) {
                }
            }
            client.close();
        }

        Process proc = daemonProcess;
        daemonProcess = null;
        if (proc != null && proc.isAlive()) {
            try {
                // Give Mcc.BotServer time to cleanly disconnect all bots and flush logs before forcing termination.
                boolean exited = shutdownSent && proc.waitFor(4000, TimeUnit.MILLISECONDS);
                if (!exited && proc.isAlive()) {
                    proc.destroy();
                    if (!proc.waitFor(1500, TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly();
                    }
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
                BotInstance bot = bots.get(name.toLowerCase(Locale.ROOT));
                if (bot != null) {
                    bot.updateFromStatus(obj);
                    if ("PLAYING".equalsIgnoreCase(bot.status) && bot.hasSpawned) {
                        triggerPostJoinActions(bot);
                    }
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
