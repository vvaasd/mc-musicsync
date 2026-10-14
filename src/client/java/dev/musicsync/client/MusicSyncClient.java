package dev.musicsync.client;

import dev.musicsync.MusicSync;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class MusicSyncClient implements ClientModInitializer {
    private static MusicPreview preview;

    public static boolean isPreviewActive() {
        return preview != null && preview.isActive();
    }

    @Override
    public void onInitializeClient() {
        preview = new MusicPreview(Minecraft.getInstance());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                dispatcher.register(literal("musicsync")
                        .executes(command -> preview.status(command.getSource()))
                        .then(literal("preview").executes(command -> preview.play(command.getSource())))
                        .then(literal("stop").executes(command -> preview.stop(command.getSource())))
                        .then(literal("status").executes(command -> preview.status(command.getSource())))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> preview.tick());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> preview.stop());

        Identifier reloadId = Identifier.fromNamespaceAndPath(MusicSync.MOD_ID, "preview_reset");
        ResourceLoader loader = ResourceLoader.get(PackType.CLIENT_RESOURCES);
        loader.registerReloadListener(reloadId, (ResourceManagerReloadListener) resources -> preview.stop());
        loader.addListenerOrdering(ResourceReloaderKeys.Client.SOUNDS, reloadId);
        MusicSync.LOGGER.info("MusicSync client entrypoint loaded; /musicsync preview is available");
    }
}
