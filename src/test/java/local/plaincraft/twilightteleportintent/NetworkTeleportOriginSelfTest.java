package local.plaincraft.twilightteleportintent;

import net.conczin.immersive_gateways.test.GatewayTransferStackSelfTestHelper;

public final class NetworkTeleportOriginSelfTest {
    private NetworkTeleportOriginSelfTest() {
    }

    public static void main(String[] args) {
        expect(NetworkTeleportOrigin.isNetworkInterceptMethod("twilightTeleport$interceptNetworkTeleport"),
                "the TwilightTeleport network handler must be recognized");
        expect(!NetworkTeleportOrigin.isNetworkInterceptMethod("twilightTeleport$interceptExternalTeleport"),
                "high-level ServerPlayer teleports must remain animated");
        expect(twilightTeleport$interceptNetworkTeleport(),
                "the live StackWalker path must recognize the injected network handler name");
        expect(!intentionalTeleportEntry(),
                "an intentional high-level teleport entry must not be filtered");
        expect(!NetworkTeleportOrigin.isApprovedPortalClass("net.blay09.mods.waystones.core.WaystoneTeleportManager"),
                "Waystones must not start the cinematic");
        expect(NetworkTeleportOrigin.isApprovedPortalClass("net.conczin.immersive_gateways.block.GatewayBlockEntity"),
                "Immersive Gateways must be recognized as an approved portal source");
        expect(NetworkTeleportOrigin.isApprovedPortalClass("com.github.mahmudindev.mcmod.worldportal.portal.PortalManager"),
                "World Portal must be recognized as an approved portal source");
        expect(NetworkTeleportOrigin.isImmersiveGatewayClass("net.conczin.immersive_gateways.block.GatewayBlockEntity"),
                "Immersive Gateways must be recognized for the dedicated bypass");
        expect(!NetworkTeleportOrigin.isImmersiveGatewayClass("net.minecraft.server.level.ServerPlayer"),
                "vanilla teleports must not use the gateway bypass");
        expect(GatewayTransferStackSelfTestHelper.callsGatewayTransferDetector(),
                "the live StackWalker path must recognize an Immersive Gateways transfer");
        expect(!NetworkTeleportOrigin.isApprovedPortalClass("xaero.map.WorldMapSession"),
                "Xaero teleports must not start the cinematic");
        expect(!NetworkTeleportOrigin.isApprovedPortalClass("com.kmdtravel.server.FastTravelManager"),
                "KMD Travel must not start the cinematic");
        expect(!NetworkTeleportOrigin.isApprovedPortalClass("net.minecraft.world.entity.projectile.ThrownEnderpearl"),
                "ender pearls must not start the cinematic");
        expect(!NetworkTeleportOrigin.isApprovedPortalClass("net.minecraft.class_3244"),
                "an unclassified network path must not be approved");

        NetworkTeleportOrigin.enterTeleportCommand();
        expect(NetworkTeleportOrigin.hasIntentionalTeleportOrigin(),
                "a marked teleport command must be intentional");
        NetworkTeleportOrigin.exitTeleportCommand();
        expect(!NetworkTeleportOrigin.hasIntentionalTeleportOrigin(),
                "the command marker must be cleared");

        expect(TeleportSuppressionPolicy.shouldSuppress(true, true, false),
                "low-level corrections must be suppressed");
        expect(TeleportSuppressionPolicy.shouldSuppress(false, false, false),
                "every non-whitelisted teleport must bypass the cinematic");
        expect(!TeleportSuppressionPolicy.shouldSuppress(false, true, false),
                "an approved command or portal origin must remain cinematic");
        expect(!TeleportSuppressionPolicy.shouldSuppress(true, true, true),
                "a matching Xaero map intent must promote its low-level TP command to a cinematic");
        expect(TeleportStreamingPriorityGate.REQUIRED_REAL_CHUNKS == 113,
                "a circular real-chunk radius of six must contain 113 chunks");
        expect(TeleportStreamingPriorityGate.MINIMUM_READY_CHUNKS == 49,
                "the client stream must reach substantial real-chunk coverage");
        expect(!TeleportStreamingPriorityGate.shouldReleaseRenderedCore(8, 56, 40, true, 80),
                "an incomplete client 3x3 core must not release background work");
        expect(!TeleportStreamingPriorityGate.shouldReleaseRenderedCore(9, 48, 40, true, 80),
                "an undersized real-chunk stream must not release background work");
        expect(!TeleportStreamingPriorityGate.shouldReleaseRenderedCore(9, 56, 39, true, 80),
                "Sodium must remain idle for two full seconds");
        expect(TeleportStreamingPriorityGate.shouldReleaseRenderedCore(9, 56, 40, true, 80),
                "a complete core with stable Sodium builders must release background work");
        expect(TeleportStreamingPriorityGate.shouldReleaseRenderedCore(9, 56, 0, false, 40),
                "the no-Sodium fallback must use two seconds of chunk stability");
        expect(TeleportStreamingPriorityGate.STREAM_TIMEOUT_TICKS == 160,
                "background LOD suspension must be bounded to eight seconds");
        expect(TeleportStreamingPriorityGate.ARMED_TIMEOUT_TICKS == 900,
                "pre-animation foreground priority must match the forty-five-second server deadline");
        expect(TeleportDestinationPrewarmer.PREWARM_RADIUS_CHUNKS == 3,
                "the server must request a real 7x7 destination area");
        expect(TeleportDestinationPrewarmer.PREWARM_AREA_CHUNKS == 49,
                "the server 7x7 destination area must contain 49 chunks");
        expect(TeleportDestinationPrewarmer.PREWARM_CORE_CHUNKS == 9,
                "the animation must require the complete destination 3x3 core");
        expect(TeleportDestinationPrewarmer.ANIMATION_START_READY_CHUNKS == 40,
                "the cinematic must wait for forty lit destination chunks");
        expect(TeleportDestinationPrewarmer.ATTEMPT_TIMEOUT_NANOS == 45_000_000_000L,
                "an unready target must cancel after a bounded foreground window");
        expect(TeleportDestinationPrewarmer.READINESS_PROBE_INTERVAL_NANOS == 1_000_000_000L,
                "the 49-chunk FULL+light scan must be rate-limited to once per second");
        expect(TeleportDestinationPrewarmer.noticeDue(0L, Long.MIN_VALUE),
                "an uninitialized action-bar timestamp must be due immediately without subtraction overflow");
        expect(TeleportDestinationPrewarmer.noticeDue(20L, 0L),
                "the action-bar notice must be due at the configured interval");
        expect(!TeleportDestinationPrewarmer.noticeDue(19L, 0L),
                "the action-bar notice must not repeat before the configured interval");
    }

    private static boolean twilightTeleport$interceptNetworkTeleport() {
        return NetworkTeleportOrigin.isLowLevelNetworkIntercept();
    }

    private static boolean intentionalTeleportEntry() {
        return NetworkTeleportOrigin.isLowLevelNetworkIntercept();
    }

    private static void expect(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
