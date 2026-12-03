package com.mark.customshield;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;

public class CustomShieldClient implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("customshield");
    private static KeyBinding openKey;
    private static boolean started;

    @Override
    public void onInitializeClient() {
        ShieldConfig.load();
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.customshield.open", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_UNKNOWN, KeyBinding.Category.create(Identifier.of("customshield", "main"))));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (openKey.wasPressed()) {
                if (mc.currentScreen == null) mc.setScreen(new ShieldConfigScreen(null));
            }
            // session UUID is available once the client is up; do startup work once
            if (!started && mc.getSession() != null && mc.getSession().getUuidOrNull() != null) {
                started = true;
                ShieldManager.loadLocalFromDisk();
                
                try {
                    byte[] png = Files.exists(ShieldConfig.LOCAL_TEXTURE) ? Files.readAllBytes(ShieldConfig.LOCAL_TEXTURE) : null;
                    ShieldManager.retryPending(png);
                } catch (Exception e) {
                    LOGGER.warn("Pending retry failed", e);
                }
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> ShieldConfig.save());
    }
}
