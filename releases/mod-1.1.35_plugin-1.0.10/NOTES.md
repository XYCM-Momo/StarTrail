# mod-1.1.35_plugin-1.0.10

| 项目 | 值 |
|---|---|
| 日期 | 2026-12-01 |
| Forge 模组 | **1.1.35** |
| 服务端插件 | **1.0.10**（本次未变） |

## 改了什么

**两条加密指令都改为必须指定文件名；`crypt` 也能指定单个文件。**

### 问题

1.1.34 的 `crypt bound` 会扫描 `map/legend/mm` 下**所有**图片一起加密，
没法指定某一张 —— 有多张地图时会被全部打上同一组坐标。

### 新用法

| 指令 | 作用 |
|---|---|
| `/startrail crypt` | 加密全部（保持原行为） |
| `/startrail crypt <文件名> [delete]` | **只加密指定的那一张** |
| `/startrail crypt bound <文件名> <minX> <minZ> <maxX> <maxZ> [delete]` | 加密指定图片 + 写入坐标 |
| `/startrail crypt rebind <文件名> <minX> <minZ> <maxX> <maxZ>` | 给已加密的 .startrail 补/改坐标 |

* 文件名**可省略扩展名**
  * `crypt bound` 找**明文图**（`.png` / `.jpg` / `.jpeg`）
  * `crypt rebind` 找**加密文件**（`.startrail` / `.mmap`）
* 都只在 `map / legend / mm` 三个目录里查找
* `crypt bound` **不再支持**省略文件名的旧写法

### 找不到文件时

会明确提示，并建议改用 `rebind`（如果那张图其实已经加密过了）。

### 示例

`
/startrail crypt bound main -429 -231 431 1315
/startrail crypt rebind main -429 -231 431 1315
`

## 要不要换 jar

**只需客户端**：`startrail-forge-1.1.35.jar` → `versions\时之旅者\mods\`，**需重启游戏**。
服务端不变。

## 成品哈希

| 文件 | 字节 | SHA256 |
|---|---|---|
| `startrail-forge-1.1.35.jar` | 185,710 | `79371840D880DE9FE4A63994676C5C7D0838D6F3D82EBCA2DFC05BF392C32905` |

## 验证情况

* ✅ `gradlew compileJava` 与 `build-mod.ps1` 均 `BUILD SUCCESSFUL`。
  （过程中命令树括号不平衡导致 3 次编译失败，已用脚本逐字统计括号深度定位并修正）
* ✅ **加密往返 23 项全 PASS**（旧格式兼容、图片字节一致、6 个坐标字段、小数无损、篡改/截断检测）
* ✅ **真实文件 rebind 17 项全 PASS**（用使用者实际的 `main.startrail` 跑通全流程）
* ✅ **跨端一致性 10 项全 PASS**（Java 加密 → 编辑器解密，坐标一致）
* ✅ `tools\verify-dist.ps1 -Check` 全绿。
* ⚠️ **未进游戏实测**（指令树的实际补全/解析未在游戏内验证）。

## 实机确认清单

1. 换 1.1.35 并重启游戏。
2. `/startrail crypt help` → 应看到四条指令说明。
3. 有明文 PNG 时：`/startrail crypt bound main -429 -231 431 1315`
   → 只处理 `main.png`，其他图片不动。
4. 已加密情形：`/startrail crypt rebind main -429 -231 431 1315`
   → 提示「已更新坐标绑定：main.startrail」。
5. 用编辑器导入该 `.startrail` → 应自动填好坐标范围。