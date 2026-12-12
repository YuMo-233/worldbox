# 无人调试通用方法（跨模块） · 小游戏mod

> 模块范围：不属于单一业务的全局调试方法 —— 环境准备、AI 操作游戏的通道、观察闭环、卡住判定、通用坑、黑名单。
> 基线：Minecraft 1.21.1 / NeoForge 21.1.268 / Java 21 ｜ 采样日期 2026-12-04。
> 各业务模块专属入口与锚点见对应 `*_debug.md`；验收命令见项目根 `GATES.md`（两边不重复）。

---

## 1. 定位策略（决定自动化怎么写）

| 事实 | 后果 |
|---|---|
| Minecraft 没有 Navigation / deep link / 路由字符串 | 跳屏只能点 UI 或发指令；少数流程可用模组自己的 `/worldbox ...`、`/scaffold ...` 指令直达 |
| 游戏界面没有 DOM / testTag | 锚点只有两种：**控件的可见文本**（Button/EditBox 的 `text`）和**世界内的坐标**（`/api/state` 的 `player.x/y/z`） |
| 坐标是 **GUI 缩放后的屏幕坐标**（左上角原点） | 点击前先 `GET /api/screen/state` 读 `width/height/scale`，再按控件 `x + w/2, y + h/2` 算；窗口尺寸或 GUI 缩放一变，旧坐标全部作废 |
| 玩家在世界里时没有「控件树」 | 与世界交互靠按键（E 背包、T 聊天、Q 丢弃）和准星指向；`/api/screen/ui` 返回 `screen: null` 表示当前无界面 |
| 模组客户端默认会暂停单机游戏（失焦暂停，`pauseOnLostFocus`） | 截图与输入注入不受影响，但**失焦会暂停 tick**：要跑模拟/等时间推进的测试必须让窗口保持前台或改设置 |

### 1.1 操作通道（aiscaffold，ADB 风格）

来源：`D:\app\mc-ai-scaffold` 的客户端控制层（工单 `specs/aiscaffold-client-v1.md`）。
**状态：已合入（2026-12-04，aiscaffold v1 客户端控制层 + `mcadb` 命令行，均实测过）。**
（mc-ai-scaffold 自己那份 `docs/debug_md/aiscaffold_debug.md` 讲「怎么测它自己」，本节讲「用它测别人」。）

端口默认 `25599`，只绑 `127.0.0.1`；多实例按玩家登录名区分（`mcadb -s <玩家名>`）。

| adb 命令 | scaffold 端点 | 说明 |
|---|---|---|
| `adb shell screencap -p` | `GET /api/screen/shot` | 返回整帧 PNG（含 HUD / 界面） |
| `adb shell uiautomator dump` | `GET /api/screen/ui` | 当前界面控件树 JSON（type/text/x/y/w/h/active） |
| `adb shell wm size` | `GET /api/screen/state` | 屏幕尺寸 / GUI 缩放 / 当前界面名 / 鼠标位置 |
| `adb shell input tap x y` | `POST /api/input/tap` | `{"x":100,"y":200}` |
| `adb shell input swipe` | `POST /api/input/swipe` | `{"x1","y1","x2","y2","durationMs"}` |
| `adb shell input keyevent` | `POST /api/input/key` | `{"key":"KEYCODE_E"}` 或 `{"key":"E"}` |
| `adb shell input text` | `POST /api/input/text` | `{"text":"..."}` |
| `adb shell am start` | `POST /api/game/enter` | `{"world":"存档名"}` 进已有单人存档 |
| — | `POST /api/game/create` | `{"name","seed","gamemode","worldType"}` 新建并进入 |
| — | `POST /api/game/leave` | 退回标题界面 |
| `adb shell dumpsys` | `GET /api/state` | screen / player / world / heldItem |

### 1.2 接管层（AI 操作 vs 人工操作）

aiscaffold 带一个「AI 接管」机制，调试时会遇到：

- AI 一开始发输入（tap / key / text / 进世界），控制权就切到 **AI 态**：屏幕顶部出现一条「AI 操作中 · 点击接管」的胶囊按钮，人类鼠标/键盘点击被拦截，不会打断 AI。
- **人在的现实里**要让出控制权，只有点那条按钮；接管后 AI 的输入会被拒绝（`human_control`），AI 要显式 `POST /api/control {"state":"ai"}` 才能继续，不会自动抢回去。
- 接管按钮不在 `/api/screen/ui` 的控件树里，AI 合成点击也点不到它。**但它会不会进截图，取决于当时有没有界面**：2026-12-04 实测，设置这类有界面时的 `/api/screen/shot` 里**能看到**顶部那条胶囊，世界内（无界面）的截图里没有。机制未查清，所以别假设「AI 一定看不见它」——给 AI 看截图前先自己看一眼。
- 失焦不会暂停游戏（`pauseOnLostFocus` 被强制关掉），所以窗口被覆盖/在后台时 AI 仍能跑；但真实暂停（玩家自己按 Esc）仍会停 tick。
- 调试时如果发现「点了没反应」，先 `GET /api/control` 看 `state`：`human` 说明有人点过接管，AI 下次输入会自动切回。

### 1.3 锚点取法
- 先 `GET /api/screen/ui`，按 `type` + `text` **精确匹配**目标控件，取 `x,y,w,h` 的中心点点。
- 不要目测截图估坐标；截图只用来判断「画面对不对」。
- 界面里同一文本可能出现多次（如「完成」「返回」），要结合 `type` 与相邻控件区分；分不清就换路。
- 世界内（`screen: null`）没有锚点树，改用 `/api/state` 的玩家坐标与朝向，或先用 T 打开聊天输入 `/worldbox ...` 指令。

---

## 2. 环境准备（所有模块共用）

### 2.1 最小可跑集

1. JDK 21 已固定在 `gradle.properties` 的 `org.gradle.java.home`，**别改**。
2. 启动开发客户端：项目根 `./gradlew runClient --console=plain`。
   - 首次启动要下载 Minecraft 工件与资源，慢是正常的，不是卡死。
   - 客户端窗口起来后停在标题界面。
3. 游戏目录 = 项目根的 `run/`：
   - `run/config/` 模组配置（`worldbox-common.toml`、`yumoai-*` 等）
   - `run/logs/latest.log` 运行日志；`run/logs/llama-server.log` 是本机推理引擎日志
   - `run/saves/` 单人存档
   - `run/crash-reports/` 崩溃报告
4. 语言：默认跟随客户端设置；中文界面在 `run/options.txt` 的 `lang:zh_cn`。**中文文本用于锚点匹配，英文界面下同位置文本不同，先读 `/api/state` 或 dump 再动手。**
5. `run/logs/latest.log` 是 **GBK**：`ci/visual/scenario/**` 等脚本按 UTF-8 中文 pattern grep 会全空，表现为假红（如 `00-view-info 读不到`）。
   跑这类脚本前先 `tail -n 0 -f run/logs/latest.log | iconv -f GBK -t UTF-8 -c >> build/latest-utf8.log`，并把 `VB_RUN_LOG` 指到该镜像（脚本不改）。
   Windows 商店版 `python3` 是占位 stub（`python3 -c` 返回码 49、无输出），脚本调 python3 时要在 PATH 前面放一个真 python 的包装。

### 2.2 测试存档约定（调试数据）
- 调试用世界一律以 `_debug_` 开头命名，如 `_debug_sandbox`、`_debug_city`；方便识别，清理时不会误删真人存档。
- 调试产生的截图放 `docs/debug_shots/`（**已 gitignore，不入库**）。
- 判定临时产物的标准：**能否从源码或命令重现**。能重现的一律不入库（截图、日志、崩溃报告、生成数据）。

---

## 3. 观察-操作-再观察闭环（不可跳步）

```
GET /api/screen/shot → 看画面
GET /api/screen/ui   → 找目标控件 text + bounds
POST /api/input/tap  → 点 bounds 中心
GET /api/screen/ui   → 断言：预期文本出现 / 旧屏唯一锚点消失
成功才进下一步；失败先看 run/logs/latest.log
```

硬规则：
1. **每次操作后必须重新 dump/截图**，不许连点。
2. 点击目标用 dump 的坐标，不要目测截图。
3. 页面真变了 = 旧屏唯一锚点消失 **且** 新屏唯一锚点出现。
4. 打字用 `POST /api/input/text`；输入框需先点中（`focused: true`），打完按 `KEYCODE_ENTER` 提交。
5. 等世界加载/等 tick 时轮询 `/api/state`（`player != null` 且 `world != null`），不要盲等固定秒数。

---

## 4. 卡住判定（命中任一 → 暂停报告，不要硬试）

1. 连续 2 次 `/api/screen/ui` 完全一致（排除时间类文本），且点击无效果。
2. `run/logs/latest.log` 出现 `FATAL` / `Exception` / `crash`；或 `run/crash-reports/` 新增文件。
3. `/api/state` 里 `player` 一直为 null 但画面显示已进世界 → 状态没同步，停。
4. 游戏窗口被最小化/失焦 → 单机暂停，tick 不动；先恢复窗口再判定失败。
5. 端口 `25599` 被占用 / 返回 `busy` 连续 3 次 → 停，先确认是不是另一个游戏实例。
6. 模组加载报 `java.lang.module.ResolutionException` 或 `NoClassDefFoundError` → 停，按 yumoai 的 jarJar 撞名坑处理（见项目记忆），不许靠删依赖绕过。

---

## 5. 黑名单动作（绝对不要做）

- 不要 `taskkill` 任何 `java.exe` / `javaw.exe` —— 会连 Gradle daemon 和其他游戏实例一起杀掉；关游戏用 `/api/game/leave` 或正常关窗。
- 不要改 `gradle.properties` 的 `org.gradle.java.home`，不要动 `maven.neoforged.net` 重定向块。
- 不要删除 `run/saves/` 里不以 `_debug_` 开头的存档（那是主人的真实存档）。
- 不要在没有备份的情况下改 `run/options.txt`（键位、语言、GUI 缩放都会影响后续调试坐标）。
- 不要在专用服务器上调用任何 `client.*` 功能（只在客户端存在）。
- 不要点开世界后直接强退来「省时间」——会丢存档写入，退出走正常流程。

---

## 6. 什么时候写测试、什么时候手动

| 现象 | 优先手段 |
|---|---|
| 纯数据计算（模拟核心、人口/经济规则） | 纯 Java JUnit（不许 import net.minecraft） |
| 维度/方块/实体注册是否正确 | `runGameTestServer` + GameTest |
| 世界能否长时间自跑 | `runServer` 快进 tick + dump JSON（M2 之后有脚本） |
| 单个界面流程（标题→存档→世界、背包、聊天） | aiscaffold 无人调试（§3） |
| 视觉/手感/氛围 | 人工判断，**不许假装验过** |

### 6.1 GameTest 探针别走出结构所在的区块

GameTest **只给结构所在的那一个区块挂 tick 票**。实体一旦往 +X 走出该区块：

- 位移、朝向、`walkAnimation`、`deathTime` **同时冻住**，而 `isRemoved()` 仍为 `false`，表现像「走两步就定住」。
- 识别特征：`moved` 停在 0.3（`MAX_STEP_PER_TICK`）的整数倍、`yaw` 停在 12°（`MAX_TURN_PER_TICK`）的整数倍、
  `walkAnimation.speed()` 在两个不同 tick 读到同一个值、死亡用例 40 tick 后仍 `removed = false`。
- 它是**脚手架几何问题，不是行为代码的 bug**，别去改产品逻辑。

写法：`spawn()` 里用 `Math.floorMod(base.getX(), 16)` 算区块内余量，余量够（`localX + 最大走位 <= 15`）就留在结构原位，
不够才把起点挪到 `区块起点 + 1`。结构原点之间只隔 6 格，所以同一批用例里有的要挪、有的不挪，别写死一个偏移。

判据：同一份代码下「跨了就红、没跨就绿」——把每次红绿的 `spawn x` 对 16 的倍数一列就能对上。
读数与记录见 `docs/reports/item204-combined-merge.md` §4.2。

---

## 7. 环境基线

| 项 | 值 |
|---|---|
| 开发客户端 | `./gradlew runClient --console=plain`（JDK 21） |
| 游戏目录 | `run/`（config / logs / saves / crash-reports） |
| 模组版本 | worldbox 1.0.0（modId `worldbox`），依赖 yumoai 1.1.6（`build.gradle:198` 的 `implementation "com.yumo233:yumoai:1.1.6"`；CI ref 见 `build.yml` 的 `YUMOAI_REF`） |
| 采样日期 | 2026-12-04（M1 施工中；aiscaffold 未合入，§1.1 表未实测） |

> ⚠️ 版本漂移：本文件里凡是「工单/规格」来的事实（aiscaffold 端点、`/worldbox` 子命令）在对应功能合入后必须实测复核；锚点文本以实际 dump 为准。
