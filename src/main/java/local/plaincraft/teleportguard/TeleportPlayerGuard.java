package local.plaincraft.teleportguard;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 传送动画期间的玩家保护。
 *
 * <h2>需求</h2>
 * 传送过场动画开始的那一刻，给玩家：
 * <ul>
 *   <li><b>抗性提升 255</b>（完全免伤）</li>
 *   <li><b>生命恢复 255</b>（瞬间回满）</li>
 * </ul>
 * 动画<b>彻底结束</b>之后再保持 <b>2 秒</b>，然后移除。
 *
 * <h2>两个时刻怎么判定（均经反编译核对 TwilightTeleport 1.0.0）</h2>
 * <table border="1">
 *   <caption>挂载点</caption>
 *   <tr><th>时刻</th><th>位置</th><th>判据</th></tr>
 *   <tr>
 *     <td>动画<b>开始</b></td>
 *     <td>{@code PendingTeleportManager.interceptExternalTeleport} 的 RETURN</td>
 *     <td>返回 {@code true} = 真要播动画（{@code false} = 被拦/瞬间传送，不给效果）</td>
 *   </tr>
 *   <tr>
 *     <td>动画<b>结束</b></td>
 *     <td>{@code PendingTeleportManager.clear(MinecraftServer, PendingTeleportSession)} 的 TAIL</td>
 *     <td>它是<b>唯一</b>的会话终结方法，5 条路径全走它（正常播完 / 玩家离线 /
 *         渲染超时 / cancel / 异常），因此不会漏</td>
 *   </tr>
 * </table>
 *
 * <h2>为什么效果时长要「给足」而不是只靠倒计时移除</h2>
 * {@code clear(...)} 的入参里<b>没有玩家对象</b>，只有 {@code UUID}：
 *
 * <pre>
 *   private static void clear(MinecraftServer server, PendingTeleportSession session)
 *                                              ↑ session.playerUuid()
 * </pre>
 *
 * 玩家<b>离线</b>这条清场路径上，按 UUID 找玩家会失败 ⇒ 移除逻辑跑不到。
 * 因此本类的策略是<b>双保险</b>：
 * <ol>
 *   <li>施加时把 duration 直接给足（动画时长 + 2 秒 + 缓冲），
 *       即使移除逻辑完全没执行，效果也会<b>自然过期</b>；</li>
 *   <li>正常路径下由本类的 tick 倒计时<b>提前清掉</b>，不让玩家多带无敌乱跑。</li>
 * </ol>
 *
 * <h2>已知限制（原版机制，无法绕过）</h2>
 * 抗性 255 能挡绝大多数伤害（怪物攻击、摔落、火焰、中毒、凋零），
 * 但<b>挡不住</b> {@code /kill} 命令与虚空伤害（{@code out_of_world}）。
 */
public final class TeleportPlayerGuard {

    public static final String MOD_ID = "plaincraft_teleport_player_guard";
    public static final Logger LOGGER = LoggerFactory.getLogger("PlainCraft Teleport Guard");

    /** 动画结束后再保持效果的时间：2 秒 = 40 tick。 */
    public static final int HOLD_AFTER_ANIMATION_TICKS = 40;

    /** 效果等级 255 —— 抗性 255 为完全免伤，生命恢复 255 为瞬间回满。 */
    private static final int AMPLIFIER = 254; // 内部为 0-based，254 即显示等级 255

    /**
     * 施加时的 duration 缓冲（tick）。
     *
     * <p>叠加在「动画时长 + 2 秒」之上，用于吸收 tick 卡顿与
     * {@code clear()} 未及触发的极端情况。取 5 秒足够宽裕，
     * 同时不至于让效果残留太久。</p>
     */
    private static final int DURATION_SLACK_TICKS = 100;

    /** 动画时长读不到时的兜底（默认 profile ≈ 161 tick，给 10 秒）。 */
    private static final int FALLBACK_ANIMATION_TICKS = 200;

    /**
     * 等待移除的玩家 → 剩余 tick。
     *
     * <p>用 {@code UUID} 作键而不是 {@code ServerPlayer} 实例：
     * 跨维度传送时玩家对象可能被替换，UUID 稳定。</p>
     */
    private static final Map<UUID, PendingRemoval> PENDING = new ConcurrentHashMap<>();

    /** 保护期内的玩家（用于诊断与重复施加判定）。 */
    private static final Map<UUID, Long> ACTIVE = new ConcurrentHashMap<>();

    private TeleportPlayerGuard() {
    }

    /**
     * 动画开始时调用：施加抗性与生命恢复。
     *
     * @param player           传送的玩家
     * @param animationTicks   动画总时长（tick）；&le;0 时用兜底值
     */
    public static void onAnimationStart(ServerPlayer player, int animationTicks) {
        if (player == null) {
            return;
        }
        try {
            int animation = animationTicks > 0 ? animationTicks : FALLBACK_ANIMATION_TICKS;
            int duration = animation + HOLD_AFTER_ANIMATION_TICKS + DURATION_SLACK_TICKS;

            // 不显示粒子与图标（ambient=false/visible=false/showIcon=false）：
            // 这两个效果在动画期是"机制保护"，弹出图标反而突兀。
            apply(player, MobEffects.DAMAGE_RESISTANCE, duration);
            apply(player, MobEffects.REGENERATION, duration);

            UUID id = player.getUUID();
            ACTIVE.put(id, System.nanoTime());
            // 动画进行中不要残留上一次的倒计时（例如连点导致重入）。
            PENDING.remove(id);

            LOGGER.info("传送保护已施加: player={}, 效果时长={}tick (动画{}t+保持{}t+缓冲{}t)",
                    player.getGameProfile().getName(), duration,
                    animation, HOLD_AFTER_ANIMATION_TICKS, DURATION_SLACK_TICKS);
        } catch (Throwable t) {
            // 保护失败不能影响传送本身 —— 传送是主功能，保护是增强。
            LOGGER.warn("施加传送保护失败（不影响传送）: {}", player.getGameProfile().getName(), t);
        }
    }

    /**
     * 动画彻底结束时调用：启动 2 秒倒计时。
     *
     * @param playerUuid 传送的玩家 UUID（{@code clear} 路径上拿不到玩家对象）
     */
    public static void onAnimationEnd(UUID playerUuid) {
        if (playerUuid == null) {
            return;
        }
        if (!ACTIVE.containsKey(playerUuid)) {
            // 没有施加过（例如动画被白名单拦掉、或施加时抛异常）→ 无事可做。
            return;
        }
        PENDING.put(playerUuid, new PendingRemoval(HOLD_AFTER_ANIMATION_TICKS));
    }

    /**
     * 服务端每 tick 调用：推进倒计时，到点移除效果。
     *
     * @param server 服务端（用于按 UUID 解析玩家）
     */
    public static void tick(MinecraftServer server) {
        if (PENDING.isEmpty() || server == null) {
            return;
        }
        for (Map.Entry<UUID, PendingRemoval> entry : PENDING.entrySet()) {
            UUID id = entry.getKey();
            PendingRemoval pending = entry.getValue();

            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                // 玩家已离线：效果随玩家数据保存，会在其下次上线后按剩余时长自然过期。
                // 这里直接放弃跟踪，避免 map 无界增长。
                PENDING.remove(id);
                ACTIVE.remove(id);
                LOGGER.info("传送保护：玩家已离线，停止跟踪 uuid={}", id);
                continue;
            }

            if (pending.remainingTicks-- > 0) {
                continue;
            }

            remove(player);
            PENDING.remove(id);
            ACTIVE.remove(id);
            LOGGER.info("传送保护已解除: player={} (动画结束后已保持 {}tick)",
                    player.getGameProfile().getName(), HOLD_AFTER_ANIMATION_TICKS);
        }
    }

    /** 玩家断开连接时清掉跟踪（效果数据仍在玩家 NBT 里按剩余时长自然过期）。 */
    public static void onPlayerDisconnect(UUID playerUuid) {
        if (playerUuid == null) {
            return;
        }
        PENDING.remove(playerUuid);
        ACTIVE.remove(playerUuid);
    }

    /** 保护是否生效中（供诊断）。 */
    public static boolean isProtected(UUID playerUuid) {
        return playerUuid != null && ACTIVE.containsKey(playerUuid);
    }

    // ─────────────────── 内部 ───────────────────

    private static void apply(ServerPlayer player, Holder<MobEffect> effect, int durationTicks) {
        // 第 3 个参数是 amplifier（0-based）；后三个 false = 不显示粒子/图标。
        player.addEffect(new MobEffectInstance(effect, durationTicks, AMPLIFIER, false, false, false));
    }

    private static void remove(ServerPlayer player) {
        try {
            player.removeEffect(MobEffects.DAMAGE_RESISTANCE);
            player.removeEffect(MobEffects.REGENERATION);
        } catch (Throwable t) {
            LOGGER.warn("移除传送保护失败: {}", player.getGameProfile().getName(), t);
        }
    }

    /** 待移除记录。整型字段按 tick 递减，只在服务端线程访问。 */
    private static final class PendingRemoval {
        private int remainingTicks;

        private PendingRemoval(int remainingTicks) {
            this.remainingTicks = remainingTicks;
        }
    }
}
