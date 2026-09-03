package local.plaincraft.twilightteleportintent.mixin;

import local.plaincraft.twilightteleportintent.TeleportStreamingPriorityGate;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps an integrated server ticking for the bounded destination-prewarm window. */
@Mixin(Minecraft.class)
public abstract class MinecraftPauseDuringPrewarmMixin {
    @Inject(method = "isPaused", at = @At("HEAD"), cancellable = true)
    private void plaincraft$keepIntegratedServerTickingForTeleportPrewarm(
            CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        if (TeleportStreamingPriorityGate.active()) {
            callbackInfo.setReturnValue(false);
        }
    }
}
