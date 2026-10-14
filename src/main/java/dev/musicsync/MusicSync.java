package dev.musicsync;

import net.fabricmc.api.ModInitializer;
import dev.musicsync.network.MusicProtocol;
import dev.musicsync.server.MusicSyncServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MusicSync implements ModInitializer {
    public static final String MOD_ID = "musicsync";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        MusicProtocol.register();
        MusicSyncServer.register();
        LOGGER.info("MusicSync loaded; per-dimension music sessions enabled");
    }
}
