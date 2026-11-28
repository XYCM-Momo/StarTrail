# mod-1.1.29_plugin-1.0.9

| 项目 | 值 |
|---|---|
| 日期 | 2026-11-29 |
| Forge 模组 | **1.1.29** |
| 服务端插件 | **1.0.9** |
| 协议版本 | v2（包 10 新增 mode = 4） |

## 改了什么

### 1. navpath 不再等同于 nav

| 指令 | 效果 |
|---|---|
| `nav` | 地面粒子路径 **+ 屏幕标点**（准星 / 贴边点） |
| `navpath` | **只要地面粒子路径，不画任何屏幕标点**（mode = 4） |
| `navpoint` | 只有屏幕标点，不算路径、不铺粒子 |
| `navclear` | 清空全部（标记点 + 导航） |

实现：`NavigationManager` 增加 `showMarkerForThisNav` 运行时开关与
`startNav(..., boolean showMarker)` 重载；`NavMarkerOverlay` 先查这个开关，
再查全局 `config.nav.showMarker`（两者是「与」的关系）。

### 2. 标记点到达判定放宽

原来只按「水平 3 格 + 垂直 3/6 格」，但**地表推断在某些地形并不可靠**
（悬空方块、洞穴顶层、室内隔层都会偏），会出现「走到眼前却不消失」。

现在增加兜底：**水平进入 1.5 格内即视为到达**，不再苛求高度差。

## 要不要换 jar

**两端都换了**（我已部署）：

* 客户端 `startrail-forge-1.1.29.jar` → **需重启游戏**
* 服务端 `StarTrail-Plugin-1.0.9.jar` → **已重启生效**（v1.0.9，无 ERROR）

## 成品哈希

| 文件 | 字节 | SHA256 |
|---|---|---|
| `startrail-forge-1.1.29.jar` | 178,315 | `C5D9F66CA2D2A528B8F299206EE5A39393A1BE167289DFCBCA6FF4A99B1F0BBE` |
| `StarTrail-Plugin-1.0.9.jar` | 91,990 | `074D9E1636644DA32D8484B6E1A0BD8A8F4D290CC636037F24F9F05B03AEF125` |

## 部署状态

* ✅ 服务端已关闭 → 替换 → 重启，日志确认 `Loading/Enabling StarTrail v1.0.9`，**无 ERROR**
* ✅ 客户端 jar 已换成 1.1.29（**需重启游戏生效**）
* ✅ `tools\verify-dist.ps1 -Check` 全绿

## 待确认

上一轮「navpoint 走过去不消失」的反馈，**很可能是测试时游戏里还跑着 1.1.27**
（到达删除是 1.1.28 才加的，而当时客户端日志停在 0:39，之后才部署 1.1.28）。

本轮除了修 navpath，也**顺手把判定放宽了**，所以无论原因为何都应生效。
请重启游戏后重新测试。