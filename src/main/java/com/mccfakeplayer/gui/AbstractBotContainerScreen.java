package com.mccfakeplayer.gui;

import com.mccfakeplayer.bot.BotInstance;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared base screen extending vanilla Minecraft's {@link AbstractContainerScreen} so that every mouse
 * and keyboard gesture (left/right click, drag-split with live preview, double-click gather, Shift+click,
 * Shift+double-click mass transfer, outside-window cursor throw, Q/Ctrl+Q, 1-9, F, E/ESC) matches
 * vanilla Minecraft and GCA verbatim, while routing clicks to {@code Mcc.BotServer} instead of the local
 * player's {@code MultiPlayerGameMode}.
 */
public abstract class AbstractBotContainerScreen extends AbstractContainerScreen<BotGuiMenu> {
    protected static final Identifier CONTAINER_BACKGROUND =
            Identifier.withDefaultNamespace("textures/gui/container/generic_54.png");

    protected static final Style GCA_STYLE = Style.EMPTY.withBold(true).withItalic(false);

    protected final Screen parent;
    protected final BotInstance bot;

    private final AtomicLong mutationSeq = new AtomicLong(0L);
    private volatile long appliedSeq = 0L;
    private final AtomicInteger inFlightMutations = new AtomicInteger(0);

    protected volatile long lastRefreshMs = 0L;
    protected volatile boolean pollInFlight = false;
    protected volatile String statusNote = "";

    private boolean suppressNextRelease = false;
    private int pendingDragType = -1;
    private final List<Integer> pendingDragSlots = new ArrayList<>();

    protected AbstractBotContainerScreen(
            BotGuiMenu menu,
            Inventory playerInventory,
            Component title,
            int imageWidth,
            int imageHeight,
            Screen parent,
            BotInstance bot) {
        super(menu, playerInventory, title, imageWidth, imageHeight);
        this.parent = parent;
        this.bot = bot;
    }

    protected long beginMutation() {
        this.inFlightMutations.incrementAndGet();
        this.lastRefreshMs = System.currentTimeMillis();
        return this.mutationSeq.incrementAndGet();
    }

    protected void endMutation(long seq, Runnable applyOnRenderThread) {
        Minecraft.getInstance().execute(() -> {
            this.inFlightMutations.decrementAndGet();
            this.lastRefreshMs = System.currentTimeMillis();
            if (seq >= this.appliedSeq) {
                this.appliedSeq = seq;
                if (applyOnRenderThread != null) {
                    applyOnRenderThread.run();
                }
            }
        });
    }

    protected long currentMutationSeq() {
        return this.mutationSeq.get();
    }

    protected boolean hasInFlightMutations() {
        return this.inFlightMutations.get() > 0;
    }

    protected boolean canApplyPollResult(long pollStartSeq) {
        return !this.isQuickCrafting && !hasInFlightMutations() && pollStartSeq == this.mutationSeq.get();
    }

    protected BotGuiSlot findBotSlotAt(double mouseX, double mouseY) {
        for (Slot slot : this.menu.slots) {
            if (slot instanceof BotGuiSlot bs && slot.isActive()
                    && this.isHovering(slot.x, slot.y, 16, 16, mouseX, mouseY)) {
                return bs;
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        // If a top/external widget button (e.g. switch Inventory/EnderChest) is under cursor,
        // let Screen handle it and suppress the matching mouseReleased so a carried item is never thrown.
        if (this.getChildAt(event.x(), event.y()).isPresent()) {
            boolean handled = super.mouseClicked(event, doubleClick);
            if (handled) {
                this.suppressNextRelease = true;
            }
            return handled;
        }

        // GCA button slots fire immediately on press without disturbing or picking up carried items.
        BotGuiSlot hovered = findBotSlotAt(event.x(), event.y());
        if (hovered != null && hovered.isButton) {
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT
                    || event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
                onGcaButtonClicked(hovered.index);
                this.suppressNextRelease = true;
                return true;
            }
        }

        this.suppressNextRelease = false;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (this.suppressNextRelease) {
            this.suppressNextRelease = false;
            this.setDragging(false);
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    protected void slotClicked(Slot slot, int slotId, int button, ContainerInput input) {
        // Never call super.slotClicked(...): we route exclusively to Mcc.BotServer.
        if (!isRemoteReady()) {
            return;
        }

        switch (input) {
            case QUICK_CRAFT -> handleQuickCraftClick(slot, button);
            case PICKUP -> {
                boolean rightClick = (button == 1);
                if (slotId == -999) {
                    ItemStack carried = this.menu.getCarried();
                    if (!carried.isEmpty()) {
                        if (rightClick && carried.getCount() > 1) {
                            this.menu.setCarried(carried.copyWithCount(carried.getCount() - 1));
                        } else {
                            this.menu.setCarried(ItemStack.EMPTY);
                        }
                        dispatchClick(-999, rightClick);
                    }
                } else if (slot instanceof BotGuiSlot bs) {
                    if (bs.isButton) {
                        onGcaButtonClicked(bs.index);
                    } else if (bs.getServerSlot() >= 0) {
                        applyOptimisticPickup(bs, rightClick);
                        dispatchClick(bs.getServerSlot(), rightClick);
                    }
                }
            }
            case QUICK_MOVE -> {
                if (slot instanceof BotGuiSlot bs) {
                    if (bs.isButton) {
                        onGcaButtonClicked(bs.index);
                    } else if (bs.getServerSlot() >= 0) {
                        dispatchQuickMove(bs.getServerSlot());
                    }
                }
            }
            case SWAP -> {
                if (slot instanceof BotGuiSlot bs && !bs.isButton && bs.getServerSlot() >= 0) {
                    dispatchSwapHotbar(bs.getServerSlot(), button);
                }
            }
            case THROW -> {
                if (slotId != -999 && slot instanceof BotGuiSlot bs && !bs.isButton && bs.getServerSlot() >= 0) {
                    dispatchDrop(bs.getServerSlot(), button == 1);
                }
            }
            case PICKUP_ALL -> {
                if (slot instanceof BotGuiSlot bs && !bs.isButton && bs.getServerSlot() >= 0) {
                    dispatchPickupAll(bs.getServerSlot(), button == 1);
                }
            }
            case CLONE -> {
                // Survival fake players do not support creative middle-click cloning.
            }
        }
    }

    private void handleQuickCraftClick(Slot slot, int button) {
        int header = AbstractContainerMenu.getQuickcraftHeader(button);
        int type = AbstractContainerMenu.getQuickcraftType(button);
        if (header == 0) {
            this.pendingDragSlots.clear();
            this.pendingDragType = type;
        } else if (header == 1) {
            if (slot instanceof BotGuiSlot bs && !bs.isButton && bs.getServerSlot() >= 0) {
                this.pendingDragSlots.add(bs.getServerSlot());
            }
        } else if (header == 2) {
            int dragType = this.pendingDragType;
            List<Integer> slots = List.copyOf(this.pendingDragSlots);
            this.pendingDragSlots.clear();
            this.pendingDragType = -1;
            if (!slots.isEmpty() && (dragType == 0 || dragType == 1)) {
                int maxStackSize = this.menu.getCarried().isEmpty() ? 64 : this.menu.getCarried().getMaxStackSize();
                dispatchDrag(dragType == 1, slots, maxStackSize);
            }
        }
    }

    /**
     * Lightweight client-side prediction for single PICKUP clicks so rapid double-clicks and
     * click-then-drag immediately see the updated carried stack on the very next frame before
     * the ~2 ms loopback response reconciles the full authoritative state.
     */
    private void applyOptimisticPickup(BotGuiSlot slot, boolean rightClick) {
        ItemStack carried = this.menu.getCarried();
        ItemStack slotStack = slot.getItem();

        if (carried.isEmpty()) {
            if (slotStack.isEmpty()) {
                return;
            }
            if (!rightClick) {
                this.menu.setCarried(slotStack.copy());
                slot.set(ItemStack.EMPTY);
            } else {
                int take = (slotStack.getCount() + 1) / 2;
                int remain = slotStack.getCount() - take;
                this.menu.setCarried(slotStack.copyWithCount(take));
                slot.set(remain > 0 ? slotStack.copyWithCount(remain) : ItemStack.EMPTY);
            }
            return;
        }

        // Do not speculatively place into armor slots (server validates equipment slot compatibility).
        if (slot.isArmorSlot) {
            return;
        }

        if (slotStack.isEmpty()) {
            if (!rightClick) {
                slot.set(carried.copy());
                this.menu.setCarried(ItemStack.EMPTY);
            } else {
                slot.set(carried.copyWithCount(1));
                this.menu.setCarried(carried.getCount() > 1
                        ? carried.copyWithCount(carried.getCount() - 1)
                        : ItemStack.EMPTY);
            }
            return;
        }

        if (ItemStack.isSameItemSameComponents(carried, slotStack)) {
            int max = Math.min(slot.getMaxStackSize(carried), carried.getMaxStackSize());
            int room = Math.max(0, max - slotStack.getCount());
            int move = rightClick ? Math.min(1, room) : Math.min(carried.getCount(), room);
            if (move > 0) {
                slot.set(slotStack.copyWithCount(slotStack.getCount() + move));
                int remain = carried.getCount() - move;
                this.menu.setCarried(remain > 0 ? carried.copyWithCount(remain) : ItemStack.EMPTY);
            }
        } else if (!rightClick) {
            slot.set(carried.copy());
            this.menu.setCarried(slotStack.copy());
        }
    }

    @Override
    protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (this.hoveredSlot instanceof BotGuiSlot bs && bs.isButton && bs.hasItem()) {
            ItemStack stack = bs.getItem();
            graphics.setTooltipForNextFrame(
                    this.font,
                    this.getTooltipFromContainerItem(stack),
                    stack.getTooltipImage(),
                    mouseX,
                    mouseY,
                    stack.get(DataComponents.TOOLTIP_STYLE),
                    true);
            return;
        }
        super.extractTooltip(graphics, mouseX, mouseY);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        String note = this.statusNote;
        if (note != null && !note.isEmpty()) {
            graphics.centeredText(
                    this.font,
                    Component.literal(note),
                    this.width / 2,
                    this.topPos + this.imageHeight + 6,
                    0xFFDDDDDD);
        }
    }

    @Override
    public void onClose() {
        onBotScreenClose();
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    @Override
    public void removed() {
        super.removed();
        onBotScreenRemoved();
    }

    // ---- GCA Button ItemStack factories (aligned with GCA ButtonBuilder.java) ----

    protected static ItemStack gcaToggleItem(boolean on, String text) {
        ItemStack stack = new ItemStack(on ? Items.BARRIER : Items.STRUCTURE_VOID);
        Style style = GCA_STYLE.withColor(on ? ChatFormatting.GREEN : ChatFormatting.RED);
        stack.set(DataComponents.ITEM_NAME, Component.literal(text).withStyle(style));
        return stack;
    }

    protected static ItemStack gcaResetButtonItem(String text) {
        ItemStack stack = new ItemStack(Items.STRUCTURE_VOID);
        Style style = GCA_STYLE.withColor(ChatFormatting.RED);
        stack.set(DataComponents.ITEM_NAME, Component.literal(text).withStyle(style));
        return stack;
    }

    protected static ItemStack gcaHotbarButtonItem(int num, boolean active) {
        ItemStack stack = new ItemStack(active ? Items.BARRIER : Items.STRUCTURE_VOID, num);
        Style style = GCA_STYLE.withColor(ChatFormatting.WHITE);
        stack.set(DataComponents.ITEM_NAME, Component.literal("快捷栏：" + num).withStyle(style));
        return stack;
    }

    protected static ItemStack gcaNoneButtonItem() {
        ItemStack stack = new ItemStack(Items.STAINED_GLASS_PANE.red());
        Style style = GCA_STYLE.withColor(ChatFormatting.WHITE);
        stack.set(DataComponents.ITEM_NAME, Component.literal("暂无功能").withStyle(style));
        return stack;
    }

    protected static ItemStack gcaCustomButtonItem(Item item, String text, ChatFormatting color) {
        ItemStack stack = new ItemStack(item);
        Style style = GCA_STYLE.withColor(color);
        stack.set(DataComponents.ITEM_NAME, Component.literal(text).withStyle(style));
        return stack;
    }

    // ---- Subclass hooks ----

    protected abstract boolean isRemoteReady();

    protected abstract void onGcaButtonClicked(int menuSlotIndex);

    protected abstract void dispatchClick(int serverSlot, boolean rightClick);

    protected abstract void dispatchQuickMove(int serverSlot);

    protected abstract void dispatchSwapHotbar(int serverSlot, int hotbar);

    protected abstract void dispatchDrop(int serverSlot, boolean whole);

    protected abstract void dispatchPickupAll(int serverSlot, boolean rightClick);

    protected abstract void dispatchDrag(boolean rightClick, List<Integer> serverSlots, int maxStackSize);

    protected void onBotScreenClose() {
    }

    protected void onBotScreenRemoved() {
    }
}
