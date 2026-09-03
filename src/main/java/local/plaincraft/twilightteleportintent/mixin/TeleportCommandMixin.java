package local.plaincraft.twilightteleportintent.mixin;

import local.plaincraft.twilightteleportintent.NetworkTeleportOrigin;
import net.minecraft.server.commands.TeleportCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TeleportCommand.class)
public abstract class TeleportCommandMixin {
    @Inject(method = "performTeleport", at = @At("HEAD"))
    private static void plaincraft$markTeleportCommand(CallbackInfo callbackInfo) {
        NetworkTeleportOrigin.enterTeleportCommand();
    }

    @Inject(method = "performTeleport", at = @At("RETURN"))
    private static void plaincraft$clearTeleportCommand(CallbackInfo callbackInfo) {
        NetworkTeleportOrigin.exitTeleportCommand();
    }
}
