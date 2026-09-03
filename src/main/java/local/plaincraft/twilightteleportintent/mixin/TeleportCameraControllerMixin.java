package local.plaincraft.twilightteleportintent.mixin;

import local.plaincraft.twilightteleportintent.TeleportStreamingPriorityGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.ochibo.twilightteleport.TeleportCameraController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TeleportCameraController.class, remap = false)
public abstract class TeleportCameraControllerMixin {
    @Shadow
    private static java.util.UUID activeNetworkSessionId;

    @Inject(method = "startNetworked", at = @At("HEAD"), remap = false)
    private static void plaincraft$armStreamingPriority(
            java.util.UUID sessionId,
            int departureTicks,
            int dissolveTicks,
            CallbackInfo callbackInfo
    ) {
        TeleportStreamingPriorityGate.arm();
    }

    @Inject(
            method = "isDestinationLoadAndRenderComplete",
            at = @At("RETURN"),
            remap = false
    )
    private static void plaincraft$startPostArrivalStabilityAfterNativeRenderReady(
            Minecraft minecraft,
            LocalPlayer player,
            CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        if (callbackInfo.getReturnValueZ()) {
            TeleportStreamingPriorityGate.destinationCenterAvailable(minecraft, player);
        }
    }

    /**
     * The native controller enters WAITING_FOR_REBUILD_SIGNAL after it has
     * already sent RENDER_READY. On a busy integrated server, the follow-up
     * packet can be delayed behind world generation, leaving an otherwise
     * complete destination on a permanent black screen. Start the local
     * rebuild immediately; the normal server session still owns cleanup and
     * observer effects.
     */
    @Inject(method = "finishRenderWait", at = @At("TAIL"), remap = false)
    private static void plaincraft$avoidBlackScreenAfterRenderReady(CallbackInfo callbackInfo) {
        java.util.UUID sessionId = activeNetworkSessionId;
        if (sessionId == null) {
            return;
        }
        TeleportCameraController.beginNetworkRebuild(sessionId, 0, 16);
        local.plaincraft.twilightteleportintent.TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport render-ready local rebuild started without waiting for the server rebuild signal: session={}",
                sessionId
        );
    }

    @Inject(method = "onNetworkClear", at = @At("TAIL"), remap = false)
    private static void plaincraft$releasePriorityForCancelledNetworkSession(
            java.util.UUID sessionId,
            CallbackInfo callbackInfo
    ) {
        TeleportStreamingPriorityGate.onNetworkSessionCleared();
    }

    @Inject(method = "cancel", at = @At("TAIL"), remap = false)
    private static void plaincraft$releasePriorityForClientCancellation(CallbackInfo callbackInfo) {
        TeleportStreamingPriorityGate.onNetworkSessionCleared();
    }
}
