# mod-1.1.34_plugin-1.0.10

| 项目 | 值 |
|---|---|
| 日期 | 2026-12-01 |
| Forge 模组 | **1.1.34** |
| 服务端插件 | **1.0.10**（本次未变） |

## 改了什么

**新增 `/startrail crypt rebind`：给已加密的 .startrail 补写坐标，不需要明文 PNG。**

### 遇到的问题

1.1.33 的 `crypt bound` 只能对**明文 PNG** 加密（它扫描 map/legend/mm 下的图片文件）。
但现有的 `main.startrail` 等早已加密、没有明文了 —— 没法直接加坐标。

### 新指令

`
/startrail crypt rebind <文件名> <minX> <minZ> <maxX> <maxZ>
`

例：

`
/startrail crypt rebind main -429 -231 431 1315
`

* 文件名**可省略扩展名**，自动在 `map / legend / mm` 三个目录里查找 `.startrail` / `.mmap`
* 流程：解密 → 取出图片字节与旧元数据 → 用新坐标重新加密 → **写回原文件**
* 会保留原来的 `world` / `key`
* **可反复执行**以更新坐标

### 两条指令的区别

| 指令 | 输入 | 用途 |
|---|---|---|
| `crypt bound <minX> <minZ> <maxX> <maxZ>` | 需要**明文 PNG** | 首次加密时就带上坐标 |
| `crypt rebind <文件名> <minX> <minZ> <maxX> <maxZ>` | **已加密的 .startrail** | 给旧文件补坐标 / 改坐标 |

## 要不要换 jar

**只需客户端**：`startrail-forge-1.1.34.jar` → `versions\时之旅者\mods\`，**需重启游戏**。
服务端不变。

## 成品哈希

| 文件 | 字节 | SHA256 |
|---|---|---|
| `startrail-forge-1.1.34.jar` | 184,632 | `54932220516C44B2E53D9850EC9C5A72B43E8AA9D555D20A2967FA62BFC6A412` |

## 验证情况

* ✅ gradlew compileJava 与 uild-mod.ps1 均 BUILD SUCCESSFUL。
* ✅ **用使用者真实的 `main.startrail` 跑通完整流程，17 项全 PASS**：

  | 检查项 | 结果 |
  |---|---|
  | 源文件 780,575 字节、版本 1、无坐标 | 确认 |
  | 能解密出图片 | PASS（780,529 字节）|
  | 重新加密后版本 = 2 | PASS（780,635 字节）|
  | **解出的图片字节与原图完全一致** | PASS（780,529 vs 780,529）|
  | 6 个坐标字段（minX/minZ/maxX/maxZ/world/key） | 全部正确 |
  | **二次 rebind 能更新坐标且图片不变** | PASS |

* ✅ `tools\verify-dist.ps1 -Check` 全绿。
* ⚠️ **未进游戏实测**（核心逻辑已用真实文件验证，游戏内指令解析未跑）。

## 实机确认清单

1. 换 1.1.34 并重启游戏。
2. 执行 `/startrail crypt rebind main -429 -231 431 1315`
   → 应提示「已更新坐标绑定：main.startrail」，并显示范围与文件大小变化。
3. 用编辑器「🖼 导入地图」导入那个 `main.startrail`
   → 应显示「✅ 已从文件里读出坐标绑定」，底图范围自动填好。
4. 再执行一次同样的指令 → 应能正常覆盖（可反复改）。