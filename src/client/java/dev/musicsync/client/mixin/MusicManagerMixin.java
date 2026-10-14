package dev.musicsync.client.mixin;

import dev.musicsync.client.MusicSyncClient;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.sounds.Music;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MusicManager.class)
abstract class MusicManagerMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void musicsync$holdVanillaMusic(CallbackInfo callback) {
        if (MusicSyncClient.holdsVanillaMusic()) {
            callback.cancel();
        }
    }

    @Inject(method = "startPlaying", at = @At("HEAD"), cancellable = true)
    private void musicsync$offerVanillaSelection(Music music, CallbackInfo callback) {
        if (MusicSyncClient.interceptStart(music)) callback.cancel();
    }
}
