# 车万女仆：滴滴代驾 | Touhou Little Maid: Maid Driver

给《车万女仆》加一个「代驾」工作：**骑上魔理沙的扫帚，设置目的地后由女仆接管导航送玩家到目的地。**

![maid_driver](image/MaidDriver.png)

- Minecraft **1.20.1** / Forge **47.x** / Java **17**
- 需要：**车万女仆 (Touhou Little Maid) 1.5.3+**
- 以下全是**可选联动**，不装也能正常运行：
  Xaero 世界地图 / 小地图、旅行地图 JourneyMap、Diorama、探险者指南针、自然罗盘

## 功能

- 玩家和女仆都坐上同一架扫帚后，女仆自动接管飞行（自动驾驶，按键在导航期间无效）。
- 前方畅通时直飞，遇到障碍时尝试短距离绕行。前方区块长时间未加载，或多次脱困仍无法前进时，会把控制权交还玩家。
- 目的地附近没有安全落点时，优先飞到目标上方 10 格处，再把控制权交还玩家；低顶处会尝试更低的安全位置。
- 导航中按 **Shift** 停止导航；随时可以改目的地，飞机上直接改航。

## 设置目的地

| 方式 | 操作 |
|------|------|
| Xaero 世界地图 / 小地图 | 打开地图，**右键地图任意位置**（或右键路径点）→「设为代驾目的地」 |
| 旅行地图 JourneyMap | 打开世界地图，**右键地图任意位置**（或右键路径点）→「设为代驾目的地」 |
| Diorama | 打开世界地图，**右键地图任意位置**（或右键路径点）→「设为代驾目的地」 |
| 探险者指南针 / 自然罗盘 | 搜索出结果后，点界面里的「**导航去此处**」 |
| 命令 | `/maiddriver set <x> <y> <z> [名称]` |

## 命令

| 命令 | 说明 | 权限 |
|------|------|------|
| `/maiddriver set <x> <y> <z> [名称]` | 设目的地（`dest` 为同义命令） | 0 |
| `/maiddriver here` | 目的地设为你的位置 | 0 |
| `/maiddriver clear` | 取消当前代驾 | 0 |
| `/maiddriver list` | 诊断：列出附近代驾女仆的状态 | 0 |
| `/maiddriver structure <结构>` | 用原版 `/locate` 定位结构后导航 | 2 |
| `/maiddriver biome <群系>` | 定位群系后导航 | 2 |
| `/maiddriver poi <兴趣点>` | 定位兴趣点后导航 | 2 |

`structure` / `biome` / `poi` 会在当前维度执行 `/locate`，定位后提示坐标与距离，然后直接设为代驾目的地；
只要 `/locate` 能搜到，就可以发起该维度内的导航（不跨维度）。

调试时，可在游戏实例的 `config/maid_driver-common.toml` 中开启 `[debug]` 下的 `actionbar`；再开启 `particles` 可同时显示选中的探测线。两项默认关闭，仅骑手可见。

## 安装

1. 安装 Minecraft 1.20.1 + Forge 47.x；
2. 把 **车万女仆** 和本模组（Releases 里的 `maid-driver-*.jar`）放进 `mods/`；
3. 想用地图/指南针联动的话，再装对应的模组即可。

## 许可证与致谢

本项目使用 [MIT License](LICENSE)。

飞行核心架构参考 **maid_storage_manager_extension**（作者 hzbj，MIT），在此致谢。