package net.conczin.immersive_gateways.test;

import local.plaincraft.twilightteleportintent.NetworkTeleportOrigin;

public final class GatewayTransferStackSelfTestHelper {
    private GatewayTransferStackSelfTestHelper() {
    }

    public static boolean callsGatewayTransferDetector() {
        return NetworkTeleportOrigin.isImmersiveGatewayTransfer();
    }
}
