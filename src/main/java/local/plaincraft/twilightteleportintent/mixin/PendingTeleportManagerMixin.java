package local.plaincraft.twilightteleportintent.mixin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import local.plaincraft.twilightteleportintent.NetworkTeleportOrigin;
import local.plaincraft.twilightteleportintent.TeleportDestinationPrewarmer;
import local.plaincraft.twilightteleportintent.TeleportSuppressionPolicy;
import local.plaincraft.twilightteleportintent.TwilightTeleportIntentFilter;
import local.plaincraft.twilightteleportintent.XaeroMapTeleportIntentTracker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.ochibo.twilightteleport.server.PendingTeleportManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = PendingTeleportManager.class, remap = false)
public abstract class PendingTeleportManagerMixin {
    private static final AtomicLong PLAINCRAFT_BYPASSED_GATEWAY_TRANSFERS = new AtomicLong();
    private static final AtomicLong PLAINCRAFT_SUPPRESSED_CORRECTIONS = new AtomicLong();

    /**
     * The native manager holds its session while executing the deferred action.
     * Its own interception bypass is checked inside the target method, after this
     * HEAD injection, so we must leave that call completely untouched here.
     */
    @Shadow @Final private static Map<UUID, ?> SESSIONS;

    @Inject(method = "interceptExternalTeleport", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void plaincraft$ignorePositionCorrectionCinematics(
            ServerPlayer player,
            ServerLevel destinationLevel,
            double destinationX,
            double destinationY,
            double destinationZ,
            PendingTeleportManager.DeferredTeleportAction action,
            CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        if (SESSIONS.containsKey(player.getUUID())) {
            return;
        }
        boolean immersiveGatewayTransfer = NetworkTeleportOrigin.isImmersiveGatewayTransfer();
        if (immersiveGatewayTransfer) {
            long count = PLAINCRAFT_BYPASSED_GATEWAY_TRANSFERS.incrementAndGet();
            if (count == 1L || (count & (count - 1L)) == 0L) {
                TwilightTeleportIntentFilter.LOGGER.info(
                        "Delegated prewarmed Immersive Gateways player transfer to TwilightTeleport cinematic: player={}, target=({}, {}, {}), dimension={}, total={}.",
                        player.getGameProfile().getName(),
                        destinationX,
                        destinationY,
                        destinationZ,
                        destinationLevel.dimension().location(),
                        count
                );
            }
            // GatewayPrewarmManager already requires its destination 7x7 to be
            // FULL and lit. Let TwilightTeleport create the native session now
            // instead of allocating a second, duplicate prewarm ticket.
            return;
        }
        boolean lowLevelCorrection = NetworkTeleportOrigin.isLowLevelNetworkIntercept();
        boolean xaeroMapTeleport = XaeroMapTeleportIntentTracker.consumeMatching(
                player,
                destinationX,
                destinationZ
        );
        boolean intentionalOrigin = xaeroMapTeleport
                || NetworkTeleportOrigin.hasIntentionalTeleportOrigin();
        if (!TeleportSuppressionPolicy.shouldSuppress(
                lowLevelCorrection,
                intentionalOrigin,
                xaeroMapTeleport
        )) {
            if (TeleportDestinationPrewarmer.deferNativeCinematic(
                    player,
                    destinationLevel,
                    destinationX,
                    destinationY,
                    destinationZ,
                    action,
                    xaeroMapTeleport
            )) {
                callbackInfo.setReturnValue(true);
            }
            return;
        }

        long count = PLAINCRAFT_SUPPRESSED_CORRECTIONS.incrementAndGet();
        if (count == 1L || (count & (count - 1L)) == 0L) {
            TwilightTeleportIntentFilter.LOGGER.info(
                    "Suppressed TwilightTeleport cinematic: reason={}, player={}, target=({}, {}, {}), dimension={}, distanceSquared={}, total={}.",
                    lowLevelCorrection
                            ? "low-level-position-correction"
                            : "non-whitelisted-teleport-origin",
                    player.getGameProfile().getName(),
                    destinationX,
                    destinationY,
                    destinationZ,
                    destinationLevel.dimension().location(),
                    player.distanceToSqr(destinationX, destinationY, destinationZ),
                    count
            );
        }
        callbackInfo.setReturnValue(false);
    }

}
