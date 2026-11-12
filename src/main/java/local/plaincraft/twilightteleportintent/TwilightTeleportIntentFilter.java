package local.plaincraft.twilightteleportintent;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TwilightTeleportIntentFilter implements ModInitializer {
    public static final String MOD_ID = "plaincraft_twilight_teleport_intent_filter";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        // 以 RoadWeaver 标准 API 暴露「传送预热进行中」状态（替代 c2me QoS 的硬编码反射）。
        RoadWeaverLoadSignals.register();
        PayloadTypeRegistry.playS2C().register(
                TeleportPrewarmStatePayload.TYPE,
                TeleportPrewarmStatePayload.CODEC
        );
        PayloadTypeRegistry.playC2S().register(
                XaeroMapTeleportIntentPayload.TYPE,
                XaeroMapTeleportIntentPayload.CODEC
        );
        ServerPlayNetworking.registerGlobalReceiver(
                XaeroMapTeleportIntentPayload.TYPE,
                (payload, context) -> context.server().execute(
                        () -> XaeroMapTeleportIntentTracker.record(context.player(), payload)
                )
        );
        TeleportDestinationPrewarmer.register();
        LOGGER.info(
                "TwilightTeleport strict allowlist active: teleport commands, matching Xaero map teleports, and prewarmed Immersive Gateways player transfers use the native cinematic; all other teleports bypass animation and prewarm.");
    }
}
