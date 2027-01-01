package com.mccfakeplayer.gui;

import com.google.gson.JsonObject;
import com.mccfakeplayer.bot.BotControlClient;
import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotInventoryData;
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
 * GCA-aligned 9x6 (54-slot) fake player inventory viewer & editor matching
 * {@code dev.dubhe.gugle.carpet.tools.player.PlayerInventoryContainer}:
 * <ul>
 *   <li>Row 0 (0-8): [Stop All] [Helmet] [Chest] [Legs] [Boots] [Atk 12gt] [Atk Cont] [Offhand] [Use Cont]</li>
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
    private volatile BotInventoryData data;
    private int leftPos;
    private int topPos;
    private volatile long lastRefreshMs = 0L;
    private volatile boolean requestInFlight = false;
    private volatile String footerNote = "左键/右键 | 双击归集 | Shift快移 | Q丢弃 | 1-9/F交换 | 框外点击丢光标";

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

        // Quick switch to GCA Ender Chest GUI
        this.addRenderableWidget(Button.builder(Component.literal("末影箱"), btn ->
                Minecraft.getInstance().gui.setScreen(new BotEnderChestScreen(this.parent, this.bot)))
                .bounds(this.leftPos + PANEL_WIDTH - 48, this.topPos - 22, 48, 18).build());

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
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            this.footerNote = "§c未连接到 Mcc.BotServer 守护进程";
            return;
        }
        this.requestInFlight = true;
        this.lastRefreshMs = System.currentTimeMillis();
        client.inventory(this.bot.name).whenComplete((json, err) -> {
            this.requestInFlight = false;
            if (err == null && json != null) {
                BotInventoryData inv = BotInventoryData.fromJson(json);
                this.bot.updateFromInventory(inv);
                this.data = inv;
            }
        });
    }

    private void applyInventoryResponse(JsonObject json, Throwable err) {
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

    private boolean isInsidePanel(double mouseX, double mouseY) {
        return mouseX >= this.leftPos && mouseX <= this.leftPos + PANEL_WIDTH
                && mouseY >= this.topPos && mouseY <= this.topPos + PANEL_HEIGHT;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }

        boolean rightClick = event.button() == 1;
        int gridIndex = getGridSlotAt(event.x(), event.y());
        if (gridIndex >= 0) {
            if (handleGridClick(gridIndex, rightClick, event.hasShiftDown(), doubleClick)) {
                return true;
            }
        } else if (!isInsidePanel(event.x(), event.y()) && !this.data.cursor.isEmpty()) {
            // Vanilla outside-window click (-999) throws cursor stack (left = whole, right = single)
            BotControlClient client = this.bot.daemon();
            if (client != null && client.isConnected()) {
                this.requestInFlight = true;
                client.invClick(this.bot.name, -999, rightClick).whenComplete(this::applyInventoryResponse);
                return true;
            }
        }
        return false;
    }

    private boolean handleGridClick(int gridIndex, boolean rightClick, boolean shiftDown, boolean doubleClick) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            return false;
        }

        // Row 0 GCA action buttons (matching PlayerInventoryContainer.java)
        if (gridIndex == 0) {
            client.stopAll(this.bot.name).whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (gridIndex == 5) {
            boolean active = "interval:12".equals(this.data.attackMode);
            client.attack(this.bot.name, active ? "stop" : "interval", 12).whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (gridIndex == 6) {
            boolean active = "continuous".equals(this.data.attackMode);
            client.attack(this.bot.name, active ? "stop" : "continuous", 1).whenComplete((j, e) -> refreshNow());
            return true;
        }
        if (gridIndex == 8) {
            boolean active = "continuous".equals(this.data.useMode);
            client.use(this.bot.name, active ? "stop" : "continuous", 1).whenComplete((j, e) -> refreshNow());
            return true;
        }

        // Row 1 Hotbar selector buttons (9..17 -> hotbar 0..8)
        if (gridIndex >= 9 && gridIndex <= 17) {
            int hotbar = gridIndex - 9;
            this.requestInFlight = true;
            client.invSelectSlot(this.bot.name, hotbar).whenComplete(this::applyInventoryResponse);
            return true;
        }

        // Inventory item slot
        int playerSlot = gridToPlayerSlot(gridIndex);
        if (playerSlot >= 0) {
            this.requestInFlight = true;
            if (shiftDown) {
                client.invQuickMove(this.bot.name, playerSlot).whenComplete(this::applyInventoryResponse);
            } else if (doubleClick && !rightClick) {
                client.invPickupAll(this.bot.name, playerSlot, false).whenComplete(this::applyInventoryResponse);
            } else {
                client.invClick(this.bot.name, playerSlot, rightClick).whenComplete(this::applyInventoryResponse);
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

        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            return super.keyPressed(event);
        }

        Minecraft mc = Minecraft.getInstance();
        double mouseX = mc.mouseHandler.xpos() * this.width / Math.max(1, mc.getWindow().getScreenWidth());
        double mouseY = mc.mouseHandler.ypos() * this.height / Math.max(1, mc.getWindow().getScreenHeight());
        int gridIndex = getGridSlotAt(mouseX, mouseY);
        int playerSlot = gridIndex >= 0 ? gridToPlayerSlot(gridIndex) : -1;

        if (playerSlot >= 0) {
            if (event.key() == InputConstants.KEY_Q) {
                this.requestInFlight = true;
                client.invDrop(this.bot.name, playerSlot, event.hasControlDown()).whenComplete(this::applyInventoryResponse);
                return true;
            }
            if (event.key() == InputConstants.KEY_F) {
                this.requestInFlight = true;
                client.invSwapHotbar(this.bot.name, playerSlot, 40).whenComplete(this::applyInventoryResponse);
                return true;
            }
            int hotbarKey = event.key() - InputConstants.KEY_1;
            if (hotbarKey >= 0 && hotbarKey <= 8) {
                this.requestInFlight = true;
                client.invSwapHotbar(this.bot.name, playerSlot, hotbarKey).whenComplete(this::applyInventoryResponse);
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
            return new ItemStack("interval:12".equals(this.data.attackMode) ? Items.IRON_SWORD : Items.STRUCTURE_VOID);
        }
        if (gridIndex == 6) {
            return new ItemStack("continuous".equals(this.data.attackMode) ? Items.NETHERITE_SWORD : Items.STRUCTURE_VOID);
        }
        if (gridIndex == 8) {
            return new ItemStack("continuous".equals(this.data.useMode) ? Items.FISHING_ROD : Items.STRUCTURE_VOID);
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
            case 0 -> lines.add(Component.literal("§c停止所有动作"));
            case 5 -> lines.add(Component.literal("§e间隔 12 gt攻击："
                    + ("interval:12".equals(this.data.attackMode) ? "§a开启" : "§c关闭")));
            case 6 -> lines.add(Component.literal("§e一直左键："
                    + ("continuous".equals(this.data.attackMode) ? "§a开启" : "§c关闭")));
            case 8 -> lines.add(Component.literal("§b一直右键："
                    + ("continuous".equals(this.data.useMode) ? "§a开启" : "§c关闭")));
            default -> {
                if (gridIndex >= 9 && gridIndex <= 17) {
                    lines.add(Component.literal("§f快捷栏：" + (gridIndex - 8)));
                } else if (!display.isEmpty()) {
                    lines.addAll(Screen.getTooltipFromItem(Minecraft.getInstance(), display));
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
