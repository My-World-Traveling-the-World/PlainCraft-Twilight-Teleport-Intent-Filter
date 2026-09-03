package local.plaincraft.twilightteleportintent;

import java.lang.reflect.Method;

public final class SodiumBuildActivityProbe {
    private static final String LIMITER_CLASS = "local.plaincraftchunkyautogen.SodiumPhaseLimiter";
    private static Method activeCount;
    private static Method waitingCount;
    private static boolean unavailable;

    private SodiumBuildActivityProbe() {
    }

    public static State read() {
        if (unavailable) {
            return State.UNAVAILABLE;
        }
        try {
            Method active = activeCount;
            Method waiting = waitingCount;
            if (active == null || waiting == null) {
                Class<?> type = Class.forName(LIMITER_CLASS, false, SodiumBuildActivityProbe.class.getClassLoader());
                active = type.getMethod("activeCount");
                waiting = type.getMethod("waitingCount");
                activeCount = active;
                waitingCount = waiting;
            }
            return new State(
                    true,
                    ((Number) active.invoke(null)).intValue(),
                    ((Number) waiting.invoke(null)).intValue()
            );
        } catch (ClassNotFoundException exception) {
            unavailable = true;
            TwilightTeleportIntentFilter.LOGGER.info(
                    "Sodium build activity probe unavailable; teleport streaming will use the bounded chunk-stability fallback."
            );
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            unavailable = true;
            TwilightTeleportIntentFilter.LOGGER.warn(
                    "Sodium build activity probe failed; teleport streaming will use the bounded chunk-stability fallback: {}.",
                    exception.toString()
            );
        }
        return State.UNAVAILABLE;
    }

    public record State(boolean available, int active, int waiting) {
        private static final State UNAVAILABLE = new State(false, -1, -1);

        public boolean idle() {
            return available && active == 0 && waiting == 0;
        }
    }
}
