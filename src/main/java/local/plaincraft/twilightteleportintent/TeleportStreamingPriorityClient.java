package local.plaincraft.twilightteleportintent;

import java.lang.reflect.Method;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class TeleportStreamingPriorityClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(
                TeleportPrewarmStatePayload.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    if (payload.preparing()) {
                        TeleportStreamingPriorityGate.arm();
                        TwilightTeleportIntentFilter.LOGGER.info(
                                "Teleport pre-animation foreground mode started: VSS LOD hold taken, Voxy workers paused."
                        );
                    } else {
                        TeleportStreamingPriorityGate.onNetworkSessionCleared();
                        TwilightTeleportIntentFilter.LOGGER.info(
                                "Teleport pre-animation foreground mode cleared before a native cinematic started."
                        );
                    }
                })
        );
        ClientTickEvents.END_CLIENT_TICK.register(TeleportStreamingPriorityGate::tick);
        verifyMixinTargets();
    }

    /**
     * 2026-10-31：VSS 相关的两个 {@code @Pseudo} Mixin 已删除（目标包 {@code dev.vox.lss}
     * 在本实例不存在，从未生效）。其余注入留在 TwilightTeleport / Xaero 的内部方法上，
     * 已统一改成 {@code require = 0} —— 目标改名不再硬崩，但代价是「注不上」也会悄悄没有
     * 功能。所以这里在客户端启动时按名字核对一遍目标，缺哪个就 INFO 一行，让漂移可见。
     */
    private static void verifyMixinTargets() {
        verifyMixinTarget(
                "net.ochibo.twilightteleport.TeleportCameraController",
                "startNetworked",
                "isDestinationLoadAndRenderComplete",
                "finishRenderWait",
                "onNetworkClear",
                "cancel"
        );
        verifyMixinTarget(
                "net.ochibo.twilightteleport.server.PendingTeleportManager",
                "interceptExternalTeleport",
                "performDeferredTeleport",
                "tick"
        );
        verifyMixinTarget("xaero.map.teleport.MapTeleporter", "teleport");
    }

    private static void verifyMixinTarget(String className, String... methodNames) {
        Class<?> type;
        try {
            type = Class.forName(className);
        } catch (ClassNotFoundException | LinkageError absent) {
            TwilightTeleportIntentFilter.LOGGER.info(
                    "[twilight] mixin target class {} is absent; every injection into it is inactive "
                            + "(require = 0 keeps that non-fatal).",
                    className
            );
            return;
        }
        for (String methodName : methodNames) {
            if (!hasMethod(type, methodName)) {
                TwilightTeleportIntentFilter.LOGGER.info(
                        "[twilight] mixin target method {}#{} not found; that injection is now a no-op "
                                + "and the feature it carried is inactive.",
                        className,
                        methodName
                );
            }
        }
    }

    private static boolean hasMethod(Class<?> type, String methodName) {
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
            for (Method candidate : cursor.getDeclaredMethods()) {
                if (candidate.getName().equals(methodName)) {
                    return true;
                }
            }
        }
        return false;
    }
}
