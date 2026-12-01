# mod-1.1.47_plugin-1.0.11

| 项目 | 值 |
|---|---|
| 日期 | 2026-12-01 |
| Forge 模组 | **1.1.47** |
| 服务端插件 | **1.0.11** |
| 加密格式 | 版本 2（向后兼容版本 1） |
| 通道名 | `startrail:main`（未改动） |

## 改了什么

**修复 `/startrail crypt` 的三个问题：命令执行不到、补全缺失。**

### 问题 1：`crypt rebind` 执行不到（报「错误的命令参数」）

服务端插件也注册了 `/startrail`。Forge 合并客户端与服务端命令树时
（`ClientCommandHandler#mergeServerCommands`），服务端的 `startrail` 节点会覆盖客户端的，
客户端注册的 `crypt bound` / `crypt rebind` 变成空壳或直接消失，命令被转发到服务端报错。

**修法**：登录后延迟约 2 秒（等 Forge 完成树重建），把完整的 `crypt` 子树重新合并回去。

### 问题 2：合并时踩的两个坑

* **`CommandNode.addChild` 只合并一层** —— 同名节点存在时只把 command 塞过去，
  **不会递归复制子节点**。结果 `rebind` 节点挂上了，但它下面的
  `file/minX/minZ/maxX/maxZ` 全丢，命令依然解析不到。
  → 自己写了递归的 `mergeNode()`。
* **合并目标写错** —— 一度写成 `mergeNode(startrail, crypt)`，
  导致 `crypt` 的子节点全跑到 `startrail` 底下。
  → 必须 `mergeNode(startrail 下的 crypt 节点, 新的 crypt)`。
* **`mergeServerCommands` 会重置执行树** —— 它内部执行
  `commands = new CommandDispatcher<>()`，把之前修好的树整个冲掉。
  → 顺序固定为：**先重建补全树 → 再修执行树**。

### 问题 3：Tab 补全里没有 `bound` / `rebind`

两个独立原因：

* **服务端不返回候选** —— Minecraft 的补全请求是发给服务端计算的，
  `/startrail` 归插件所有，服务端 `onTabComplete` 里没有 `crypt` 分支。
  → 插件 1.0.11 补上：`crypt` 返回 `delete/help/bound/rebind`，
  `crypt bound|rebind <TAB>` 返回 `images.yml` 里登记的图片名。
* **客户端本地补全树缺节点** —— 打空格自动弹出的候选来自客户端本地树
  （`ClientPacketListener#getCommands`），那里面 `crypt` 下没有 `rebind`。
  → 模组往补全树注入 **Brigadier 原生 `LiteralCommandNode`**
  （不是自造节点类，自造节点曾把整层补全搞崩）。

## 要不要换 jar

**两端都要换**：

* 客户端 `startrail-forge-1.1.47.jar` → `versions\时之旅者\mods\`（需重启游戏）
* 服务端 `StarTrail-Plugin-1.0.11.jar` → `plugins\`（需重启服务端）

## 成品哈希

| 文件 | 字节 | SHA256 |
|---|---|---|
| `startrail-forge-1.1.47.jar` | 191,913 | `CF32F0BB6E3D05E509D20AC0205098E65918E117F0493F8FE974561BD5C0FEE4` |
| `StarTrail-Plugin-1.0.11.jar` | 92,543 | `B0BA2023BAB5F0167A874CECDCC27CCB0E8A282F5F99286E2452AF5F7EC246AD` |

## 当前用法

```
/startrail crypt                                   加密全部明文图片
/startrail crypt <文件名> [delete]                  只加密指定的那一张
/startrail crypt bound  <文件名> <minX> <minZ> <maxX> <maxZ> [delete]
/startrail crypt rebind <文件名> <minX> <minZ> <maxX> <maxZ>
```

文件名为 `main` 时可省略扩展名。`bound` 作用于明文图（`.png`/`.jpg`），
`rebind` 作用于已加密文件（`.startrail`/`.mmap`）——**已加密的地图补坐标用 rebind，不需要明文 PNG**。

坐标语义与 `images.yml` 一致：`(minX, minZ)` = 左上角（西北），`(maxX, maxZ)` = 右下角（东南）。

## 验证情况

* ✅ 模组 `compileJava` / `build-mod.ps1`、插件 `build-plugin.ps1` 均 `BUILD SUCCESSFUL`
* ✅ 服务端日志确认 `Enabling StarTrail v1.0.11`，**无 ERROR**
* ✅ Brigadier 独立验证：注入 `LiteralCommandNode` 后
  `[startrail crypt ]` → `bound delete file help rebind`，
  `[startrail ]` → `crypt nav`（未破坏其它补全），`[startrail crypt r]` → `rebind`
* ✅ **游戏内实测**：补全正常显示，`crypt rebind` 执行成功（使用者确认「ok 总算好了」）
* ✅ 坐标已成功写入：`main.startrail` 780,575 → 780,619 字节，版本号 2
* ✅ `tools\verify-dist.ps1 -Check` 全绿，dist 只保留 3 个应交付文件

## 踩坑记录（供以后参考）

这个 bug 前后修了 **13 个版本（1.1.35 → 1.1.47）**，主要教训：

1. **编译通过 ≠ 结构正确**。深层嵌套的 `.then(...)` 链，括号配平只说明语法合法，
   不说明树形状对。必须用 Brigadier 实际 build 出来打印结构。
2. **改完要模拟完整链路**：只验证 `buildCryptNode()` 不够，
   还要验证合并之后、以及最终 `getCompletionSuggestions` 的结果。
3. **查清第三方 API 的副作用**：`mergeServerCommands` 会重置执行树这点，
   没查源码前一直以为是别的原因。
