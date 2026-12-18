## 变更说明

请简述本次 PR 的改动目的与传送兼容逻辑变更。

## 影响范围

- [ ] 传送来源白名单与抑制策略（`NetworkTeleportOrigin` / `TeleportSuppressionPolicy`）
- [ ] 动画前目的地预热与客户端流式优先（`TeleportDestinationPrewarmer` / `TeleportStreamingPriorityGate`）
- [ ] 动画期玩家保护（`TeleportPlayerGuard`）
- [ ] RoadWeaver API 信号暴露 / Mixin
- [ ] 文档 / 自测 / 构建脚本

## 自检清单

- [ ] 已运行 `.\gradlew.bat check --offline`（包含 `selfTest`）通过
- [ ] 若改动 Mixin 注入目标，已在客户端核对 `verifyMixinTargets()` 无缺失警告
- [ ] 未提交任何 `build/` 或个人本地路径
