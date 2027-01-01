package com.mccfakeplayer.gui;

import com.mccfakeplayer.bot.BotControlClient;
import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.bot.SavedBotRoster;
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
 * opening GCA-style Inventory & Ender Chest GUIs, and one-click offline / online restore.
 */
public final class BotManagerScreen extends Screen {
    private sealed interface RowItem permits OnlineRow, SavedOfflineRow {}

    private record OnlineRow(BotInstance bot) implements RowItem {}

    private record SavedOfflineRow(SavedBotRoster.SavedBotEntry entry) implements RowItem {}

    private final Screen parent;
    private EditBox spawnNameBox;
    private String message = "";
    private int messageColor = 0xFFAAAAAA;
    private int scrollOffset = 0;
    private int lastOnlineCount = -1;
    private int lastOfflineSavedCount = -1;
    private boolean lastDaemonConnected = false;
    private List<RowItem> visibleRows = List.of();
    private int totalRowsCount = 0;

    public BotManagerScreen(Screen parent) {
        super(Component.translatable("screen.mccfakeplayer.manager.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int imported = BotManager.get().getAutoImportedFromLogCount();
        if (imported > 0 && this.message.isEmpty()) {
            this.message = "✓ 已自动从旧版日志导入 " + imported + " 个假人，点击「一键上线」即可原地恢复";
            this.messageColor = 0xFF55FF55;
            BotManager.get().clearAutoImportedNotice();
        }
        rebuildWidgets();
    }

    private List<RowItem> buildAllRows() {
        List<BotInstance> online = BotManager.get().sortedBots();
        List<SavedBotRoster.SavedBotEntry> offlineSaved = BotManager.get().getOfflineSavedBotsForCurrentServer();

        List<RowItem> all = new ArrayList<>(online.size() + offlineSaved.size());
        for (BotInstance bot : online) {
            all.add(new OnlineRow(bot));
        }
        for (SavedBotRoster.SavedBotEntry entry : offlineSaved) {
            all.add(new SavedOfflineRow(entry));
        }
        return all;
    }

    private int maxVisibleRows() {
        return Math.max(1, (this.height - 114) / 24);
    }

    private void rebuildLayout() {
        String prevInput = this.spawnNameBox != null ? this.spawnNameBox.getValue() : "";
        boolean inputFocused = this.spawnNameBox != null && this.spawnNameBox.isFocused();

        this.clearWidgets();
        int centerX = this.width / 2;
        int topY = 30;

        this.spawnNameBox = new EditBox(this.font, centerX - 196, topY, 120, 20, Component.literal("Bot Name"));
        this.spawnNameBox.setMaxLength(16);
        this.spawnNameBox.setHint(Component.literal("假人名称"));
        this.spawnNameBox.setValue(prevInput);
        this.addRenderableWidget(this.spawnNameBox);
        if (inputFocused) {
            this.setFocused(this.spawnNameBox);
        }

        this.addRenderableWidget(Button.builder(Component.literal("召唤(路标)"), btn -> spawnBot(false))
                .bounds(centerX - 72, topY, 72, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("召唤并TP"), btn -> spawnBot(true))
                .bounds(centerX + 4, topY, 68, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("全部TP过来"), btn -> BotManager.get().sendTpHereAll())
                .bounds(centerX + 76, topY, 118, 20).build());

        List<RowItem> allRows = buildAllRows();
        List<BotInstance> onlineBots = BotManager.get().sortedBots();
        List<SavedBotRoster.SavedBotEntry> offlineSaved = BotManager.get().getOfflineSavedBotsForCurrentServer();
        this.lastOnlineCount = onlineBots.size();
        this.lastOfflineSavedCount = offlineSaved.size();
        this.lastDaemonConnected = BotManager.get().isDaemonConnected();
        this.totalRowsCount = allRows.size();

        int maxRows = maxVisibleRows();
        int maxScroll = Math.max(0, allRows.size() - maxRows);
        this.scrollOffset = Math.max(0, Math.min(this.scrollOffset, maxScroll));

        int endIdx = Math.min(allRows.size(), this.scrollOffset + maxRows);
        this.visibleRows = new ArrayList<>(allRows.subList(this.scrollOffset, endIdx));

        int y = 60;
        for (int i = 0; i < this.visibleRows.size(); i++) {
            RowItem row = this.visibleRows.get(i);
            int rowY = y + i * 24;

            if (row instanceof OnlineRow(BotInstance bot)) {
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
            } else if (row instanceof SavedOfflineRow(SavedBotRoster.SavedBotEntry entry)) {
                this.addRenderableWidget(Button.builder(Component.literal("§a上线"), btn -> {
                    String err = BotManager.get().onlineSingleSaved(entry.name);
                    if (err != null) {
                        this.message = "✗ " + err;
                        this.messageColor = 0xFFFF5555;
                    } else {
                        this.message = "✓ 正在原地恢复: " + entry.name;
                        this.messageColor = 0xFF55FF55;
                        rebuildLayout();
                    }
                }).bounds(centerX + 102, rowY, 40, 20).build());

                this.addRenderableWidget(Button.builder(Component.literal("§c删记录"), btn -> {
                    String addr = BotManager.get().resolveCurrentServerAddress();
                    if (addr != null && BotManager.get().roster().removeBot(addr, entry.name)) {
                        this.message = "已从保存名单移除: " + entry.name;
                        this.messageColor = 0xFFFFAA00;
                        rebuildLayout();
                    }
                }).bounds(centerX + 146, rowY, 48, 20).build());
            }
        }

        int bottomY = this.height - 28;
        this.addRenderableWidget(Button.builder(Component.literal("配置"), btn ->
                Minecraft.getInstance().gui.setScreen(new MccConfigScreen(this)))
                .bounds(centerX - 196, bottomY, 46, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("保存名单"), btn -> {
            int saved = BotManager.get().saveCurrentRoster();
            if (saved > 0) {
                this.message = "✓ 已保存当前 " + saved + " 个假人到名单";
                this.messageColor = 0xFF55FF55;
            } else {
                this.message = "当前没有在线假人可保存";
                this.messageColor = 0xFFFFAA00;
            }
            rebuildLayout();
        }).bounds(centerX - 146, bottomY, 58, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("§c一键下线"), btn -> {
            int offlined = BotManager.get().offlineAll();
            if (offlined > 0) {
                this.message = "✓ 已保存 " + offlined + " 个假人并全部下线（Mcc.BotServer 将停止）";
                this.messageColor = 0xFF55FF55;
            } else {
                this.message = "当前无在线假人（已停止守护进程，原保存名单不变）";
                this.messageColor = 0xFFFFAA00;
            }
            rebuildLayout();
        }).bounds(centerX - 84, bottomY, 76, 20).build());

        String onlineLabel = offlineSaved.isEmpty()
                ? "§7一键上线(0)"
                : "§a一键上线(" + offlineSaved.size() + ")";
        this.addRenderableWidget(Button.builder(Component.literal(onlineLabel), btn -> {
            String err = BotManager.get().onlineAll();
            if (err != null) {
                this.message = "✗ " + err;
                this.messageColor = 0xFFFF5555;
            } else {
                this.message = "✓ 正在按原地路标模式批量恢复上线...";
                this.messageColor = 0xFF55FF55;
                rebuildLayout();
            }
        }).bounds(centerX - 4, bottomY, 84, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("刷新"), btn -> rebuildLayout())
                .bounds(centerX + 84, bottomY, 46, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("关闭"), btn -> this.onClose())
                .bounds(centerX + 134, bottomY, 60, 20).build());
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
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int maxScroll = Math.max(0, this.totalRowsCount - maxVisibleRows());
        if (maxScroll > 0 && verticalAmount != 0) {
            int next = this.scrollOffset + (verticalAmount < 0 ? 1 : -1);
            next = Math.max(0, Math.min(next, maxScroll));
            if (next != this.scrollOffset) {
                this.scrollOffset = next;
                rebuildLayout();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void tick() {
        super.tick();
        int curOnline = BotManager.get().allBots().size();
        int curOfflineSaved = BotManager.get().getOfflineSavedBotsForCurrentServer().size();
        boolean curDaemon = BotManager.get().isDaemonConnected();
        if (curOnline != this.lastOnlineCount
                || curOfflineSaved != this.lastOfflineSavedCount
                || curDaemon != this.lastDaemonConnected) {
            rebuildLayout();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, 0xC0101010);
        int centerX = this.width / 2;

        int savedTotal = BotManager.get().getSavedBotsForCurrentServer().size();
        int onlineCount = BotManager.get().allBots().size();
        int queued = BotManager.get().getPendingBatchSpawns();

        String daemonBadge = BotManager.get().isDaemonConnected() ? " §a[守护进程在线]" : " §7[守护进程未启动]";
        String countBadge = " §7| 在线 §a" + onlineCount + " §7/ 已保存 §e" + savedTotal
                + (queued > 0 ? " §b(排队上线:" + queued + ")" : "");
        graphics.centeredText(this.font, Component.literal(this.title.getString() + daemonBadge + countBadge), centerX, 10, 0xFFFFFFFF);

        if (this.visibleRows.isEmpty()) {
            graphics.centeredText(this.font,
                    Component.literal("§7暂无在线或已保存的假人，请在上方输入名称召唤。右键假人开背包 / Shift+右键开末影箱。"),
                    centerX, 90, 0xFFAAAAAA);
        } else {
            int y = 60;
            for (int i = 0; i < this.visibleRows.size(); i++) {
                RowItem row = this.visibleRows.get(i);
                int rowY = y + i * 24;
                if (row instanceof OnlineRow(BotInstance bot)) {
                    String statusColor = "PLAYING".equals(bot.status)
                            ? "§a"
                            : ("EXITED".equals(bot.status) || "DISCONNECTED".equals(bot.status) ? "§c" : "§e");
                    String line = "§f" + bot.name + " " + statusColor + "[" + bot.status + "] §7" + bot.formattedPosition();
                    graphics.text(this.font, Component.literal(line), centerX - 196, rowY + 6, 0xFFFFFFFF);
                } else if (row instanceof SavedOfflineRow(SavedBotRoster.SavedBotEntry entry)) {
                    String actions = entry.actionSummary();
                    String line = "§7[离线] §f" + entry.name + " §8(" + entry.formattedPosition() + ")"
                            + (actions.isEmpty() ? "" : " §3[" + actions + "]");
                    graphics.text(this.font, Component.literal(line), centerX - 196, rowY + 6, 0xFFCCCCCC);
                }
            }

            int maxRows = maxVisibleRows();
            if (this.totalRowsCount > maxRows) {
                int first = this.scrollOffset + 1;
                int last = this.scrollOffset + this.visibleRows.size();
                graphics.centeredText(this.font,
                        Component.literal("§8滚轮翻页 (" + first + "-" + last + " / " + this.totalRowsCount + ")"),
                        centerX, this.height - 54, 0xFF888888);
            }
        }

        if (!this.message.isEmpty()) {
            graphics.centeredText(this.font, Component.literal(this.message), centerX, this.height - 42, this.messageColor);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(this.parent);
    }
}
