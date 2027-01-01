package com.mccfakeplayer.gui;

import com.google.gson.JsonObject;
import com.mccfakeplayer.bot.BotContainerData;
import com.mccfakeplayer.bot.BotControlClient;
import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.config.ModConfig;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * GCA-aligned Ender Chest viewer & editor backed by server {@code /enderchest} container packets.
 * Layout matches {@code dev.dubhe.gugle.carpet.tools.player.PlayerEnderChestContainer}:
 * <ul>
 *   <li>Rows 0-2 (0-26): GCA control panel ([0: Sneak], [1: Stop All], [2: Back to Inventory], [3-25: None], [26: Quit Bot])</li>
 *   <li>Rows 3-5 (27-53): Bot's 27 Ender Chest slots (server container slots 0..26)</li>
 *   <li>Bottom 4 rows: Bot's 36 inventory slots (27 main + 9 hotbar, server container slots N..N+35) for moving items freely</li>
 * </ul>
 */
public final class BotEnderChestScreen extends Screen {
    private static final int COLS = 9;
    private static final int TOP_ROWS = 6;
    private static final int SLOT_SIZE = 18;
    private static final int PANEL_WIDTH = COLS * SLOT_SIZE + 14;
    private static final int TOP_GRID_OFFSET_Y = 17;
    private static final int INV_LABEL_OFFSET_Y = TOP_GRID_OFFSET_Y + TOP_ROWS * SLOT_SIZE + 3;
    private static final int MAIN_INV_OFFSET_Y = INV_LABEL_OFFSET_Y + 11;
    private static final int HOTBAR_OFFSET_Y = MAIN_INV_OFFSET_Y + 3 * SLOT_SIZE + 4;
    private static final int PANEL_HEIGHT = HOTBAR_OFFSET_Y + SLOT_SIZE + 7;

    private final Screen parent;
    private final BotInstance bot;
    private volatile BotContainerData data;
    private int leftPos;
    private int topPos;
    private volatile long lastRefreshMs = 0L;
    private volatile boolean requestInFlight = false;
    private boolean openRequested = false;
    private boolean closeServerContainerOnExit = true;
    private volatile String footerNote = "正在执行 /enderchest 打开假人末影箱...";

    public BotEnderChestScreen(Screen parent, BotInstance bot) {
        super(Component.translatable("screen.mccfakeplayer.enderchest.title", bot.name));
        this.parent = parent;
        this.bot = bot;
        this.data = bot.lastContainer;
    }

    @Override
    protected void init() {
        this.leftPos = (this.width - PANEL_WIDTH) / 2;
        this.topPos = (this.height - PANEL_HEIGHT) / 2;

        this.addRenderableWidget(Button.builder(Component.literal("重开"), btn -> openEnderChest(true))
                .bounds(this.leftPos + PANEL_WIDTH - 92, this.topPos - 21, 40, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("背包"), btn -> switchToInventory())
                .bounds(this.leftPos + PANEL_WIDTH - 48, this.topPos - 21, 48, 18).build());

        if (!this.openRequested) {
            this.openRequested = true;
            openEnderChest(false);
        }
    }

    private void switchToInventory() {
        closeContainerOnServer();
        this.closeServerContainerOnExit = false;
        Minecraft.getInstance().gui.setScreen(new BotInventoryScreen(this.parent, this.bot));
    }

    private void openEnderChest(boolean forceReopen) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            this.footerNote = "§c未连接到 Mcc.BotServer 守护进程";
            return;
        }
        String cmd = ModConfig.get().enderChestCommand;
        this.footerNote = "正在执行 " + cmd + " 打开末影箱...";
        this.requestInFlight = true;
        this.lastRefreshMs = System.currentTimeMillis();
        client.containerOpen(this.bot.name, cmd, forceReopen).whenComplete(this::applyContainerResponse);
    }

    private void refreshNow() {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected() || !this.data.open) {
            return;
        }
        this.requestInFlight = true;
        this.lastRefreshMs = System.currentTimeMillis();
        client.containerSnapshot(this.bot.name).whenComplete((json, err) -> {
            this.requestInFlight = false;
            if (err == null && json != null) {
                BotContainerData snap = BotContainerData.fromJson(json);
                this.bot.updateFromContainer(snap);
                this.data = snap;
                if (!snap.open) {
                    this.footerNote = "§e服务端已关闭末影箱窗口，可点击右上角「重开」";
                }
            }
        });
    }

    private void applyContainerResponse(JsonObject json, Throwable err) {
        this.requestInFlight = false;
        this.lastRefreshMs = System.currentTimeMillis();
        if (err != null) {
            this.footerNote = "§c打开/操作失败: " + err.getMessage();
            return;
        }
        if (json != null) {
            BotContainerData snap = BotContainerData.fromJson(json);
            this.bot.updateFromContainer(snap);
            this.data = snap;
            if (snap.open) {
                this.footerNote = "左键/右键 | 双击归集 | Shift快移 | Q丢弃 | 1-9交换";
            } else {
                this.footerNote = "§e未检测到已打开的末影箱窗口，请确认服务器支持 " + ModConfig.get().enderChestCommand;
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        long now = System.currentTimeMillis();
        if (!this.requestInFlight && this.data.open && now - this.lastRefreshMs >= 500L) {
            refreshNow();
        }
    }

    /**
     * Hit-tests the screen and returns a tagged slot identifier:
     * <ul>
     *   <li>{@code 0..26}: GCA control button slot (rows 0-2)</li>
     *   <li>{@code 100 + serverSlot}: live server container slot (ender chest 0..26, bot main inv 27..53, bot hotbar 54..62)</li>
     *   <li>{@code -1}: none</li>
     * </ul>
     */
    private int hitTest(double mouseX, double mouseY) {
        int gx = this.leftPos + 7;
        if (mouseX < gx || mouseX >= gx + COLS * SLOT_SIZE) {
            return -1;
        }
        int col = (int) ((mouseX - gx) / SLOT_SIZE);
        if (col < 0 || col >= COLS) return -1;

        // Top 6 rows: 0..2 control panel, 3..5 ender chest
        int topY = this.topPos + TOP_GRID_OFFSET_Y;
        if (mouseY >= topY && mouseY < topY + TOP_ROWS * SLOT_SIZE) {
            int row = (int) ((mouseY - topY) / SLOT_SIZE);
            int idx = row * COLS + col;
            if (idx < 27) {
                return idx; // GCA button slot
            }
            int ecIndex = idx - 27;
            if (ecIndex < this.data.containerSlotCount) {
                return 100 + ecIndex;
            }
            return -1;
        }

        // Bot's 27 main inventory slots (below ender chest)
        int mainY = this.topPos + MAIN_INV_OFFSET_Y;
        if (mouseY >= mainY && mouseY < mainY + 3 * SLOT_SIZE) {
            int row = (int) ((mouseY - mainY) / SLOT_SIZE);
            int serverSlot = this.data.containerSlotCount + row * COLS + col;
            return serverSlot < this.data.slots.length ? 100 + serverSlot : -1;
        }

        // Bot's 9 hotbar slots
        int hotbarY = this.topPos + HOTBAR_OFFSET_Y;
        if (mouseY >= hotbarY && mouseY < hotbarY + SLOT_SIZE) {
            int serverSlot = this.data.containerSlotCount + 27 + col;
            return serverSlot < this.data.slots.length ? 100 + serverSlot : -1;
        }

        return -1;
    }

    private boolean isInsidePanel(double mouseX, double mouseY) {
        return mouseX >= this.leftPos && mouseX <= this.leftPos + PANEL_WIDTH
                && mouseY >= this.topPos && mouseY <= this.topPos + PANEL_HEIGHT;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }

        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            return false;
        }

        boolean rightClick = event.button() == 1;
        int hit = hitTest(event.x(), event.y());
        if (hit >= 0 && hit < 27) {
            return handleGcaButtonClick(client, hit);
        }
        if (hit >= 100 && this.data.open) {
            int serverSlot = hit - 100;
            this.requestInFlight = true;
            if (event.hasShiftDown()) {
                client.containerQuickMove(this.bot.name, serverSlot).whenComplete(this::applyContainerResponse);
            } else if (doubleClick && !rightClick) {
                client.containerPickupAll(this.bot.name, serverSlot, false).whenComplete(this::applyContainerResponse);
            } else {
                client.containerClick(this.bot.name, serverSlot, rightClick).whenComplete(this::applyContainerResponse);
            }
            return true;
        }

        if (!isInsidePanel(event.x(), event.y()) && this.data.open && !this.data.cursor.isEmpty()) {
            this.requestInFlight = true;
            client.containerClick(this.bot.name, -999, rightClick).whenComplete(this::applyContainerResponse);
            return true;
        }

        return false;
    }

    private boolean handleGcaButtonClick(BotControlClient client, int btnSlot) {
        // Aligned with GCA PlayerEnderChestContainer.java:
        // Slot 0 = Sneak toggle, Slot 26 = Quit/Kill bot
        if (btnSlot == 0) {
            boolean nextSneak = !this.data.sneaking;
            client.sneak(this.bot.name, nextSneak).whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (btnSlot == 1) {
            client.stopAll(this.bot.name).whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (btnSlot == 2) {
            switchToInventory();
            return true;
        }
        if (btnSlot == 26) {
            this.closeServerContainerOnExit = false;
            BotManager.get().kill(this.bot.name);
            Minecraft.getInstance().gui.setScreen(this.parent);
            return true;
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_E) {
            this.onClose();
            return true;
        }

        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected() || !this.data.open) {
            return super.keyPressed(event);
        }

        Minecraft mc = Minecraft.getInstance();
        double mouseX = mc.mouseHandler.xpos() * this.width / Math.max(1, mc.getWindow().getScreenWidth());
        double mouseY = mc.mouseHandler.ypos() * this.height / Math.max(1, mc.getWindow().getScreenHeight());
        int hit = hitTest(mouseX, mouseY);
        if (hit >= 100) {
            int serverSlot = hit - 100;
            if (event.key() == InputConstants.KEY_Q) {
                this.requestInFlight = true;
                client.containerDrop(this.bot.name, serverSlot, event.hasControlDown()).whenComplete(this::applyContainerResponse);
                return true;
            }
            if (event.key() == InputConstants.KEY_F) {
                this.requestInFlight = true;
                client.containerSwapHotbar(this.bot.name, serverSlot, 40).whenComplete(this::applyContainerResponse);
                return true;
            }
            int hotbarKey = event.key() - InputConstants.KEY_1;
            if (hotbarKey >= 0 && hotbarKey <= 8) {
                this.requestInFlight = true;
                client.containerSwapHotbar(this.bot.name, serverSlot, hotbarKey).whenComplete(this::applyContainerResponse);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, 0xB0000000);

        graphics.fill(this.leftPos - 1, this.topPos - 1, this.leftPos + PANEL_WIDTH + 1, this.topPos + PANEL_HEIGHT + 1, 0xFF000000);
        graphics.fill(this.leftPos, this.topPos, this.leftPos + PANEL_WIDTH, this.topPos + PANEL_HEIGHT, 0xFFC6C6C6);
        graphics.text(this.font, this.title, this.leftPos + 8, this.topPos + 6, 0xFF404040);

        int gx = this.leftPos + 7;
        int hoveredHit = hitTest(mouseX, mouseY);
        List<Component> tooltip = null;

        // Top 6 rows: 0..2 GCA control bar, 3..5 Ender Chest (27 slots)
        int topY = this.topPos + TOP_GRID_OFFSET_Y;
        for (int row = 0; row < TOP_ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int idx = row * COLS + col;
                int sx = gx + col * SLOT_SIZE;
                int sy = topY + row * SLOT_SIZE;

                int slotBg = 0xFF8B8B8B;
                ItemStack display;
                int hitId;
                if (idx < 27) {
                    hitId = idx;
                    if (idx == 0 && this.data.sneaking) {
                        slotBg = 0xFF55AA55;
                    } else if (idx == 26 || idx == 1) {
                        slotBg = 0xFFAA5555;
                    } else if (idx == 2) {
                        slotBg = 0xFF6B8EAA;
                    }
                    display = getGcaButtonStack(idx);
                } else {
                    int ecSlot = idx - 27;
                    hitId = 100 + ecSlot;
                    slotBg = 0xFF7D778E; // Subtle ender-purple tint for ender chest slots
                    display = this.data.open && ecSlot < this.data.containerSlotCount
                            ? this.data.getSlot(ecSlot)
                            : ItemStack.EMPTY;
                }

                drawSlot(graphics, sx, sy, slotBg, display, hitId == hoveredHit);
                if (hitId == hoveredHit) {
                    tooltip = idx < 27 ? getGcaButtonTooltip(idx) : getItemTooltip(display, "§7末影箱槽位 " + (idx - 26));
                }
            }
        }

        // Bot inventory section header
        graphics.text(this.font, Component.literal("假人背包"), this.leftPos + 8, this.topPos + INV_LABEL_OFFSET_Y, 0xFF404040);

        // Bot's 27 main inventory slots
        int mainY = this.topPos + MAIN_INV_OFFSET_Y;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < COLS; col++) {
                int serverSlot = this.data.containerSlotCount + row * COLS + col;
                int sx = gx + col * SLOT_SIZE;
                int sy = mainY + row * SLOT_SIZE;
                int hitId = 100 + serverSlot;
                ItemStack display = this.data.open ? this.data.getSlot(serverSlot) : ItemStack.EMPTY;
                drawSlot(graphics, sx, sy, 0xFF8B8B8B, display, hitId == hoveredHit);
                if (hitId == hoveredHit) {
                    tooltip = getItemTooltip(display, null);
                }
            }
        }

        // Bot's 9 hotbar slots
        int hotbarY = this.topPos + HOTBAR_OFFSET_Y;
        for (int col = 0; col < COLS; col++) {
            int serverSlot = this.data.containerSlotCount + 27 + col;
            int sx = gx + col * SLOT_SIZE;
            int hitId = 100 + serverSlot;
            int bg = col == this.data.heldSlot ? 0xFF7FA87F : 0xFF8B8B8B;
            ItemStack display = this.data.open ? this.data.getSlot(serverSlot) : ItemStack.EMPTY;
            drawSlot(graphics, sx, hotbarY, bg, display, hitId == hoveredHit);
            if (hitId == hoveredHit) {
                tooltip = getItemTooltip(display, null);
            }
        }

        if (this.data.open && !this.data.cursor.isEmpty()) {
            graphics.item(this.data.cursor, mouseX - 8, mouseY - 8);
            graphics.itemDecorations(this.font, this.data.cursor, mouseX - 8, mouseY - 8);
        }

        graphics.centeredText(this.font, Component.literal(this.footerNote),
                this.width / 2, this.topPos + PANEL_HEIGHT + 5, 0xFFDDDDDD);

        if (tooltip != null && !tooltip.isEmpty()) {
            graphics.setComponentTooltipForNextFrame(this.font, tooltip, mouseX, mouseY);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private void drawSlot(GuiGraphicsExtractor graphics, int sx, int sy, int bg, ItemStack display, boolean hovered) {
        graphics.fill(sx, sy, sx + 17, sy + 17, 0xFF373737);
        graphics.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0xFFFFFFFF);
        graphics.fill(sx + 1, sy + 1, sx + 16, sy + 16, bg);
        if (!display.isEmpty()) {
            graphics.item(display, sx + 1, sy + 1);
            graphics.itemDecorations(this.font, display, sx + 1, sy + 1);
        }
        if (hovered) {
            graphics.fill(sx + 1, sy + 1, sx + 16, sy + 16, 0x80FFFFFF);
        }
    }

    private ItemStack getGcaButtonStack(int btnSlot) {
        return switch (btnSlot) {
            case 0 -> new ItemStack(this.data.sneaking ? Items.BARRIER : Items.STRUCTURE_VOID);
            case 1 -> new ItemStack(Items.BARRIER);
            case 2 -> new ItemStack(Items.CHEST);
            case 26 -> new ItemStack(Items.BARRIER);
            default -> new ItemStack(Items.STAINED_GLASS_PANE.red());
        };
    }

    private List<Component> getGcaButtonTooltip(int btnSlot) {
        List<Component> lines = new ArrayList<>();
        switch (btnSlot) {
            case 0 -> lines.add(Component.literal("§e潜行：" + (this.data.sneaking ? "§a开启" : "§c关闭")));
            case 1 -> lines.add(Component.literal("§c停止所有动作"));
            case 2 -> lines.add(Component.literal("§b切回假人背包"));
            case 26 -> lines.add(Component.literal("§c退出游戏（下线该假人）"));
            default -> lines.add(Component.literal("§7暂无功能"));
        }
        return lines;
    }

    private List<Component> getItemTooltip(ItemStack display, String emptyHint) {
        List<Component> lines = new ArrayList<>();
        if (!display.isEmpty()) {
            lines.addAll(Screen.getTooltipFromItem(Minecraft.getInstance(), display));
            if (display.isDamageableItem() && display.getDamageValue() > 0) {
                lines.add(Component.literal("§7耐久: " + (display.getMaxDamage() - display.getDamageValue())
                        + "/" + display.getMaxDamage()));
            }
        } else if (emptyHint != null) {
            lines.add(Component.literal(emptyHint));
        }
        return lines;
    }

    private void closeContainerOnServer() {
        BotControlClient client = this.bot.daemon();
        if (client != null && client.isConnected()) {
            client.containerClose(this.bot.name).exceptionally(e -> null);
        }
    }

    @Override
    public void onClose() {
        if (this.closeServerContainerOnExit) {
            closeContainerOnServer();
        }
        Minecraft.getInstance().gui.setScreen(this.parent);
    }
}
