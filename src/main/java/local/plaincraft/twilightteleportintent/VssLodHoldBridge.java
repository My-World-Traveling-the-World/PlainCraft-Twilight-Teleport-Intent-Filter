package local.plaincraft.twilightteleportintent;

import java.lang.reflect.Method;

/**
 * 本模组与 VSS 的唯一接线点。
 *
 * <h2>为什么要重写（2026-10-31）</h2>
 *
 * <p>本模组此前用两个 {@code @Pseudo} Mixin（{@code VssColumnStateMapMixin}、
 * {@code VssLodRequestPriorityMixin}）加一个反射桥（{@code VssTeleportRecenterBridge}）
 * 去暂停并「重中心化」VSS。它们的 {@code targets} 写的是 <b>上游</b> 包名
 * {@code dev.vox.lss.*}，而本实例唯一的 LOD 传输是 {@code voxy-server-side-fabric.jar}
 * （包名 {@code dev.xantha.vss}）。{@code @Pseudo} 目标不存在时 Mixin 只记 debug 日志、
 * 静默跳过，所以那套逻辑从未生效；反而因为 {@code TeleportStreamingPriorityGate} 一直在等
 * 一个永远不会到来的「重中心化已应用」信号，每次传送的恢复窗口都必然跑满
 * {@code RECOVERY_TIMEOUT_TICKS = 80}（4 秒）。</p>
 *
 * <p>现在的做法只依赖 VSS 自己承诺的公开面：</p>
 *
 * <ul>
 *   <li>{@code dev.xantha.vss.client.cruise.LodHoldGate.hold(String)/release(String)} ——
 *       VSS 的 {@code LodRequestManager.tick()} 与 {@code ClientColumnProcessor} 都检查
 *       {@code LodHoldGate.lodPaused()}，一次 hold 同时停掉「申报」与「解码」。这就是
 *       「传送/预热期间别拉流」的正解，不需要碰任何包级私有字段。</li>
 *   <li>{@code VSSClientNetworking.getColumnsReceived()} —— 公开的累计收列计数，用来判断
 *       恢复窗口里 LOD 是否真的在往前推进（替代那个永远为 0 的 mixin 计数）。</li>
 *   <li>{@code VSSClientNetworking.isClientLodSessionActive()} —— 公开的会话状态；
 *       没有活动会话时没必要空等，直接结束恢复窗口。</li>
 * </ul>
 *
 * <p><b>不要</b>再自己实现「重中心化」：VSS 内建 {@code TeleportPriorityGate}
 * （{@code arm/tick/consumeRecenterRequest}），{@code LodRequestManager.tick()} 已经在
 * 「位置跳变 → 暂停 → 解除后 resetRequestState() + CruiseState.reset()」这条路径上做完了
 * 同一件事。</p>
 *
 * <h2>失败策略</h2>
 *
 * <p>全部走反射，VSS 缺失或 API 改名时退化为「不暂停」而不是硬崩；解析失败会以 INFO
 * 打到 {@code latest.log}（此前这类失败是完全无声的，所以要显式留痕）。</p>
 */
public final class VssLodHoldBridge {

    /** VSS 的 LOD hold 闸门（本实例移植版的 cruise 包，不是上游的 {@code dev.vox.lss}）。 */
    private static final String HOLD_GATE_CLASS = "dev.xantha.vss.client.cruise.LodHoldGate";

    /** VSS 客户端 LOD 网络层，只用来读两个公开查询。 */
    private static final String CLIENT_NETWORKING_CLASS =
            "dev.xantha.vss.networking.client.VSSClientNetworking";

    /** 传给 {@code LodHoldGate} 的 reason，同时也是它的 hold map 键。 */
    static final String HOLD_REASON = "plaincraft_twilight_prewarm";

    private static volatile boolean resolved;
    private static volatile Method holdMethod;
    private static volatile Method releaseMethod;
    private static volatile Method columnsReceivedMethod;
    private static volatile Method sessionActiveMethod;
    private static volatile boolean invokeFailureLogged;

    private VssLodHoldBridge() {
    }

    /** 是否解析到了 VSS 的 hold API。 */
    static boolean holdAvailable() {
        resolve();
        return holdMethod != null && releaseMethod != null;
    }

    /** 传送/预热窗口开始：让 VSS 停下申报与解码。重复调用只是刷新同一个 reason 的租约。 */
    static void hold() {
        resolve();
        invokeQuietly(holdMethod);
    }

    /** 传送/预热窗口结束：恢复 VSS 拉流。未持有该 reason 时是 no-op。 */
    static void release() {
        resolve();
        invokeQuietly(releaseMethod);
    }

    /**
     * VSS 累计收到的列数。
     *
     * @return 计数；VSS 缺失或 API 变化时为 {@code -1}（调用方据此跳过等待，而不是死等超时）
     */
    static long columnsReceived() {
        resolve();
        Method method = columnsReceivedMethod;
        if (method == null) {
            return -1L;
        }
        try {
            Object value = method.invoke(null);
            return value instanceof Number number ? number.longValue() : -1L;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            columnsReceivedMethod = null;
            logInvokeFailure("columnsReceived", failure);
            return -1L;
        }
    }

    /**
     * VSS 客户端是否处于活动 LOD 会话。
     *
     * @return 会话状态；VSS 缺失或 API 变化时为 {@code false}
     */
    static boolean sessionActive() {
        resolve();
        Method method = sessionActiveMethod;
        if (method == null) {
            return false;
        }
        try {
            Object value = method.invoke(null);
            return value instanceof Boolean active && active;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            sessionActiveMethod = null;
            logInvokeFailure("sessionActive", failure);
            return false;
        }
    }

    private static void invokeQuietly(Method method) {
        if (method == null) {
            return;
        }
        try {
            method.invoke(null, HOLD_REASON);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            logInvokeFailure(method.getName(), failure);
        }
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        holdMethod = findMethod(HOLD_GATE_CLASS, "hold", String.class);
        releaseMethod = findMethod(HOLD_GATE_CLASS, "release", String.class);
        columnsReceivedMethod = findMethod(CLIENT_NETWORKING_CLASS, "getColumnsReceived");
        sessionActiveMethod = findMethod(CLIENT_NETWORKING_CLASS, "isClientLodSessionActive");
        if (holdMethod == null || releaseMethod == null) {
            // 以前这里完全无声，于是错误的包名可以静默一年。现在至少留一行 INFO。
            TwilightTeleportIntentFilter.LOGGER.info(
                    "[twilight] VSS LOD hold API not found at {} (or its hold(String)/release(String) "
                            + "signature changed). Teleport prewarm continues without pausing VSS "
                            + "streaming/decoding; update HOLD_GATE_CLASS if the VSS package moved.",
                    HOLD_GATE_CLASS
            );
        }
        if (columnsReceivedMethod == null || sessionActiveMethod == null) {
            TwilightTeleportIntentFilter.LOGGER.info(
                    "[twilight] VSS client counters not found at {} (getColumnsReceived/"
                            + "isClientLodSessionActive). Teleport recovery will not wait for LOD "
                            + "columns and ends at the minimum window instead of the 80-tick timeout.",
                    CLIENT_NETWORKING_CLASS
            );
        }
    }

    private static Method findMethod(String className, String methodName, Class<?>... parameterTypes) {
        try {
            Class<?> type = Class.forName(className);
            return type.getMethod(methodName, parameterTypes);
        } catch (ClassNotFoundException | NoSuchMethodException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    private static void logInvokeFailure(String operation, Throwable failure) {
        if (invokeFailureLogged) {
            return;
        }
        invokeFailureLogged = true;
        TwilightTeleportIntentFilter.LOGGER.info(
                "[twilight] VSS {} call failed (non-fatal, logged once): {}",
                operation,
                failure.toString()
        );
    }
}
