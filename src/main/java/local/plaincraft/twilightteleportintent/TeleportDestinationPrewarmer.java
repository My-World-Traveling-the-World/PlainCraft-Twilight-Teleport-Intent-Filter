package local.plaincraft.twilightteleportintent;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.entity.RelativeMovement;
import net.ochibo.twilightteleport.server.PendingTeleportManager;

/**
 * Prepares a remote destination before creating TwilightTeleport's native session.
 * In-flight Chunky futures are never cancelled; ordinary admissions are paused by
 * ChunkyRuntimeSafety while the destination ticket drains the target area.
 */
public final class TeleportDestinationPrewarmer {
    static final int PREWARM_RADIUS_CHUNKS = 3;
    static final int PREWARM_AREA_CHUNKS = 49;
    static final int PREWARM_CORE_RADIUS_CHUNKS = 1;
    static final int PREWARM_CORE_CHUNKS = 9;
    static final int ANIMATION_START_READY_CHUNKS = 40;
    static final int MAX_ACTIVE_PREWARMS = 4;
    static final long ATTEMPT_TIMEOUT_NANOS = 45_000_000_000L;
    static final long READINESS_PROBE_INTERVAL_NANOS = 1_000_000_000L;
    private static final long TICKET_REFRESH_TICKS = 100L;
    private static final long TICKET_RETAIN_TICKS = 200L;
    private static final long NOTICE_INTERVAL_TICKS = 20L;
    private static final int MAX_ORDINARY_IN_FLIGHT = 2;
    private static final TicketType<TicketKey> PREWARM_TICKET = TicketType.create(
            "plaincraft_twilight_teleport_prewarm",
            Comparator.comparing(TicketKey::requestId),
            300
    );
    private static final Map<UUID, PendingPrewarm> PENDING = new HashMap<>();
    private static final List<RetainedTicket> RETAINED = new ArrayList<>();
    private static final ThreadLocal<UUID> NATIVE_START = new ThreadLocal<>();
    private static volatile boolean priorityActive;
    private static volatile Method chunkyInFlightMethod;
    private static volatile boolean chunkyInFlightResolved;

    private TeleportDestinationPrewarmer() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(TeleportDestinationPrewarmer::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(TeleportDestinationPrewarmer::clearBeforeStop);
        ServerLifecycleEvents.SERVER_STOPPED.register(TeleportDestinationPrewarmer::clearAfterStop);
    }

    /**
     * Intercepts the native-session entry. Returning true means the original
     * TwilightTeleport method must not create its animation yet.
     */
    public static boolean deferNativeCinematic(
            ServerPlayer player,
            ServerLevel destinationLevel,
            double destinationX,
            double destinationY,
            double destinationZ,
            PendingTeleportManager.DeferredTeleportAction action,
            boolean xaeroMapLanding
    ) {
        if (player == null || destinationLevel == null || action == null
                || !player.isAlive() || player.isSpectator()
                || isNativeStart(player)
                || !isTeleportLargeEnough(player, destinationLevel, destinationX, destinationY, destinationZ)) {
            return false;
        }

        PendingPrewarm previous = PENDING.remove(player.getUUID());
        if (previous != null) {
            removeTicket(previous);
        }

        MinecraftServer server = destinationLevel.getServer();
        long nowTick = server.getTickCount();
        long nowNanos = System.nanoTime();
        ChunkPos targetChunk = new ChunkPos(BlockPos.containing(destinationX, destinationY, destinationZ));
        PendingPrewarm pending = new PendingPrewarm(
                System.identityHashCode(server),
                player.getUUID(),
                player.serverLevel().dimension(),
                player.blockPosition(),
                destinationLevel,
                targetChunk,
                destinationX,
                destinationY,
                destinationZ,
                action,
                new TicketKey(UUID.randomUUID()),
                nowNanos,
                readiness(destinationLevel, targetChunk),
                xaeroMapLanding
        );
        pending.lastNoticeTick = nowTick - NOTICE_INTERVAL_TICKS;
        PENDING.put(player.getUUID(), pending);
        refreshPriorityActive();
        sendClientPrewarmState(player, true);
        showProgress(player, pending.cachedReadiness);
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport animation deferred until destination is nearly ready: player={}, dimension={}, destination=({}, {}, {}), targetChunk={}, xaeroMapLanding={}, full={}/{}, lit={}/{}, startThreshold={}/{}, core={}/{}.",
                player.getGameProfile().getName(),
                destinationLevel.dimension().location(),
                destinationX,
                destinationY,
                destinationZ,
                targetChunk,
                xaeroMapLanding,
                pending.cachedReadiness.fullChunks(),
                PREWARM_AREA_CHUNKS,
                pending.cachedReadiness.lightCorrectChunks(),
                PREWARM_AREA_CHUNKS,
                ANIMATION_START_READY_CHUNKS,
                PREWARM_AREA_CHUNKS,
                coreReady(destinationLevel, targetChunk),
                PREWARM_CORE_CHUNKS
        );
        return true;
    }

    /** Compatibility hook for the old deferred-teleport mixin. */
    public static DeferredDecision beforeDeferredTeleport(ServerPlayer player) {
        return DeferredDecision.ALLOW;
    }

    /** Compatibility hook; pre-animation timeouts cancel their own pending state. */
    public static List<UUID> collectExpiredAttemptPlayers(MinecraftServer server) {
        return List.of();
    }

    public static boolean active() {
        return priorityActive;
    }

    private static void tick(MinecraftServer server) {
        int serverIdentity = System.identityHashCode(server);
        long nowTick = server.getTickCount();
        long nowNanos = System.nanoTime();
        releaseExpiredTickets(serverIdentity, nowTick);

        for (PendingPrewarm pending : new ArrayList<>(PENDING.values())) {
            if (pending.serverIdentity != serverIdentity || PENDING.get(pending.playerUuid) != pending) {
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(pending.playerUuid);
            if (player == null || !player.isAlive() || !sameSource(player, pending)) {
                cancelPending(pending, player, "player-left-source-or-disconnected");
                continue;
            }
            if (nowNanos - pending.createdNanos >= ATTEMPT_TIMEOUT_NANOS) {
                cancelPending(pending, player, "prewarm-timeout");
                continue;
            }

            if (!pending.ticketHeld && ordinaryInFlight() <= MAX_ORDINARY_IN_FLIGHT) {
                addTicket(pending, nowTick);
                TwilightTeleportIntentFilter.LOGGER.info(
                        "Teleport target admission opened after ordinary Chunky drained: player={}, ordinaryInFlight={}, targetChunk={}.",
                        player.getGameProfile().getName(),
                        ordinaryInFlight(),
                        pending.targetChunk
                );
            }
            if (pending.ticketHeld && nowTick - pending.lastTicketRefreshTick >= TICKET_REFRESH_TICKS) {
                addTicket(pending, nowTick);
            }

            Readiness readiness = probeReadinessIfDue(pending, nowNanos);
            if (noticeDue(nowTick, pending.lastNoticeTick)) {
                pending.lastNoticeTick = nowTick;
                showProgress(player, readiness);
            }
            if (readyForAnimation(pending.level, pending.targetChunk, readiness)) {
                startNativeCinematic(pending, player, readiness, nowTick, nowNanos);
            }
        }
    }

    private static void startNativeCinematic(
            PendingPrewarm pending,
            ServerPlayer player,
            Readiness readiness,
            long nowTick,
            long nowNanos
    ) {
        if (!PENDING.remove(pending.playerUuid, pending)) {
            return;
        }
        if (pending.ticketHeld) {
            RETAINED.add(new RetainedTicket(pending, nowTick + TICKET_RETAIN_TICKS));
        }
        refreshPriorityActive();
        NATIVE_START.set(player.getUUID());
        PendingTeleportManager.DeferredTeleportAction nativeAction = pending.action;
        if (pending.xaeroMapLanding) {
            double safeY = xaeroMapSafeLandingY(pending.level, pending.destinationX, pending.destinationZ);
            nativeAction = () -> player.teleportTo(
                    pending.level,
                    pending.destinationX,
                    safeY,
                    pending.destinationZ,
                    Set.<RelativeMovement>of(),
                    player.getYRot(),
                    player.getXRot()
            );
            TwilightTeleportIntentFilter.LOGGER.info(
                    "Xaero World Map landing normalized after destination prewarm: player={}, target=({}, {}, {}), surfaceAirY={}, safeY={}.",
                    player.getGameProfile().getName(),
                    pending.destinationX,
                    pending.destinationY,
                    pending.destinationZ,
                    safeY - 1.0D,
                    safeY
            );
        }
        boolean nativeStarted;
        try {
            // Reflective bridge instead of a direct call:
            // the TwilightTeleport jar is consumed via compileOnly (Loom 1.17.17 jar vs our
            // 1.16.3 toolchain), so it is NOT remapped and its signature still mentions the
            // intermediary names class_3222 / class_3218. A direct call therefore fails to
            // compile with "ServerPlayer cannot be converted to class_3222".
            // At runtime both mods are remapped consistently, so the reflective lookup
            // resolves the real method. See TwilightTeleportNativeBridge.
            nativeStarted = TwilightTeleportNativeBridge.interceptExternalTeleport(
                    player,
                    pending.level,
                    pending.destinationX,
                    pending.destinationY,
                    pending.destinationZ,
                    nativeAction
            );
        } finally {
            NATIVE_START.remove();
        }
        if (!nativeStarted) {
            sendClientPrewarmState(player, false);
            TwilightTeleportIntentFilter.LOGGER.warn(
                    "TwilightTeleport rejected the delayed native session; executing the original teleport action without a cinematic: player={}, targetChunk={}.",
                    player.getGameProfile().getName(),
                    pending.targetChunk
            );
            nativeAction.execute();
            return;
        }
        TwilightTeleportIntentFilter.LOGGER.info(
                "Teleport native cinematic started after near-complete target prewarm: player={}, targetChunk={}, elapsedMs={}, full={}/{}, lit={}/{}, core={}/{}, remaining={}.",
                player.getGameProfile().getName(),
                pending.targetChunk,
                elapsedMillis(pending.createdNanos, nowNanos),
                readiness.fullChunks(),
                PREWARM_AREA_CHUNKS,
                readiness.lightCorrectChunks(),
                PREWARM_AREA_CHUNKS,
                coreReady(pending.level, pending.targetChunk),
                PREWARM_CORE_CHUNKS,
                Math.max(0, PREWARM_AREA_CHUNKS - readiness.readyChunks())
        );
    }

    private static boolean readyForAnimation(ServerLevel level, ChunkPos center, Readiness readiness) {
        return readiness.readyChunks() >= ANIMATION_START_READY_CHUNKS
                && coreReady(level, center) >= PREWARM_CORE_CHUNKS;
    }

    private static double xaeroMapSafeLandingY(ServerLevel level, double destinationX, double destinationZ) {
        int x = (int) Math.floor(destinationX);
        int z = (int) Math.floor(destinationZ);
        int surfaceAirY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        int minSafeY = level.getMinBuildHeight() + 2;
        int maxSafeY = level.getMaxBuildHeight() - 3;
        return Math.max(minSafeY, Math.min(maxSafeY, surfaceAirY + 1));
    }

    private static void showProgress(ServerPlayer player, Readiness readiness) {
        player.displayClientMessage(
                Component.translatable(
                        "plaincraft.twilightteleport.prewarming",
                        readiness.readyChunks(),
                        PREWARM_AREA_CHUNKS
                ),
                true
        );
    }

    private static boolean isTeleportLargeEnough(
            ServerPlayer player,
            ServerLevel destinationLevel,
            double destinationX,
            double destinationY,
            double destinationZ
    ) {
        if (player.serverLevel() != destinationLevel) {
            return true;
        }
        return player.distanceToSqr(destinationX, destinationY, destinationZ) >= 16.0D;
    }

    private static boolean isNativeStart(ServerPlayer player) {
        return player.getUUID().equals(NATIVE_START.get());
    }

    private static boolean sameSource(ServerPlayer player, PendingPrewarm pending) {
        return player.serverLevel().dimension().equals(pending.sourceDimension)
                && player.blockPosition().distManhattan(pending.sourcePosition) <= 4;
    }

    private static int ordinaryInFlight() {
        if (!chunkyInFlightResolved) {
            synchronized (TeleportDestinationPrewarmer.class) {
                if (!chunkyInFlightResolved) {
                    try {
                        Class<?> type = Class.forName(
                                "local.plaincraftchunkyautogen.ChunkyStallWatchdog",
                                false,
                                TeleportDestinationPrewarmer.class.getClassLoader()
                        );
                        chunkyInFlightMethod = type.getMethod("currentInFlight");
                    } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ignored) {
                        chunkyInFlightMethod = null;
                    }
                    chunkyInFlightResolved = true;
                }
            }
        }
        Method method = chunkyInFlightMethod;
        if (method == null) {
            return 0;
        }
        try {
            return Math.max(0, ((Number) method.invoke(null)).intValue());
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return 0;
        }
    }

    private static void sendClientPrewarmState(ServerPlayer player, boolean preparing) {
        try {
            if (ServerPlayNetworking.canSend(player, TeleportPrewarmStatePayload.TYPE)) {
                ServerPlayNetworking.send(player, new TeleportPrewarmStatePayload(preparing));
            }
        } catch (RuntimeException exception) {
            TwilightTeleportIntentFilter.LOGGER.debug(
                    "Could not send teleport prewarm state to {}.",
                    player.getGameProfile().getName(),
                    exception
            );
        }
    }

    private static Readiness readiness(ServerLevel level, ChunkPos center) {
        int full = 0;
        int lightCorrect = 0;
        for (int x = -PREWARM_RADIUS_CHUNKS; x <= PREWARM_RADIUS_CHUNKS; ++x) {
            for (int z = -PREWARM_RADIUS_CHUNKS; z <= PREWARM_RADIUS_CHUNKS; ++z) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(center.x + x, center.z + z);
                if (chunk == null) {
                    continue;
                }
                ++full;
                if (chunk.isLightCorrect()) {
                    ++lightCorrect;
                }
            }
        }
        return new Readiness(full, lightCorrect);
    }

    private static int coreReady(ServerLevel level, ChunkPos center) {
        int ready = 0;
        for (int x = -PREWARM_CORE_RADIUS_CHUNKS; x <= PREWARM_CORE_RADIUS_CHUNKS; ++x) {
            for (int z = -PREWARM_CORE_RADIUS_CHUNKS; z <= PREWARM_CORE_RADIUS_CHUNKS; ++z) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(center.x + x, center.z + z);
                if (chunk != null && chunk.isLightCorrect()) {
                    ++ready;
                }
            }
        }
        return ready;
    }

    private static Readiness probeReadinessIfDue(PendingPrewarm pending, long nowNanos) {
        if (nowNanos - pending.nextReadinessProbeNanos < 0L) {
            return pending.cachedReadiness;
        }
        pending.cachedReadiness = readiness(pending.level, pending.targetChunk);
        pending.nextReadinessProbeNanos = nowNanos + READINESS_PROBE_INTERVAL_NANOS;
        return pending.cachedReadiness;
    }

    static boolean noticeDue(long nowTick, long lastNoticeTick) {
        return lastNoticeTick == Long.MIN_VALUE || nowTick - lastNoticeTick >= NOTICE_INTERVAL_TICKS;
    }

    private static void addTicket(PendingPrewarm pending, long nowTick) {
        pending.level.getChunkSource().addRegionTicket(
                PREWARM_TICKET,
                pending.targetChunk,
                PREWARM_RADIUS_CHUNKS,
                pending.ticketKey
        );
        pending.ticketHeld = true;
        pending.lastTicketRefreshTick = nowTick;
    }

    private static void removeTicket(PendingPrewarm pending) {
        if (!pending.ticketHeld) {
            return;
        }
        pending.level.getChunkSource().removeRegionTicket(
                PREWARM_TICKET,
                pending.targetChunk,
                PREWARM_RADIUS_CHUNKS,
                pending.ticketKey
        );
        pending.ticketHeld = false;
    }

    private static void cancelPending(PendingPrewarm pending, ServerPlayer player, String reason) {
        if (!PENDING.remove(pending.playerUuid, pending)) {
            return;
        }
        removeTicket(pending);
        refreshPriorityActive();
        if (player != null) {
            sendClientPrewarmState(player, false);
            player.displayClientMessage(
                    Component.translatable("plaincraft.twilightteleport.prewarm_timeout"),
                    true
            );
        }
        TwilightTeleportIntentFilter.LOGGER.warn(
                "Teleport pre-animation prewarm cancelled: player={}, targetChunk={}, elapsedMs={}, reason={}.",
                pending.playerUuid,
                pending.targetChunk,
                elapsedMillis(pending.createdNanos, System.nanoTime()),
                reason
        );
    }

    private static void releaseExpiredTickets(int serverIdentity, long nowTick) {
        boolean changed = false;
        Iterator<RetainedTicket> iterator = RETAINED.iterator();
        while (iterator.hasNext()) {
            RetainedTicket retained = iterator.next();
            if (retained.pending.serverIdentity == serverIdentity && nowTick >= retained.releaseTick) {
                removeTicket(retained.pending);
                iterator.remove();
                changed = true;
            }
        }
        if (changed) {
            refreshPriorityActive();
        }
    }

    private static void clearBeforeStop(MinecraftServer server) {
        int serverIdentity = System.identityHashCode(server);
        for (PendingPrewarm pending : new ArrayList<>(PENDING.values())) {
            if (pending.serverIdentity == serverIdentity) {
                PENDING.remove(pending.playerUuid, pending);
                removeTicket(pending);
            }
        }
        Iterator<RetainedTicket> iterator = RETAINED.iterator();
        while (iterator.hasNext()) {
            RetainedTicket retained = iterator.next();
            if (retained.pending.serverIdentity == serverIdentity) {
                removeTicket(retained.pending);
                iterator.remove();
            }
        }
        refreshPriorityActive();
    }

    private static void clearAfterStop(MinecraftServer server) {
        int serverIdentity = System.identityHashCode(server);
        PENDING.values().removeIf(pending -> pending.serverIdentity == serverIdentity);
        RETAINED.removeIf(retained -> retained.pending.serverIdentity == serverIdentity);
        refreshPriorityActive();
    }

    private static void refreshPriorityActive() {
        priorityActive = !PENDING.isEmpty() || !RETAINED.isEmpty();
    }

    private static long elapsedMillis(long createdNanos, long nowNanos) {
        return Math.max(0L, nowNanos - createdNanos) / 1_000_000L;
    }

    public enum DeferredDecision {
        ALLOW,
        WAIT,
        TIMEOUT
    }

    private record TicketKey(UUID requestId) {
    }

    private record RetainedTicket(PendingPrewarm pending, long releaseTick) {
    }

    private record Readiness(int fullChunks, int lightCorrectChunks) {
        private int readyChunks() {
            return Math.min(fullChunks, lightCorrectChunks);
        }
    }

    private static final class PendingPrewarm {
        private final int serverIdentity;
        private final UUID playerUuid;
        private final net.minecraft.resources.ResourceKey<Level> sourceDimension;
        private final BlockPos sourcePosition;
        private final ServerLevel level;
        private final ChunkPos targetChunk;
        private final double destinationX;
        private final double destinationY;
        private final double destinationZ;
        private final PendingTeleportManager.DeferredTeleportAction action;
        private final TicketKey ticketKey;
        private final long createdNanos;
        private final boolean xaeroMapLanding;
        private Readiness cachedReadiness;
        private long nextReadinessProbeNanos;
        private long lastTicketRefreshTick = Long.MIN_VALUE;
        private long lastNoticeTick = Long.MIN_VALUE;
        private boolean ticketHeld;

        private PendingPrewarm(
                int serverIdentity,
                UUID playerUuid,
                net.minecraft.resources.ResourceKey<Level> sourceDimension,
                BlockPos sourcePosition,
                ServerLevel level,
                ChunkPos targetChunk,
                double destinationX,
                double destinationY,
                double destinationZ,
                PendingTeleportManager.DeferredTeleportAction action,
                TicketKey ticketKey,
                long createdNanos,
                Readiness initialReadiness,
                boolean xaeroMapLanding
        ) {
            this.serverIdentity = serverIdentity;
            this.playerUuid = playerUuid;
            this.sourceDimension = sourceDimension;
            this.sourcePosition = sourcePosition;
            this.level = level;
            this.targetChunk = targetChunk;
            this.destinationX = destinationX;
            this.destinationY = destinationY;
            this.destinationZ = destinationZ;
            this.action = action;
            this.ticketKey = ticketKey;
            this.createdNanos = createdNanos;
            this.cachedReadiness = initialReadiness;
            this.nextReadinessProbeNanos = createdNanos;
            this.xaeroMapLanding = xaeroMapLanding;
        }
    }
}
