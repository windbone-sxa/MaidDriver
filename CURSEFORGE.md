# CurseForge 提交文案（Maid Driver）

> 用途：把下面三段分别填进 CurseForge 项目后台的 **Project Name / Summary / Description**。
> 审核意见的核心是「Description 里必须有实打实的项目信息」，不能靠 Summary 承载内容——
> 因为两者在 CurseForge 上永远不会同时显示（列表页只显示 Summary，项目页只显示 Description）。

---

## 1. Project Name

```
Maid Driver
```

（可选，若想带副标题：`Maid Driver - Touhou Little Maid Chauffeur`。项目名修改后旧链接会跳转，非必要不用改。）

---

## 2. Summary（≤200 字符，一句话，只出现在列表/搜索）

```
Adds a Chauffeur job to Touhou Little Maid: put a maid on the back of Marisa's broom, pick a destination on your map or with a command, and she flies you there automatically.
```

字符数：174（含空格，CurseForge 上限 200）。备用短版（130 字符）：

```
A new Touhou Little Maid job: your maid rides the broom, takes the controls, and flies you to any destination you mark on the map.
```

---

## 3. Description（直接整段粘贴到 Description 编辑器）

```markdown
# Maid Driver

**Maid Driver** adds one new job to [Touhou Little Maid](https://www.curseforge.com/minecraft/mc-mods/touhou-little-maid): the **Chauffeur**.

Put a maid on the back of Marisa's broom, mark a destination on your map, and she takes over the controls — flying you across the world while you sit back and enjoy the ride.

No new blocks, no new items, no new GUI to learn. If you already fly brooms in Touhou Little Maid, you already know how to use this mod.

---

## Features

- **Automatic flight.** Once you and a maid are both seated on the same broom, the maid takes over navigation and flies you to the destination. Your movement keys are ignored while she is piloting, so you cannot fight her for control.
- **Safe landing handling.** If there is no safe landing spot near the destination, she flies to the airspace above it first, then hands control back to you.
- **Cancel anytime.** Press **Shift** while piloting to stop navigation and take the broom back immediately.
- **Change destination mid-flight.** Set a new destination at any time — she simply turns around and heads for the new target.
- **Works without any map mod.** Map and compass integration is optional; the built-in command works on a bare install.

---

## Setting a destination

Any one of these is enough — you do not need all of them installed:

- **Xaero's World Map / Xaero's Minimap** — open the map, **right-click anywhere** (or right-click a waypoint) → *Set as Chauffeur destination*.
- **JourneyMap** — open the world map, **right-click anywhere** (or right-click a waypoint) → *Set as Chauffeur destination*.
- **Diorama** — open the world map, **right-click anywhere** (or right-click a waypoint) → *Set as Chauffeur destination*.
- **Explorer's Compass / Nature's Compass** — run a search, then click **Navigate here** in the result screen.
- **Command** — `/maiddriver set <x> <y> <z> [name]`.

---

## Commands

All commands require permission level 2 (enable cheats in singleplayer).

- `/maiddriver set <x> <y> <z> [name]` — set the destination. `/maiddriver dest` is an alias.
- `/maiddriver here` — set the destination to your current position.
- `/maiddriver clear` — cancel the current chauffeur trip.
- `/maiddriver list` — diagnostic: list nearby chauffeur maids and their state.

---

## Requirements

- **Minecraft 1.20.1**
- **Forge 47.x**
- **Touhou Little Maid 1.5.3 or newer** (required)

Optional integrations, each of which can be installed or skipped independently:

- Xaero's World Map / Xaero's Minimap
- JourneyMap
- Diorama
- Explorer's Compass
- Nature's Compass

---

## Installation

1. Install Minecraft 1.20.1 with Forge 47.x.
2. Drop **Touhou Little Maid** and the `maid-driver-*.jar` file from the Files tab into your `mods/` folder.
3. Optionally add any of the map or compass mods listed above for point-and-click destination setting.

---

## License and Credits

This project is licensed under the **MIT License**.

The flight core architecture is inspired by **maid_storage_manager_extension** by **hzbj** (MIT), with thanks.

---

## 中文说明

**《车万女仆：滴滴代驾》** 给[车万女仆](https://www.curseforge.com/minecraft/mc-mods/touhou-little-maid)加了一个新工作：**代驾**。

把女仆放在魔理沙扫帚的后座上，在地图上标一个目的地，她就接管方向，把你一路送过去。不新增方块、不新增物品、不新增要学的界面——会骑扫帚就会用这个模组。

**功能**

- **自动飞行**：玩家和女仆坐上同一架扫帚后，女仆自动接管导航飞向目的地；导航期间玩家的移动按键无效，不会和她抢方向。
- **安全落点**：目的地附近没有安全落点时，先飞到目的地上空，再把控制权交还给你。
- **随时取消**：导航中按 **Shift** 立刻停止，拿回扫帚控制权。
- **空中改航**：随时可以换目的地，她会直接掉头飞向新目标。
- **不装地图模组也能用**：地图与指南针联动全是可选，只用命令即可。

**设置目的地**（装任意一个即可，不必全装）

- **Xaero 世界地图 / 小地图**：打开地图，**右键任意位置**（或右键路径点）→「设为代驾目的地」
- **旅行地图 JourneyMap**：打开世界地图，**右键任意位置**（或右键路径点）→「设为代驾目的地」
- **Diorama**：打开世界地图，**右键任意位置**（或右键路径点）→「设为代驾目的地」
- **探险者指南针 / 自然罗盘**：搜索出结果后，点「**导航去此处**」
- **命令**：`/maiddriver set <x> <y> <z> [名称]`

**命令**（需要权限等级 2，单人要开作弊）

- `/maiddriver set <x> <y> <z> [名称]` — 设目的地（`dest` 为同义命令）
- `/maiddriver here` — 目的地设为当前位置
- `/maiddriver clear` — 取消当前代驾
- `/maiddriver list` — 诊断：列出附近代驾女仆的状态

**前置**

- Minecraft **1.20.1**
- Forge **47.x**
- 车万女仆 **1.5.3+**（必需）

可选联动：Xaero 世界地图 / 小地图、JourneyMap、Diorama、探险者指南针、自然罗盘。

**安装**

1. 装好 Minecraft 1.20.1 + Forge 47.x；
2. 把 **车万女仆** 和 Files 页里的 `maid-driver-*.jar` 放进 `mods/`；
3. 想用地图/指南针联动的话，再装对应模组即可。

**许可证**

MIT。飞行核心架构参考 **maid_storage_manager_extension**（作者 hzbj，MIT），在此致谢。
```

---

## 4. 提交时的注意点

1. **Description 必须能独立看懂**：审核员不会把 Summary 和 Description 拼起来读。Description 里要自己说清楚「这是什么模组、干什么用、需要什么、怎么用」。
2. **不要只放外链**：Description 里必须有正文文字。只写「详见 GitHub 文档」是这次被打回的同款问题。
3. **不要只放图片**：图片可以作为补充，但文字必须齐全。
4. **Markdown 语法**：CurseForge 的 Description 编辑器支持 Markdown。上面这份是纯 Markdown，直接粘进编辑器，切到预览确认一遍标题和列表渲染正常即可。
5. **不要用表格**：CurseForge 的 Markdown 渲染对表格支持不稳，上面已经把 README 里那两张表格改成了列表。
6. **外链**：只保留了车万女仆的 CurseForge 页面链接（这是相关依赖，审核不会拦）。GitHub 链接可以放在 License 段落附近，但不要作为唯一信息源。
7. **改完要重新提交审核**：后台把状态从 Changes Required 改回，点 Submit / Resubmit，通常几小时到一天内会有结果。
8. **Summary 和 Description 不要重复**：Summary 是钩子，Description 是说明书。两者内容重叠太多有时也会被要求改写。

---

## 5. 顺带建议（不影响本次审核）

- `README.md` 是 GitHub 用的，可以比 CurseForge 简短；两处不必逐字一致，但**功能和依赖必须一致**，否则用户会困惑。
- 如果以后加版本更新日志，CurseForge 的 **Changelog** 字段和 Description 是分开的，更新说明写 Changelog 即可，不用改 Description。