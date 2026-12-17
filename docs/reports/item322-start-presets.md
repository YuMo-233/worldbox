# Item 322：开局实验预设

## 结论

「对局设置」页顶部新增一排 **开局实验预设**（`#ui-start-presets`，四个按钮），点一下即把
一整组开局参数逐条下发；原来的六张卡 + 高级设置仍是「自定义」入口，一处没动。

| id | 名字 | 地形（worldSize / worldSeed） | 部落数 | 其余规则 |
|---|---|---|---|---|
| `scene-empty` | 荒野空盘 | 1024 / 20260101 | 0 | 人口 20、不限时、4x |
| `scene-duel` | 双雄对峙 | 512 / 20260102 | 2 | 人口 20、边境 64、备战 3、7200 天、4x |
| `scene-triple` | 三足鼎立 | 1024 / 20260103 | 3 | 人口 20、边境 100、备战 5、7200 天、4x |
| `scene-chaos` | 八王混战 | 1024 / 20260104 | 8 | 人口 40、边境 64、行军 8、备战 3、3600 天、8x、上帝工具关 |

为什么「地形」是大小 + 种子：规则层（`GameRules.Field`）没有「地形类型」字段，沙盘地貌就是
这两个值算出来的噪声；种子写死 = 同一种地貌可复现，想要随机就去高级档把种子改回 0。

## 边界（按工单）

- 只动设置页 UI + 配置数据：`SetupStartPresets`（新）、`SetupButtons`（id 清单）、
  `GameSetupScreen`（点击/绘制/布局读数）、`setup.html`、`hud.css`、`HudResources.UI_VERSION`、
  中英语言文件。
- **没碰** `SandboxSim.java`、sim 逻辑、存档格式、服务端 `GameSetupService` 与网络协议：一组参数
  是「几条规则发几个包」，每条仍走高级档输入框同一条路径，房主 / 阶段 / 区间校验一条都不漏。
- 值不在客户端复制一份区间：单测直接问 `GameRules.set`，与高级档同一把尺子。

## 怎么验证

1. 单测：`./gradlew test --tests "com.yumo233.worldbox.client.ui.SetupStartPresetsTest"`
   （另需 `SetupSimpleModeTest` / `GameSetupPageTest` 一起绿：新按钮 id 不能挂 `preset-` 前缀，
   简单档不许出现括号与输入框）。
2. 云端：PR 上的 `Build & GameTest` 三档全绿（build + game-test 512 / 1024）。
3. 真机观感：面板 `max-height` 230 已经贴着底，这一排按 14px 高设计；`setup-layout start-presets`
   这行日志会打出它的框与 `inside=`，云端/本机判「有没有出屏」读它。

## 指针

- 数据唯一口径：`src/main/java/com/yumo233/worldbox/client/ui/SetupStartPresets.java`
- 页面契约：`setup.html` 的 `scene-*`（**不是** `preset-*`，后者的对等断言在 `SetupSimpleModeTest`）
- 文案：`worldbox.hud.setup.start_preset.{title,empty,duel,triple,chaos}`
