package local.plaincraft.twilightteleportintent;

public final class TeleportSuppressionPolicy {
    private TeleportSuppressionPolicy() {
    }

    public static boolean shouldSuppress(
            boolean lowLevelCorrection,
            boolean approvedAnimatedOrigin,
            boolean xaeroMapTeleport
    ) {
        return (lowLevelCorrection && !xaeroMapTeleport) || !approvedAnimatedOrigin;
    }
}
