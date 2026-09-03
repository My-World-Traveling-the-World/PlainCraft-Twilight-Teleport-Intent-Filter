package local.plaincraft.twilightteleportintent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;

public final class VssTeleportRecenterBridge {
    private static final int NEGATIVE_CACHE_REVALIDATION_RADIUS = 12;
    private static final String POSITION_UTIL_CLASS = "dev.micr.vss.common.PositionUtil";

    private VssTeleportRecenterBridge() {
    }

    public static boolean isCurrentDimensionReady(Object manager) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return false;
        }
        try {
            Object managerDimension = readField(manager, "lastDimension");
            Object pendingCacheLoad = readField(manager, "pendingCacheLoad");
            return managerDimension != null
                    && managerDimension.equals(minecraft.level.dimension())
                    && pendingCacheLoad == null;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            TwilightTeleportIntentFilter.LOGGER.warn(
                    "Unable to compare the VSS request dimension before teleport recenter: {}.",
                    exception.toString()
            );
            return true;
        }
    }

    /**
     * Cancels requests for the pre-teleport location before the foreground
     * window starts. The native VSS manager otherwise keeps up to its full
     * in-flight budget running after tick() has been cancelled.
     */
    public static void cancelOutstandingForTeleport(Object manager) {
        try {
            Object tracker = readField(manager, "tracker");
            int pendingBefore = ((Number) invokeNoArgsWithResult(tracker, "size")).intValue();
            invokeNoArgs(manager, "cancelAllPending");
            invokeNoArgs(tracker, "clear");
            invokeNoArgs(readField(manager, "queue"), "clear");
            invokeNoArgs(readField(manager, "scanner"), "reset");
            writeIntField(manager, "lastChunkX", Integer.MIN_VALUE);
            writeIntField(manager, "lastChunkZ", Integer.MIN_VALUE);
            TwilightTeleportIntentFilter.LOGGER.info(
                    "VSS teleport foreground cancellation applied: pending={} -> 0, old scan queue cleared; existing column cache retained.",
                    pendingBefore
            );
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            TwilightTeleportIntentFilter.LOGGER.warn(
                    "Unable to cancel old VSS requests for teleport foreground priority; normal VSS pausing will continue: {}.",
                    exception.toString()
            );
        }
    }

    public static void recenter(Object manager, int centerChunkX, int centerChunkZ) {
        try {
            Object tracker = readField(manager, "tracker");
            int pendingBefore = ((Number) invokeNoArgsWithResult(tracker, "size")).intValue();
            invoke(manager, "pruneAndCancelOutOfRangePending",
                    new Class<?>[]{int.class, int.class, int.class},
                    centerChunkX, centerChunkZ, NEGATIVE_CACHE_REVALIDATION_RADIUS);
            int pendingAfter = ((Number) invokeNoArgsWithResult(tracker, "size")).intValue();
            invokeNoArgs(readField(manager, "queue"), "clear");
            invokeNoArgs(readField(manager, "scanner"), "reset");
            writeIntField(manager, "lastChunkX", Integer.MIN_VALUE);
            writeIntField(manager, "lastChunkZ", Integer.MIN_VALUE);

            int revalidated = revalidateNegativeCache(manager, centerChunkX, centerChunkZ);
            TwilightTeleportIntentFilter.LOGGER.info(
                    "VSS teleport recenter applied: center=({}, {}), pending={}->{}, old scan queue cleared, negativeCacheRevalidated={}, radius={}.",
                    centerChunkX,
                    centerChunkZ,
                    pendingBefore,
                    pendingAfter,
                    revalidated,
                    NEGATIVE_CACHE_REVALIDATION_RADIUS
            );
            TeleportStreamingPriorityGate.onVssRecenterApplied();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            TwilightTeleportIntentFilter.LOGGER.warn(
                    "VSS teleport recenter failed; normal VSS ticking will continue: {}.",
                    exception.toString()
            );
        }
    }

    private static int revalidateNegativeCache(Object manager, int centerChunkX, int centerChunkZ)
            throws ReflectiveOperationException {
        Object timestamps = readField(manager, "columnTimestamps");
        Method get = publicMethod(timestamps.getClass(), "get", long.class);
        Method putTimestamp = declaredMethod(manager.getClass(), "putTimestamp", long.class, long.class);
        Method packPosition = Class.forName(POSITION_UTIL_CLASS, false, manager.getClass().getClassLoader())
                .getMethod("packPosition", int.class, int.class);

        int changed = 0;
        int radiusSq = NEGATIVE_CACHE_REVALIDATION_RADIUS * NEGATIVE_CACHE_REVALIDATION_RADIUS;
        for (int dx = -NEGATIVE_CACHE_REVALIDATION_RADIUS; dx <= NEGATIVE_CACHE_REVALIDATION_RADIUS; ++dx) {
            for (int dz = -NEGATIVE_CACHE_REVALIDATION_RADIUS; dz <= NEGATIVE_CACHE_REVALIDATION_RADIUS; ++dz) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue;
                }
                long packed = ((Number) packPosition.invoke(null, centerChunkX + dx, centerChunkZ + dz)).longValue();
                long timestamp = ((Number) get.invoke(timestamps, packed)).longValue();
                if (timestamp == 0L) {
                    putTimestamp.invoke(manager, packed, -1L);
                    ++changed;
                }
            }
        }
        return changed;
    }

    private static Object readField(Object target, String name) throws ReflectiveOperationException {
        Field field = field(target.getClass(), name);
        return field.get(target);
    }

    private static void writeIntField(Object target, String name, int value) throws ReflectiveOperationException {
        Field field = field(target.getClass(), name);
        field.setInt(target, value);
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Continue through the hierarchy for compatibility with patched VSS builds.
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static void invokeNoArgs(Object target, String name) throws ReflectiveOperationException {
        declaredMethod(target.getClass(), name).invoke(target);
    }

    private static Object invokeNoArgsWithResult(Object target, String name) throws ReflectiveOperationException {
        return declaredMethod(target.getClass(), name).invoke(target);
    }

    private static Object invoke(Object target, String name, Class<?>[] parameters, Object... arguments)
            throws ReflectiveOperationException {
        return declaredMethod(target.getClass(), name, parameters).invoke(target, arguments);
    }

    private static Method declaredMethod(Class<?> type, String name, Class<?>... parameters)
            throws ReflectiveOperationException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameters);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                // Continue through the hierarchy for compatibility with patched VSS builds.
            }
        }
        throw new NoSuchMethodException(name);
    }

    private static Method publicMethod(Class<?> type, String name, Class<?>... parameters)
            throws ReflectiveOperationException {
        Method method = type.getMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }
}
