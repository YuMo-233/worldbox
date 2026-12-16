# Item 249 上帝面板拆两档：显示设置栏对全员开，上帝段收权限

PR：[#157](https://github.com/YuMo-233/worldbox/pull/157)。云端门禁 run：[49697309027](https://github.com/YuMo-233/worldbox/actions/runs/49697309027)（conclusion=success）。

## 结论

上帝面板从「一档」拆成「两档」：

- **显示设置栏**（图层三选一 / 图例 / 名牌开关 / HUD 开关）对「在沙盘 + HUD 总开关开着」的**所有人**显示，跟上帝权限无关；Esc 暂停菜单里也照样看得到、点得动。
- **上帝能力段**（分类 tab / 能力格 / 快捷栏 / 回话行）只给有上帝权限的人；没权限时整段挂 `wb-hidden`，不删节点、不给命中框。
- 只有「不在沙盘 / 快照没到 / HUD 总开关关」才整份拆面板，仍不画占位空面板（Item 200 口径不变）。

## 改动文件（相对 master，15 个）

| 文件 | 作用 |
|---|---|
| `client/ui/GodPanel.java` | 两档显隐（`visible` / `godActions`）、`refreshSettings`、图层与开关点击、`cacheBoxes` 命中框 |
| `client/ui/GodPanelPauseOverlay.java`（新） | Esc 暂停菜单里补画同一份文档并接管面板左键 |
| `net/SimUiFlagPayload.java` / `net/SimUiFlagNetwork.java`（新） | 名牌 / HUD 开关 C→S 包 + 服务端登记（`Settings.setFlag` + `pushNow`） |
| `pages/hud/god.html` / `pages/hud/hud.css` | 新增 `#god-settings` 显示设置栏 DOM 与样式 |
| `WorldBoxMod.java` / `WorldBoxModClient.java` | 注册开关包与暂停补画监听 |
| `client/ui/AuiHud.java` / `MapLayerHud.java` / `SandboxHud.java` | RECT 探针加设置栏 id、图层 HUD 图例复用 |
| `lang/en_us.json` / `lang/zh_cn.json` | 开关文案（`worldbox.god.toggle.hud/labels`） |
| `ci/visual/scenario/worldbox/god-panel.sh` / `god-panel-gate.sh` | 场景与判据（B/E 段读数、G510/G512/G532） |

## 两档 DOM

`#god` 内新增与上帝段并列的 `#god-settings`：图层三选一 `#god-layer-kingdom/alliance/war`、图例 `#god-layer-legend`、开关 `#god-toggle-hud/labels`。上帝段节点不动，只在没权限时挂 `wb-hidden`。

`GodPanel.tick()`：

```java
boolean visible = snapshot != null && snapshot.hud();
godActions = visible && snapshot.godAllowed();
```

- `!visible` → `detach()` 整份拆掉（原口径）。
- `visible && !godActions` → 保留显示设置栏，上帝段全挂 `wb-hidden`。
- `visible && godActions` → 两档都画。

命中框 `cacheBoxes` 先无条件加 5 个设置栏框，再按 `godActions` 决定是否收上帝段的格；隐藏节点 `addBox` 自己会跳过零面积。

图层三选一是纯客户端本地状态（`MapLayerMode`，落日志 `[worldbox] [maplayer] layer=… from=god-panel`）；名牌 / HUD 开关是个人设置，点一下发 `SimUiFlagPayload`，服务端 `Settings.setFlag` 后 `pushNow` 回推快照，不夹带权限。

## Esc 入口（暂停菜单）

AUI 平面文档只在「无界面」时自画，上帝面板不是 persistent，所以 Esc 暂停菜单里文档活着但没人画。`GodPanelPauseOverlay`（`@OnlyIn(Dist.CLIENT)`）：

- `ScreenEvent.Render.Post`：判 `PauseScreen` + 沙盘 + `snapshot.hud()` + `GodPanel.document()!=null` 后 `Base.commitDraws(); clearDepthBuffer(); drawOverlayDocument(...)` 补画同一份文档，落 `[worldbox] [godpanel] pause=shown god={}`。
- `ScreenEvent.MouseButtonPressed.Pre`：暂停里左键命中 `GodPanel.tap()` 就 `setCanceled(true)`，不取消的话原版暂停菜单会同时响应。
- 面板 CSS `left:6px; bottom:6px`，与居中暂停按钮不重叠，不用平移。

## 云端判据（visual.yml，scene=worldbox/god-panel，run 49697309027）

`verdict=PASS 51 FAIL 0 SKIP 1`（SKIP 是 G515e：那一档没画聊天面板，相交按 0 记，预期）。关键读数原文：

```
B 段面板读数：上帝面板 来源=AUI 根rect=(140.5,202.0,146.0,36.0) 分类=TERRAIN … 视角段=NEAR
B 段上帝段命中框条数 = 0（应为 0；过滤前 17 条都是 w=0/h=0 的隐藏元素，不算命中框）
B 段显示设置栏命中框条数 = 5（应为 5）
B 段显示设置读数：[02:01:54] … [worldbox] [godpanel] mode=display layer=kingdom legendRows=0 hud=true labels=true
E 段暂停里设置栏命中框条数 = 5（应为 5）
E 段暂停里上帝段命中框条数 = 0（应为 0；过滤前 17 条都是 w=0/h=0 的隐藏元素，不算命中框）
E 段点「同盟」后的图层读数：[02:03:14] … [worldbox] [maplayer] layer=alliance （联盟）from=god-panel
PASS E 暂停菜单里面板被补画出来（[godpanel] pause=shown 日志）
```

判据阈值一条没动，只修正了三处**度量口径**（不是放水，理由写在这）：

1. **B/E 段上帝段命中框按零面积过滤**：探针会给 CSS 隐藏（`wb-hidden`）的子元素也发矩形，隐藏元素就是 `w=0/h=0`（9 快捷栏格 + 4 能力格 + 4 分类 = 17 条）；旧写法把 17 数成命中框。口径与 D 段 G516c 统一，读数里同时写出过滤前条数。
2. **`mode=display` 搜全量客户端日志**：该行按指纹去重（档位/图层/开关没变不重打），deop 前后同为 display 档，B 段不会新打一行；限在 `A_MARK` 之后会排掉真实读数。
3. **`pause=shown` 判定加 `-F`**：日志带方括号，不加 `-F` 会被当正则字符类，永远匹配不到。
4. **G512 证据图名对齐**：场景 B 段拍的是 `god-panel-settings-only.png`（deop 后上帝段全藏那张），旧判据找从未拍过的 `god-panel-denied.png`，故恒判缺。

## 验证

- 单测：云端 run 49690216958 里 `SetupCardDetailTest` 全 PASSED（rebase 到最新 master，带 `effectiveDetailFontPx` 修复）。
- 本地干跑复核：用 run 49690216958 的 artifact 对修好的判据跑，还原三行度量口径后 **PASS 51 / FAIL 0 / SKIP 1**，与云端一致。
- 云端 visual：run 49697309027 conclusion=success，**PASS 51 / FAIL 0 / SKIP 1**。

## 截图（只记路径，回看见云端 artifact）


docs/debug_shots/god-panel/god-panel-allowed.png
docs/debug_shots/god-panel/god-panel-settings-only.png
docs/debug_shots/god-panel/god-panel-fire.png
docs/debug_shots/god-panel/god-panel-hotbar.png
docs/debug_shots/god-panel/god-panel-pause.png
docs/debug_shots/god-panel/closeup-god-panel-allowed.png
