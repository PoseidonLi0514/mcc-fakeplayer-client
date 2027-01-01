package com.mccfakeplayer.gui;

import com.google.gson.JsonObject;
import com.mccfakeplayer.bot.BotContainerData;
import com.mccfakeplayer.bot.BotControlClient;
import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * GCA-aligned Ender Chest screen extending vanilla {@link net.minecraft.client.gui.screens.inventory.AbstractContainerScreen},
 * backed by the bot's server-side {@code /enderchest} open container.
 * <p>
 * Pixel-identical 176x222 {@code generic_54.png} layout matching {@code PlayerEnderChestContainer}:
 * <ul>
 *   <li>Rows 0-2 (0-26): GCA controls ([0: Sneak], [1: Stop All], [2-25: None], [26: Quit Bot])</li>
 *   <li>Rows 3-5 (27-53): Bot's 27 Ender Chest slots (server slots 0..26)</li>
 *   <li>Bottom 4 rows (54-89): Bot's 36 inventory slots (27 main + 9 hotbar, server slots N..N+35)</li>
 * </ul>
 */
public final class BotEnderChestScreen extends AbstractBotContainerScreen {
    private static final int IMAGE_WIDTH = 176;
    private static final int TOP_HEIGHT = 125;    // 17px header + 6 * 18px rows
    private static final int BOTTOM_HEIGHT = 96;  // 14px label + 3 * 18px main + 4px gap + 18px hotbar + 7px border
    private static final int IMAGE_HEIGHT = 222;  // 114 + 6 * 18 (exact vanilla 6-row ContainerScreen)

    private static final Component BOT_INVENTORY_LABEL =
            Component.translatable("screen.mccfakeplayer.bot_inventory_label");

    private final SimpleContainer buttonContainer;
    private final SimpleContainer enderContainer;
    private final SimpleContainer botInvContainer;
    private final List<BotGuiSlot> enderSlots;
    private final List<BotGuiSlot> botInvSlots;

    private BotContainerData data;
    private boolean openRequested = false;
    private final AtomicBoolean closedOnServer = new AtomicBoolean(false);

    public BotEnderChestScreen(Screen parent, BotInstance bot) {
        this(new BuildState(), parent, bot);
    }

    private BotEnderChestScreen(BuildState state, Screen parent, BotInstance bot) {
        super(
                state.menu,
                Objects.requireNonNull(Minecraft.getInstance().player, "Local player required").getInventory(),
                Component.translatable("screen.mccfakeplayer.enderchest.title", bot.name),
                IMAGE_WIDTH,
                IMAGE_HEIGHT,
                parent,
                bot);
        this.inventoryLabelY = this.imageHeight - 94;
        this.buttonContainer = state.buttonContainer;
        this.enderContainer = state.enderContainer;
        this.botInvContainer = state.botInvContainer;
        this.enderSlots = state.enderSlots;
        this.botInvSlots = state.botInvSlots;
        this.data = bot.lastContainer;
        this.statusNote = "正在执行 " + ModConfig.get().enderChestCommand + " 打开末影箱...";
        syncMenuFromData(this.data);
    }

    private static final class BuildState {
        final BotGuiMenu menu = new BotGuiMenu();
        final SimpleContainer buttonContainer = new SimpleContainer(27);
        final SimpleContainer enderContainer = new SimpleContainer(27);
        final SimpleContainer botInvContainer = new SimpleContainer(36);
        final List<BotGuiSlot> enderSlots = new ArrayList<>(27);
        final List<BotGuiSlot> botInvSlots = new ArrayList<>(36);

        BuildState() {
            // Rows 0-2 (0..26): GCA control buttons
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 9; col++) {
                    int idx = row * 9 + col;
                    menu.addBotSlot(new BotGuiSlot(buttonContainer, idx, 8 + col * 18, 18 + row * 18, true, null, -1, null));
                }
            }

            // Rows 3-5 (27..53): Bot's 27 Ender Chest slots (server slots 0..26)
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 9; col++) {
                    int ecIdx = row * 9 + col;
                    BotGuiSlot slot = new BotGuiSlot(
                            enderContainer, ecIdx, 8 + col * 18, 18 + (row + 3) * 18, false, null, ecIdx, null);
                    menu.addBotSlot(slot);
                    enderSlots.add(slot);
                }
            }

            // Bottom 3 rows (54..80): Bot's 27 main inventory slots (y = 140 + row * 18)
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 9; col++) {
                    int invIdx = row * 9 + col;
                    BotGuiSlot slot = new BotGuiSlot(
                            botInvContainer, invIdx, 8 + col * 18, 140 + row * 18, false, null, 27 + invIdx, null);
                    menu.addBotSlot(slot);
                    botInvSlots.add(slot);
                }
            }

            // Bottom hotbar row (81..89): Bot's 9 hotbar slots (y = 198)
            for (int col = 0; col < 9; col++) {
                int invIdx = 27 + col;
                BotGuiSlot slot = new BotGuiSlot(
                        botInvContainer, invIdx, 8 + col * 18, 198, false, null, 27 + invIdx, null);
                menu.addBotSlot(slot);
                botInvSlots.add(slot);
            }
        }
    }

    @Override
    protected void init() {
        super.init();

        this.addRenderableWidget(Button.builder(Component.literal("重开"), btn -> openEnderChest(true))
                .bounds(this.leftPos + this.imageWidth - 92, this.topPos - 20, 40, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("背包"), btn -> switchToInventory())
                .bounds(this.leftPos + this.imageWidth - 48, this.topPos - 20, 48, 18).build());

        if (!this.openRequested) {
            this.openRequested = true;
            openEnderChest(false);
        }
    }

    private void switchToInventory() {
        closeContainerOnServerOnce();
        Minecraft.getInstance().gui.setScreen(new BotInventoryScreen(this.parent, this.bot));
    }

    private void openEnderChest(boolean forceReopen) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            this.statusNote = "§c未连接到 Mcc.BotServer 守护进程";
            return;
        }
        String cmd = ModConfig.get().enderChestCommand;
        this.statusNote = "正在执行 " + cmd + " 打开末影箱...";
        this.closedOnServer.set(false);
        long seq = beginMutation();
        client.containerOpen(this.bot.name, cmd, forceReopen)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        long now = System.currentTimeMillis();
        if (!this.pollInFlight && !hasInFlightMutations() && !this.isQuickCrafting
                && this.data.open && now - this.lastRefreshMs >= 500L) {
            refreshNow();
        }
    }

    private void refreshNow() {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected() || !this.data.open) {
            return;
        }
        this.pollInFlight = true;
        this.lastRefreshMs = System.currentTimeMillis();
        long pollStartSeq = currentMutationSeq();
        client.containerSnapshot(this.bot.name).whenComplete((json, err) -> Minecraft.getInstance().execute(() -> {
            this.pollInFlight = false;
            if (err == null && json != null && canApplyPollResult(pollStartSeq)) {
                BotContainerData snap = BotContainerData.fromJson(json);
                applyContainerSnapshot(snap);
                if (!snap.open) {
                    this.statusNote = "§e服务端已关闭末影箱窗口，可点击右上角「重开」";
                }
            }
        }));
    }

    private void handleMutationResponse(long seq, JsonObject json, Throwable err) {
        endMutation(seq, () -> {
            if (err != null) {
                this.statusNote = "§c打开/操作失败: " + err.getMessage();
                if (this.data.open) {
                    refreshNow();
                }
                return;
            }
            if (json != null) {
                BotContainerData snap = BotContainerData.fromJson(json);
                applyContainerSnapshot(snap);
                if (snap.open) {
                    this.statusNote = "";
                } else {
                    this.statusNote = "§e未检测到已打开的末影箱窗口，请确认服务器支持 " + ModConfig.get().enderChestCommand;
                }
            }
        });
    }

    private void applyContainerSnapshot(BotContainerData snap) {
        this.bot.updateFromContainer(snap);
        this.data = snap;
        syncMenuFromData(snap);
    }

    private void syncMenuFromData(BotContainerData snap) {
        // GCA PlayerEnderChestContainer top 27 button slots
        this.buttonContainer.setItem(0, gcaToggleItem(snap.sneaking, "潜行：" + (snap.sneaking ? "开启" : "关闭")));
        this.buttonContainer.setItem(1, gcaResetButtonItem("停止所有动作"));
        for (int i = 2; i < 26; i++) {
            this.buttonContainer.setItem(i, gcaNoneButtonItem());
        }
        this.buttonContainer.setItem(26, gcaResetButtonItem("退出游戏"));

        int ecCount = snap.open ? Math.max(0, snap.containerSlotCount) : 0;

        // Top 27 Ender Chest slots (server slots 0..min(26, ecCount-1))
        for (int i = 0; i < 27; i++) {
            BotGuiSlot slot = this.enderSlots.get(i);
            if (snap.open && i < ecCount) {
                slot.setServerSlot(i);
                this.enderContainer.setItem(i, copyOrEmpty(snap.getSlot(i)));
            } else {
                slot.setServerSlot(-1);
                this.enderContainer.setItem(i, ItemStack.EMPTY);
            }
        }

        // Bottom 36 Bot Inventory slots (server slots ecCount .. ecCount + 35)
        for (int i = 0; i < 36; i++) {
            BotGuiSlot slot = this.botInvSlots.get(i);
            int serverSlot = ecCount + i;
            if (snap.open && serverSlot < snap.slots.length) {
                slot.setServerSlot(serverSlot);
                this.botInvContainer.setItem(i, copyOrEmpty(snap.getSlot(serverSlot)));
            } else {
                slot.setServerSlot(-1);
                this.botInvContainer.setItem(i, ItemStack.EMPTY);
            }
        }

        this.menu.setCarried(snap.open ? copyOrEmpty(snap.cursor) : ItemStack.EMPTY);
    }

    private static ItemStack copyOrEmpty(ItemStack stack) {
        return stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    @Override
    protected boolean isRemoteReady() {
        BotControlClient client = this.bot.daemon();
        return client != null && client.isConnected() && this.data.open;
    }

    @Override
    protected void onGcaButtonClicked(int menuSlotIndex) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            return;
        }
        if (menuSlotIndex == 0) {
            boolean nextSneak = !this.data.sneaking;
            client.sneak(this.bot.name, nextSneak).whenComplete((j, e) -> {
                if (e == null) {
                    Minecraft.getInstance().execute(() ->
                            this.buttonContainer.setItem(0, gcaToggleItem(nextSneak, "潜行：" + (nextSneak ? "开启" : "关闭"))));
                }
                refreshNow();
            });
            return;
        }
        if (menuSlotIndex == 1) {
            client.stopAll(this.bot.name).whenComplete((j, e) -> refreshNow());
            return;
        }
        if (menuSlotIndex == 26) {
            this.closedOnServer.set(true);
            BotManager.get().kill(this.bot.name);
            Minecraft.getInstance().gui.setScreen(this.parent);
        }
    }

    @Override
    protected void dispatchClick(int serverSlot, boolean rightClick) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.containerClick(this.bot.name, serverSlot, rightClick)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchQuickMove(int serverSlot) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.containerQuickMove(this.bot.name, serverSlot)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchSwapHotbar(int serverSlot, int hotbar) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.containerSwapHotbar(this.bot.name, serverSlot, hotbar)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchDrop(int serverSlot, boolean whole) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.containerDrop(this.bot.name, serverSlot, whole)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchPickupAll(int serverSlot, boolean rightClick) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.containerPickupAll(this.bot.name, serverSlot, rightClick)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchDrag(boolean rightClick, List<Integer> serverSlots, int maxStackSize) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.containerDrag(this.bot.name, rightClick, serverSlots, maxStackSize)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        int left = (this.width - this.imageWidth) / 2;
        int top = (this.height - this.imageHeight) / 2;
        // Verbatim vanilla 6-row ContainerScreen generic_54.png blit
        graphics.blit(RenderPipelines.GUI_TEXTURED, CONTAINER_BACKGROUND, left, top, 0.0f, 0.0f,
                this.imageWidth, TOP_HEIGHT, 256, 256);
        graphics.blit(RenderPipelines.GUI_TEXTURED, CONTAINER_BACKGROUND, left, top + TOP_HEIGHT, 0.0f, 126.0f,
                this.imageWidth, BOTTOM_HEIGHT, 256, 256);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(this.font, this.title, this.titleLabelX, this.titleLabelY, 0xFF404040, false);
        graphics.text(this.font, BOT_INVENTORY_LABEL, this.inventoryLabelX, this.inventoryLabelY, 0xFF404040, false);
    }

    private void closeContainerOnServerOnce() {
        if (this.closedOnServer.compareAndSet(false, true)) {
            BotControlClient client = this.bot.daemon();
            if (client != null && client.isConnected()) {
                client.containerClose(this.bot.name).exceptionally(e -> null);
            }
        }
    }

    @Override
    protected void onBotScreenClose() {
        closeContainerOnServerOnce();
    }

    @Override
    protected void onBotScreenRemoved() {
        closeContainerOnServerOnce();
    }
}
