# 系统集成总览

`plaincraft_twilight_teleport_intent_filter` 在 `TwilightTeleport`、`RoadWeaver API`、`Chunky AutoGen`、`VSS`、`Voxy`、`Sodium`、`Xaero World Map` 与 `Immersive Gateways` 之间承担传送准入调度与客户端渲染保护枢纽职责。

## 传送拦截、预热与流式恢复时序

```mermaid
sequenceDiagram
    participant Src as 传送来源 (/tp / Xaero / Gateway)
    participant Mixin as PendingTeleportManagerMixin
    participant Pre as TeleportDestinationPrewarmer
    participant RW as roadweaver_api & Chunky
    participant TT as TwilightTeleport + PlayerGuard
    participant Client as 客户端 Gate (VSS / Voxy / Sodium)

    Src->>Mixin: interceptExternalTeleport(...)
    alt 低层位置纠偏 或 非白名单来源
        Mixin-->>Src: 返回 false (跳过动画，立即传送)
    else Immersive Gateways (已由 GatewayPrewarmManager 预热)
        Mixin->>TT: 放行原生动画 + 施加抗性/生命恢复 255
    else /tp / Xaero / WorldPortal
        Mixin->>Pre: deferNativeCinematic(...)
        Pre->>RW: 报告 TELEPORT busy=true；等待 Chunky inFlight<=2
        Pre->>Client: S2C TeleportPrewarmStatePayload(preparing=true)
        Client->>Client: VssLodHoldGate.hold() + Voxy 线程=0
        Pre-->>TT: 7x7>=40/49 且 核心3x3=9/9 -> 启动原生动画 + Guard
        Client->>Client: 真实区块>=49 & 核心9/9 & Sodium 空闲 2s
        Client->>Client: 释放 VSS Hold + Voxy 2->原线程恢复
        TT-->>TT: clear() 后保持 2s 移除抗性/生命恢复 255
    end
```

---

## 各模组对接说明

| 对接对象 | 通信方式 | 核心作用 |
| --- | --- | --- |
| **`TwilightTeleport`** | Mixin + 反射桥 `TwilightTeleportNativeBridge` | 拦截 `PendingTeleportManager.interceptExternalTeleport`，控制原生动画启动时机，并通过 `PendingTeleportManagerGuardMixin` 在动画起止点挂接玩家保护。因上游以 intermediary 编译而本工程使用 Mojang 映射，跨命名调用走反射桥。 |
| **`roadweaver_api`** | 编译期契约 + `RoadLoadSignals` | 注册 `ownerId="twilight-teleport"`（`LoadKind.TELEPORT`），当 `TeleportDestinationPrewarmer.active() || TeleportStreamingPriorityGate.active()` 时通知 C2ME QoS / RoadWeaver 切换传送优先档。 |
| **`plaincraft-chunky-autogen`** | 双向协同 | AutoGen 的 `ChunkyRuntimeSafety` 反射 `TeleportDestinationPrewarmer.active()` 暂停普通 Chunky 准入；本模组反射 `ChunkyStallWatchdog.currentInFlight()` 待在途降到 `<= 2` 后才投放目的地 Ticket。 |
| **`VSS` (`dev.xantha.vss`)** | 反射桥 `VssLodHoldBridge` | 调用 `LodHoldGate.hold/release("plaincraft_twilight_prewarm")` 与 `VSSClientNetworking.getColumnsReceived()` / `isClientLodSessionActive()` 协调恢复窗口。 |
| **`Voxy` & `Sodium`** | 反射调池 & `SodiumBuildActivityProbe` | 预热及落地阶段暂时挂起 Voxy 服务线程（`0`），监测 Sodium `active/waiting` 队列空闲后再分级恢复（`2` 线程过渡）。 |
| **`Xaero World Map`** | `XaeroMapTeleporterMixin` + C2S Payload | 捕获地图传送意图，并在预热完成后按 `MOTION_BLOCKING_NO_LEAVES` 重算安全落地 Y 坐标。 |
| **`plaincraft_teleport_player_guard`** | 已合入（`breaks` 声明） | 原独立玩家保护模组已并入 `local.plaincraft.teleportguard` 包，禁止同时安装旧包。 |
