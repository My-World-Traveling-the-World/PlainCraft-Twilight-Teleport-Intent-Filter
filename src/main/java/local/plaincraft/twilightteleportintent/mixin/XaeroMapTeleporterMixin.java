package local.plaincraft.twilightteleportintent.mixin;

import local.plaincraft.twilightteleportintent.TwilightTeleportIntentFilter;
import local.plaincraft.twilightteleportintent.XaeroMapTeleportIntentPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(EnvType.CLIENT)
@Pseudo
@Mixin(targets = "xaero.map.teleport.MapTeleporter", remap = false)
public abstract class XaeroMapTeleporterMixin {
    @Inject(method = "teleport", at = @At("HEAD"), remap = false, require = 0)
    private void plaincraft$markWorldMapTeleport(
            @Coerce Object screen,
            @Coerce Object mapWorld,
            int targetX,
            int ignoredTargetY,
            int targetZ,
            @Coerce Object destinationDimension,
            CallbackInfo callbackInfo
    ) {
        try {
            ClientPlayNetworking.send(new XaeroMapTeleportIntentPayload(targetX, targetZ));
        } catch (RuntimeException exception) {
            TwilightTeleportIntentFilter.LOGGER.debug(
                    "Could not mark Xaero World Map teleport intent for ({}, {}).",
                    targetX,
                    targetZ,
                    exception
            );
        }
    }
}
