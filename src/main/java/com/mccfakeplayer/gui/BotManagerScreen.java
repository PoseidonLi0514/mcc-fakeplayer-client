package com.mccfakeplayer.gui;

import com.mccfakeplayer.bot.BotControlClient;
import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Manager screen for spawning offline bots (waypoint/TP), batch /tpahere, aiming,
 * opening GCA-style Inventory & Ender Chest GUIs, and disconnecting bots.
 */
public final class BotManagerScreen extends Screen {
    private final Screen parent;
    private EditBox spawnNameBox;
    private String message = "";
    private int messageColor = 0xFFAAAAAA;
    private int lastBotCount = -1;

    public BotManagerScreen(Screen parent) {
        super(Component.translatable("screen.mccfakeplayer.manager.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        rebuildWidgets();
    }

    private void rebuildLayout() {
        this.clearWidgets();
        int centerX = this.width / 2;
        int topY = 34;

        this.spawnNameBox = new EditBox(this.font, centerX - 196, topY, 120, 20, Component.literal("Bot Name"));
        this.spawnNameBox.setMaxLength(16);
        this.spawnNameBox.setHint(Component.literal("假人名称"));
        this.addRenderableWidget(this.spawnNameBox);

        this.addRenderableWidget(Button.builder(Component.literal("召唤(路标)"), btn -> spawnBot(false))
                .bounds(centerX - 72, topY, 72, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("召唤并TP"), btn -> spawnBot(true))
                .bounds(centerX + 4, topY, 68, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("全部TP过来"), btn -> BotManager.get().sendTpHereAll())
                .bounds(centerX + 76, topY, 86, 20).build());

        List<BotInstance> bots = new ArrayList<>(BotManager.get().allBots());
        this.lastBotCount = bots.size();

        int y = 66;
        int maxRows = Math.max(1, (this.height - 110) / 24);
        for (int i = 0; i < Math.min(bots.size(), maxRows); i++) {
            BotInstance bot = bots.get(i);
            int rowY = y + i * 24;

            this.addRenderableWidget(Button.builder(Component.literal("TP"), btn -> BotManager.get().sendTpHere(bot.name))
                    .bounds(centerX - 36, rowY, 24, 20).build());

            this.addRenderableWidget(Button.builder(Component.literal("看准星"), btn ->
                    com.mccfakeplayer.command.BotCommands.sendLookAtCrosshair(bot))
                    .bounds(centerX - 10, rowY, 38, 20).build());

            this.addRenderableWidget(Button.builder(Component.literal("同视角"), btn -> {
                Minecraft mc = Minecraft.getInstance();
                BotControlClient client = bot.daemon();
                if (mc.player != null && client != null && client.isConnected()) {
                    client.look(bot.name, mc.player.getYRot(), mc.player.getXRot());
                }
            }).bounds(centerX + 30, rowY, 38, 20).build());

            this.addRenderableWidget(Button.builder(Component.literal("背包"), btn ->
                    Minecraft.getInstance().gui.setScreen(new BotInventoryScreen(this, bot)))
                    .bounds(centerX + 70, rowY, 30, 20).build());

            this.addRenderableWidget(Button.builder(Component.literal("末影箱"), btn ->
                    Minecraft.getInstance().gui.setScreen(new BotEnderChestScreen(this, bot)))
                    .bounds(centerX + 102, rowY, 38, 20).build());

            this.addRenderableWidget(Button.builder(Component.literal("停"), btn -> {
                BotControlClient client = bot.daemon();
                if (client != null && client.isConnected()) {
                    client.stopAll(bot.name);
                }
            }).bounds(centerX + 142, rowY, 24, 20).build());

            this.addRenderableWidget(Button.builder(Component.literal("§c杀"), btn -> {
                BotManager.get().kill(bot.name);
                rebuildLayout();
            }).bounds(centerX + 168, rowY, 26, 20).build());
        }

        int bottomY = this.height - 28;
        this.addRenderableWidget(Button.builder(Component.literal("配置服务端路径"), btn ->
                Minecraft.getInstance().gui.setScreen(new MccConfigScreen(this)))
                .bounds(centerX - 196, bottomY, 114, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("全部下线"), btn -> {
            BotManager.get().killAll();
            rebuildLayout();
        }).bounds(centerX - 74, bottomY, 80, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("刷新"), btn -> rebuildLayout())
                .bounds(centerX + 16, bottomY, 64, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("关闭"), btn -> this.onClose())
                .bounds(centerX + 90, bottomY, 80, 20).build());
    }

    @Override
    protected void rebuildWidgets() {
        rebuildLayout();
    }

    private void spawnBot(boolean tpHere) {
        String name = this.spawnNameBox.getValue().trim();
        if (name.isEmpty()) {
            this.message = "✗ 请输入假人名称";
            this.messageColor = 0xFFFF5555;
            return;
        }
        String err = BotManager.get().spawn(name, tpHere);
        if (err != null) {
            this.message = "✗ " + err;
            this.messageColor = 0xFFFF5555;
        } else {
            this.message = "✓ 正在启动: " + name;
            this.messageColor = 0xFF55FF55;
            this.spawnNameBox.setValue("");
            rebuildLayout();
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (BotManager.get().allBots().size() != this.lastBotCount) {
            rebuildLayout();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, 0xC0101010);
        int centerX = this.width / 2;
        String daemonBadge = BotManager.get().isDaemonConnected() ? " §a[守护进程在线]" : " §7[守护进程未启动]";
        graphics.centeredText(this.font, Component.literal(this.title.getString() + daemonBadge), centerX, 12, 0xFFFFFFFF);

        List<BotInstance> bots = new ArrayList<>(BotManager.get().allBots());
        if (bots.isEmpty()) {
            graphics.centeredText(this.font, Component.literal("§7暂无运行中的假人，请在上方输入名称并召唤。右键假人开背包 / Shift+右键开末影箱。"),
                    centerX, 90, 0xFFAAAAAA);
        } else {
            int y = 66;
            int maxRows = Math.max(1, (this.height - 110) / 24);
            for (int i = 0; i < Math.min(bots.size(), maxRows); i++) {
                BotInstance bot = bots.get(i);
                int rowY = y + i * 24;
                String statusColor = "PLAYING".equals(bot.status) ? "§a" : "EXITED".equals(bot.status) ? "§c" : "§e";
                String line = "§f" + bot.name + " " + statusColor + "[" + bot.status + "] §7" + bot.formattedPosition();
                graphics.text(this.font, Component.literal(line), centerX - 196, rowY + 6, 0xFFFFFFFF);
            }
        }

        if (!this.message.isEmpty()) {
            graphics.centeredText(this.font, Component.literal(this.message), centerX, this.height - 44, this.messageColor);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(this.parent);
    }
}
