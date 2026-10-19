package dev.musicsync.client;

import dev.musicsync.MusicSync;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import dev.musicsync.network.MusicProtocol.ServerPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.Music;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class MusicSyncClient implements ClientModInitializer {
    private static MusicPreview preview;
    private static SynchronizedMusic sync;

    public static boolean holdsVanillaMusic() {
        return preview != null && preview.isActive()
                || sync != null && sync.isManaged() && !sync.allowsVanillaTick();
    }

    public static boolean interceptStart(Music music) {
        if (sync == null || !sync.isManaged()) return false;
        sync.offer(music);
        return true;
    }

    @Override
    public void onInitializeClient() {
        preview = new MusicPreview(Minecraft.getInstance());
        sync = new SynchronizedMusic(Minecraft.getInstance(), preview);
        ClientPlayNetworking.registerGlobalReceiver(ServerPacket.TYPE, (packet, context) -> sync.receive(packet));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                dispatcher.register(ClientAdminCommands.addTo(literal("musicsync")
                        .executes(command -> sync.status(command.getSource()))
                        .then(literal("preview").executes(command -> {
                            if (sync.isManaged()) {
                                command.getSource().sendError(Component.translatable("musicsync.sync.preview_disabled"));
                                return 0;
                            }
                            return preview.play(command.getSource());
                        }))
                        .then(literal("stop").executes(command -> sync.isManaged()
                                ? sync.leave(command.getSource()) : preview.stop(command.getSource())))
                        .then(literal("leave").executes(command -> sync.leave(command.getSource())))
                        .then(literal("join").executes(command -> sync.join(command.getSource())))
                        .then(literal("status").executes(command -> sync.status(command.getSource()))))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> { preview.tick(); sync.tick(); });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { preview.stop(); sync.disconnect(); });

        Identifier reloadId = Identifier.fromNamespaceAndPath(MusicSync.MOD_ID, "preview_reset");
        ResourceLoader loader = ResourceLoader.get(PackType.CLIENT_RESOURCES);
        loader.registerReloadListener(reloadId, (ResourceManagerReloadListener) resources -> {
            preview.stop();
            sync.resourcesReloaded();
        });
        loader.addListenerOrdering(ResourceReloaderKeys.Client.SOUNDS, reloadId);
        MusicSync.LOGGER.info("MusicSync client ready; synchronization activates on supported servers");
    }
}
