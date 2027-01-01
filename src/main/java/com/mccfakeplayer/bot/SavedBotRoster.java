package com.mccfakeplayer.bot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Persists per-server bot rosters (names, last coordinates, and Carpet runtime actions)
 * to {@code .minecraft/config/mccfakeplayer-bots.json} so parked bots can go offline and
 * come back online in-place with a single click across updates or restarts.
 */
public final class SavedBotRoster {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final Pattern LOG_SPAWNED = Pattern.compile("\\[Daemon\\] Spawned bot '([^']+)' -> (.+)$");
    private static final Pattern LOG_REMOVED = Pattern.compile("\\[Daemon\\] Removed bot '([^']+)' \\(([^)]+)\\)");

    private final Path rosterPath;

    public SavedBotRoster() {
        this(FabricLoader.getInstance().getConfigDir().resolve("mccfakeplayer-bots.json"));
    }

    SavedBotRoster(Path rosterPath) {
        this.rosterPath = rosterPath;
    }

    public static final class RosterFile {
        public int version = 1;
        public Map<String, ServerRoster> servers = new LinkedHashMap<>();
    }

    public static final class ServerRoster {
        public String serverAddress = "";
        public String savedAt = "";
        public List<SavedBotEntry> bots = new ArrayList<>();
    }

    public static final class SavedBotEntry {
        public String name = "";
        public String attackMode = "stopped";
        public String useMode = "stopped";
        public boolean sneaking = false;
        public boolean hasPos = false;
        public double x = 0;
        public double y = 0;
        public double z = 0;

        public SavedBotEntry() {
        }

        public static SavedBotEntry fromInstance(BotInstance bot) {
            SavedBotEntry entry = new SavedBotEntry();
            entry.name = bot.name;
            entry.attackMode = sanitizeMode(bot.attackMode);
            entry.useMode = sanitizeMode(bot.useMode);
            entry.sneaking = bot.sneaking;
            entry.hasPos = bot.hasSpawned;
            entry.x = bot.x;
            entry.y = bot.y;
            entry.z = bot.z;
            return entry;
        }

        public static SavedBotEntry minimal(String name) {
            SavedBotEntry entry = new SavedBotEntry();
            entry.name = name;
            return entry;
        }

        public SavedBotEntry copy() {
            SavedBotEntry c = new SavedBotEntry();
            c.name = this.name;
            c.attackMode = sanitizeMode(this.attackMode);
            c.useMode = sanitizeMode(this.useMode);
            c.sneaking = this.sneaking;
            c.hasPos = this.hasPos;
            c.x = this.x;
            c.y = this.y;
            c.z = this.z;
            return c;
        }

        public boolean hasActionsToRestore() {
            return sneaking
                    || parseActionSpec(attackMode) != null
                    || parseActionSpec(useMode) != null;
        }

        public String formattedPosition() {
            if (!hasPos) {
                return "-";
            }
            return String.format(Locale.ROOT, "%.1f, %.1f, %.1f", x, y, z);
        }

        public String actionSummary() {
            List<String> parts = new ArrayList<>(3);
            if (parseActionSpec(attackMode) != null) {
                parts.add("攻:" + attackMode);
            }
            if (parseActionSpec(useMode) != null) {
                parts.add("用:" + useMode);
            }
            if (sneaking) {
                parts.add("潜行");
            }
            return parts.isEmpty() ? "" : String.join(" ", parts);
        }
    }

    public record ActionSpec(String mode, int intervalTicks, int offsetTicks) {
    }

    private RosterFile data = new RosterFile();

    public synchronized boolean existsOnDisk() {
        return Files.isRegularFile(rosterPath);
    }

    public synchronized void load() {
        if (!Files.isRegularFile(rosterPath)) {
            this.data = new RosterFile();
            return;
        }
        try {
            String json = Files.readString(rosterPath, StandardCharsets.UTF_8);
            RosterFile loaded = GSON.fromJson(json, RosterFile.class);
            if (loaded != null) {
                sanitize(loaded);
                this.data = loaded;
                return;
            }
        } catch (Exception ignored) {
        }
        this.data = new RosterFile();
    }

    public synchronized void save() {
        sanitize(this.data);
        try {
            if (rosterPath.getParent() != null) {
                Files.createDirectories(rosterPath.getParent());
            }
            String json = GSON.toJson(this.data);
            Path tmp = rosterPath.resolveSibling(rosterPath.getFileName() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, rosterPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, rosterPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
        }
    }

    public synchronized List<SavedBotEntry> getForServer(String serverAddress) {
        String key = normalizeServerKey(serverAddress);
        if (key.isEmpty()) {
            return List.of();
        }
        ServerRoster roster = data.servers.get(key);
        if (roster == null || roster.bots == null || roster.bots.isEmpty()) {
            return List.of();
        }
        List<SavedBotEntry> copy = new ArrayList<>(roster.bots.size());
        for (SavedBotEntry e : roster.bots) {
            copy.add(e.copy());
        }
        return Collections.unmodifiableList(copy);
    }

    public synchronized SavedBotEntry findForServer(String serverAddress, String botName) {
        if (botName == null || botName.isBlank()) {
            return null;
        }
        String key = normalizeServerKey(serverAddress);
        ServerRoster roster = data.servers.get(key);
        if (roster == null || roster.bots == null) {
            return null;
        }
        String target = botName.trim();
        for (SavedBotEntry e : roster.bots) {
            if (e.name.equalsIgnoreCase(target)) {
                return e.copy();
            }
        }
        return null;
    }

    public synchronized int countForServer(String serverAddress) {
        String key = normalizeServerKey(serverAddress);
        if (key.isEmpty()) {
            return 0;
        }
        ServerRoster roster = data.servers.get(key);
        return roster == null || roster.bots == null ? 0 : roster.bots.size();
    }

    public synchronized int totalCount() {
        int total = 0;
        for (ServerRoster roster : data.servers.values()) {
            if (roster != null && roster.bots != null) {
                total += roster.bots.size();
            }
        }
        return total;
    }

    public synchronized boolean hasServer(String serverAddress) {
        return countForServer(serverAddress) > 0;
    }

    /**
     * Replaces the saved bot list for {@code serverAddress} with {@code entries}.
     */
    public synchronized int replaceServerBots(String serverAddress, List<SavedBotEntry> entries) {
        String key = normalizeServerKey(serverAddress);
        if (key.isEmpty()) {
            return 0;
        }
        Map<String, SavedBotEntry> dedup = new LinkedHashMap<>();
        for (SavedBotEntry entry : entries) {
            if (entry == null || entry.name == null || entry.name.isBlank()) {
                continue;
            }
            SavedBotEntry cleaned = entry.copy();
            cleaned.name = cleaned.name.trim();
            dedup.put(cleaned.name.toLowerCase(Locale.ROOT), cleaned);
        }

        ServerRoster roster = new ServerRoster();
        roster.serverAddress = serverAddress.trim();
        roster.savedAt = OffsetDateTime.now().toString();
        roster.bots = new ArrayList<>(dedup.values());
        data.servers.put(key, roster);
        save();
        return roster.bots.size();
    }

    /**
     * Merges {@code entries} into the saved bot list for {@code serverAddress},
     * updating matching bot names in place and preserving other saved bots.
     */
    public synchronized int mergeServerBots(String serverAddress, List<SavedBotEntry> entries) {
        String key = normalizeServerKey(serverAddress);
        if (key.isEmpty()) {
            return 0;
        }
        ServerRoster existing = data.servers.get(key);
        Map<String, SavedBotEntry> merged = new LinkedHashMap<>();
        if (existing != null && existing.bots != null) {
            for (SavedBotEntry old : existing.bots) {
                if (old != null && old.name != null && !old.name.isBlank()) {
                    merged.put(old.name.trim().toLowerCase(Locale.ROOT), old.copy());
                }
            }
        }
        for (SavedBotEntry entry : entries) {
            if (entry == null || entry.name == null || entry.name.isBlank()) {
                continue;
            }
            SavedBotEntry cleaned = entry.copy();
            cleaned.name = cleaned.name.trim();
            String botKey = cleaned.name.toLowerCase(Locale.ROOT);
            SavedBotEntry prev = merged.get(botKey);
            if (prev != null && !cleaned.hasPos && prev.hasPos) {
                cleaned.hasPos = true;
                cleaned.x = prev.x;
                cleaned.y = prev.y;
                cleaned.z = prev.z;
            }
            merged.put(botKey, cleaned);
        }

        ServerRoster roster = new ServerRoster();
        roster.serverAddress = serverAddress.trim();
        roster.savedAt = OffsetDateTime.now().toString();
        roster.bots = new ArrayList<>(merged.values());
        data.servers.put(key, roster);
        save();
        return roster.bots.size();
    }

    public synchronized boolean addManualBot(String serverAddress, String name) {
        String key = normalizeServerKey(serverAddress);
        if (key.isEmpty() || name == null || name.isBlank()) {
            return false;
        }
        String cleanName = name.trim();
        ServerRoster roster = data.servers.computeIfAbsent(key, k -> {
            ServerRoster r = new ServerRoster();
            r.serverAddress = serverAddress.trim();
            return r;
        });
        for (SavedBotEntry existing : roster.bots) {
            if (existing.name.equalsIgnoreCase(cleanName)) {
                return false;
            }
        }
        roster.bots.add(SavedBotEntry.minimal(cleanName));
        roster.savedAt = OffsetDateTime.now().toString();
        save();
        return true;
    }

    public synchronized boolean removeBot(String serverAddress, String botName) {
        String key = normalizeServerKey(serverAddress);
        ServerRoster roster = data.servers.get(key);
        if (roster == null || roster.bots == null || botName == null || botName.isBlank()) {
            return false;
        }
        String target = botName.trim();
        boolean removed = roster.bots.removeIf(e -> e.name.equalsIgnoreCase(target));
        if (removed) {
            roster.savedAt = OffsetDateTime.now().toString();
            if (roster.bots.isEmpty()) {
                data.servers.remove(key);
            }
            save();
        }
        return removed;
    }

    public synchronized int clearServer(String serverAddress) {
        String key = normalizeServerKey(serverAddress);
        ServerRoster removed = data.servers.remove(key);
        int count = removed != null && removed.bots != null ? removed.bots.size() : 0;
        if (count > 0) {
            save();
        }
        return count;
    }

    /**
     * Recovers active bots from the last daemon session in {@code .minecraft/mcc-bots/bot-server.log}.
     * Helpful when upgrading from an older version that did not yet write {@code mccfakeplayer-bots.json}.
     *
     * @param logFile           path to {@code bot-server.log}
     * @param overwriteExisting if false, skips servers that already have saved entries
     * @return number of bots imported
     */
    public synchronized int importFromBotServerLog(Path logFile, boolean overwriteExisting) {
        if (logFile == null || !Files.isRegularFile(logFile)) {
            return 0;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(logFile, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return 0;
        }

        record LogBot(String name, String serverAddress) {}

        Map<String, LogBot> active = new LinkedHashMap<>();
        Map<String, LogBot> lastBatch = new LinkedHashMap<>();

        for (String line : lines) {
            if (line.contains("[BotServer] Listening on ")) {
                active.clear();
                lastBatch.clear();
                continue;
            }
            Matcher spawnMatcher = LOG_SPAWNED.matcher(line);
            if (spawnMatcher.find()) {
                String name = spawnMatcher.group(1).trim();
                String server = spawnMatcher.group(2).trim();
                if (!name.isEmpty() && !server.isEmpty()) {
                    active.put(name.toLowerCase(Locale.ROOT), new LogBot(name, server));
                    lastBatch.clear();
                }
                continue;
            }
            Matcher removeMatcher = LOG_REMOVED.matcher(line);
            if (removeMatcher.find()) {
                String name = removeMatcher.group(1).trim();
                String reason = removeMatcher.group(2).trim().toLowerCase(Locale.ROOT);
                if (("shutdown".equals(reason) || "kill_all".equals(reason))
                        && lastBatch.isEmpty() && !active.isEmpty()) {
                    lastBatch = new LinkedHashMap<>(active);
                }
                active.remove(name.toLowerCase(Locale.ROOT));
            }
        }

        // Prefer lastBatch when a batch shutdown/kill_all started (even if terminated mid-way before all bots logged removal).
        Map<String, LogBot> recovered = !lastBatch.isEmpty() ? lastBatch : active;
        if (recovered.isEmpty()) {
            return 0;
        }

        Map<String, String> keyToRawServer = new LinkedHashMap<>();
        Map<String, List<SavedBotEntry>> byServer = new LinkedHashMap<>();
        for (LogBot lb : recovered.values()) {
            String key = normalizeServerKey(lb.serverAddress());
            if (key.isEmpty()) {
                continue;
            }
            keyToRawServer.putIfAbsent(key, lb.serverAddress());
            byServer.computeIfAbsent(key, k -> new ArrayList<>()).add(SavedBotEntry.minimal(lb.name()));
        }

        int importedCount = 0;
        for (Map.Entry<String, List<SavedBotEntry>> entry : byServer.entrySet()) {
            String key = entry.getKey();
            String rawAddr = keyToRawServer.get(key);
            if (!overwriteExisting && hasServer(rawAddr)) {
                continue;
            }
            if (overwriteExisting) {
                importedCount += mergeServerBots(rawAddr, entry.getValue());
            } else {
                importedCount += replaceServerBots(rawAddr, entry.getValue());
            }
        }
        return importedCount;
    }

    public static String normalizeServerKey(String address) {
        if (address == null) {
            return "";
        }
        String s = address.trim().toLowerCase(Locale.ROOT);
        if (s.endsWith(":25565")) {
            int lastColon = s.lastIndexOf(':');
            String host = s.substring(0, lastColon);
            if (!host.isEmpty() && (!host.contains(":") || (host.startsWith("[") && host.endsWith("]")))) {
                s = host;
            }
        }
        return s;
    }

    /**
     * Parses persisted Carpet action labels ({@code continuous}, {@code interval:12}, {@code interval:12+2})
     * back into RPC arguments, or returns {@code null} when no persistent action should be restored.
     */
    public static ActionSpec parseActionSpec(String modeLabel) {
        if (modeLabel == null) {
            return null;
        }
        String trimmed = modeLabel.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty() || "stopped".equals(trimmed) || "once".equals(trimmed) || "idle".equals(trimmed)) {
            return null;
        }
        if ("continuous".equals(trimmed)) {
            return new ActionSpec("continuous", 1, 0);
        }
        if (trimmed.startsWith("interval:")) {
            String rest = trimmed.substring("interval:".length());
            int plusIdx = rest.indexOf('+');
            try {
                if (plusIdx > 0) {
                    int ticks = Math.max(1, Math.min(1200, Integer.parseInt(rest.substring(0, plusIdx).trim())));
                    int offset = Math.max(0, Math.min(1200, Integer.parseInt(rest.substring(plusIdx + 1).trim())));
                    return new ActionSpec("interval", ticks, offset);
                } else {
                    int ticks = Math.max(1, Math.min(1200, Integer.parseInt(rest.trim())));
                    return new ActionSpec("interval", ticks, 0);
                }
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String sanitizeMode(String mode) {
        return parseActionSpec(mode) != null ? mode.trim().toLowerCase(Locale.ROOT) : "stopped";
    }

    private static void sanitize(RosterFile file) {
        if (file.version <= 0) {
            file.version = 1;
        }
        if (file.servers == null) {
            file.servers = new LinkedHashMap<>();
            return;
        }
        Map<String, ServerRoster> cleaned = new LinkedHashMap<>();
        for (Map.Entry<String, ServerRoster> entry : file.servers.entrySet()) {
            ServerRoster r = entry.getValue();
            if (r == null) continue;
            String addr = (r.serverAddress != null && !r.serverAddress.isBlank())
                    ? r.serverAddress.trim()
                    : entry.getKey();
            String key = normalizeServerKey(addr);
            if (key.isEmpty()) continue;

            r.serverAddress = addr;
            if (r.savedAt == null) r.savedAt = "";
            if (r.bots == null) {
                r.bots = new ArrayList<>();
            } else {
                List<SavedBotEntry> valid = new ArrayList<>(r.bots.size());
                for (SavedBotEntry b : r.bots) {
                    if (b != null && b.name != null && !b.name.isBlank()) {
                        SavedBotEntry copy = b.copy();
                        copy.name = copy.name.trim();
                        valid.add(copy);
                    }
                }
                r.bots = valid;
            }
            if (!r.bots.isEmpty()) {
                cleaned.put(key, r);
            }
        }
        file.servers = cleaned;
    }
}
