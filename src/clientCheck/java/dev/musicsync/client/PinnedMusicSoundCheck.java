package dev.musicsync.client;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/** Runs against the actual 26.3 classes; no game window or sound device required. */
public final class PinnedMusicSoundCheck {
    public static void main(String[] args) {
        Identifier eventId = Identifier.withDefaultNamespace("music.game");
        Identifier resourceId = Identifier.fromNamespaceAndPath("custom_pack", "music/replacement");
        AtomicInteger volumeSamples = new AtomicInteger();
        AtomicInteger pitchSamples = new AtomicInteger();
        Sound selected = new Sound(resourceId,
                random -> 0.4F * volumeSamples.incrementAndGet(),
                random -> 1.25F * pitchSamples.incrementAndGet(),
                1, Sound.Type.FILE, true, false, 16);
        WeighedSoundEvents event = new WeighedSoundEvents(eventId, null) {
            @Override
            public Sound getSound(RandomSource random) {
                throw new AssertionError("The sound engine must not reroll the selected event");
            }
        };
        double[] environment = {1.0};
        PinnedMusicSound instance = new PinnedMusicSound(eventId, event, selected,
                RandomSource.create(123L), () -> environment[0]);

        for (int i = 0; i < 100; i++) {
            require(instance.getOrResolve(null) == event, "Event metadata must be retained");
            require(instance.getSound() == selected, "The exact resource must be retained");
            close(instance.getVolume(), 0.4F, "Volume must only be sampled once");
            close(instance.getPitch(), 1.25F, "Pitch must only be sampled once");
        }
        require(volumeSamples.get() == 1 && pitchSamples.get() == 1, "Providers were resampled");
        require(instance.getSound().getPath().equals(
                Identifier.fromNamespaceAndPath("custom_pack", "sounds/music/replacement.ogg")),
                "The original pack namespace and resource path must be preserved");
        require(instance.getSource() == SoundSource.MUSIC, "Must obey the music volume slider");
        require(instance.isRelative() && instance.getAttenuation() == SoundInstance.Attenuation.NONE,
                "Background music must not be positional");
        require(!instance.isLooping(), "A preview must finish naturally");
        environment[0] = 0.5;
        instance.tick();
        close(instance.getVolume(), 0.2F, "Environment gain must update without resampling");
        close(instance.getPitch(), 1.25F, "Changing gain must not change pitch");
        require(!instance.isStopped(), "A fresh sound must not be stopped");
        instance.markStopped();
        require(instance.isStopped(), "The sound engine must observe explicit cancellation");
        System.out.println("PASS: fixed resource, fixed pitch/volume, local music gain, cancellation");
    }

    private static void close(float actual, float expected, String message) {
        require(Math.abs(actual - expected) < 0.00001F, message + ": " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
