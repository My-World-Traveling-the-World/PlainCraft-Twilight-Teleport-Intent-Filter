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

    // 2026-10-31：这些注入都打在 TwilightTeleport 的内部方法上。统一补 require = 0，
    // 免得对方一次改名就把整个客户端打成启动崩溃（原先继承 mixins.json 的
    // defaultRequire = 1，方法名一变就是 InvalidInjectionException 硬崩）。
    // 目标缺失不再崩，但也**不是静默**：TeleportStreamingPriorityClient 启动时按名字
    // 反射核对下面这几个目标，缺哪个就打一行 INFO 日志。
    @Inject(method = "startNetworked", at = @At("HEAD"), remap = false, require = 0)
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
            remap = false,
            require = 0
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
    @Inject(method = "finishRenderWait", at = @At("TAIL"), remap = false, require = 0)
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

    @Inject(method = "onNetworkClear", at = @At("TAIL"), remap = false, require = 0)
    private static void plaincraft$releasePriorityForCancelledNetworkSession(
            java.util.UUID sessionId,
            CallbackInfo callbackInfo
    ) {
        TeleportStreamingPriorityGate.onNetworkSessionCleared();
    }

    @Inject(method = "cancel", at = @At("TAIL"), remap = false, require = 0)
    private static void plaincraft$releasePriorityForClientCancellation(CallbackInfo callbackInfo) {
        TeleportStreamingPriorityGate.onNetworkSessionCleared();
    }
}
