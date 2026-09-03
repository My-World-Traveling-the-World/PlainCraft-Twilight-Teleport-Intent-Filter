package local.plaincraft.twilightteleportintent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerPlayer;

/** Associates the next matching server teleport with a World Map right-click. */
public final class XaeroMapTeleportIntentTracker {
    private static final long INTENT_TTL_NANOS = 5_000_000_000L;
    private static final Map<UUID, Intent> INTENTS = new ConcurrentHashMap<>();

    private XaeroMapTeleportIntentTracker() {
    }

    public static void record(ServerPlayer player, XaeroMapTeleportIntentPayload payload) {
        INTENTS.put(player.getUUID(), new Intent(payload.targetX(), payload.targetZ(), System.nanoTime()));
    }

    public static boolean consumeMatching(ServerPlayer player, double destinationX, double destinationZ) {
        UUID playerUuid = player.getUUID();
        Intent intent = INTENTS.get(playerUuid);
        if (intent == null) {
            return false;
        }
        if (System.nanoTime() - intent.createdNanos > INTENT_TTL_NANOS) {
            INTENTS.remove(playerUuid, intent);
            return false;
        }
        if (intent.targetX != (int) Math.floor(destinationX)
                || intent.targetZ != (int) Math.floor(destinationZ)) {
            return false;
        }
        return INTENTS.remove(playerUuid, intent);
    }

    private record Intent(int targetX, int targetZ, long createdNanos) {
    }
}
