package com.mccfakeplayer;

import com.mccfakeplayer.bot.BotInstance;
import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.command.BotCommands;
import com.mccfakeplayer.config.ModConfig;
import com.mccfakeplayer.gui.BotEnderChestScreen;
import com.mccfakeplayer.gui.BotInventoryScreen;
import com.mccfakeplayer.gui.BotManagerScreen;
import com.mccfakeplayer.gui.MccConfigScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;

/**
 * Client-side Fabric 26.3 entrypoint for MCC FakePlayer.
 */
public final class MccFakePlayerClient implements ClientModInitializer {
    public static final String MOD_ID = "mccfakeplayer";

    private static KeyMapping openManagerKey;
    private static KeyMapping openConfigKey;

    @Override
    public void onInitializeClient() {
        ModConfig.get();
        // Load persisted bot roster early (and auto-import old bot-server.log before any daemon starts).
        BotManager.get();

        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        openManagerKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.mccfakeplayer.open_manager",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_O,
                category));
        openConfigKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.mccfakeplayer.open_config",
                InputConstants.Type.KEYBOARD,
                InputConstants.UNKNOWN.getValue(),
                category));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                BotCommands.register(dispatcher));

        // GCA-style in-world interaction: right-click a managed bot -> Inventory, Shift+right-click -> Ender Chest.
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClientSide() || hand != InteractionHand.MAIN_HAND || !ModConfig.get().rightClickBotGui) {
                return InteractionResult.PASS;
            }
            if (!(entity instanceof Player targetPlayer)) {
                return InteractionResult.PASS;
            }
            BotInstance bot = BotManager.get().getBot(targetPlayer.getGameProfile().name());
            if (bot == null || !bot.isAlive()) {
                return InteractionResult.PASS;
            }

            Minecraft mc = Minecraft.getInstance();
            boolean openEnderChest = player.isShiftKeyDown();
            mc.execute(() -> mc.gui.setScreen(openEnderChest
                    ? new BotEnderChestScreen(null, bot)
                    : new BotInventoryScreen(null, bot)));
            return InteractionResult.CONSUME;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openManagerKey.consumeClick()) {
                client.gui.setScreen(new BotManagerScreen(client.gui.screen()));
            }
            while (openConfigKey.consumeClick()) {
                client.gui.setScreen(new MccConfigScreen(client.gui.screen()));
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> BotManager.get().shutdownAll());
    }
}
