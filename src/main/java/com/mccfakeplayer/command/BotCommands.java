package com.mccfakeplayer.command;

import com.mccfakeplayer.bot.BotControlClient;
import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.bot.SavedBotRoster;
import com.mccfakeplayer.config.ModConfig;
import com.mccfakeplayer.gui.BotEnderChestScreen;
import com.mccfakeplayer.gui.BotInventoryScreen;
import com.mccfakeplayer.gui.BotManagerScreen;
import com.mccfakeplayer.gui.MccConfigScreen;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Collection;
import java.util.List;

/**
 * Registers client-side {@code /cbot <name> <action>} commands (matching Carpet's {@code /player <name> <action>} layout)
 * with tab-completion for active bot names.
 */
public final class BotCommands {
    private static final SuggestionProvider<FabricClientCommandSource> SUGGEST_BOTS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(
                    BotManager.get().allBots().stream()
                            .filter(BotInstance::isAlive)
                            .map(bot -> bot.name)
                            .toList(),
                    builder);

    private static final SuggestionProvider<FabricClientCommandSource> SUGGEST_SAVED_BOTS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(
                    BotManager.get().getSavedBotsForCurrentServer().stream()
                            .map(entry -> entry.name)
                            .toList(),
                    builder);

    private static final SuggestionProvider<FabricClientCommandSource> SUGGEST_ENTITY_TYPES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(
                    List.of(
                            "armor_stand",
                            "zombified_piglin",
                            "zombie",
                            "skeleton",
                            "creeper",
                            "blaze",
                            "wither_skeleton",
                            "enderman",
                            "iron_golem",
                            "villager",
                            "player"),
                    builder);

    private BotCommands() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(ClientCommands.literal("cbot")
                .executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.execute(() -> mc.gui.setScreen(new BotManagerScreen(null)));
                    return 1;
                })
                .then(ClientCommands.literal("gui").executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.execute(() -> mc.gui.setScreen(new BotManagerScreen(null)));
                    return 1;
                }))
                .then(ClientCommands.literal("config").executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.execute(() -> mc.gui.setScreen(new MccConfigScreen(null)));
                    return 1;
                }))
                .then(ClientCommands.literal("list").executes(ctx -> {
                    Collection<BotInstance> bots = BotManager.get().allBots();
                    if (bots.isEmpty()) {
                        ctx.getSource().sendFeedback(Component.literal("§e[MCCBot] §f当前没有运行中的假人。"));
                        return 0;
                    }
                    ctx.getSource().sendFeedback(Component.literal("§a[MCCBot] §f运行中的假人 (" + bots.size() + "):"));
                    for (BotInstance b : bots) {
                        ctx.getSource().sendFeedback(Component.literal(
                                "  §e" + b.name + " §7[" + b.status + "] 坐标: " + b.formattedPosition()
                                        + " 攻击:" + b.attackMode + "(" + b.lastAttack + ")"
                                        + " 使用:" + b.useMode + "(" + b.lastUse + ")"));
                    }
                    return bots.size();
                }))
                .then(ClientCommands.literal("all")
                        .then(ClientCommands.literal("offline").executes(ctx -> {
                            BotManager.get().offlineAll();
                            return 1;
                        }))
                        .then(ClientCommands.literal("online").executes(ctx -> {
                            String err = BotManager.get().onlineAll();
                            if (err != null) {
                                ctx.getSource().sendError(Component.literal("[MCCBot] " + err));
                                return 0;
                            }
                            return 1;
                        }))
                        .then(ClientCommands.literal("restore").executes(ctx -> {
                            String err = BotManager.get().onlineAll();
                            if (err != null) {
                                ctx.getSource().sendError(Component.literal("[MCCBot] " + err));
                                return 0;
                            }
                            return 1;
                        }))
                        .then(ClientCommands.literal("save").executes(ctx -> {
                            BotManager.get().saveCurrentRoster();
                            return 1;
                        }))
                        .then(ClientCommands.literal("tpahere").executes(ctx -> {
                            BotManager.get().sendTpHereAll();
                            return 1;
                        }))
                        .then(ClientCommands.literal("stop").executes(ctx -> {
                            BotControlClient client = BotManager.get().daemon();
                            if (client != null && client.isConnected()) {
                                for (BotInstance bot : BotManager.get().allBots()) {
                                    client.stopAll(bot.name);
                                }
                            }
                            ctx.getSource().sendFeedback(Component.literal("§e[MCCBot] §f已停止所有假人的攻击/使用动作。"));
                            return 1;
                        }))
                        .then(ClientCommands.literal("kill").executes(ctx -> {
                            BotManager.get().killAll();
                            return 1;
                        })))
                .then(ClientCommands.literal("saved")
                        .executes(ctx -> listSavedBots(ctx.getSource()))
                        .then(ClientCommands.literal("list").executes(ctx -> listSavedBots(ctx.getSource())))
                        .then(ClientCommands.literal("add")
                                .then(ClientCommands.argument("name", StringArgumentType.word()).executes(ctx -> {
                                    String addr = BotManager.get().resolveCurrentServerAddress();
                                    if (addr == null) {
                                        ctx.getSource().sendError(Component.literal("[MCCBot] 当前未连接到多人服务器。"));
                                        return 0;
                                    }
                                    String name = BotManager.get().resolveFullName(StringArgumentType.getString(ctx, "name"));
                                    if (!name.matches("[A-Za-z0-9_]{1,16}")) {
                                        ctx.getSource().sendError(Component.literal("[MCCBot] 假人名不合法（仅支持 1-16 位字母、数字、下划线）。"));
                                        return 0;
                                    }
                                    boolean added = BotManager.get().roster().addManualBot(addr, name);
                                    ctx.getSource().sendFeedback(Component.literal(added
                                            ? "§a[MCCBot] §f已添加 §e" + name + " §f到当前服务器的保存名单。"
                                            : "§e[MCCBot] §f假人 §e" + name + " §f已在保存名单中。"));
                                    return added ? 1 : 0;
                                })))
                        .then(ClientCommands.literal("remove")
                                .then(ClientCommands.argument("name", StringArgumentType.word())
                                        .suggests(SUGGEST_SAVED_BOTS)
                                        .executes(ctx -> {
                                            String addr = BotManager.get().resolveCurrentServerAddress();
                                            if (addr == null) {
                                                ctx.getSource().sendError(Component.literal("[MCCBot] 当前未连接到多人服务器。"));
                                                return 0;
                                            }
                                            String raw = StringArgumentType.getString(ctx, "name");
                                            boolean removed = BotManager.get().roster().removeBot(addr, raw);
                                            if (!removed) {
                                                String resolved = BotManager.get().resolveFullName(raw);
                                                if (!resolved.equals(raw)) {
                                                    removed = BotManager.get().roster().removeBot(addr, resolved);
                                                }
                                            }
                                            ctx.getSource().sendFeedback(Component.literal(removed
                                                    ? "§e[MCCBot] §f已从保存名单移除 §e" + raw
                                                    : "§c[MCCBot] §f保存名单中未找到 §e" + raw));
                                            return removed ? 1 : 0;
                                        })))
                        .then(ClientCommands.literal("clear").executes(ctx -> {
                            String addr = BotManager.get().resolveCurrentServerAddress();
                            if (addr == null) {
                                ctx.getSource().sendError(Component.literal("[MCCBot] 当前未连接到多人服务器。"));
                                return 0;
                            }
                            int cleared = BotManager.get().roster().clearServer(addr);
                            ctx.getSource().sendFeedback(Component.literal("§e[MCCBot] §f已清空当前服务器的保存名单 (" + cleared + ")。"));
                            return cleared;
                        }))
                        .then(ClientCommands.literal("importlog").executes(ctx -> {
                            return BotManager.get().importFromLog();
                        })))
                .then(ClientCommands.argument("name", StringArgumentType.word())
                        .suggests(SUGGEST_BOTS)
                        .then(ClientCommands.literal("spawn")
                                .executes(ctx -> doSpawn(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"),
                                        ModConfig.get().defaultTpHere))
                                .then(ClientCommands.literal("here").executes(ctx ->
                                        doSpawn(ctx.getSource(), StringArgumentType.getString(ctx, "name"), true)))
                                .then(ClientCommands.literal("tp").executes(ctx ->
                                        doSpawn(ctx.getSource(), StringArgumentType.getString(ctx, "name"), true)))
                                .then(ClientCommands.literal("stay").executes(ctx ->
                                        doSpawn(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false)))
                                .then(ClientCommands.literal("waypoint").executes(ctx ->
                                        doSpawn(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false))))
                        .then(ClientCommands.literal("tpahere").executes(ctx -> {
                            String raw = StringArgumentType.getString(ctx, "name");
                            BotInstance bot = BotManager.get().getBot(raw);
                            BotManager.get().sendTpHere(bot != null ? bot.name : raw);
                            return 1;
                        }))
                        .then(ClientCommands.literal("look")
                                .then(ClientCommands.literal("north").executes(ctx ->
                                        doLookDir(ctx.getSource(), StringArgumentType.getString(ctx, "name"), "north")))
                                .then(ClientCommands.literal("south").executes(ctx ->
                                        doLookDir(ctx.getSource(), StringArgumentType.getString(ctx, "name"), "south")))
                                .then(ClientCommands.literal("east").executes(ctx ->
                                        doLookDir(ctx.getSource(), StringArgumentType.getString(ctx, "name"), "east")))
                                .then(ClientCommands.literal("west").executes(ctx ->
                                        doLookDir(ctx.getSource(), StringArgumentType.getString(ctx, "name"), "west")))
                                .then(ClientCommands.literal("up").executes(ctx ->
                                        doLookDir(ctx.getSource(), StringArgumentType.getString(ctx, "name"), "up")))
                                .then(ClientCommands.literal("down").executes(ctx ->
                                        doLookDir(ctx.getSource(), StringArgumentType.getString(ctx, "name"), "down")))
                                .then(ClientCommands.literal("here").executes(ctx -> {
                                    BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                                    LocalPlayer player = Minecraft.getInstance().player;
                                    if (bot == null || player == null) return 0;
                                    bot.daemon().lookAt(bot.name, player.getX(), player.getEyeY(), player.getZ())
                                            .whenComplete((j, e) -> BotManager.notifyPlayer(
                                                    e == null ? "§a[MCCBot] §f已让 §e" + bot.name + " §f看向你。" : "§c[MCCBot] §f" + e.getMessage()));
                                    return 1;
                                }))
                                .then(ClientCommands.literal("copy").executes(ctx ->
                                        doCopyLook(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                .then(ClientCommands.literal("me").executes(ctx ->
                                        doCopyLook(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                .then(ClientCommands.literal("target").executes(ctx ->
                                        doLookAtCrosshair(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                .then(ClientCommands.literal("crosshair").executes(ctx ->
                                        doLookAtCrosshair(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                .then(ClientCommands.literal("aim").executes(ctx ->
                                        doLookAtCrosshair(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                .then(ClientCommands.literal("stand").executes(ctx ->
                                        doLookEntity(ctx.getSource(), StringArgumentType.getString(ctx, "name"), "armor_stand")))
                                .then(ClientCommands.literal("entity")
                                        .executes(ctx -> doLookEntity(ctx.getSource(), StringArgumentType.getString(ctx, "name"), ""))
                                        .then(ClientCommands.argument("type", StringArgumentType.word())
                                                .suggests(SUGGEST_ENTITY_TYPES)
                                                .executes(ctx -> doLookEntity(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        StringArgumentType.getString(ctx, "type")))))
                                .then(ClientCommands.literal("at")
                                        .then(ClientCommands.literal("target").executes(ctx ->
                                                doLookAtCrosshair(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                        .then(ClientCommands.literal("crosshair").executes(ctx ->
                                                doLookAtCrosshair(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                        .then(ClientCommands.literal("aim").executes(ctx ->
                                                doLookAtCrosshair(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
                                        .then(ClientCommands.literal("entity")
                                                .executes(ctx -> doLookEntity(ctx.getSource(), StringArgumentType.getString(ctx, "name"), ""))
                                                .then(ClientCommands.argument("type", StringArgumentType.word())
                                                        .suggests(SUGGEST_ENTITY_TYPES)
                                                        .executes(ctx -> doLookEntity(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "name"),
                                                                StringArgumentType.getString(ctx, "type")))))
                                        .then(ClientCommands.argument("x", DoubleArgumentType.doubleArg())
                                                .then(ClientCommands.argument("y", DoubleArgumentType.doubleArg())
                                                        .then(ClientCommands.argument("z", DoubleArgumentType.doubleArg())
                                                                .executes(ctx -> {
                                                                    BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                                                                    if (bot == null) return 0;
                                                                    double x = DoubleArgumentType.getDouble(ctx, "x");
                                                                    double y = DoubleArgumentType.getDouble(ctx, "y");
                                                                    double z = DoubleArgumentType.getDouble(ctx, "z");
                                                                    bot.daemon().lookAt(bot.name, x, y, z)
                                                                            .whenComplete((j, e) -> BotManager.notifyPlayer(
                                                                                    e == null ? "§a[MCCBot] §f已让 §e" + bot.name + " §f看向目标坐标。" : "§c[MCCBot] §f" + e.getMessage()));
                                                                    return 1;
                                                                })))))
                                .then(ClientCommands.argument("yaw", FloatArgumentType.floatArg(-180, 180))
                                        .then(ClientCommands.argument("pitch", FloatArgumentType.floatArg(-90, 90))
                                                .executes(ctx -> {
                                                    BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                                                    if (bot == null) return 0;
                                                    float yaw = FloatArgumentType.getFloat(ctx, "yaw");
                                                    float pitch = FloatArgumentType.getFloat(ctx, "pitch");
                                                    bot.daemon().look(bot.name, yaw, pitch)
                                                            .whenComplete((j, e) -> BotManager.notifyPlayer(
                                                                    e == null ? "§a[MCCBot] §f已设置 §e" + bot.name + " §f视角。" : "§c[MCCBot] §f" + e.getMessage()));
                                                    return 1;
                                                }))))
                        .then(ClientCommands.literal("attack")
                                .executes(ctx -> doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), true, "once", 1))
                                .then(ClientCommands.literal("once").executes(ctx ->
                                        doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), true, "once", 1)))
                                .then(ClientCommands.literal("continuous").executes(ctx ->
                                        doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), true, "continuous", 1)))
                                .then(ClientCommands.literal("stop").executes(ctx ->
                                        doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), true, "stop", 1)))
                                .then(ClientCommands.literal("interval")
                                        .then(ClientCommands.argument("ticks", IntegerArgumentType.integer(1, 1200))
                                                .executes(ctx -> doAction(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        true,
                                                        "interval",
                                                        IntegerArgumentType.getInteger(ctx, "ticks"))))))
                        .then(ClientCommands.literal("use")
                                .executes(ctx -> doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false, "once", 1))
                                .then(ClientCommands.literal("once").executes(ctx ->
                                        doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false, "once", 1)))
                                .then(ClientCommands.literal("continuous").executes(ctx ->
                                        doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false, "continuous", 1)))
                                .then(ClientCommands.literal("stop").executes(ctx ->
                                        doAction(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false, "stop", 1)))
                                .then(ClientCommands.literal("interval")
                                        .then(ClientCommands.argument("ticks", IntegerArgumentType.integer(1, 1200))
                                                .executes(ctx -> doAction(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        false,
                                                        "interval",
                                                        IntegerArgumentType.getInteger(ctx, "ticks"))))))
                        .then(ClientCommands.literal("sneak")
                                .executes(ctx -> doSneak(ctx.getSource(), StringArgumentType.getString(ctx, "name"), null))
                                .then(ClientCommands.literal("on").executes(ctx ->
                                        doSneak(ctx.getSource(), StringArgumentType.getString(ctx, "name"), true)))
                                .then(ClientCommands.literal("off").executes(ctx ->
                                        doSneak(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false))))
                        .then(ClientCommands.literal("unsneak").executes(ctx ->
                                doSneak(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false)))
                        .then(ClientCommands.literal("stop").executes(ctx -> {
                            BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                            if (bot == null) return 0;
                            bot.daemon().stopAll(bot.name);
                            ctx.getSource().sendFeedback(Component.literal("§e[MCCBot] §f已停止 §e" + bot.name + " §f的所有动作。"));
                            return 1;
                        }))
                        .then(ClientCommands.literal("inv").executes(ctx -> {
                            BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                            if (bot == null) return 0;
                            Minecraft mc = Minecraft.getInstance();
                            mc.execute(() -> mc.gui.setScreen(new BotInventoryScreen(null, bot)));
                            return 1;
                        }))
                        .then(ClientCommands.literal("ec").executes(ctx -> openEnderChest(ctx.getSource(),
                                StringArgumentType.getString(ctx, "name"))))
                        .then(ClientCommands.literal("enderchest").executes(ctx -> openEnderChest(ctx.getSource(),
                                StringArgumentType.getString(ctx, "name"))))
                        .then(ClientCommands.literal("kill").executes(ctx -> {
                            BotManager.get().kill(StringArgumentType.getString(ctx, "name"));
                            return 1;
                        }))
                        .then(ClientCommands.literal("cmd")
                                .then(ClientCommands.argument("command", StringArgumentType.greedyString()).executes(ctx -> {
                                    BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                                    if (bot == null) return 0;
                                    String command = StringArgumentType.getString(ctx, "command");
                                    bot.daemon().sendCommand(bot.name, command)
                                            .whenComplete((j, e) -> BotManager.notifyPlayer(
                                                    e == null ? "§a[MCCBot] §f已发送指令到 §e" + bot.name : "§c[MCCBot] §f" + e.getMessage()));
                                    return 1;
                                })))));
    }

    private static int listSavedBots(FabricClientCommandSource source) {
        String addr = BotManager.get().resolveCurrentServerAddress();
        if (addr == null) {
            source.sendError(Component.literal("[MCCBot] 当前未连接到多人服务器。"));
            return 0;
        }
        List<SavedBotRoster.SavedBotEntry> saved = BotManager.get().roster().getForServer(addr);
        if (saved.isEmpty()) {
            source.sendFeedback(Component.literal("§e[MCCBot] §f当前服务器 (" + addr + ") 暂无已保存的假人名单。"));
            return 0;
        }
        source.sendFeedback(Component.literal("§a[MCCBot] §f当前服务器已保存的假人 (" + saved.size() + ")，输入 §e/cbot all online §f一键原地恢复:"));
        for (SavedBotRoster.SavedBotEntry entry : saved) {
            BotInstance live = BotManager.get().getBot(entry.name);
            String state = live != null && live.isAlive() ? "§a[在线]" : "§7[离线]";
            String actions = entry.actionSummary();
            source.sendFeedback(Component.literal(
                    "  §e" + entry.name + " " + state + " §7坐标: " + entry.formattedPosition()
                            + (actions.isEmpty() ? "" : " §b[" + actions + "]")));
        }
        return saved.size();
    }

    private static int openEnderChest(FabricClientCommandSource source, String name) {
        BotInstance bot = requireBot(source, name);
        if (bot == null) return 0;
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.gui.setScreen(new BotEnderChestScreen(null, bot)));
        return 1;
    }

    private static int doSpawn(FabricClientCommandSource source, String name, boolean tpHere) {
        String err = BotManager.get().spawn(name, tpHere);
        if (err != null) {
            source.sendError(Component.literal("[MCCBot] " + err));
            return 0;
        }
        return 1;
    }

    private static int doAction(FabricClientCommandSource source, String name, boolean isAttack, String mode, int ticks) {
        BotInstance bot = requireBot(source, name);
        if (bot == null) return 0;
        var fut = isAttack
                ? bot.daemon().attack(bot.name, mode, ticks)
                : bot.daemon().use(bot.name, mode, ticks);
        fut.whenComplete((j, e) -> {
            String action = isAttack ? "attack" : "use";
            BotManager.notifyPlayer(e == null
                    ? "§a[MCCBot] §f已设置 §e" + bot.name + " §f" + action + " = §b" + mode + ("interval".equals(mode) ? ":" + ticks : "")
                    : "§c[MCCBot] §f" + e.getMessage());
        });
        return 1;
    }

    private static int doSneak(FabricClientCommandSource source, String name, Boolean enabled) {
        BotInstance bot = requireBot(source, name);
        if (bot == null) return 0;
        bot.daemon().sneak(bot.name, enabled).whenComplete((j, e) -> {
            if (e != null) {
                BotManager.notifyPlayer("§c[MCCBot] §f" + e.getMessage());
                return;
            }
            boolean state = j != null && j.has("sneaking") && j.get("sneaking").getAsBoolean();
            BotManager.notifyPlayer("§a[MCCBot] §e" + bot.name + " §f潜行状态: " + (state ? "§a开启" : "§7关闭"));
        });
        return 1;
    }

    private static int doLookDir(FabricClientCommandSource source, String name, String direction) {
        BotInstance bot = requireBot(source, name);
        if (bot == null) return 0;
        bot.daemon().lookDir(bot.name, direction)
                .whenComplete((j, e) -> BotManager.notifyPlayer(
                        e == null ? "§a[MCCBot] §f已让 §e" + bot.name + " §f朝向 §b" + direction : "§c[MCCBot] §f" + e.getMessage()));
        return 1;
    }

    private static int doCopyLook(FabricClientCommandSource source, String name) {
        BotInstance bot = requireBot(source, name);
        LocalPlayer player = Minecraft.getInstance().player;
        if (bot == null || player == null) return 0;
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        bot.daemon().look(bot.name, yaw, pitch)
                .whenComplete((j, e) -> BotManager.notifyPlayer(
                        e == null
                                ? String.format("§a[MCCBot] §f已同步你的视角到 §e%s §7(yaw=%.1f, pitch=%.1f)", bot.name, yaw, pitch)
                                : "§c[MCCBot] §f" + e.getMessage()));
        return 1;
    }

    private static int doLookEntity(FabricClientCommandSource source, String name, String typeFilter) {
        BotInstance bot = requireBot(source, name);
        if (bot == null) return 0;
        bot.daemon().lookEntity(bot.name, typeFilter, 8.0)
                .whenComplete((j, e) -> {
                    if (e != null) {
                        BotManager.notifyPlayer("§c[MCCBot] §f" + e.getMessage());
                        return;
                    }
                    String typeId = j.has("typeId") ? j.get("typeId").getAsString() : typeFilter;
                    BotManager.notifyPlayer("§a[MCCBot] §f已让 §e" + bot.name + " §f瞄准 §b" + typeId);
                });
        return 1;
    }

    /**
     * Makes the bot look at whatever the local player's crosshair is currently pointing at:
     * supports entities (up to 64 blocks away, aiming at their AABB center) as well as blocks.
     */
    public static void sendLookAtCrosshair(BotInstance bot) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        BotControlClient client = bot != null ? bot.daemon() : null;
        if (bot == null || player == null || client == null || !client.isConnected()) return;

        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 look = player.getViewVector(1.0F);
        double maxRange = 64.0;

        HitResult blockHit = player.pick(maxRange, 1.0F, false);
        double blockDistSq = blockHit != null && blockHit.getType() != HitResult.Type.MISS
                ? blockHit.getLocation().distanceToSqr(eye)
                : maxRange * maxRange;

        Vec3 end = eye.add(look.scale(Math.sqrt(blockDistSq)));
        AABB searchBox = player.getBoundingBox().expandTowards(look.scale(maxRange)).inflate(1.0);
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                player, eye, end, searchBox,
                e -> !e.isSpectator() && e.isPickable(),
                blockDistSq);

        Vec3 target;
        String desc;
        if (entityHit != null) {
            Entity hitEntity = entityHit.getEntity();
            target = hitEntity.getBoundingBox().getCenter();
            desc = "实体 " + hitEntity.getName().getString();
        } else if (mc.hitResult instanceof EntityHitResult directEntity) {
            Entity hitEntity = directEntity.getEntity();
            target = hitEntity.getBoundingBox().getCenter();
            desc = "实体 " + hitEntity.getName().getString();
        } else if (blockHit != null && blockHit.getType() != HitResult.Type.MISS) {
            target = blockHit.getLocation();
            desc = String.format("准星点 (%.1f, %.1f, %.1f)", target.x, target.y, target.z);
        } else {
            target = eye.add(look.scale(10.0));
            desc = String.format("准星方向 (%.1f, %.1f, %.1f)", target.x, target.y, target.z);
        }

        client.lookAt(bot.name, target.x, target.y, target.z)
                .whenComplete((j, e) -> BotManager.notifyPlayer(
                        e == null
                                ? "§a[MCCBot] §f已让 §e" + bot.name + " §f看向你的 §b" + desc
                                : "§c[MCCBot] §f" + e.getMessage()));
    }

    private static int doLookAtCrosshair(FabricClientCommandSource source, String name) {
        BotInstance bot = requireBot(source, name);
        if (bot == null) return 0;
        sendLookAtCrosshair(bot);
        return 1;
    }

    private static BotInstance requireBot(FabricClientCommandSource source, String name) {
        BotInstance bot = BotManager.get().getBot(name);
        if (bot == null || !bot.isAlive() || !bot.isConnected()) {
            source.sendError(Component.literal("[MCCBot] 未找到运行中的假人或守护进程未连接: " + name));
            return null;
        }
        return bot;
    }
}
