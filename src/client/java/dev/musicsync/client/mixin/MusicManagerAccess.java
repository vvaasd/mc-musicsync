package dev.musicsync.client.mixin;

import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MusicManager.class)
public interface MusicManagerAccess {
    @Accessor("nextSongDelay")
    void musicsync$setNextSongDelay(int delay);
}
