package dev.musicsync;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MusicSync implements ModInitializer {
    public static final String MOD_ID = "musicsync";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("MusicSync common entrypoint loaded; synchronization is not enabled yet");
    }
}
