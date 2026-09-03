package local.plaincraft.twilightteleportintent;

import java.util.Set;

public final class NetworkTeleportOrigin {
    private static final String NETWORK_INTERCEPT_METHOD = "twilightTeleport$interceptNetworkTeleport";
    private static final long COMMAND_MARKER_TTL_NANOS = 5_000_000_000L;
    private static final String IMMERSIVE_GATEWAYS_PREFIX = "net.conczin.immersive_gateways.";
    private static final String[] APPROVED_PORTAL_PREFIXES = {
            IMMERSIVE_GATEWAYS_PREFIX,
            "com.github.mahmudindev.mcmod.worldportal."
    };
    private static final StackWalker WALKER = StackWalker.getInstance(Set.of(StackWalker.Option.RETAIN_CLASS_REFERENCE));
    private static final ThreadLocal<Integer> COMMAND_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Long> COMMAND_MARKED_AT = new ThreadLocal<>();
    private NetworkTeleportOrigin() {
    }

    public static boolean isLowLevelNetworkIntercept() {
        return WALKER.walk(frames -> frames
                .limit(32)
                .anyMatch(frame -> isNetworkInterceptMethod(frame.getMethodName())));
    }

    public static boolean hasIntentionalTeleportOrigin() {
        Long markedAt = COMMAND_MARKED_AT.get();
        if (COMMAND_DEPTH.get() > 0
                && markedAt != null
                && System.nanoTime() - markedAt < COMMAND_MARKER_TTL_NANOS) {
            return true;
        }
        if (COMMAND_DEPTH.get() > 0) {
            COMMAND_DEPTH.remove();
            COMMAND_MARKED_AT.remove();
        }
        return WALKER.walk(frames -> frames
                .limit(48)
                .map(frame -> frame.getDeclaringClass().getName())
                .anyMatch(NetworkTeleportOrigin::isApprovedPortalClass));
    }

    /**
     * Immersive Gateways already owns target resolution and its dedicated 7x7
     * prewarm. TwilightTeleport must not create a second, unrelated session.
     */
    public static boolean isImmersiveGatewayTransfer() {
        return WALKER.walk(frames -> frames
                .limit(64)
                .map(frame -> frame.getDeclaringClass().getName())
                .anyMatch(NetworkTeleportOrigin::isImmersiveGatewayClass));
    }

    public static void enterTeleportCommand() {
        if (COMMAND_DEPTH.get() == 0) {
            COMMAND_MARKED_AT.set(System.nanoTime());
        }
        COMMAND_DEPTH.set(COMMAND_DEPTH.get() + 1);
    }

    public static void exitTeleportCommand() {
        int depth = COMMAND_DEPTH.get() - 1;
        if (depth <= 0) {
            COMMAND_DEPTH.remove();
            COMMAND_MARKED_AT.remove();
        } else {
            COMMAND_DEPTH.set(depth);
        }
    }

    static boolean isNetworkInterceptMethod(String methodName) {
        return NETWORK_INTERCEPT_METHOD.equals(methodName);
    }

    static boolean isApprovedPortalClass(String className) {
        for (String prefix : APPROVED_PORTAL_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    static boolean isImmersiveGatewayClass(String className) {
        return className.startsWith(IMMERSIVE_GATEWAYS_PREFIX);
    }

}
