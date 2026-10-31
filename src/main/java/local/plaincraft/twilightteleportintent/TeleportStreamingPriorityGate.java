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
    private static int recoveryTicks;
    private static int recoveryReadyColumns;
    private static long recoveryBaselineColumns = -1L;
    private static boolean recoveryVssSession;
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
        // 让 VSS 停手：LodRequestManager.tick() 与 ClientColumnProcessor 都检查
        // LodHoldGate.lodPaused()，一个 hold 同时停掉申报与解码。这取代了原来那两个
        // @Pseudo(dev.vox.lss...) Mixin —— 它们的目标类在本实例根本不存在，从未生效。
        VssLodHoldBridge.hold();
        pauseVoxy();
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport streaming priority armed: VSS LOD hold '{}' taken (streaming and decoding paused) "
                        + "and Voxy service workers suspended until the real core and Sodium builds are stable.",
                VssLodHoldBridge.HOLD_REASON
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

    // 2026-10-31：「VSS 重中心化」这套残留逻辑已删除。
    //
    // 原来这里有 hasPendingVssRecenter / consumeVssAbortPending / consumeVssRecenter /
    // onVssRecenterApplied / onVssColumnReady 五个入口，全部只由那两个 @Pseudo 指向
    // dev.vox.lss 的 Mixin 调用。本实例没有 dev.vox.lss，Mixin 静默跳过，于是：
    //   - vssRecenterPending 永远挂着没人消费；
    //   - vssRecenterApplied 永远是 false，onVssColumnReady 的计数永远是 0；
    //   - tickRecovery 因此每次传送都跑满 RECOVERY_TIMEOUT_TICKS = 80 tick（4 秒）。
    // 暂停改用 LodHoldGate 之后这些状态没有存在意义；重中心化交给 VSS 内建的
    // TeleportPriorityGate，本模组不再自己实现。

    /** 恢复窗口内累计「新收到」的 VSS 列数，用于日志与提前结束判定。 */
    static int recoveryReadyColumns() {
        return recoveryReadyColumns;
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
        active = false;
        phase = Phase.IDLE;
        destinationLevel = null;
        // 无论走哪条出口（正常释放/超时/世界不可用/网络会话取消）都必须解除 VSS hold，
        // 否则 LOD 会一直停到 LodHoldGate 自己的 MAX_HOLD_MILLIS（60 秒）自愈为止。
        VssLodHoldBridge.release();
        if (streamCompleted) {
            beginRecovery();
        } else {
            restoreVoxy("no-stream-target");
        }
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport streaming priority released: reason={}, ready={}/{}, maxReady={}, core={}/{}, Sodium={}/{}, renderIdle={}; VSS LOD hold '{}' released, staged Voxy recovery started.",
                reason,
                lastReady,
                REQUIRED_REAL_CHUNKS,
                maxReady,
                lastCoreReady,
                REQUIRED_CORE_CHUNKS,
                lastSodiumActive,
                lastSodiumWaiting,
                renderIdleTicks,
                VssLodHoldBridge.HOLD_REASON
        );
    }

    private static void beginRecovery() {
        recoveryActive = true;
        recoveryTicks = 0;
        recoveryReadyColumns = 0;
        // 恢复窗口的判据换成 VSS 的公开计数：hold 已在 finish() 里解除，从现在起到达的
        // 列就是「传送完成后新拉到的 LOD」。以前这里等的是 Mixin 回调，而那个 Mixin
        // 指向不存在的 dev.vox.lss，计数恒为 0，于是每次都跑满 80 tick。
        recoveryBaselineColumns = VssLodHoldBridge.columnsReceived();
        recoveryVssSession = VssLodHoldBridge.sessionActive();
        int workers = Math.min(RECOVERY_VOXY_THREADS, restoreThreadCount());
        requestVoxyThreads(workers);
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport background recovery started: Voxy workers={}, waiting for {} new VSS columns "
                        + "(baseline={}) after at least {} ticks; timeout={} ticks, VSS session={}.",
                workers,
                RECOVERY_READY_COLUMNS,
                recoveryBaselineColumns,
                RECOVERY_MIN_TICKS,
                RECOVERY_TIMEOUT_TICKS,
                recoveryVssSession
        );
    }

    private static void tickRecovery() {
        if (!recoveryActive) {
            return;
        }
        ++recoveryTicks;
        if (recoveryTicks < RECOVERY_MIN_TICKS) {
            return;
        }
        if (!recoveryVssSession) {
            // 没有活动的 VSS 会话（未安装，或服务端没开 LOD）：再等也不会来列，按最短窗口
            // 结束恢复，不再空耗完整的 80 tick 超时。
            finishRecovery("near-lod-ready-no-vss-session");
            return;
        }
        long received = VssLodHoldBridge.columnsReceived();
        if (received >= 0L && recoveryBaselineColumns >= 0L) {
            long delta = received - recoveryBaselineColumns;
            recoveryReadyColumns = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, delta));
        }
        if (recoveryReadyColumns >= RECOVERY_READY_COLUMNS) {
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
                "Teleport background recovery completed: reason={}, ticks={}, new VSS columns={}, Voxy workers={}.",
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
}
