package local.plaincraft.twilightteleportintent;

import net.shiroha233.roadweaver.api.outgoing.LoadKind;
import net.shiroha233.roadweaver.api.outgoing.RoadLoadSignals;
import net.shiroha233.roadweaver.api.outgoing.RoadLoadSignalsRegistry;

/**
 * 把本 mod 的「传送预热进行中」状态以 <b>RoadWeaver 标准 API</b> 暴露出去。
 *
 * <h2>替代了什么</h2>
 * <p>改造前 c2me QoS 用硬编码反射探测本 mod 的两个类：</p>
 * <pre>
 * local.plaincraft.twilightteleportintent.TeleportDestinationPrewarmer.active
 * local.plaincraft.twilightteleportintent.TeleportStreamingPriorityGate.active
 * </pre>
 * <p>两者任一成立时，c2me QoS 切到 {@code PROFILE_TELEPORT} 档（C2ME worker 提到 12）。
 * 本 mod 对此毫不知情 —— 改个方法名，传送期的线程配额就静默退回 NORMAL 档。</p>
 *
 * <h2>为什么合并成一个 busy()</h2>
 * <p>c2me QoS 原来就是把这俩做 <b>OR</b>（{@code teleport = A || B || ...}），
 * 所以合并成一个布尔不会改变判定结果。分别暴露反而会让接口膨胀。</p>
 */
public final class RoadWeaverLoadSignals implements RoadLoadSignals {

    /** RoadWeaver 侧约定的注册 id，不要改。 */
    public static final String OWNER_ID = "twilight-teleport";

    private RoadWeaverLoadSignals() {
    }

    /** 在 mod 初始化时调用一次。 */
    public static void register() {
        RoadLoadSignalsRegistry.register(new RoadWeaverLoadSignals());
    }

    @Override
    public String ownerId() {
        return OWNER_ID;
    }

    @Override
    public LoadKind kind() {
        return LoadKind.TELEPORT;
    }

    /**
     * 传送预热是否进行中。
     *
     * <p>等价于改造前 c2me QoS 的
     * {@code TeleportDestinationPrewarmer.active() || TeleportStreamingPriorityGate.active()}。</p>
     */
    @Override
    public boolean busy() {
        return TeleportDestinationPrewarmer.active() || TeleportStreamingPriorityGate.active();
    }
}
