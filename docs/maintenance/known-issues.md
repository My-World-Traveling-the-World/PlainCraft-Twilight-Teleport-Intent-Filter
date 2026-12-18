# 已知问题与维护说明

## 1. `build.gradle` 硬编码本地路径与映射桥接

- `build.gradle` 第 15 行（`instanceMods`）硬编码了本地实例 mods 目录路径用于查找 `twilightteleport-*.jar`，同时从本地 Loom 缓存读取 `minecraft-merged-1.21.1-...jar` 以解决服务端类编译符号。跨机器或 CI 构建前需改用 Gradle 属性覆盖该目录。
- `TwilightTeleport` 发行件为 intermediary 命名，且以更高版本 Loom（1.17.17）构建，因此采用 `compileOnly` 引入并在源码 `TwilightTeleportNativeBridge` 中通过反射调用 `interceptExternalTeleport`，避免 `ServerPlayer` 与 `class_3222` 类型冲突。

## 2. 遗留反射与 Mixin 目标校验

- `TeleportDestinationPrewarmer.ordinaryInFlight()` 仍通过 `Class.forName("local.plaincraftchunkyautogen.ChunkyStallWatchdog")` 反射读取 Chunky 在途任务数；若未来将 `currentInFlight()` 纳入 `ChunkyRuntimeApi` 可消除该硬编码耦合。
- 针对 TwilightTeleport 与 Xaero 内部方法的 Mixin 统一使用了 `require = 0`，由客户端入口 `TeleportStreamingPriorityClient.verifyMixinTargets()` 在启动时核对目标类与方法名并打印 INFO 告警，防止上游改名后静默失效而无感知。
- 早期指向 `dev.vox.lss.*` 的两个 `@Pseudo` Mixin 已于 2026-10-31 移除，现统一通过 `VssLodHoldBridge` 反射 `dev.xantha.vss.*`。

## 3. 玩家保护的机制边界

- `TeleportPlayerGuard` 施加的抗性提升 `255` 与生命恢复 `255` 可防御绝大多数常规伤害，但根据原版机制无法免疫 `/kill` 命令与虚空伤害（`out_of_world`）。
