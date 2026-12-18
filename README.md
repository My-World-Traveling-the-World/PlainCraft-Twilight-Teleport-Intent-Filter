<div align="center">

# 🌌 云游四海 · 暮色传送意图过滤与流式预热

### PlainCraft Twilight Teleport Compatibility

过滤非意图性的 TwilightTeleport 过场动画，在动画前预热目的地 7×7 区块、协调 Voxy/VSS/Sodium 流式加载，并在动画期间提供玩家无敌保护。

![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-62B47A?style=flat-square)
![Fabric Loader](https://img.shields.io/badge/Fabric_Loader-%3E%3D0.19.1-DBD0B4?style=flat-square)
![Java](https://img.shields.io/badge/Java-21-ED8B00?style=flat-square)
![Mod ID](https://img.shields.io/badge/Mod_ID-plaincraft__twilight__teleport__intent__filter-4A90E2?style=flat-square)
![Version](https://img.shields.io/badge/Version-0.2.4--local-7B68EE?style=flat-square)
![Environment](https://img.shields.io/badge/Environment-Client_%26_Server-2EA44F?style=flat-square)
![License](https://img.shields.io/badge/License-%E6%9C%AA%E5%A3%B0%E6%98%8E-lightgrey?style=flat-square)
[![GitHub Stars](https://img.shields.io/github/stars/My-World-Traveling-the-World/PlainCraft-Twilight-Teleport-Intent-Filter?style=flat-square)](https://github.com/My-World-Traveling-the-World/PlainCraft-Twilight-Teleport-Intent-Filter/stargazers)
[![GitHub Issues](https://img.shields.io/github/issues/My-World-Traveling-the-World/PlainCraft-Twilight-Teleport-Intent-Filter?style=flat-square)](https://github.com/My-World-Traveling-the-World/PlainCraft-Twilight-Teleport-Intent-Filter/issues)

[文档中心](docs/README.md) · [系统集成总览](docs/integration/overview.md) · [已知问题与维护](docs/maintenance/known-issues.md)

</div>

---

## 核心功能与状态

### ✅ 已实现

- **严格传送意图白名单（`PendingTeleportManagerMixin`）**：
  - 保留 `/tp` 命令（`TeleportCommandMixin`，5 秒线程局部标记）、Xaero 世界地图传送（`XaeroMapTeleporterMixin` + `XaeroMapTeleportIntentPayload`）、`Immersive Gateways`（`net.conczin.immersive_gateways.*`）与 `World Portal`（`com.github.mahmudindev.mcmod.worldportal.*`）的过场动画。
  - 拦截服务端低层位置同步纠偏（`twilightTeleport$interceptNetworkTeleport`）及未知来源传送的过场动画，原传送本身立即生效。
  - `Immersive Gateways` 玩家传送因上游 `GatewayPrewarmManager` 已负责 7×7 预热，直接交由 TwilightTeleport 原生动画而不重复发 Ticket。
- **动画前目的地 7×7 预热（`TeleportDestinationPrewarmer`）**：
  - 对于需预热的传送（跨维度或同维度距离平方 `>= 16.0`），推迟启动原生过场动画，等待普通 Chunky 在途任务排空至 `<= 2` 后添加 7×7（`49` 区块）Ticket，每 `1` 秒探测一次就绪度。
  - 当 7×7 区域达到 **`>= 40/49` FULL+光照正确** 且核心 3×3 达到 **`9/9` FULL+光照正确** 后，触发 TwilightTeleport 原生动画（并在 Xaero 传送落点重算安全地表 Y 坐标）；单次预热超时上限 `45` 秒，成功后 Ticket 保留 `200` tick（10 秒）。
- **客户端流式优先与分级恢复（`TeleportStreamingPriorityGate`）**：
  - 服务端通过 `TeleportPrewarmStatePayload` 通知客户端暂停 VSS LOD 申报/解码（调用 `dev.xantha.vss.client.cruise.LodHoldGate`）并将 Voxy 工作线程压至 `0`。
  - 到达目的地后监测半径 `6` 区块真实区块与核心 3×3 就绪度（`maxReady >= 49` 且核心 `9/9`）以及 Sodium 网格构建空闲 `40` tick（2 秒，总超时 `160` tick / 8 秒），随后解除 VSS Hold 并以 `2` 个 Voxy 线程进入恢复窗口（`8` 个新 VSS 列或 `80` tick / 4 秒超时后恢复原线程数）。
- **传送动画玩家保护（已合入 `TeleportPlayerGuard`）**：
  - 原生动画确认启动时施加无粒子/无图标的 **抗性提升 255** 与 **生命恢复 255**，动画彻底结束（`PendingTeleportManager.clear`）后再保持 `40` tick（2 秒）移除（另带 `100` tick 缓冲防止掉线残留）；互斥替代旧包 `plaincraft_teleport_player_guard`。
- **RoadWeaver 标准契约信号**：注册 `RoadWeaverLoadSignals`（`ownerId="twilight-teleport"`, `LoadKind.TELEPORT`），当服务端预热或客户端流式优先窗口活跃时报告 `busy() = true`。

### ⚠️ 已知限制

- 针对 `TwilightTeleport >=0.1.1` 与 Minecraft `1.21.1` 适配；部分外部 Mixin 使用 `require = 0` 并在客户端启动时通过 `verifyMixinTargets()` 检查目标方法是否存在。
- 抗性提升 255 无法免疫 `/kill` 命令与虚空伤害（`out_of_world`）。

---

## 环境与依赖

| 项目 | 要求 / 说明 |
| --- | --- |
| 运行端 | **客户端 & 服务端通用**（`environment: *`）；客户端需配合流式控制与 Xaero/Pause Mixin |
| Minecraft / Loader | Minecraft `1.21.1` / Fabric Loader `>=0.19.1`（构建目标 `0.19.3`）/ Java `21` |
| 必需依赖（`depends`） | `roadweaver_api >=1`、`fabricloader >=0.19.1`、`fabric-api`、`twilightteleport >=0.1.1` |
| 互斥冲突（`breaks`） | `plaincraft_teleport_player_guard`（已合入本模组 `local.plaincraft.teleportguard`） |

---

## 命令与配置

- 本模组**不提供独立配置文件、命令或自定义按键**，所有白名单与流式门控策略内置于代码逻辑。

---

## 构建与测试

1. 确保同级目录 `../plaincraft-worldgen-api` 已构建 `api/build/contract/roadweaver-api-contract-named.jar` 与 `api-fabric/build/contract/roadweaver-api-fabric-devmod.jar`。
2. 确保 `build.gradle` 中指向的 `twilightteleport-*.jar` 与 Loom 缓存 `minecraft-merged-*.jar` 存在，执行：

```powershell
.\gradlew.bat build check --offline --console=plain
```

> `check` 任务会自动执行 `selfTest`（`NetworkTeleportOriginSelfTest`）。

---

## 许可证

遵循 `src/main/resources/fabric.mod.json` 声明：**`未声明`**。
---

## 🧩 云游四海生态

本项目属于 **[云游四海（PlainCraft）](https://github.com/My-World-Traveling-the-World)** Minecraft 1.21.1 Fabric 开源模组生态：

- 🌏 **[云游四海组织主页](https://github.com/My-World-Traveling-the-World)** — 全生态 44 个公开模组/组件索引与世界生成架构总览
- 🔌 **[PlainCraft-Worldgen-API](https://github.com/My-World-Traveling-the-World/PlainCraft-Worldgen-API)** — 公共世界生成与负载协同前置契约（`roadweaver_api`）
- 🌊 **[Streams-Reflowing](https://github.com/My-World-Traveling-the-World/Streams-Reflowing)** → 🏯 **[PlainCraft-Great-Wall](https://github.com/My-World-Traveling-the-World/PlainCraft-Great-Wall)** → 🛤️ **[Roadweaver-Remastered](https://github.com/My-World-Traveling-the-World/Roadweaver-Remastered)** — 主世界严格串行生成核心三部曲
