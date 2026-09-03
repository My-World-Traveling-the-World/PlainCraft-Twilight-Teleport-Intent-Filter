package local.plaincraft.twilightteleportintent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

public final class TeleportStreamingPriorityGate {
    static final int REAL_CHUNK_RADIUS = 6;
    static final int CORE_CHUNK_RADIUS = 1;
    static final int REQUIRED_CORE_CHUNKS = 9;
    static final int MINIMUM_READY_CHUNKS = 49;
    static final int REQUIRED_RENDER_IDLE_TICKS = 40;
    static final int ARMED_TIMEOUT_TICKS = 900;
    static final int STREAM_TIMEOUT_TICKS = 160;
    static final int REQUIRED_REAL_CHUNKS = countRequiredChunks();
    static final int RECOVERY_VOXY_THREADS = 2;
    static final int RECOVERY_MIN_TICKS = 20;
    static final int RECOVERY_TIMEOUT_TICKS = 80;
    static final int RECOVERY_READY_COLUMNS = 8;
    private static final int PROGRESS_LOG_INTERVAL_TICKS = 20;
    private static final String VOXY_COMMON_CLASS = "me.cortex.voxy.commonImpl.VoxyCommon";
    private static final AtomicBoolean VOXY_UPDATE_RUNNING = new AtomicBoolean();

    private static volatile boolean active;
    private static Phase phase = Phase.IDLE;
    private static ClientLevel destinationLevel;
    private static int centerChunkX;
    private static int centerChunkZ;
    private static int phaseTicks;
    private static int maxReady;
    private static int noProgressTicks;
    private static int renderIdleTicks;
    private static int lastCoreReady;
    private static int lastSodiumActive = -1;
    private static int lastSodiumWaiting = -1;
    private static int lastReady = -1;
    private static volatile boolean recoveryActive;
    private static volatile boolean vssRecenterApplied;
    private static int recoveryTicks;
    private static int recoveryReadyColumns;
    private static volatile boolean vssRecenterPending;
    private static volatile boolean vssAbortPending;
    private static volatile int vssRecenterChunkX;
    private static volatile int vssRecenterChunkZ;
    private static volatile int requestedVoxyThreads = -1;
    private static volatile int restoreVoxyThreads = 8;
    private static volatile boolean voxyThreadCountCaptured;
    private static Method voxyGetInstance;
    private static Method voxyGetThreadPool;
    private static Method voxySetNumThreads;
    private static Field voxyThreads;
    private static boolean voxyReflectionUnavailable;

    private TeleportStreamingPriorityGate() {
    }

    public static void arm() {
        boolean continuingCycle = active || recoveryActive;
        active = false;
        recoveryActive = false;
        vssRecenterPending = false;
        vssAbortPending = true;
        vssRecenterApplied = false;
        active = true;
        phase = Phase.ARMED;
        destinationLevel = null;
        phaseTicks = 0;
        maxReady = 0;
        noProgressTicks = 0;
        renderIdleTicks = 0;
        lastCoreReady = 0;
        lastSodiumActive = -1;
        lastSodiumWaiting = -1;
        lastReady = -1;
        if (!continuingCycle) {
            voxyThreadCountCaptured = false;
        }
        pauseVoxy();
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport streaming priority armed: VSS requests paused and Voxy service workers suspended until the real core and Sodium builds are stable."
        );
    }

    public static void destinationCenterAvailable(Minecraft minecraft, LocalPlayer player) {
        if (minecraft.level == null || player == null) {
            return;
        }
        int chunkX = player.blockPosition().getX() >> 4;
        int chunkZ = player.blockPosition().getZ() >> 4;
        if (!active) {
            arm();
        }
        if (phase == Phase.STREAMING
                && destinationLevel == minecraft.level
                && centerChunkX == chunkX
                && centerChunkZ == chunkZ) {
            return;
        }

        phase = Phase.STREAMING;
        destinationLevel = minecraft.level;
        centerChunkX = chunkX;
        centerChunkZ = chunkZ;
        phaseTicks = 0;
        lastReady = countReadyChunks(minecraft.level, chunkX, chunkZ);
        maxReady = lastReady;
        noProgressTicks = 0;
        renderIdleTicks = 0;
        lastCoreReady = countCoreReadyChunks(minecraft.level, chunkX, chunkZ);
        SodiumBuildActivityProbe.State sodium = SodiumBuildActivityProbe.read();
        lastSodiumActive = sodium.active();
        lastSodiumWaiting = sodium.waiting();
        pauseVoxy();
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport real-chunk priority started: center=({}, {}), radius={}, ready={}/{}, core={}/{}, minimum={}, Sodium={}/{}; animation may finish while background LOD remains paused.",
                chunkX,
                chunkZ,
                REAL_CHUNK_RADIUS,
                lastReady,
                REQUIRED_REAL_CHUNKS,
                lastCoreReady,
                REQUIRED_CORE_CHUNKS,
                MINIMUM_READY_CHUNKS,
                lastSodiumActive,
                lastSodiumWaiting
        );
    }

    public static void tick(Minecraft minecraft) {
        tickRecovery();
        if (!active) {
            return;
        }
        ++phaseTicks;
        if ((phaseTicks % PROGRESS_LOG_INTERVAL_TICKS) == 0) {
            pauseVoxy();
        }

        if (phase == Phase.ARMED) {
            if (phaseTicks >= ARMED_TIMEOUT_TICKS) {
                finish("arm-timeout");
            }
            return;
        }
        if (minecraft.level == null || minecraft.player == null || minecraft.level != destinationLevel) {
            finish("world-unavailable");
            return;
        }

        int ready = countReadyChunks(destinationLevel, centerChunkX, centerChunkZ);
        int coreReady = countCoreReadyChunks(destinationLevel, centerChunkX, centerChunkZ);
        SodiumBuildActivityProbe.State sodium = SodiumBuildActivityProbe.read();
        if (ready > maxReady) {
            maxReady = ready;
            noProgressTicks = 0;
            renderIdleTicks = 0;
        } else {
            ++noProgressTicks;
        }
        if (coreReady >= REQUIRED_CORE_CHUNKS
                && maxReady >= MINIMUM_READY_CHUNKS
                && (sodium.idle() || !sodium.available())) {
            ++renderIdleTicks;
        } else {
            renderIdleTicks = 0;
        }
        if (phaseTicks == 1 || (phaseTicks % PROGRESS_LOG_INTERVAL_TICKS) == 0) {
            TwilightTeleportIntentFilter.LOGGER.info(
                    "Teleport real-chunk priority progress: center=({}, {}), ready={}/{}, maxReady={}, core={}/{}, noProgressTicks={}, Sodium={}/{}, renderIdle={}/{}.",
                    centerChunkX,
                    centerChunkZ,
                    ready,
                    REQUIRED_REAL_CHUNKS,
                    maxReady,
                    coreReady,
                    REQUIRED_CORE_CHUNKS,
                    noProgressTicks,
                    sodium.active(),
                    sodium.waiting(),
                    renderIdleTicks,
                    REQUIRED_RENDER_IDLE_TICKS
            );
        }
        lastReady = ready;
        lastCoreReady = coreReady;
        lastSodiumActive = sodium.active();
        lastSodiumWaiting = sodium.waiting();

        if (shouldReleaseRenderedCore(
                coreReady,
                maxReady,
                renderIdleTicks,
                sodium.available(),
                noProgressTicks)) {
            finish("render-core-stable-ready-" + ready + "-max-" + maxReady);
        } else if (phaseTicks >= STREAM_TIMEOUT_TICKS) {
            finish("render-timeout-ready-" + ready + "-max-" + maxReady
                    + "-core-" + coreReady + "-sodium-" + sodium.active() + "-" + sodium.waiting());
        }
    }

    public static boolean active() {
        return active;
    }

    public static void onNetworkSessionCleared() {
        if (active && phase == Phase.ARMED) {
            finish("network-session-cleared-before-destination");
        }
    }

    public static boolean hasPendingVssRecenter() {
        return vssRecenterPending;
    }

    /**
     * Lets the VSS request mixin cancel work that was already submitted for the
     * old player position. Pausing its tick alone leaves those requests running
     * on the integrated/dedicated server during the real-chunk foreground window.
     */
    public static boolean consumeVssAbortPending() {
        if (!vssAbortPending) {
            return false;
        }
        vssAbortPending = false;
        return true;
    }

    public static VssRecenterRequest consumeVssRecenter() {
        if (active || !vssRecenterPending) {
            return null;
        }
        vssRecenterPending = false;
        return new VssRecenterRequest(vssRecenterChunkX, vssRecenterChunkZ);
    }

    public static void onVssRecenterApplied() {
        if (recoveryActive) {
            vssRecenterApplied = true;
        }
    }

    public static void onVssColumnReady() {
        if (recoveryActive && vssRecenterApplied) {
            ++recoveryReadyColumns;
        }
    }

    static boolean shouldReleaseRenderedCore(
            int observedCoreReady,
            int observedMaxReady,
            int observedRenderIdleTicks,
            boolean sodiumAvailable,
            int observedNoProgressTicks
    ) {
        if (observedCoreReady < REQUIRED_CORE_CHUNKS || observedMaxReady < MINIMUM_READY_CHUNKS) {
            return false;
        }
        return sodiumAvailable
                ? observedRenderIdleTicks >= REQUIRED_RENDER_IDLE_TICKS
                : observedNoProgressTicks >= REQUIRED_RENDER_IDLE_TICKS;
    }

    static int countReadyChunks(ClientLevel level, int centerX, int centerZ) {
        int ready = 0;
        for (int x = -REAL_CHUNK_RADIUS; x <= REAL_CHUNK_RADIUS; ++x) {
            for (int z = -REAL_CHUNK_RADIUS; z <= REAL_CHUNK_RADIUS; ++z) {
                if (x * x + z * z > REAL_CHUNK_RADIUS * REAL_CHUNK_RADIUS) {
                    continue;
                }
                if (level.getChunkSource().getChunkNow(centerX + x, centerZ + z) != null) {
                    ++ready;
                }
            }
        }
        return ready;
    }

    static int countCoreReadyChunks(ClientLevel level, int centerX, int centerZ) {
        int ready = 0;
        for (int x = -CORE_CHUNK_RADIUS; x <= CORE_CHUNK_RADIUS; ++x) {
            for (int z = -CORE_CHUNK_RADIUS; z <= CORE_CHUNK_RADIUS; ++z) {
                if (level.getChunkSource().getChunkNow(centerX + x, centerZ + z) != null) {
                    ++ready;
                }
            }
        }
        return ready;
    }

    private static int countRequiredChunks() {
        int count = 0;
        for (int x = -REAL_CHUNK_RADIUS; x <= REAL_CHUNK_RADIUS; ++x) {
            for (int z = -REAL_CHUNK_RADIUS; z <= REAL_CHUNK_RADIUS; ++z) {
                if (x * x + z * z <= REAL_CHUNK_RADIUS * REAL_CHUNK_RADIUS) {
                    ++count;
                }
            }
        }
        return count;
    }

    private static void finish(String reason) {
        if (!active) {
            return;
        }
        boolean streamCompleted = phase == Phase.STREAMING;
        if (streamCompleted) {
            vssRecenterChunkX = centerChunkX;
            vssRecenterChunkZ = centerChunkZ;
            vssRecenterPending = true;
            vssRecenterApplied = false;
        }
        active = false;
        phase = Phase.IDLE;
        destinationLevel = null;
        if (streamCompleted) {
            beginRecovery();
        } else {
            restoreVoxy("no-stream-target");
        }
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport streaming priority released: reason={}, ready={}/{}, maxReady={}, core={}/{}, Sodium={}/{}, renderIdle={}; VSS recenter queued and staged Voxy recovery started.",
                reason,
                lastReady,
                REQUIRED_REAL_CHUNKS,
                maxReady,
                lastCoreReady,
                REQUIRED_CORE_CHUNKS,
                lastSodiumActive,
                lastSodiumWaiting,
                renderIdleTicks
        );
    }

    private static void beginRecovery() {
        recoveryActive = true;
        recoveryTicks = 0;
        recoveryReadyColumns = 0;
        requestVoxyThreads(Math.min(RECOVERY_VOXY_THREADS, restoreThreadCount()));
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport background recovery started: Voxy workers={}, waiting for {} nearby VSS completions after at least {} ticks; timeout={} ticks.",
                Math.min(RECOVERY_VOXY_THREADS, restoreThreadCount()),
                RECOVERY_READY_COLUMNS,
                RECOVERY_MIN_TICKS,
                RECOVERY_TIMEOUT_TICKS
        );
    }

    private static void tickRecovery() {
        if (!recoveryActive) {
            return;
        }
        ++recoveryTicks;
        if (recoveryTicks >= RECOVERY_MIN_TICKS && recoveryReadyColumns >= RECOVERY_READY_COLUMNS) {
            finishRecovery("near-lod-ready");
        } else if (recoveryTicks >= RECOVERY_TIMEOUT_TICKS) {
            finishRecovery("recovery-timeout");
        }
    }

    private static void finishRecovery(String reason) {
        if (!recoveryActive) {
            return;
        }
        recoveryActive = false;
        restoreVoxy(reason);
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport background recovery completed: reason={}, ticks={}, VSS ready columns={}, Voxy workers={}.",
                reason,
                recoveryTicks,
                recoveryReadyColumns,
                restoreThreadCount()
        );
    }

    private static void pauseVoxy() {
        requestVoxyThreads(0);
    }

    private static void requestVoxyThreads(int count) {
        requestedVoxyThreads = Math.max(0, count);
        startVoxyUpdater();
    }

    private static int restoreThreadCount() {
        return voxyThreadCountCaptured ? restoreVoxyThreads : 8;
    }

    private static void restoreVoxy(String reason) {
        int restore = restoreThreadCount();
        requestVoxyThreads(restore);
        TwilightTeleportIntentFilter.LOGGER.info(
                "Scheduled Voxy service worker restoration to {} after teleport streaming priority: reason={}.",
                restore,
                reason
        );
    }

    private static void startVoxyUpdater() {
        if (voxyReflectionUnavailable || !VOXY_UPDATE_RUNNING.compareAndSet(false, true)) {
            return;
        }
        Thread.ofPlatform().daemon(true).name("PlainCraft teleport Voxy priority").start(() -> {
            try {
                while (!voxyReflectionUnavailable) {
                    int target = requestedVoxyThreads;
                    if (target < 0) {
                        break;
                    }
                    Object instance = voxyInstance();
                    if (instance == null) {
                        break;
                    }
                    if (target == 0 && !voxyThreadCountCaptured) {
                        restoreVoxyThreads = currentVoxyThreadCount(instance);
                        voxyThreadCountCaptured = true;
                    }
                    setVoxyThreads(instance, target);
                    if (target == requestedVoxyThreads) {
                        break;
                    }
                }
            } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
                disableVoxyReflection(exception);
            } finally {
                VOXY_UPDATE_RUNNING.set(false);
                if (!voxyReflectionUnavailable && requestedVoxyThreads >= 0) {
                    int expected = active
                            ? 0
                            : recoveryActive
                                    ? Math.min(RECOVERY_VOXY_THREADS, restoreThreadCount())
                                    : restoreThreadCount();
                    if (requestedVoxyThreads != expected) {
                        requestedVoxyThreads = expected;
                        startVoxyUpdater();
                    }
                }
            }
        });
    }

    private static int currentVoxyThreadCount(Object instance) throws ReflectiveOperationException {
        Method getPool = voxyGetThreadPool;
        if (getPool == null) {
            getPool = instance.getClass().getMethod("getThreadPool");
            voxyGetThreadPool = getPool;
        }
        Object pool = getPool.invoke(instance);
        if (pool == null) {
            return 8;
        }
        Field threads = voxyThreads;
        if (threads == null) {
            threads = pool.getClass().getDeclaredField("threads");
            threads.setAccessible(true);
            voxyThreads = threads;
        }
        return ((List<?>) threads.get(pool)).size();
    }

    private static Object voxyInstance() {
        if (voxyReflectionUnavailable) {
            return null;
        }
        try {
            Method getInstance = voxyGetInstance;
            if (getInstance == null) {
                Class<?> type = Class.forName(VOXY_COMMON_CLASS, false, TeleportStreamingPriorityGate.class.getClassLoader());
                getInstance = type.getMethod("getInstance");
                voxyGetInstance = getInstance;
            }
            return getInstance.invoke(null);
        } catch (ClassNotFoundException exception) {
            voxyReflectionUnavailable = true;
            return null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            disableVoxyReflection(exception);
            return null;
        }
    }

    private static void setVoxyThreads(Object instance, int count) throws ReflectiveOperationException {
        Method setThreads = voxySetNumThreads;
        if (setThreads == null || !setThreads.getDeclaringClass().isAssignableFrom(instance.getClass())) {
            for (Class<?> type = instance.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    setThreads = type.getDeclaredMethod("setNumThreads", int.class);
                    setThreads.setAccessible(true);
                    break;
                } catch (NoSuchMethodException ignored) {
                    // Continue through the hierarchy.
                }
            }
            if (setThreads == null) {
                throw new NoSuchMethodException("setNumThreads");
            }
            voxySetNumThreads = setThreads;
        }
        setThreads.invoke(instance, count);
    }

    private static void disableVoxyReflection(Throwable failure) {
        voxyReflectionUnavailable = true;
        TwilightTeleportIntentFilter.LOGGER.warn(
                "Voxy worker suspension unavailable; VSS request priority remains active: {}.",
                failure.toString()
        );
    }

    private enum Phase {
        IDLE,
        ARMED,
        STREAMING
    }

    public record VssRecenterRequest(int chunkX, int chunkZ) {
    }
}
