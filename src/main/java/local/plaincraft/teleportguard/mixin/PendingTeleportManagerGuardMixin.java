package local.plaincraft.teleportguard.mixin;

import java.util.UUID;
import local.plaincraft.teleportguard.TeleportPlayerGuard;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.ochibo.twilightteleport.server.PendingTeleportManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 把「传送保护」挂到 TwilightTeleport 的两个时刻上。
 *
 * <h2>① 开始 —— {@code interceptExternalTeleport} RETURN</h2>
 * 该方法返回 {@code boolean}：
 * <ul>
 *   <li>{@code true} = 拦截成功，<b>即将播放过场动画</b> ⇒ 施加保护</li>
 *   <li>{@code false} = 不播（被白名单/自带禁用拦下，或本就瞬间传送）⇒ 不施加</li>
 * </ul>
 * 所以必须读<b>返回值</b>而不是在 HEAD 处无条件施加 ——
 * 否则"被拦掉的传送"也会给效果，玩家会莫名其妙进入无敌。
 *
 * <h2>② 结束 —— {@code clear(MinecraftServer, PendingTeleportSession)} TAIL</h2>
 * {@code clear} 是<b>唯一</b>的会话终结方法（反编译确认），被 5 条路径调用：
 * <pre>
 *   ① phaseTicks &gt;= totalRebuildTicks   —— 正常播完      ★ 主路径
 *   ② 玩家离线
 *   ③ 渲染超时（RENDER_TIMEOUT_TICKS）
 *   ④ cancel()
 *   ⑤ 异常捕获
 * </pre>
 * 挂在它上面即可<b>覆盖全部结束路径</b>，不会出现"动画结束了效果不消"。
 *
 * <h2>为什么用 require = 0</h2>
 * 上游换版本改签名时<b>静默失效</b>而不是崩游戏 ——
 * 本 mod 是增强功能，绝不能因为它让游戏起不来。
 * 失效时只是"没有保护"，传送本身不受影响。
 *
 * <h2>为什么不需要引用 PendingTeleportSession 的成员</h2>
 * 它本身是包私有类，但这里只把它当<b>参数类型</b>传递，
 * 真正要的玩家 UUID 通过它<b>公开的</b> {@code playerUuid()} 拿 ——
 * 然而该记录方法同样是包私有的，故改用反射读取，
 * 失败时退化为"本轮不给效果"（安全侧）。
 */
@Mixin(value = PendingTeleportManager.class, remap = false)
public abstract class PendingTeleportManagerGuardMixin {

    /**
     * 动画开始：{@code interceptExternalTeleport} 返回 {@code true} 时施加保护。
     */
    @Inject(
            method = "interceptExternalTeleport",
            at = @At("RETURN"),
            remap = false,
            require = 0
    )
    private static void plaincraft$guardOnAnimationStart(
            ServerPlayer player,
            ServerLevel destinationLevel,
            double destinationX,
            double destinationY,
            double destinationZ,
            PendingTeleportManager.DeferredTeleportAction action,
            CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        try {
            // 只有真要播动画才给保护。
            if (!Boolean.TRUE.equals(callbackInfo.getReturnValue())) {
                return;
            }
            TeleportPlayerGuard.onAnimationStart(player, animationTicksOf(player));
        } catch (Throwable t) {
            TeleportPlayerGuard.LOGGER.warn("传送保护：开始时刻处理失败（不影响传送）", t);
        }
    }

    /**
     * 动画结束：{@code clear} 尾部启动 2 秒倒计时。
     *
     * <p>⚠️ {@code PendingTeleportSession} 是<b>包私有</b>类，无法作参数类型
     * （编译报 "不是公共的"）。因此这里用 {@code @Coerce Object} 接住，
     * 再反射读它的 {@code playerUuid()}。这与本工程 {@code intent-filter}
     * 处理 intermediary 类型的做法一致。</p>
     */
    @Inject(
            method = "clear",
            at = @At("TAIL"),
            remap = false,
            require = 0
    )
    private static void plaincraft$guardOnAnimationEnd(
            MinecraftServer server,
            @Coerce Object session,
            CallbackInfo callbackInfo
    ) {
        try {
            UUID id = playerUuidOf(session);
            if (id != null) {
                TeleportPlayerGuard.onAnimationEnd(id);
            }
        } catch (Throwable t) {
            TeleportPlayerGuard.LOGGER.warn("传送保护：结束时刻处理失败", t);
        }
    }

    // ─────────────────── 反射辅助 ───────────────────

    /**
     * 读这次会话的动画总时长，用于把效果 duration 给足。
     *
     * <p>读不到时返回 -1，由 {@code TeleportPlayerGuard} 用兜底值。
     * 不写死 8 秒是因为玩家可在 TwilightTeleport 配置里改时序。</p>
     */
    private static int animationTicksOf(ServerPlayer player) {
        try {
            var f = PendingTeleportManager.class.getDeclaredField("SESSIONS");
            f.setAccessible(true);
            Object sessions = f.get(null);
            if (!(sessions instanceof java.util.Map<?, ?> map)) {
                return -1;
            }
            Object session = map.get(player.getUUID());
            if (session == null) {
                return -1;
            }
            var timings = session.getClass().getMethod("timings").invoke(session);
            if (timings == null) {
                return -1;
            }
            Object total = timings.getClass().getMethod("totalRebuildTicks").invoke(timings);
            // 动画总时长 = 六个阶段之和；这里用"重建阶段 + 其余前缀"的保守估计：
            // 读各阶段字段求和，任一读不到就退回 -1。
            int sum = 0;
            for (String name : new String[]{
                    "moveToSideTicks", "dissolveTicks", "destinationHoldTicks",
                    "rebuildMeshDelayTicks", "rebuildTicks", "returnToOriginalViewTicks"}) {
                Object v = timings.getClass().getMethod(name).invoke(timings);
                if (!(v instanceof Integer i)) {
                    return -1;
                }
                sum += i;
            }
            return sum > 0 ? sum : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 读会话的玩家 UUID（{@code clear} 的参数里没有玩家对象）。 */
    private static UUID playerUuidOf(Object session) {
        if (session == null) {
            return null;
        }
        try {
            Object v = session.getClass().getMethod("playerUuid").invoke(session);
            return v instanceof UUID id ? id : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
