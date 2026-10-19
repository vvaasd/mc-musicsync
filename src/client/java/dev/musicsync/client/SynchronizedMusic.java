package dev.musicsync.client;

import dev.musicsync.MusicSync;
import dev.musicsync.client.mixin.MusicManagerAccess;
import dev.musicsync.network.MusicProtocol.*;
import java.io.IOException;
import java.util.UUID;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.Music;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.ConstantFloat;

/** All state except asynchronous resource decoding belongs to the client thread. */
public final class SynchronizedMusic {
    private final Minecraft client;
    private final MusicPreview preview;
    private ServerClock clock = new ServerClock();
    private ClientLevel level;
    private boolean helloSent;
    private boolean disabled;
    private boolean managed;
    private boolean leader;
    private boolean idle;
    private boolean offering;
    private boolean readySent;
    private long session;
    private long revision;
    private long nextPing;
    private long deadline = Long.MAX_VALUE;
    private long preparationExpiry;
    private Track track;
    private AudioStream prepared;
    private PinnedMusicSound playing;

    public SynchronizedMusic(Minecraft client, MusicPreview preview) {
        this.client = client;
        this.preview = preview;
    }

    private static long now() { return System.nanoTime() / 1_000_000; }
    public boolean isManaged() { return managed; }
    public boolean allowsVanillaTick() { return managed && leader && idle && !offering; }

    public void receive(ServerPacket packet) {
        if (disabled || client.level == null || client.player == null) return;
        if (packet.notice() == Notice.CLOCK) {
            if (clock.accept(packet.echo(), packet.timestamp(), now())) sendReady();
            return;
        }
        if (!packet.dimension().equals(client.level.dimension().identifier())) return;
        if (level == client.level && managed && packet.session() < session) return;
        boolean newLevel = level != client.level || !managed;
        boolean wasLeader = leader;
        boolean newSession = newLevel || packet.session() != session;
        if (newSession) clearTrack();
        level = client.level;
        managed = true;
        helloSent = true;
        session = packet.session();
        UUID local = client.player.getUUID();
        leader = local.equals(packet.leader());
        preview.stop();
        switch (packet.notice()) {
            case IDLE -> {
                boolean wasIdle = idle;
                idle = true;
                offering = false;
                if (newSession || !wasIdle || (!wasLeader && leader)) {
                    client.getMusicManager().stopPlaying();
                    if (newLevel || (!wasLeader && leader))
                        ((MusicManagerAccess) client.getMusicManager()).musicsync$setNextSongDelay(100);
                }
            }
            case BUSY -> {
                idle = false;
                offering = false;
                client.getMusicManager().stopPlaying();
            }
            case PREPARE -> {
                idle = false;
                offering = false;
                client.getMusicManager().stopPlaying();
                prepare(packet.track());
            }
            case START -> {
                if (!readySent || prepared == null || !clock.ready()) return;
                deadline = clock.localDeadline(packet.timestamp());
                if (now() - deadline > 250) fail("start packet arrived too late");
            }
            case SELECT -> {
                clearTrack();
                idle = false;
                offering = true;
                client.getMusicManager().stopPlaying();
                if (leader) {
                    Identifier event = packet.requestedEvent();
                    Music music = event == null ? client.getSituationalMusic() : null;
                    if (event == null && music == null) selectionFailed();
                    else choose(event != null ? event : music.sound().value().location(),
                            packet.track() == null ? null : packet.track().sound(), true);
                }
            }
            default -> { }
        }
    }

    /** Invoked at the vanilla manager's chosen start time, before it creates a sound. */
    public void offer(Music music) {
        if (!allowsVanillaTick()) return;
        choose(music.sound().value().location(), null, false);
    }

    private void choose(Identifier eventId, Identifier avoid, boolean forced) {
        var manager = client.getSoundManager();
        var event = manager.getSoundEvent(eventId);
        RandomSource random = RandomSource.create();
        Sound sound = event == null ? null : event.getSound(random);
        // Keep vanilla weighted selection. A one-track event necessarily repeats.
        for (int attempt = 0; sound != null && avoid != null && sound.getLocation().equals(avoid) && attempt < 32; attempt++)
            sound = event.getSound(random);
        if (sound == null || sound == SoundManager.EMPTY_SOUND || sound == SoundManager.INTENTIONALLY_EMPTY_SOUND) {
            // Avoid retrying a deliberately silent/broken event every tick.
            client.getMusicManager().stopPlaying();
            if (forced) selectionFailed();
            return;
        }
        try {
            Track selected = new Track(eventId, sound.getLocation(),
                    Math.clamp(sound.getVolume().sample(random), 0F, 16F),
                    Math.clamp(sound.getPitch().sample(random), 0.5F, 2F));
            offering = true;
            send(Action.OFFER, selected, 0);
        } catch (IllegalArgumentException error) {
            client.getMusicManager().stopPlaying();
            MusicSync.LOGGER.warn("MusicSync ignored invalid music selection", error);
            if (forced) selectionFailed();
        }
    }

    private void selectionFailed() {
        send(Action.SELECTION_FAILED, null, 0);
        if (client.player != null) client.player.sendSystemMessage(Component.translatable("musicsync.sync.no_selection"));
    }

    private void prepare(Track selected) {
        clearTrack();
        if (selected == null) { fail("missing selection"); return; }
        track = selected;
        preparationExpiry = now() + 15_000;
        long token = revision;
        Sound sound = sound(selected);
        if (client.getSoundManager().getSoundEvent(selected.event()) == null
                || client.getResourceManager().getResource(sound.getPath()).isEmpty()) {
            fail("resource or sound event missing from local packs");
            return;
        }
        // The vanilla decoder opens a local OGG before acknowledging readiness.
        new SoundBufferLibrary(client.getResourceManager()).getStream(sound.getPath(), false)
                .whenComplete((stream, error) -> client.execute(() -> {
                    if (token != revision || !managed) { close(stream); return; }
                    if (error != null) { fail("cannot open OGG: " + error.getMessage()); return; }
                    prepared = stream;
                    sendReady();
                }));
    }

    private void sendReady() {
        if (managed && prepared != null && !readySent && clock.ready()) {
            readySent = true;
            send(Action.READY, null, 0);
        }
    }

    public void tick() {
        if (client.level == null || client.player == null || disabled) return;
        if (level != null && level != client.level) {
            clearTrack();
            managed = false;
            helloSent = false;
            level = client.level;
            send(Action.RESET, null, 0);
        }
        if (!ClientPlayNetworking.canSend(ClientPacket.TYPE)) return;
        if (!helloSent) {
            level = client.level;
            helloSent = true;
            send(Action.HELLO, null, 0);
        }
        long now = now();
        if (now >= nextPing) {
            clock.sent(now);
            send(Action.CLOCK, null, now);
            nextPing = now + 5_000;
        }
        if (!managed) return;
        if (track != null && playing == null && deadline == Long.MAX_VALUE && now > preparationExpiry) {
            fail("preparation/start timed out");
        }
        if (deadline != Long.MAX_VALUE && now >= deadline && !client.isPaused()) {
            if (now - deadline > 250) fail("client missed the shared start");
            else start();
        }
        if (playing != null && !client.getSoundManager().isActive(playing)) {
            clearTrack();
            send(Action.ENDED, null, 0);
        }
    }

    private void start() {
        deadline = Long.MAX_VALUE;
        if (prepared == null || track == null) return;
        var event = client.getSoundManager().getSoundEvent(track.event());
        AudioStream stream = prepared;
        prepared = null;
        playing = new PinnedMusicSound(track.event(), event, sound(track), RandomSource.create(), client::getMusicVolume, stream);
        try {
            if (client.getSoundManager().play(playing) == SoundEngine.PlayResult.NOT_STARTED) {
                fail("sound engine rejected playback");
            } else {
                MusicSync.LOGGER.info("MusicSync started session={} event={} sound={}", session, track.event(), track.sound());
            }
        } catch (RuntimeException error) {
            fail("sound engine failed: " + error.getMessage());
        }
    }

    private static Sound sound(Track track) {
        return new Sound(track.sound(), ConstantFloat.of(track.volume()), ConstantFloat.of(track.pitch()),
                1, Sound.Type.FILE, true, false, 16);
    }

    private void fail(String reason) {
        MusicSync.LOGGER.warn("MusicSync skips session {}: {}", session, reason);
        if (client.player != null) client.player.sendSystemMessage(Component.translatable("musicsync.sync.skipped"));
        clearTrack();
        send(Action.FAILED, null, 0);
    }

    private void send(Action action, Track selection, long timestamp) {
        if (client.level != null && ClientPlayNetworking.canSend(ClientPacket.TYPE))
            ClientPlayNetworking.send(new ClientPacket(action, client.level.dimension().identifier(), session, selection, timestamp));
    }

    private void clearTrack() {
        revision++;
        close(prepared);
        prepared = null;
        if (playing != null) {
            playing.markStopped();
            client.getSoundManager().stop(playing);
            playing = null;
        }
        track = null;
        deadline = Long.MAX_VALUE;
        readySent = false;
    }

    public void resourcesReloaded() {
        clearTrack();
        if (managed) {
            managed = false;
            helloSent = false;
            send(Action.RESET, null, 0);
        }
    }

    public void disconnect() {
        clearTrack();
        level = null;
        managed = false;
        helloSent = false;
        offering = false;
        idle = false;
        leader = false;
        disabled = false;
        session = 0;
        nextPing = 0;
        clock = new ServerClock();
    }

    public int status(FabricClientCommandSource source) {
        if (!managed) return preview.status(source);
        source.sendFeedback(Component.translatable("musicsync.sync.status", level.dimension().identifier(),
                Component.translatable(leader ? "musicsync.sync.leader" : "musicsync.sync.listener"),
                track == null ? Component.translatable("musicsync.sync.waiting") : track.sound(), session));
        return 1;
    }

    public int leave(FabricClientCommandSource source) {
        send(Action.LEAVE, null, 0);
        clearTrack();
        preview.stop();
        managed = false;
        disabled = true;
        helloSent = false;
        client.getMusicManager().stopPlaying();
        source.sendFeedback(Component.translatable("musicsync.sync.left"));
        return 1;
    }

    public int join(FabricClientCommandSource source) {
        if (!ClientPlayNetworking.canSend(ClientPacket.TYPE)) {
            source.sendError(Component.translatable("musicsync.sync.unsupported"));
            return 0;
        }
        if (!managed) { disabled = false; helloSent = false; }
        source.sendFeedback(Component.translatable("musicsync.sync.joined"));
        return 1;
    }

    private static void close(AudioStream stream) {
        if (stream != null) try { stream.close(); }
        catch (IOException error) { MusicSync.LOGGER.debug("Cannot close prepared music", error); }
    }
}
