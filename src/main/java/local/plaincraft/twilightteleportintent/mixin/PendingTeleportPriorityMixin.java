package local.plaincraft.twilightteleportintent.mixin;

import java.util.List;
import java.util.UUID;
import local.plaincraft.twilightteleportintent.TeleportDestinationPrewarmer;
import local.plaincraft.twilightteleportintent.TeleportDestinationPrewarmer.DeferredDecision;
import local.plaincraft.twilightteleportintent.TwilightTeleportIntentFilter;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.ochibo.twilightteleport.server.PendingTeleportManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PendingTeleportManager.class, remap = false)
public abstract class PendingTeleportPriorityMixin {
    @Inject(method = "performDeferredTeleport", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void plaincraft$waitForStrictDestinationReadiness(
            ServerPlayer player,
            @Coerce Object session,
            CallbackInfo callbackInfo
    ) {
        DeferredDecision decision = TeleportDestinationPrewarmer.beforeDeferredTeleport(player);
        if (decision == DeferredDecision.ALLOW) {
            return;
        }
        if (decision == DeferredDecision.TIMEOUT) {
            MinecraftServer server = player.getServer();
            if (server != null) {
                PendingTeleportManagerAccessor.plaincraft$cancel(server, player.getUUID());
            }
        }
        callbackInfo.cancel();
    }

    @Inject(method = "tick", at = @At("HEAD"), remap = false, require = 0)
    private static void plaincraft$enforceWallClockDeadline(
            MinecraftServer server,
            CallbackInfo callbackInfo
    ) {
        List<UUID> expiredPlayers = TeleportDestinationPrewarmer.collectExpiredAttemptPlayers(server);
        for (UUID playerUuid : expiredPlayers) {
            PendingTeleportManagerAccessor.plaincraft$cancel(server, playerUuid);
            TwilightTeleportIntentFilter.LOGGER.info(
                    "Cleared TwilightTeleport native session at the strict destination prewarm deadline: player={}.",
                    playerUuid
            );
        }
    }
}
