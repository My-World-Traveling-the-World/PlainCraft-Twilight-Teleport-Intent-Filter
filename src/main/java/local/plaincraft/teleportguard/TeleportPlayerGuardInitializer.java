package local.plaincraft.teleportguard;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

/**
 * 入口：注册 tick 驱动（推进 2 秒倒计时）与断线清理。
 *
 * <p>本 mod 不注册任何命令或配置界面 —— 行为固定为
 * 「动画开始给抗性/生命恢复 255，动画结束 +2 秒移除」。</p>
 */
public final class TeleportPlayerGuardInitializer implements ModInitializer {

    @Override
    public void onInitialize() {
        // 每 tick 推进倒计时，到点移除效果。
        ServerTickEvents.END_SERVER_TICK.register(TeleportPlayerGuard::tick);

        // 玩家断线时停止跟踪（效果数据随玩家 NBT 按其剩余时长自然过期）。
        ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, server) -> TeleportPlayerGuard.onPlayerDisconnect(handler.getPlayer().getUUID()));

        TeleportPlayerGuard.LOGGER.info(
                "传送动画玩家保护已加载：动画开始给抗性/生命恢复 255，动画彻底结束后保持 {} tick（2 秒）再移除。",
                TeleportPlayerGuard.HOLD_AFTER_ANIMATION_TICKS);
    }
}
