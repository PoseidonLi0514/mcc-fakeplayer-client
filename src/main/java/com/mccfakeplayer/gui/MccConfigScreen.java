package com.mccfakeplayer.gui;

import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Configuration GUI for pointing the mod at the slim {@code Mcc.BotServer} executable
 * and configuring default bot behavior, TPA/TPAHERE allowlists, and {@code /enderchest} command.
 */
public final class MccConfigScreen extends Screen {
    private final Screen parent;
    private EditBox pathBox;
    private EditBox prefixBox;
    private EditBox delayBox;
    private EditBox batchSpawnDelayBox;
    private EditBox enderChestCmdBox;
    private EditBox tpaAllowListBox;
    private boolean defaultTpHere;
    private boolean autoAcceptTpa;
    private boolean allowAllTpa;
    private boolean autoAcceptTpahere;
    private boolean autoReconnect;
    private boolean rightClickBotGui;
    private String statusMessage = "";
    private int statusColor = 0xFFAAAAAA;

    public MccConfigScreen(Screen parent) {
        super(Component.translatable("screen.mccfakeplayer.config.title"));
        this.parent = parent;
        ModConfig cfg = ModConfig.get();
        this.defaultTpHere = cfg.defaultTpHere;
        this.autoAcceptTpa = cfg.autoAcceptTpa;
        this.allowAllTpa = cfg.allowAllTpa;
        this.autoAcceptTpahere = cfg.autoAcceptTpahere;
        this.autoReconnect = cfg.autoReconnect;
        this.rightClickBotGui = cfg.rightClickBotGui;
    }

    @Override
    protected void init() {
        ModConfig cfg = ModConfig.get();
        int centerX = this.width / 2;
        int y = 30;

        this.pathBox = new EditBox(this.font, centerX - 150, y, 240, 20, Component.literal("Mcc.BotServer Path"));
        this.pathBox.setMaxLength(512);
        this.pathBox.setValue(cfg.mccPath);
        this.addRenderableWidget(this.pathBox);

        this.addRenderableWidget(Button.builder(Component.literal("检测路径"), btn -> {
            cfg.mccPath = this.pathBox.getValue().trim();
            if (cfg.isMccPathValid()) {
                this.statusMessage = "✓ 路径有效";
                this.statusColor = 0xFF55FF55;
            } else {
                this.statusMessage = "✗ 未找到可执行文件 (请填写 Mcc.BotServer.exe / Mcc.BotServer 或 .dll 路径)";
                this.statusColor = 0xFFFF5555;
            }
        }).bounds(centerX + 96, y, 54, 20).build());

        y = 64;
        this.prefixBox = new EditBox(this.font, centerX - 150, y, 64, 20, Component.literal("Bot Prefix"));
        this.prefixBox.setMaxLength(12);
        this.prefixBox.setValue(cfg.botPrefix);
        this.addRenderableWidget(this.prefixBox);

        this.delayBox = new EditBox(this.font, centerX - 80, y, 64, 20, Component.literal("tpahere Delay (ms)"));
        this.delayBox.setMaxLength(6);
        this.delayBox.setValue(String.valueOf(cfg.tpHereDelayMs));
        this.addRenderableWidget(this.delayBox);

        this.batchSpawnDelayBox = new EditBox(this.font, centerX - 10, y, 68, 20, Component.literal("Batch Online Delay (ms)"));
        this.batchSpawnDelayBox.setMaxLength(6);
        this.batchSpawnDelayBox.setValue(String.valueOf(cfg.batchSpawnDelayMs));
        this.addRenderableWidget(this.batchSpawnDelayBox);

        this.enderChestCmdBox = new EditBox(this.font, centerX + 64, y, 86, 20, Component.literal("EnderChest Command"));
        this.enderChestCmdBox.setMaxLength(64);
        this.enderChestCmdBox.setValue(cfg.enderChestCommand);
        this.addRenderableWidget(this.enderChestCmdBox);

        y = 98;
        this.tpaAllowListBox = new EditBox(this.font, centerX - 150, y, 300, 20, Component.literal("TPA AllowList"));
        this.tpaAllowListBox.setMaxLength(256);
        this.tpaAllowListBox.setHint(Component.literal("好友ID（逗号/空格分隔，本人默认在内；填 * 允许全员 /tpahere）"));
        this.tpaAllowListBox.setValue(cfg.tpaAllowList);
        this.addRenderableWidget(this.tpaAllowListBox);

        y = 123;
        this.addRenderableWidget(Button.builder(toggleLabel("自动同意 TPA", this.autoAcceptTpa), btn -> {
            this.autoAcceptTpa = !this.autoAcceptTpa;
            btn.setMessage(toggleLabel("自动同意 TPA", this.autoAcceptTpa));
        }).bounds(centerX - 150, y, 148, 20).build());

        this.addRenderableWidget(Button.builder(toggleLabel("/tpa 全员允许", this.allowAllTpa), btn -> {
            this.allowAllTpa = !this.allowAllTpa;
            btn.setMessage(toggleLabel("/tpa 全员允许", this.allowAllTpa));
        }).bounds(centerX + 2, y, 148, 20).build());

        y = 146;
        this.addRenderableWidget(Button.builder(toggleLabel("白名单 /tpahere", this.autoAcceptTpahere), btn -> {
            this.autoAcceptTpahere = !this.autoAcceptTpahere;
            btn.setMessage(toggleLabel("白名单 /tpahere", this.autoAcceptTpahere));
        }).bounds(centerX - 150, y, 148, 20).build());

        this.addRenderableWidget(Button.builder(toggleLabel("生成后默认 TP", this.defaultTpHere), btn -> {
            this.defaultTpHere = !this.defaultTpHere;
            btn.setMessage(toggleLabel("生成后默认 TP", this.defaultTpHere));
        }).bounds(centerX + 2, y, 148, 20).build());

        y = 169;
        this.addRenderableWidget(Button.builder(toggleLabel("断线自动重连", this.autoReconnect), btn -> {
            this.autoReconnect = !this.autoReconnect;
            btn.setMessage(toggleLabel("断线自动重连", this.autoReconnect));
        }).bounds(centerX - 150, y, 148, 20).build());

        this.addRenderableWidget(Button.builder(toggleLabel("右键假人开GUI", this.rightClickBotGui), btn -> {
            this.rightClickBotGui = !this.rightClickBotGui;
            btn.setMessage(toggleLabel("右键假人开GUI", this.rightClickBotGui));
        }).bounds(centerX + 2, y, 148, 20).build());

        y = 195;
        this.addRenderableWidget(Button.builder(Component.literal("保存配置"), btn -> {
            saveFromUi();
            boolean pushed = BotManager.get().isDaemonConnected();
            this.statusMessage = pushed
                    ? "✓ 已保存并同步 TPA 规则到全部在线假人"
                    : "✓ 已保存到 config/mccfakeplayer.json";
            this.statusColor = 0xFF55FF55;
        }).bounds(centerX - 150, y, 96, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("假人管理"), btn -> {
            saveFromUi();
            Minecraft.getInstance().gui.setScreen(new BotManagerScreen(this.parent));
        }).bounds(centerX - 48, y, 96, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("关闭"), btn -> {
            saveFromUi();
            this.onClose();
        }).bounds(centerX + 54, y, 96, 20).build());
    }

    private void saveFromUi() {
        ModConfig cfg = ModConfig.get();
        cfg.mccPath = this.pathBox.getValue().trim();
        cfg.botPrefix = this.prefixBox.getValue().trim();
        cfg.enderChestCommand = this.enderChestCmdBox.getValue().trim();
        cfg.tpaAllowList = this.tpaAllowListBox.getValue().trim();
        try {
            cfg.tpHereDelayMs = Integer.parseInt(this.delayBox.getValue().trim());
        } catch (NumberFormatException ignored) {
        }
        try {
            cfg.batchSpawnDelayMs = Integer.parseInt(this.batchSpawnDelayBox.getValue().trim());
        } catch (NumberFormatException ignored) {
        }
        cfg.defaultTpHere = this.defaultTpHere;
        cfg.autoAcceptTpa = this.autoAcceptTpa;
        cfg.allowAllTpa = this.allowAllTpa;
        cfg.autoAcceptTpahere = this.autoAcceptTpahere;
        cfg.autoReconnect = this.autoReconnect;
        cfg.rightClickBotGui = this.rightClickBotGui;
        cfg.save();
        BotManager.get().pushTpaConfigToDaemon();
    }

    private static Component toggleLabel(String name, boolean value) {
        return Component.literal(name + ": " + (value ? "§a开" : "§c关"));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, 0xC0101010);
        int centerX = this.width / 2;

        graphics.centeredText(this.font, this.title, centerX, 8, 0xFFFFFFFF);
        graphics.text(this.font, Component.literal("精简版服务端路径 (Mcc.BotServer.exe / Mcc.BotServer / .dll):"),
                centerX - 150, 20, 0xFFCCCCCC);
        graphics.text(this.font, Component.literal("假人前缀:"), centerX - 150, 54, 0xFFCCCCCC);
        graphics.text(this.font, Component.literal("TP间隔(ms):"), centerX - 80, 54, 0xFFCCCCCC);
        graphics.text(this.font, Component.literal("上线间隔:"), centerX - 10, 54, 0xFFCCCCCC);
        graphics.text(this.font, Component.literal("末影箱指令:"), centerX + 64, 54, 0xFFCCCCCC);
        graphics.text(this.font, Component.literal("TPA 白名单 (控制 /tpahere，关全员 /tpa 时也控制 /tpa):"),
                centerX - 150, 88, 0xFFCCCCCC);

        if (!this.statusMessage.isEmpty()) {
            graphics.centeredText(this.font, Component.literal(this.statusMessage), centerX, 220, this.statusColor);
        }

        if (this.height >= 244) {
            graphics.centeredText(this.font,
                    Component.literal("§7默认: /tpa 全员自动同意(路标)，/tpahere 仅限本人+白名单(防被拉走)。保存即热生效。"),
                    centerX, this.height - 14, 0xFFAAAAAA);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(this.parent);
    }
}
