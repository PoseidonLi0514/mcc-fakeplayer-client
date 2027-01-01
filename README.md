# MCC FakePlayer Client (Fabric 26.3)

一个面向 **Minecraft Java 26.3 (Fabric)** 的纯客户端类假人模组，底层通过调用本地无头客户端 **MCC 2.0 (`Mcc.Cli.exe` / `Mcc.Cli`)** 来生成和控制离线假人，作为服务端 Carpet 假人模组的客户端平替。

## 特性
- **纯客户端模组**：服务端无需安装 Carpet 或 GCA，也不需要“读取”本模组。
- **默认离线账户**：固定使用 `--auth offline` 启动，无正版校验（需服务端 `online-mode=false`）。
- **可视化配置界面**（`/cbot config`）：配置 MCC 2.0 可执行文件路径（支持 `Mcc.Cli.exe`、`Mcc.Cli`、`dotnet xxx.dll`）、一键检测路径、默认是否进服 TP 过来、批量 `/tpahere` 间隔、自动同意 TPA、断线自动重连。
- **假人管理界面**（默认快捷键 `O` 或 `/cbot`）：支持「召唤(原地/路标)」「召唤并TP」「全部TP过来」「TP / 看我 / 背包 / 停止 / 杀」。
- **GCA 样式 9×6 背包编辑器**（`/cbot inv <名>`）：参考 `Gu-ZT/gugle-carpet-addition` 布局，实时同步 46 槽物品、耐久、光标、快捷栏 1-9 切换，以及攻击/使用控制按钮；支持左键拿放、右键半拿/放 1、`Shift+左键` 快移、`Q` 丢弃（`Ctrl+Q` 整组）、`1-9` 交换快捷栏。
- **安全约束**：MCC 控制端口仅监听 `127.0.0.1` 并启用随机 Token；`AutoTpAccept` 默认只同意你本人发出的 `/tpahere`。

## 安装与使用
1. 客户端安装 Minecraft `26.3`、Fabric Loader（`>= 0.19.5`）、Fabric API 和本模组 JAR（`mcc-fakeplayer-client-*.jar`）。
2. 从配套 MCC 仓库（含 `BotControlServer`）的 GitHub Actions 下载 `mcc-win-x64`，解压得到 `Mcc.Cli.exe`。
3. 进游戏按 `O` 或执行 `/cbot config`，填入 `Mcc.Cli.exe` 路径 → 点「检测路径」→「保存配置」。
4. 进入 `online-mode=false` 的服务器（若使用 `/tpahere`，服务端需安装 Essential Commands）。

## 指令一览（`/cbot`）
| 指令 | 说明 |
| --- | --- |
| `/cbot` / `/cbot gui` | 打开假人管理界面 |
| `/cbot config` | 打开 MCC 路径与默认配置界面 |
| `/cbot spawn <名>` | 召唤假人（默认跟随配置，路标模式保持出生点不动） |
| `/cbot spawn <名> here`（或 `tp`） | 召唤假人，进服后自动发 `/tpahere <名>` 并秒同意 |
| `/cbot spawn <名> stay` | 强制留在出生点 |
| `/cbot tpahere <名\|all>` | 单个或批量错峰发送 `/tpahere` |
| `/cbot look <名> here` / `at <x> <y> <z>` / `<yaw> <pitch>` | 设置假人朝向 |
| `/cbot attack <名> once\|continuous\|interval <ticks>\|stop` | 控制攻击 |
| `/cbot use <名> once\|continuous\|interval <ticks>\|stop` | 控制右键使用 |
| `/cbot inv <名>` | 打开 GCA 样式背包编辑器 |
| `/cbot stop <名\|all>` | 停止所有动作 |
| `/cbot kill <名\|all>` | 断开并关闭假人进程 |
| `/cbot list` | 查看在线假人及坐标 |
| `/cbot cmd <名> <指令>` | 向假人 MCC 发送原始指令 |

## 构建
需要 **JDK 25**：
```bash
./gradlew build
```
构建产物位于 `build/libs/mcc-fakeplayer-client-*.jar`。

## 排查日志
每个假人的配置与运行日志位于 `.minecraft/mcc-bots/<假人名>/mcc-process.log`。
