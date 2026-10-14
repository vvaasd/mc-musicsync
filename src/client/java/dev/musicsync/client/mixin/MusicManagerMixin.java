package dev.musicsync.client.mixin;

import dev.musicsync.client.MusicSyncClient;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MusicManager.class)
abstract class MusicManagerMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void musicsync$holdVanillaMusicDuringPreview(CallbackInfo callback) {
        if (MusicSyncClient.isPreviewActive()) {
            callback.cancel();
        }
    }
}
