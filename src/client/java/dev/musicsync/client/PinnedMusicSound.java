package dev.musicsync.client;

import java.util.Objects;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.DoubleSupplier;
import net.fabricmc.fabric.api.client.sound.v1.FabricSoundInstance;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;

/** A resolved resource; the sound engine must not choose another event variant. */
public final class PinnedMusicSound extends AbstractSoundInstance implements TickableSoundInstance, FabricSoundInstance {
    private final float selectedVolume;
    private final float selectedPitch;
    private final DoubleSupplier environmentVolume;
    private float gain;
    private boolean stopped;
    private final AtomicReference<AudioStream> preparedStream;
    private final boolean preparedPlayback;

    public PinnedMusicSound(Identifier eventId, WeighedSoundEvents event, Sound selected,
                            RandomSource random, DoubleSupplier environmentVolume) {
        this(eventId, event, selected, random, environmentVolume, null);
    }

    public PinnedMusicSound(Identifier eventId, WeighedSoundEvents event, Sound selected,
                            RandomSource random, DoubleSupplier environmentVolume, AudioStream prepared) {
        super(eventId, SoundSource.MUSIC, random);
        this.preparedStream = new AtomicReference<>(prepared);
        this.preparedPlayback = prepared != null;
        this.soundEvent = Objects.requireNonNull(event);
        this.sound = Objects.requireNonNull(selected);
        this.environmentVolume = Objects.requireNonNull(environmentVolume);
        this.selectedVolume = selected.getVolume().sample(random);
        this.selectedPitch = selected.getPitch().sample(random);
        this.attenuation = Attenuation.NONE;
        this.relative = true;
        tick();
    }

    @Override
    public WeighedSoundEvents getOrResolve(SoundManager manager) {
        return soundEvent;
    }

    @Override
    public float getVolume() {
        return selectedVolume * gain;
    }

    @Override
    public float getPitch() {
        return selectedPitch;
    }

    @Override
    public void tick() {
        gain = Mth.clamp((float) environmentVolume.getAsDouble(), 0.0F, 1.0F);
    }

    @Override
    public boolean isStopped() {
        return stopped;
    }

    public void markStopped() {
        stopped = true;
        AudioStream unused = preparedStream.getAndSet(null);
        if (unused != null) try { unused.close(); } catch (IOException ignored) { }
    }

    @Override
    public CompletableFuture<AudioStream> getAudioStream(SoundBufferLibrary library, Identifier id, boolean repeat) {
        if (!preparedPlayback) return library.getStream(id, repeat);
        AudioStream stream = preparedStream.getAndSet(null);
        return stream != null ? CompletableFuture.completedFuture(stream)
                : CompletableFuture.failedFuture(new IOException("Prepared music stream was already consumed or cancelled"));
    }
}
