# 车万女仆：滴滴代驾 | Touhou Little Maid: Maid Driver

给《车万女仆》加一个「代驾」工作：**骑上魔理沙的扫帚，设置目的地后由女仆接管导航送玩家到目的地。**

![maid_driver](image/MaidDriver.png)

支持两个平台，功能一致：

| 平台 | 版本 | Java | 下载 |
|------|------|------|------|
| Forge | Minecraft **1.20.1** / Forge **47.x** | 17 | `MaidDriver-forge-<版本>.jar` |
| NeoForge | Minecraft **1.21.1** / NeoForge **21.1.x** | 21 | `MaidDriver-neoforge-<版本>.jar` |

- 需要：**车万女仆 (Touhou Little Maid) 1.5.3+**（NeoForge 1.21.1 版请用 1.5.4+）
- 以下全是**可选联动**，不装也能正常运行：
  Xaero 世界地图 / 小地图、旅行地图 JourneyMap、Diorama、探险者指南针、自然罗盘

## 功能

- 玩家和女仆都坐上同一架扫帚后，女仆自动接管飞行（自动驾驶，按键在导航期间无效）。
- 前方畅通时直飞，遇到障碍或流动岩浆时尝试短距离绕行。卡住时会尝试脱困；多次失败或区块长时间未加载时，会把控制权交还玩家。
- 导航中按 **Shift** 停止导航；随时可以改目的地。

## 设置目的地

| 方式 | 操作 |
|------|------|
| 命令 | `/maiddriver set <x> <y> <z> [名称]` |
| 原版地图 / 藏宝图 | 手持地图按 **Shift + 右键**，自动取图上最近的标记（藏宝图 X、探险家地图目标、或自己插的旗帜） |
| 末影之眼 | 直接扔出末影之眼，女仆会自己寻找方向，但有可能跑过头，兼容末影之眼的衍生物品，例如Eye of Dragons |
| 地图mod | 打开地图，**右键地图任意位置**（或右键路径点）→「设为代驾目的地」 |
| 探险者指南针 / 自然罗盘 | 搜索出结果后，点界面里的「**导航去此处**」 |

## 命令

| 命令 | 说明 | 权限 |
|------|------|------|
| `/maiddriver set <x> <y> <z> [名称]` | 设目的地 | 0 |
| `/maiddriver here` | 目的地设为你的位置 | 0 |
| `/maiddriver clear` | 取消当前代驾 | 0 |
| `/maiddriver list` | 诊断：列出附近代驾女仆的状态 | 0 |
| `/maiddriver structure <结构>` | 用原版 `/locate` 定位结构后导航 | 2 |
| `/maiddriver biome <群系>` | 定位群系后导航 | 2 |
| `/maiddriver poi <兴趣点>` | 定位兴趣点后导航 | 2 |

## 安装

1. 选一个平台：
   - **Forge**：Minecraft 1.20.1 + Forge 47.x，用 `MaidDriver-forge-<版本>.jar`；
   - **NeoForge**：Minecraft 1.21.1 + NeoForge 21.1.x，用 `MaidDriver-neoforge-<版本>.jar`。
2. 把 **车万女仆** 和对应平台的 jar 放进 `mods/`（两个平台的 jar 不要同时装）；
3. 想用地图/指南针联动的话，再装对应平台版本的这些模组即可。

## 许可证

本项目使用 [MIT License](LICENSE)。