package local.plaincraft.twilightteleportintent;

import java.lang.reflect.Method;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 反射调用 TwilightTeleport 的 {@code PendingTeleportManager.interceptExternalTeleport}。
 *
 * <h2>为什么要用反射而不是直接调用</h2>
 * <p>该 jar 由 <b>Loom 1.17.17</b> 构建，本工程是 <b>1.16.3</b>，走 Loom 的 mod 通道会被拒绝
 * （{@code Mod was built with a newer version of Loom}），所以只能用 {@code compileOnly}
 * 把 jar 直接加到编译 classpath。</p>
 *
 * <p>但 <b>compileOnly 的 mod jar 不会被 remap</b>：它的字节码里保留着
 * <b>intermediary 名</b>，于是方法签名表现为</p>
 * <pre>
 *   interceptExternalTeleport(net.minecraft.class_3222, net.minecraft.class_3218, ...)
 * </pre>
 * <p>而本工程源码用的是 <b>named（Mojang 映射）</b>名 {@code ServerPlayer}。
 * 若在源码里直接调用，javac 报：</p>
 * <pre>
 *   不兼容的类型: ServerPlayer无法转换为class_3222
 * </pre>
 * <p>（把 merged-intermediary jar 也加进 classpath 只会更糟：同一类型出现两个类，
 * javac 依然拒绝赋值。）</p>
 *
 * <h2>本类做什么</h2>
 * <p>在<b>运行时</b>（此时游戏已由 Fabric 完成 remap，方法签名就是 named）
 * 反射查找并调用该方法。查找时同时尝试：</p>
 * <ol>
 *   <li>named 描述符（{@code ServerPlayer} 等）—— 生产环境的正常情况</li>
 *   <li>intermediary 描述符（{@code class_3222}）—— 万一运行在未 remap 的环境</li>
 * </ol>
 *
 * <p>两者都找不到时返回 {@code false}，调用方按「原生传送未启动」处理，
 * 走原有回退路径 —— <b>不会崩游戏</b>。</p>
 */
public final class TwilightTeleportNativeBridge {

    private static Method interceptMethod;
    private static boolean resolved;
    private static boolean unavailable;

    private TwilightTeleportNativeBridge() {
    }

    /**
     * 调 {@code PendingTeleportManager.interceptExternalTeleport(player, level, x, y, z, action)}。
     *
     * @return true 表示原生传送会话已启动；false 表示不可用（调用方应走回退路径）
     */
    public static boolean interceptExternalTeleport(
            ServerPlayer player,
            ServerLevel level,
            double destinationX,
            double destinationY,
            double destinationZ,
            Object action
    ) {
        Method method = resolve();
        if (method == null) {
            return false;
        }
        try {
            Object result = method.invoke(null, player, level, destinationX, destinationY, destinationZ, action);
            return result instanceof Boolean started && started;
        } catch (Throwable failure) {
            TwilightTeleportIntentFilter.LOGGER.warn(
                    "TwilightTeleport native intercept failed; falling back to the original teleport action: {}.",
                    failure.toString()
            );
            return false;
        }
    }

    /** 当前桥是否可用（供自检/日志）。 */
    public static boolean available() {
        return resolve() != null;
    }

    private static synchronized Method resolve() {
        if (resolved) {
            return interceptMethod;
        }
        resolved = true;

        try {
            Class<?> manager = Class.forName("net.ochibo.twilightteleport.server.PendingTeleportManager");
            Class<?> actionType = Class.forName(
                    "net.ochibo.twilightteleport.server.PendingTeleportManager$DeferredTeleportAction");

            // ① named 描述符（Fabric 运行时已 remap，这是正常路径）
            Method found = find(manager, actionType, ServerPlayer.class, ServerLevel.class);
            if (found == null) {
                // ② intermediary 描述符（未 remap 环境的兜底）
                found = findIntermediary(manager, actionType);
            }
            interceptMethod = found;
            if (found == null) {
                unavailable = true;
                TwilightTeleportIntentFilter.LOGGER.warn(
                        "PendingTeleportManager.interceptExternalTeleport not found; "
                                + "teleport prewarm will not start a native cinematic session."
                );
            }
            return interceptMethod;
        } catch (Throwable failure) {
            unavailable = true;
            TwilightTeleportIntentFilter.LOGGER.warn(
                    "TwilightTeleport bridge unavailable: {}.", failure.toString()
            );
            return null;
        }
    }

    private static Method find(Class<?> manager, Class<?> actionType,
                               Class<?> playerType, Class<?> levelType) {
        try {
            Method method = manager.getDeclaredMethod(
                    "interceptExternalTeleport",
                    playerType, levelType, double.class, double.class, double.class, actionType
            );
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException missing) {
            return null;
        }
    }

    /**
     * 按 intermediary 名查找。
     *
     * <p>用「参数个数 + 后三个 double」定位，不硬编码 class_ 名字 ——
     * 这样即使版本换了、intermediary 编号变了也仍能工作。</p>
     */
    private static Method findIntermediary(Class<?> manager, Class<?> actionType) {
        for (Method candidate : manager.getDeclaredMethods()) {
            if (!"interceptExternalTeleport".equals(candidate.getName())) {
                continue;
            }
            Class<?>[] params = candidate.getParameterTypes();
            if (params.length != 6) {
                continue;
            }
            if (params[2] != double.class || params[3] != double.class || params[4] != double.class) {
                continue;
            }
            if (!params[5].isAssignableFrom(actionType) && !actionType.isAssignableFrom(params[5])) {
                continue;
            }
            candidate.setAccessible(true);
            return candidate;
        }
        return null;
    }
}
