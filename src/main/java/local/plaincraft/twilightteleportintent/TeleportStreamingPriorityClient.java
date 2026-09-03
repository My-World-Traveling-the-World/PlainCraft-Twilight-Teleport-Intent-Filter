package local.plaincraft.twilightteleportintent;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class TeleportStreamingPriorityClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(
                TeleportPrewarmStatePayload.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    if (payload.preparing()) {
                        TeleportStreamingPriorityGate.arm();
                        TwilightTeleportIntentFilter.LOGGER.info(
                                "Teleport pre-animation foreground mode started: old-position VSS and Voxy work paused."
                        );
                    } else {
                        TeleportStreamingPriorityGate.onNetworkSessionCleared();
                        TwilightTeleportIntentFilter.LOGGER.info(
                                "Teleport pre-animation foreground mode cleared before a native cinematic started."
                        );
                    }
                })
        );
        ClientTickEvents.END_CLIENT_TICK.register(TeleportStreamingPriorityGate::tick);
    }
}
