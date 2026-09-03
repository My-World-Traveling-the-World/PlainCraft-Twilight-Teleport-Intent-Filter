package local.plaincraft.twilightteleportintent.mixin;

import local.plaincraft.twilightteleportintent.TeleportStreamingPriorityGate;
import local.plaincraft.twilightteleportintent.VssTeleportRecenterBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "dev.micr.vss.networking.client.LodRequestManager", remap = false)
public abstract class VssLodRequestPriorityMixin {
    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true, remap = false)
    private void plaincraft$prioritizeRealChunksAfterTeleport(CallbackInfo callbackInfo) {
        if (TeleportStreamingPriorityGate.consumeVssAbortPending()) {
            VssTeleportRecenterBridge.cancelOutstandingForTeleport(this);
        }
        if (TeleportStreamingPriorityGate.active()) {
            callbackInfo.cancel();
            return;
        }
        if (TeleportStreamingPriorityGate.hasPendingVssRecenter()
                && VssTeleportRecenterBridge.isCurrentDimensionReady(this)) {
            TeleportStreamingPriorityGate.VssRecenterRequest request =
                    TeleportStreamingPriorityGate.consumeVssRecenter();
            if (request != null) {
                VssTeleportRecenterBridge.recenter(this, request.chunkX(), request.chunkZ());
            }
        }
    }

    @Inject(method = "onColumnReceived(IJ)V", at = @At("TAIL"), remap = false, require = 0)
    private void plaincraft$recordReceivedLodColumn(int requestId, long columnTimestamp, CallbackInfo callbackInfo) {
        TeleportStreamingPriorityGate.onVssColumnReady();
    }

    @Inject(method = "onColumnUpToDate(I)V", at = @At("TAIL"), remap = false, require = 0)
    private void plaincraft$recordCachedLodColumn(int requestId, CallbackInfo callbackInfo) {
        TeleportStreamingPriorityGate.onVssColumnReady();
    }
}
