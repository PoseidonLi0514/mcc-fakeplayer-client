package com.mccfakeplayer.command;

import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.config.ModConfig;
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
                        .then(ClientCommands.literal("tpahere").executes(ctx -> {
                            BotManager.get().sendTpHereAll();
                            return 1;
                        }))
                        .then(ClientCommands.literal("stop").executes(ctx -> {
                            for (BotInstance bot : BotManager.get().allBots()) {
                                bot.control.stopAll();
                            }
                            ctx.getSource().sendFeedback(Component.literal("§e[MCCBot] §f已停止所有假人的攻击/使用动作。"));
                            return 1;
                        }))
                        .then(ClientCommands.literal("kill").executes(ctx -> {
                            BotManager.get().killAll();
                            return 1;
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
                                        doSpawn(ctx.getSource(), StringArgumentType.getString(ctx, "name"), false))))
                        .then(ClientCommands.literal("tpahere").executes(ctx -> {
                            String raw = StringArgumentType.getString(ctx, "name");
                            BotInstance bot = BotManager.get().getBot(raw);
                            BotManager.get().sendTpHere(bot != null ? bot.name : raw);
                            return 1;
                        }))
                        .then(ClientCommands.literal("look")
                                .then(ClientCommands.literal("here").executes(ctx -> {
                                    BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                                    LocalPlayer player = Minecraft.getInstance().player;
                                    if (bot == null || player == null) return 0;
                                    bot.control.lookAt(player.getX(), player.getEyeY(), player.getZ())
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
                                        .then(ClientCommands.argument("x", DoubleArgumentType.doubleArg())
                                                .then(ClientCommands.argument("y", DoubleArgumentType.doubleArg())
                                                        .then(ClientCommands.argument("z", DoubleArgumentType.doubleArg())
                                                                .executes(ctx -> {
                                                                    BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                                                                    if (bot == null) return 0;
                                                                    double x = DoubleArgumentType.getDouble(ctx, "x");
                                                                    double y = DoubleArgumentType.getDouble(ctx, "y");
                                                                    double z = DoubleArgumentType.getDouble(ctx, "z");
                                                                    bot.control.lookAt(x, y, z)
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
                                                    bot.control.look(yaw, pitch)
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
                        .then(ClientCommands.literal("stop").executes(ctx -> {
                            BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                            if (bot == null) return 0;
                            bot.control.stopAll();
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
                        .then(ClientCommands.literal("kill").executes(ctx -> {
                            BotManager.get().kill(StringArgumentType.getString(ctx, "name"));
                            return 1;
                        }))
                        .then(ClientCommands.literal("cmd")
                                .then(ClientCommands.argument("command", StringArgumentType.greedyString()).executes(ctx -> {
                                    BotInstance bot = requireBot(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
                                    if (bot == null) return 0;
                                    String command = StringArgumentType.getString(ctx, "command");
                                    bot.control.sendCommand(command)
                                            .whenComplete((j, e) -> BotManager.notifyPlayer(
                                                    e == null ? "§a[MCCBot] §f已发送指令到 §e" + bot.name : "§c[MCCBot] §f" + e.getMessage()));
                                    return 1;
                                })))));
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
        var fut = isAttack ? bot.control.attack(mode, ticks) : bot.control.use(mode, ticks);
        fut.whenComplete((j, e) -> {
            String action = isAttack ? "attack" : "use";
            BotManager.notifyPlayer(e == null
                    ? "§a[MCCBot] §f已设置 §e" + bot.name + " §f" + action + " = §b" + mode + ("interval".equals(mode) ? ":" + ticks : "")
                    : "§c[MCCBot] §f" + e.getMessage());
        });
        return 1;
    }

    private static int doCopyLook(FabricClientCommandSource source, String name) {
        BotInstance bot = requireBot(source, name);
        LocalPlayer player = Minecraft.getInstance().player;
        if (bot == null || player == null) return 0;
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        bot.control.look(yaw, pitch)
                .whenComplete((j, e) -> BotManager.notifyPlayer(
                        e == null
                                ? String.format("§a[MCCBot] §f已同步你的视角到 §e%s §7(yaw=%.1f, pitch=%.1f)", bot.name, yaw, pitch)
                                : "§c[MCCBot] §f" + e.getMessage()));
        return 1;
    }

    private static int doLookEntity(FabricClientCommandSource source, String name, String typeFilter) {
        BotInstance bot = requireBot(source, name);
        if (bot == null) return 0;
        bot.control.lookEntity(typeFilter, 4.5)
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

    public static void sendLookAtCrosshair(BotInstance bot) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (bot == null || player == null) return;

        HitResult hit = mc.hitResult;
        if (hit == null || hit.getType() == HitResult.Type.MISS) {
            hit = player.pick(64.0, 1.0F, false);
        }
        Vec3 target = (hit != null && hit.getType() != HitResult.Type.MISS)
                ? hit.getLocation()
                : player.getEyePosition().add(player.getLookAngle().scale(10.0));

        bot.control.lookAt(target.x, target.y, target.z)
                .whenComplete((j, e) -> BotManager.notifyPlayer(
                        e == null
                                ? String.format("§a[MCCBot] §f已让 §e%s §f看向你的准星点 §7(%.1f, %.1f, %.1f)", bot.name, target.x, target.y, target.z)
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
        if (bot == null || !bot.isAlive()) {
            source.sendError(Component.literal("[MCCBot] 未找到运行中的假人: " + name));
            return null;
        }
        return bot;
    }
}
