package com.mccfakeplayer.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Persisted client configuration stored at {@code .minecraft/config/mccfakeplayer.json}.
 */
public final class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
            .getConfigDir()
            .resolve("mccfakeplayer.json");

    /** Path to Mcc.BotServer executable (e.g. Mcc.BotServer.exe, Mcc.BotServer, or Mcc.BotServer.dll). */
    public String mccPath = "";

    /** Optional prefix prepended when spawning bots via GUI/commands. */
    public String botPrefix = "";

    /** Whether spawning a bot defaults to sending /tpahere automatically (false is safer for waypoint bots). */
    public boolean defaultTpHere = false;

    /** Delay in milliseconds between batch /tpahere commands. */
    public int tpHereDelayMs = 400;

    /** Stagger delay in milliseconds between bots during batch one-click restore (helps avoid server connection-throttle). */
    public int batchSpawnDelayMs = 1200;

    /** Whether bots auto-accept incoming /tpa requests. */
    public boolean autoAcceptTpa = true;

    /** Whether ANY player can /tpa to bots (public waypoint mode). When false, only owner + tpaAllowList can /tpa. */
    public boolean allowAllTpa = true;

    /** Whether bots auto-accept /tpahere requests (restricted to owner + tpaAllowList unless '*' is specified). */
    public boolean autoAcceptTpahere = true;

    /** Extra trusted player names allowed to /tpahere bots (and /tpa when allowAllTpa=false), comma/space-separated. */
    public String tpaAllowList = "";

    /** Whether spawned bots should auto-reconnect on disconnect. */
    public boolean autoReconnect = false;

    /** Server command used to open a bot's Ender Chest container GUI (default: /enderchest). */
    public String enderChestCommand = "/enderchest";

    /** GCA-style in-world interaction: right-click a managed bot for inventory, Shift+right-click for ender chest. */
    public boolean rightClickBotGui = true;

    /** Extra CLI arguments passed to Mcc.BotServer (optional, whitespace-separated). */
    public String extraArgs = "";

    private static ModConfig instance;

    public static ModConfig get() {
        if (instance == null) {
            instance = load();
        }
        return instance;
    }

    public static ModConfig load() {
        try {
            if (Files.isRegularFile(CONFIG_PATH)) {
                String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
                ModConfig loaded = GSON.fromJson(json, ModConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            }
        } catch (Exception ignored) {
        }
        ModConfig defaults = new ModConfig();
        defaults.save();
        return defaults;
    }

    public void sanitize() {
        if (mccPath == null) mccPath = "";
        if (botPrefix == null) botPrefix = "";
        if (tpaAllowList == null) tpaAllowList = "";
        if (extraArgs == null) extraArgs = "";
        if (enderChestCommand == null || enderChestCommand.isBlank()) {
            enderChestCommand = "/enderchest";
        } else {
            enderChestCommand = enderChestCommand.trim();
            if (!enderChestCommand.startsWith("/")) {
                enderChestCommand = "/" + enderChestCommand;
            }
        }
        tpHereDelayMs = Math.max(50, Math.min(10_000, tpHereDelayMs));
        batchSpawnDelayMs = Math.max(0, Math.min(30_000, batchSpawnDelayMs));
    }

    public boolean isWildcardTpaAllowList() {
        for (String token : parseExtraTpaAllowList()) {
            if ("*".equals(token)) {
                return true;
            }
        }
        return false;
    }

    public List<String> parseExtraTpaAllowList() {
        if (tpaAllowList == null || tpaAllowList.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String part : tpaAllowList.split("[,，;；\\s]+")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    public void save() {
        sanitize();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    /**
     * Resolves the launch command prefix for {@link ProcessBuilder} from {@link #mccPath}.
     * Handles direct executables ({@code Mcc.BotServer.exe}/{@code Mcc.BotServer}), {@code dotnet <dll>},
     * and bare {@code .dll} paths.
     */
    public List<String> resolveLaunchPrefix() {
        String trimmed = mccPath == null ? "" : mccPath.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }

        List<String> cmd = new ArrayList<>();
        String lower = trimmed.toLowerCase();
        if (lower.startsWith("dotnet ")) {
            cmd.add("dotnet");
            String rest = trimmed.substring(7).trim();
            if (!rest.isEmpty()) {
                cmd.add(stripQuotes(rest));
            }
        } else {
            String unquoted = stripQuotes(trimmed);
            if (unquoted.toLowerCase().endsWith(".dll")) {
                cmd.add("dotnet");
            }
            cmd.add(unquoted);
        }
        return cmd;
    }

    public boolean isMccPathValid() {
        List<String> prefix = resolveLaunchPrefix();
        if (prefix.isEmpty()) {
            return false;
        }
        if (prefix.get(0).equals("dotnet")) {
            return prefix.size() >= 2 && Files.isRegularFile(Path.of(prefix.get(1)));
        }
        return Files.isRegularFile(Path.of(prefix.get(0)));
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2) {
            if ((value.startsWith("\"") && value.endsWith("\""))
                    || (value.startsWith("'") && value.endsWith("'"))) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
