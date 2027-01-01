package com.mccfakeplayer;

import com.mccfakeplayer.bot.BotManager;
import com.mccfakeplayer.command.BotCommands;
import com.mccfakeplayer.config.ModConfig;
import com.mccfakeplayer.gui.BotManagerScreen;
import com.mccfakeplayer.gui.MccConfigScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/**
 * Client-side Fabric 26.3 entrypoint for MCC FakePlayer.
 */
public final class MccFakePlayerClient implements ClientModInitializer {
    public static final String MOD_ID = "mccfakeplayer";

    private static KeyMapping openManagerKey;
    private static KeyMapping openConfigKey;

    @Override
    public void onInitializeClient() {
        // Ensure config file exists on startup.
        ModConfig.get();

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
