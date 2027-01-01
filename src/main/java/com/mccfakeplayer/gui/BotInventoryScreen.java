package com.mccfakeplayer.gui;

import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotInventoryData;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * GCA-style 9x6 (54-slot) fake player inventory viewer and editor backed by MCC 2.0's live {@code InventoryApi}.
 * Layout matches {@code dev.dubhe.gugle.carpet.tools.player.PlayerInventoryContainer}:
 * <ul>
 *   <li>Row 0 (0-8): [Stop All] [Helmet] [Chest] [Legs] [Boots] [Atk 12t] [Atk Cont] [Offhand] [Use Cont]</li>
 *   <li>Row 1 (9-17): Hotbar selector buttons 1-9 (active slot highlighted)</li>
 *   <li>Rows 2-4 (18-44): Main inventory (player slots 9-35)</li>
 *   <li>Row 5 (45-53): Hotbar (player slots 36-44)</li>
 * </ul>
 */
public final class BotInventoryScreen extends Screen {
    private static final int COLS = 9;
    private static final int ROWS = 6;
    private static final int SLOT_SIZE = 18;
    private static final int PANEL_WIDTH = COLS * SLOT_SIZE + 14;
    private static final int PANEL_HEIGHT = ROWS * SLOT_SIZE + 36;

    private final Screen parent;
    private final BotInstance bot;
    private BotInventoryData data;
    private int leftPos;
    private int topPos;
    private long lastRefreshMs = 0L;
    private boolean requestInFlight = false;
    private String footerNote = "左键拿放 | 右键半拿/放1 | Shift快速移动 | Q丢弃 | 1-9切换";

    public BotInventoryScreen(Screen parent, BotInstance bot) {
        super(Component.translatable("screen.mccfakeplayer.inventory.title", bot.name));
        this.parent = parent;
        this.bot = bot;
        this.data = bot.lastInventory;
    }

    @Override
    protected void init() {
        this.leftPos = (this.width - PANEL_WIDTH) / 2;
        this.topPos = (this.height - PANEL_HEIGHT) / 2;
        refreshNow();
    }

    @Override
    public void tick() {
        super.tick();
        long now = System.currentTimeMillis();
        if (!this.requestInFlight && now - this.lastRefreshMs >= 500L) {
            refreshNow();
        }
    }

    private void refreshNow() {
        if (!this.bot.control.isConnected()) {
            this.footerNote = "§c未连接到假人控制端口";
            return;
        }
        this.requestInFlight = true;
        this.lastRefreshMs = System.currentTimeMillis();
        this.bot.control.inventory().whenComplete((json, err) -> {
            this.requestInFlight = false;
            if (err == null && json != null) {
                BotInventoryData inv = BotInventoryData.fromJson(json);
                this.bot.updateFromInventory(inv);
                this.data = inv;
            }
        });
    }

    private void applyInventoryResponse(com.google.gson.JsonObject json, Throwable err) {
        this.requestInFlight = false;
        this.lastRefreshMs = System.currentTimeMillis();
        if (err != null) {
            this.footerNote = "§c操作失败: " + err.getMessage();
            return;
        }
        if (json != null) {
            BotInventoryData inv = BotInventoryData.fromJson(json);
            this.bot.updateFromInventory(inv);
            this.data = inv;
        }
    }

    /**
     * Maps a 9x6 grid index (0..53) to MCC's player container slot (0..45), or -1 if it is a control button.
     */
    private static int gridToPlayerSlot(int gridIndex) {
        return switch (gridIndex) {
            case 1 -> 5;  // Helmet
            case 2 -> 6;  // Chestplate
            case 3 -> 7;  // Leggings
            case 4 -> 8;  // Boots
            case 7 -> 45; // Offhand
            default -> {
                if (gridIndex >= 18 && gridIndex <= 44) {
                    yield gridIndex - 9; // Main inventory 9..35
                }
                if (gridIndex >= 45 && gridIndex <= 53) {
                    yield gridIndex - 9; // Hotbar 36..44
                }
                yield -1;
            }
        };
    }

    private int getGridSlotAt(double mouseX, double mouseY) {
        int gx = this.leftPos + 7;
        int gy = this.topPos + 20;
        if (mouseX < gx || mouseY < gy) {
            return -1;
        }
        int col = (int) ((mouseX - gx) / SLOT_SIZE);
        int row = (int) ((mouseY - gy) / SLOT_SIZE);
        if (col < 0 || col >= COLS || row < 0 || row >= ROWS) {
            return -1;
        }
        return row * COLS + col;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int gridIndex = getGridSlotAt(event.x(), event.y());
        if (gridIndex >= 0) {
            if (handleGridClick(gridIndex, event.button() == 1, event.hasShiftDown())) {
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private boolean handleGridClick(int gridIndex, boolean rightClick, boolean shiftDown) {
        if (!this.bot.control.isConnected()) {
            return false;
        }

        // Row 0 GCA action buttons
        if (gridIndex == 0) {
            this.bot.control.stopAll().whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (gridIndex == 5) {
            boolean active = "interval:12".equals(this.data.attackMode);
            this.bot.control.attack(active ? "stop" : "interval", 12).whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (gridIndex == 6) {
            boolean active = "continuous".equals(this.data.attackMode);
            this.bot.control.attack(active ? "stop" : "continuous", 1).whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (gridIndex == 8) {
            boolean active = "continuous".equals(this.data.useMode);
            this.bot.control.use(active ? "stop" : "continuous", 1).whenComplete((j, e) -> refreshNow());
            return true;
        }

        // Row 1 Hotbar selector buttons (9..17 -> hotbar 0..8)
        if (gridIndex >= 9 && gridIndex <= 17) {
            int hotbar = gridIndex - 9;
            this.requestInFlight = true;
            this.bot.control.invSelectSlot(hotbar).whenComplete(this::applyInventoryResponse);
            return true;
        }

        // Inventory item slot
        int playerSlot = gridToPlayerSlot(gridIndex);
        if (playerSlot >= 0) {
            this.requestInFlight = true;
            if (shiftDown) {
                this.bot.control.invQuickMove(playerSlot).whenComplete(this::applyInventoryResponse);
            } else {
                this.bot.control.invClick(playerSlot, rightClick).whenComplete(this::applyInventoryResponse);
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_E) {
            this.onClose();
            return true;
        }

        // Drop / hotbar swap on hovered slot
        Minecraft mc = Minecraft.getInstance();
        double mouseX = mc.mouseHandler.xpos() * this.width / Math.max(1, mc.getWindow().getScreenWidth());
        double mouseY = mc.mouseHandler.ypos() * this.height / Math.max(1, mc.getWindow().getScreenHeight());
        int gridIndex = getGridSlotAt(mouseX, mouseY);
        int playerSlot = gridIndex >= 0 ? gridToPlayerSlot(gridIndex) : -1;

        if (playerSlot >= 0 && this.bot.control.isConnected()) {
            if (event.key() == InputConstants.KEY_Q) {
                this.requestInFlight = true;
                this.bot.control.invDrop(playerSlot, event.hasControlDown()).whenComplete(this::applyInventoryResponse);
                return true;
            }
            int hotbarKey = event.key() - InputConstants.KEY_1;
            if (hotbarKey >= 0 && hotbarKey <= 8) {
                this.requestInFlight = true;
                this.bot.control.invSwapHotbar(playerSlot, hotbarKey).whenComplete(this::applyInventoryResponse);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, 0xB0000000);

        // Panel background (vanilla-inspired gray container box)
        graphics.fill(this.leftPos - 1, this.topPos - 1, this.leftPos + PANEL_WIDTH + 1, this.topPos + PANEL_HEIGHT + 1, 0xFF000000);
        graphics.fill(this.leftPos, this.topPos, this.leftPos + PANEL_WIDTH, this.topPos + PANEL_HEIGHT, 0xFFC6C6C6);
        graphics.text(this.font, this.title, this.leftPos + 8, this.topPos + 7, 0xFF404040);

        int gx = this.leftPos + 7;
        int gy = this.topPos + 20;
        int hoveredGrid = getGridSlotAt(mouseX, mouseY);
        List<Component> tooltip = null;

        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int idx = row * COLS + col;
                int sx = gx + col * SLOT_SIZE;
                int sy = gy + row * SLOT_SIZE;

                boolean isActiveHotbarButton = idx >= 9 && idx <= 17 && (idx - 9) == this.data.heldSlot;
                boolean isActiveHotbarSlot = idx >= 45 && idx <= 53 && (idx - 45) == this.data.heldSlot;
                boolean isButtonOn = (idx == 5 && "interval:12".equals(this.data.attackMode))
                        || (idx == 6 && "continuous".equals(this.data.attackMode))
                        || (idx == 8 && "continuous".equals(this.data.useMode));

                int slotBg = 0xFF8B8B8B;
                if (isActiveHotbarButton || isButtonOn) {
                    slotBg = 0xFF55AA55;
                } else if (isActiveHotbarSlot) {
                    slotBg = 0xFF7FA87F;
                } else if (idx == 0) {
                    slotBg = 0xFFAA5555;
                }

                graphics.fill(sx, sy, sx + 17, sy + 17, 0xFF373737);
                graphics.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0xFFFFFFFF);
                graphics.fill(sx + 1, sy + 1, sx + 16, sy + 16, slotBg);

                ItemStack display = getDisplayStack(idx);
                if (!display.isEmpty()) {
                    graphics.item(display, sx + 1, sy + 1);
                    graphics.itemDecorations(this.font, display, sx + 1, sy + 1);
                }

                if (idx == hoveredGrid) {
                    graphics.fill(sx + 1, sy + 1, sx + 16, sy + 16, 0x80FFFFFF);
                    tooltip = getTooltipLines(idx, display);
                }
            }
        }

        // Held cursor stack follows the pointer
        if (!this.data.cursor.isEmpty()) {
            graphics.item(this.data.cursor, mouseX - 8, mouseY - 8);
            graphics.itemDecorations(this.font, this.data.cursor, mouseX - 8, mouseY - 8);
        }

        graphics.centeredText(this.font, Component.literal(this.footerNote),
                this.width / 2, this.topPos + PANEL_HEIGHT + 6, 0xFFDDDDDD);

        if (tooltip != null && !tooltip.isEmpty()) {
            graphics.setComponentTooltipForNextFrame(this.font, tooltip, mouseX, mouseY);
        }

        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private ItemStack getDisplayStack(int gridIndex) {
        if (gridIndex == 0) {
            return new ItemStack(Items.BARRIER);
        }
        if (gridIndex == 5) {
            return new ItemStack(Items.IRON_SWORD);
        }
        if (gridIndex == 6) {
            return new ItemStack(Items.NETHERITE_SWORD);
        }
        if (gridIndex == 8) {
            return new ItemStack(Items.FISHING_ROD);
        }
        if (gridIndex >= 9 && gridIndex <= 17) {
            int num = gridIndex - 8;
            boolean active = (gridIndex - 9) == this.data.heldSlot;
            return new ItemStack(active ? Items.STAINED_GLASS_PANE.lime() : Items.STAINED_GLASS_PANE.gray(), num);
        }
        int playerSlot = gridToPlayerSlot(gridIndex);
        return playerSlot >= 0 ? this.data.getSlot(playerSlot) : ItemStack.EMPTY;
    }

    private List<Component> getTooltipLines(int gridIndex, ItemStack display) {
        List<Component> lines = new ArrayList<>();
        switch (gridIndex) {
            case 0 -> lines.add(Component.literal("§c停止所有动作 (攻击/使用)"));
            case 5 -> lines.add(Component.literal("§e攻击 (间隔 12 tick): "
                    + ("interval:12".equals(this.data.attackMode) ? "§a运行中" : "§7关闭")));
            case 6 -> lines.add(Component.literal("§e持续攻击: "
                    + ("continuous".equals(this.data.attackMode) ? "§a运行中" : "§7关闭")));
            case 8 -> lines.add(Component.literal("§b持续使用: "
                    + ("continuous".equals(this.data.useMode) ? "§a运行中" : "§7关闭")));
            default -> {
                if (gridIndex >= 9 && gridIndex <= 17) {
                    lines.add(Component.literal("§f切换到快捷栏槽位 " + (gridIndex - 8)));
                } else if (!display.isEmpty()) {
                    lines.add(display.getHoverName());
                    if (display.isDamageableItem() && display.getDamageValue() > 0) {
                        lines.add(Component.literal("§7耐久: " + (display.getMaxDamage() - display.getDamageValue())
                                + "/" + display.getMaxDamage()));
                    }
                } else {
                    String hint = switch (gridIndex) {
                        case 1 -> "§7头盔槽";
                        case 2 -> "§7胸甲槽";
                        case 3 -> "§7护腿槽";
                        case 4 -> "§7靴子槽";
                        case 7 -> "§7副手槽";
                        default -> null;
                    };
                    if (hint != null) lines.add(Component.literal(hint));
                }
            }
        }
        return lines;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(this.parent);
    }
}
