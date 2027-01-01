# MCC FakePlayer Client (Fabric 26.3)

一个面向 **Minecraft Java 26.3 (Fabric)** 的纯客户端类假人模组，底层对接超精简的单进程多假人无头守护服务端 **[`Mcc.BotServer`](https://github.com/PoseidonLi0514/mcc-bot-server)**（仅 ~16 MB，单进程共享所有假人），作为服务端 Carpet + GCA 假人模组的客户端平替。

## 特性
- **纯客户端模组**：服务端无需安装 Carpet 或 GCA。
- **超精简单进程多假人服务端**：所有假人运行在同一个 `Mcc.BotServer.exe` 进程内，共享协议数据，秒级启动、多开路标内存极低。
- **Carpet 对齐的 `use` / `attack`**：严格遵循 `gnembon/fabric-carpet` 的 `EntityPlayerActionPack`（20 TPS 顺序执行、精确实体 AABB 射线、`attack continuous` 仅挖方块、`attack interval` 打怪、`use continuous` 副手自动吃食物且不阻断满饱食攻击）。
- **路标模式与分离式 TPA 权限**：默认不自动 TP（`/cbot <名> spawn stay|waypoint`），假人原地挂机驻留、死亡自动重生；默认 `/tpa` 允许**所有人**自动同意（公共路标），`/tpahere` 仅允许**本人 + 白名单好友**（防止陌生人拉走假人），且在 `/cbot config` 中保存后实时热生效到全部在线假人。
- **精准视角瞄准 (`look`)**：支持看向你鼠标准星所指的**方块或实体**（最高 64 格）、看向最近实体/盔甲架（自动对准实体碰撞箱中心）、复制你的视角、指定坐标/角度或 Carpet 六方向。
- **一键下线 / 一键上线（假人名单持久化）**：按服务器自动保存假人名单（`.minecraft/config/mccfakeplayer-bots.json`）及其 `attack`/`use`/`sneak` 运行状态；点击「一键下线」（或 `/cbot all offline`）会保存名单、断开全部假人并停止 `Mcc.BotServer.exe`（解除文件占用，便于更新替换），后续点击「一键上线」（或 `/cbot all online`）即按**原地路标模式**错峰恢复登录并自动还原动作状态。
- **GCA 对齐的背包与 `/enderchest` 末影箱编辑**：
  - 继承原版 `AbstractContainerScreen`，完整支持原版左/右键、拖拽平分/单放、双击归集、Shift+双击批量转移、`Q`/`Ctrl+Q` 丢弃、`1-9` 与 `F` 副手交换、框外点击丢光标。
  - 参考 `Gu-ZT/gugle-carpet-addition` 布局：支持**直接右键假人开背包、Shift+右键假人开末影箱**（也支持 `/cbot <名> inv`、`/cbot <名> ec` 与管理界面按钮）。
  - 背包编辑器（9×6）：完整 46 槽 + 附魔/Lore/耐久 + 光标 + 快捷栏 1-9 切换 + 攻击/使用按钮。
  - 末影箱编辑器（`/enderchest`）：自动让假人执行 `/enderchest` 打开服务端末影箱容器，上方 9×6 对齐 GCA `PlayerEnderChestContainer`（含潜行、停动作、切背包、退出下线按钮 + 27 格末影箱），下方直接显示假人 36 格背包以便自由互移物品，关闭界面自动关闭服务端窗口。

## 安装与使用
1. 客户端安装 Minecraft `26.3`、Fabric Loader（`>= 0.19.5`）、Fabric API 和本模组 JAR（`mcc-fakeplayer-client-*.jar`）。
2. 从配套精简服务端仓库 `mcc-bot-server` 获取 `Mcc.BotServer.exe`（或 `.dll`）。
3. 进游戏按 `O` 或执行 `/cbot config`，填入 `Mcc.BotServer.exe` 路径 → 点「检测路径」→「保存配置」。
4. 进入 `online-mode=false` 的服务器（若使用 `/tpahere` 或 `/enderchest`，服务端需提供相应指令如 Essential Commands）。

## 指令一览（`/cbot <名> <操作>`，支持 `<名>` Tab 补全）
| 指令 | 说明 |
| --- | --- |
| `/cbot` / `/cbot gui` | 打开假人管理界面 |
| `/cbot config` | 打开 `Mcc.BotServer` 路径、末影箱指令与默认配置界面 |
| `/cbot list` | 查看在线假人、坐标及最近攻击/使用状态 |
| `/cbot all offline` | 保存当前在线假人及动作状态，全部下线并停止 `Mcc.BotServer` |
| `/cbot all online`（或 `restore`） | 按原地路标模式错峰恢复当前服务器已保存的全部假人及其动作状态 |
| `/cbot all save` | 仅保存当前在线假人名单（不下线） |
| `/cbot all tpahere` / `stop` / `kill` | 批量操作全部在线假人（`kill` 同时停止守护进程但不清空已保存名单） |
| `/cbot saved [list\|add\|remove\|clear\|importlog]` | 查看/管理当前服务器的已保存假人名单（或从 `bot-server.log` 导入） |
| `/cbot <名> spawn [here\|tp\|stay\|waypoint]` | 召唤假人（`stay`/`waypoint` 为路标模式，`here`/`tp` 进服自动 `/tpahere`） |
| `/cbot <名> tpahere` | 向该假人发送 `/tpahere` |
| `/cbot <名> look target\|crosshair\|aim` | 看向你鼠标准星指着的方块或实体（最远 64 格） |
| `/cbot <名> look stand` / `entity [类型]` | 自动瞄准附近盔甲架 / 指定实体中心 |
| `/cbot <名> look north\|south\|east\|west\|up\|down` | 朝向 Carpet 六方向 |
| `/cbot <名> look copy`（或 `me`） | 复制你的当前 `yaw`/`pitch` |
| `/cbot <名> look here` / `at <x> <y> <z>` / `<yaw> <pitch>` | 看向你/指定坐标/指定角度 |
| `/cbot <名> attack [once\|continuous\|interval <ticks>\|stop]` | 控制攻击（对齐 Carpet） |
| `/cbot <名> use [once\|continuous\|interval <ticks>\|stop]` | 控制右键使用（对齐 Carpet） |
| `/cbot <名> sneak [on\|off]` / `unsneak` | 控制潜行状态 |
| `/cbot <名> inv` | 打开 GCA 样式背包编辑器（或直接右键假人） |
| `/cbot <名> ec` / `enderchest` | 执行 `/enderchest` 并打开 GCA 样式末影箱编辑器（或 Shift+右键假人） |
| `/cbot <名> stop` | 停止该假人的所有动作（攻击/使用/潜行） |
| `/cbot <名> kill` | 断开并下线该假人 |
| `/cbot <名> cmd <指令>` | 向假人发送聊天或服务端指令 |

## 构建
需要 **JDK 25**：
```bash
./gradlew build
```
构建产物位于 `build/libs/mcc-fakeplayer-client-*.jar`。

## 排查日志
单进程多假人守护服务端运行日志位于 `.minecraft/mcc-bots/bot-server.log`。
