package com.mark.customshield;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted settings: config/customshield/config.json */
public final class ShieldConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("customshield");
    public static final Path FILE = DIR.resolve("config.json");
    /** Locally stored final texture of my own shield. */
    public static final Path LOCAL_TEXTURE = DIR.resolve("shield.png");

    public boolean enabled = true;
    public boolean showOthers = true;
    /** True if the last upload/delete failed and should be retried on next launch. */
    public boolean pendingUpload = false;
    public boolean pendingDelete = false;

    private static ShieldConfig instance = new ShieldConfig();

    public static ShieldConfig get() { return instance; }

    public static void load() {
        try {
            if (Files.exists(FILE)) {
                ShieldConfig c = GSON.fromJson(Files.readString(FILE), ShieldConfig.class);
                if (c != null) instance = c;
            }
        } catch (Exception e) {
            CustomShieldClient.LOGGER.warn("Could not read config", e);
        }
    }

    public static void save() {
        try {
            Files.createDirectories(DIR);
            Files.writeString(FILE, GSON.toJson(instance));
        } catch (IOException e) {
            CustomShieldClient.LOGGER.warn("Could not save config", e);
        }
    }
}
