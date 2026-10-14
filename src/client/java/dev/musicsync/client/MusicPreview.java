package dev.musicsync.client;

import dev.musicsync.MusicSync;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.Music;
import net.minecraft.util.RandomSource;

/** Local-only diagnostic playback, owned exclusively by the client thread. */
public final class MusicPreview {
    private final Minecraft client;
    private PinnedMusicSound current;
    private ClientLevel startedLevel;
    private Identifier selectedPath;

    public MusicPreview(Minecraft client) {
        this.client = client;
    }

    public boolean isActive() {
        return current != null;
    }

    public int play(FabricClientCommandSource source) {
        if (client.level == null || client.player == null) {
            source.sendError(Component.translatable("musicsync.preview.no_world"));
            return 0;
        }

        Music music = client.getSituationalMusic();
        if (music == null) {
            source.sendError(Component.translatable("musicsync.preview.no_music"));
            return 0;
        }

        SoundManager manager = client.getSoundManager();
        Identifier eventId = music.sound().value().location();
        WeighedSoundEvents event = manager.getSoundEvent(eventId);
        if (event == null) {
            source.sendError(Component.translatable("musicsync.preview.missing_event", eventId));
            return 0;
        }

        RandomSource random = RandomSource.create();
        Sound selected = event.getSound(random);
        if (selected == SoundManager.EMPTY_SOUND || selected == SoundManager.INTENTIONALLY_EMPTY_SOUND) {
            source.sendError(Component.translatable("musicsync.preview.empty_event", eventId));
            return 0;
        }
        if (client.getResourceManager().getResource(selected.getPath()).isEmpty()) {
            source.sendError(Component.translatable("musicsync.preview.missing_resource", selected.getPath()));
            return 0;
        }

        PinnedMusicSound next = new PinnedMusicSound(eventId, event, selected, random, client::getMusicVolume);
        stop();
        client.getMusicManager().stopPlaying();
        current = next;
        startedLevel = client.level;
        selectedPath = selected.getPath();
        try {
            SoundEngine.PlayResult result = manager.play(next);
            if (result == SoundEngine.PlayResult.NOT_STARTED) {
                stop();
                source.sendError(Component.translatable("musicsync.preview.not_started"));
                return 0;
            }
            source.sendFeedback(Component.translatable("musicsync.preview.queued", eventId, selectedPath));
            if (result == SoundEngine.PlayResult.STARTED_SILENTLY) {
                source.sendFeedback(Component.translatable("musicsync.preview.silent"));
            }
            MusicSync.LOGGER.info("MusicSync preview: event={}, resource={}, pitch={}",
                    eventId, selectedPath, next.getPitch());
            return 1;
        } catch (RuntimeException error) {
            stop();
            MusicSync.LOGGER.error("Failed to start MusicSync preview", error);
            source.sendError(Component.translatable("musicsync.preview.not_started"));
            return 0;
        }
    }

    public void tick() {
        if (current == null) {
            return;
        }
        // A new ClientLevel also covers portals and world changes without extra hooks.
        if (client.level != startedLevel || client.player == null
                || !client.getSoundManager().isActive(current)) {
            stop();
        }
    }

    public void stop() {
        PinnedMusicSound previous = current;
        current = null;
        startedLevel = null;
        selectedPath = null;
        if (previous != null) {
            previous.markStopped();
            client.getSoundManager().stop(previous);
            if (client.level != null) {
                // Resume vanilla with its ordinary delay, not an immediate second track.
                client.getMusicManager().stopPlaying();
            }
        }
    }

    public int stop(FabricClientCommandSource source) {
        boolean wasActive = isActive();
        stop();
        source.sendFeedback(Component.translatable(wasActive
                ? "musicsync.preview.stopped" : "musicsync.preview.inactive"));
        return 1;
    }

    public int status(FabricClientCommandSource source) {
        source.sendFeedback(current == null
                ? Component.translatable("musicsync.preview.inactive")
                : Component.translatable("musicsync.preview.status", current.getIdentifier(), selectedPath));
        return 1;
    }
}
