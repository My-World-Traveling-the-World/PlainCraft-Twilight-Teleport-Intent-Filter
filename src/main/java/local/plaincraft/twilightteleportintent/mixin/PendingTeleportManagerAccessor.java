package local.plaincraft.twilightteleportintent.mixin;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.ochibo.twilightteleport.server.PendingTeleportManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = PendingTeleportManager.class, remap = false)
public interface PendingTeleportManagerAccessor {
    @Invoker("cancel")
    static void plaincraft$cancel(MinecraftServer server, UUID playerUuid) {
        throw new AssertionError();
    }
}
