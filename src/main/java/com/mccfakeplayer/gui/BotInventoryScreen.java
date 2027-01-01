package com.mccfakeplayer.gui;

import com.google.gson.JsonObject;
import com.mccfakeplayer.bot.BotControlClient;
import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotInventoryData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Objects;

/**
 * GCA-aligned 9x6 (54-slot) fake player inventory screen extending vanilla {@link net.minecraft.client.gui.screens.inventory.AbstractContainerScreen}.
 * <p>
 * Layout matches {@code dev.dubhe.gugle.carpet.tools.player.PlayerInventoryContainer}:
 * <ul>
 *   <li>Row 0 (0-8): [Stop All] [Helmet] [Chest] [Legs] [Boots] [Atk 12gt] [Atk Cont] [Offhand] [Use Cont]</li>
 *   <li>Row 1 (9-17): Hotbar selector buttons 1-9</li>
 *   <li>Rows 2-4 (18-44): Bot main inventory (player slots 9-35)</li>
 *   <li>Row 5 (45-53): Bot hotbar (player slots 36-44)</li>
 * </ul>
 */
public final class BotInventoryScreen extends AbstractBotContainerScreen {
    private static final int IMAGE_WIDTH = 176;
    private static final int TOP_FRAME_HEIGHT = 125; // 17px title header + 6 * 18px rows
    private static final int BOTTOM_BORDER_HEIGHT = 7;
    private static final int IMAGE_HEIGHT = TOP_FRAME_HEIGHT + BOTTOM_BORDER_HEIGHT; // 132

    private final SimpleContainer buttonContainer;
    private final SimpleContainer equipContainer;
    private final SimpleContainer mainContainer;
    private final SimpleContainer hotbarContainer;
    private BotInventoryData data;

    public BotInventoryScreen(Screen parent, BotInstance bot) {
        this(new BuildState(), parent, bot);
    }

    private BotInventoryScreen(BuildState state, Screen parent, BotInstance bot) {
        super(
                state.menu,
                Objects.requireNonNull(Minecraft.getInstance().player, "Local player required").getInventory(),
                Component.translatable("screen.mccfakeplayer.inventory.title", bot.name),
                IMAGE_WIDTH,
                IMAGE_HEIGHT,
                parent,
                bot);
        this.buttonContainer = state.buttonContainer;
        this.equipContainer = state.equipContainer;
        this.mainContainer = state.mainContainer;
        this.hotbarContainer = state.hotbarContainer;
        this.data = bot.lastInventory;
        syncMenuFromData(this.data);
    }

    private static final class BuildState {
        final BotGuiMenu menu = new BotGuiMenu();
        final SimpleContainer buttonContainer = new SimpleContainer(13);
        final SimpleContainer equipContainer = new SimpleContainer(5);
        final SimpleContainer mainContainer = new SimpleContainer(27);
        final SimpleContainer hotbarContainer = new SimpleContainer(9);

        BuildState() {
            int btnIdx = 0;
            int equipIdx = 0;
            for (int row = 0; row < 6; row++) {
                for (int col = 0; col < 9; col++) {
                    int gridIdx = row * 9 + col;
                    int x = 8 + col * 18;
                    int y = 18 + row * 18;

                    if (gridIdx == 0 || gridIdx == 5 || gridIdx == 6 || gridIdx == 8 || (gridIdx >= 9 && gridIdx <= 17)) {
                        menu.addBotSlot(new BotGuiSlot(buttonContainer, btnIdx++, x, y, true, null, -1, null));
                    } else if (gridIdx >= 1 && gridIdx <= 4) {
                        int playerSlot = 4 + gridIdx; // 5..8
                        EquipmentSlot eqSlot = switch (gridIdx) {
                            case 1 -> EquipmentSlot.HEAD;
                            case 2 -> EquipmentSlot.CHEST;
                            case 3 -> EquipmentSlot.LEGS;
                            default -> EquipmentSlot.FEET;
                        };
                        Identifier icon = switch (gridIdx) {
                            case 1 -> InventoryMenu.EMPTY_ARMOR_SLOT_HELMET;
                            case 2 -> InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE;
                            case 3 -> InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS;
                            default -> InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS;
                        };
                        menu.addBotSlot(new BotGuiSlot(equipContainer, equipIdx++, x, y, false, eqSlot, playerSlot, icon));
                    } else if (gridIdx == 7) {
                        menu.addBotSlot(new BotGuiSlot(
                                equipContainer, equipIdx++, x, y, false, null, 45, InventoryMenu.EMPTY_ARMOR_SLOT_SHIELD));
                    } else if (gridIdx >= 18 && gridIdx <= 44) {
                        int mainIdx = gridIdx - 18;
                        menu.addBotSlot(new BotGuiSlot(mainContainer, mainIdx, x, y, false, null, 9 + mainIdx, null));
                    } else {
                        int hbIdx = gridIdx - 45;
                        menu.addBotSlot(new BotGuiSlot(hotbarContainer, hbIdx, x, y, false, null, 36 + hbIdx, null));
                    }
                }
            }
        }
    }

    @Override
    protected void init() {
        super.init();

        // Quick switch to GCA Ender Chest GUI
        this.addRenderableWidget(Button.builder(Component.literal("末影箱"), btn ->
                Minecraft.getInstance().gui.setScreen(new BotEnderChestScreen(this.parent, this.bot)))
                .bounds(this.leftPos + this.imageWidth - 48, this.topPos - 20, 48, 18).build());

        refreshNow();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        long now = System.currentTimeMillis();
        if (!this.pollInFlight && !hasInFlightMutations() && !this.isQuickCrafting && now - this.lastRefreshMs >= 500L) {
            refreshNow();
        }
    }

    private void refreshNow() {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            this.statusNote = "§c未连接到 Mcc.BotServer 守护进程";
            return;
        }
        this.pollInFlight = true;
        this.lastRefreshMs = System.currentTimeMillis();
        long pollStartSeq = currentMutationSeq();
        client.inventory(this.bot.name).whenComplete((json, err) -> Minecraft.getInstance().execute(() -> {
            this.pollInFlight = false;
            if (err == null && json != null && canApplyPollResult(pollStartSeq)) {
                this.statusNote = "";
                applyInventorySnapshot(BotInventoryData.fromJson(json));
            }
        }));
    }

    private void handleMutationResponse(long seq, JsonObject json, Throwable err) {
        endMutation(seq, () -> {
            if (err != null) {
                this.statusNote = "§c操作失败: " + err.getMessage();
                refreshNow();
                return;
            }
            this.statusNote = "";
            if (json != null) {
                applyInventorySnapshot(BotInventoryData.fromJson(json));
            }
        });
    }

    private void applyInventorySnapshot(BotInventoryData inv) {
        this.bot.updateFromInventory(inv);
        this.data = inv;
        syncMenuFromData(inv);
    }

    private void syncMenuFromData(BotInventoryData inv) {
        boolean atk12 = "interval:12".equals(inv.attackMode);
        boolean atkCont = "continuous".equals(inv.attackMode);
        boolean useCont = "continuous".equals(inv.useMode);

        // Button container order matches BuildState slot insertion: [0]=stopAll, [1]=atk12, [2]=atkCont, [3]=useCont, [4..12]=hotbar 1..9
        this.buttonContainer.setItem(0, gcaResetButtonItem("停止所有动作"));
        this.buttonContainer.setItem(1, gcaToggleItem(atk12, "间隔 12 gt攻击：" + (atk12 ? "开启" : "关闭")));
        this.buttonContainer.setItem(2, gcaToggleItem(atkCont, "一直左键：" + (atkCont ? "开启" : "关闭")));
        this.buttonContainer.setItem(3, gcaToggleItem(useCont, "一直右键：" + (useCont ? "开启" : "关闭")));
        for (int i = 0; i < 9; i++) {
            this.buttonContainer.setItem(4 + i, gcaHotbarButtonItem(i + 1, i == inv.heldSlot));
        }

        // Armor (5..8) + Offhand (45)
        this.equipContainer.setItem(0, copyOrEmpty(inv.getSlot(5)));
        this.equipContainer.setItem(1, copyOrEmpty(inv.getSlot(6)));
        this.equipContainer.setItem(2, copyOrEmpty(inv.getSlot(7)));
        this.equipContainer.setItem(3, copyOrEmpty(inv.getSlot(8)));
        this.equipContainer.setItem(4, copyOrEmpty(inv.getSlot(45)));

        // Main inventory (9..35)
        for (int i = 0; i < 27; i++) {
            this.mainContainer.setItem(i, copyOrEmpty(inv.getSlot(9 + i)));
        }

        // Hotbar (36..44)
        for (int i = 0; i < 9; i++) {
            this.hotbarContainer.setItem(i, copyOrEmpty(inv.getSlot(36 + i)));
        }

        this.menu.setCarried(copyOrEmpty(inv.cursor));
    }

    private static ItemStack copyOrEmpty(ItemStack stack) {
        return stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    @Override
    protected boolean isRemoteReady() {
        BotControlClient client = this.bot.daemon();
        return client != null && client.isConnected();
    }

    @Override
    protected void onGcaButtonClicked(int menuSlotIndex) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) {
            return;
        }

        if (menuSlotIndex == 0) {
            client.stopAll(this.bot.name).whenComplete((j, e) -> refreshNow());
            return;
        }
        if (menuSlotIndex == 5) {
            boolean active = "interval:12".equals(this.data.attackMode);
            client.attack(this.bot.name, active ? "stop" : "interval", 12).whenComplete((j, e) -> refreshNow());
            return;
        }
        if (menuSlotIndex == 6) {
            boolean active = "continuous".equals(this.data.attackMode);
            client.attack(this.bot.name, active ? "stop" : "continuous", 1).whenComplete((j, e) -> refreshNow());
            return;
        }
        if (menuSlotIndex == 8) {
            boolean active = "continuous".equals(this.data.useMode);
            client.use(this.bot.name, active ? "stop" : "continuous", 1).whenComplete((j, e) -> refreshNow());
            return;
        }
        if (menuSlotIndex >= 9 && menuSlotIndex <= 17) {
            int hotbar = menuSlotIndex - 9;
            long seq = beginMutation();
            client.invSelectSlot(this.bot.name, hotbar).whenComplete((j, e) -> handleMutationResponse(seq, j, e));
        }
    }

    @Override
    protected void dispatchClick(int serverSlot, boolean rightClick) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.invClick(this.bot.name, serverSlot, rightClick).whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchQuickMove(int serverSlot) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.invQuickMove(this.bot.name, serverSlot).whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchSwapHotbar(int serverSlot, int hotbar) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.invSwapHotbar(this.bot.name, serverSlot, hotbar).whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchDrop(int serverSlot, boolean whole) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.invDrop(this.bot.name, serverSlot, whole).whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchPickupAll(int serverSlot, boolean rightClick) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.invPickupAll(this.bot.name, serverSlot, rightClick).whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    protected void dispatchDrag(boolean rightClick, List<Integer> serverSlots, int maxStackSize) {
        BotControlClient client = this.bot.daemon();
        if (client == null || !client.isConnected()) return;
        long seq = beginMutation();
        client.invDrag(this.bot.name, rightClick, serverSlots, maxStackSize)
                .whenComplete((j, e) -> handleMutationResponse(seq, j, e));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        int left = (this.width - this.imageWidth) / 2;
        int top = (this.height - this.imageHeight) / 2;
        // Native vanilla generic_54.png top 6 rows (176x125) + bottom frame border (176x7)
        graphics.blit(RenderPipelines.GUI_TEXTURED, CONTAINER_BACKGROUND, left, top, 0.0f, 0.0f,
                this.imageWidth, TOP_FRAME_HEIGHT, 256, 256);
        graphics.blit(RenderPipelines.GUI_TEXTURED, CONTAINER_BACKGROUND, left, top + TOP_FRAME_HEIGHT, 0.0f, 215.0f,
                this.imageWidth, BOTTOM_BORDER_HEIGHT, 256, 256);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        // Draw only the bot inventory title (no bottom real-player inventory label on this 6-row view)
        graphics.text(this.font, this.title, this.titleLabelX, this.titleLabelY, 0xFF404040, false);
    }
}
