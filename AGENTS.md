## UI 规范

- 配色只用 `docs/ui/design-language.md` 第 2 节的 `--wb-color-*` token，禁止在页面里新增字面色值。
- 点击目标 ≥24×24px，图标按钮 ≥28×28px；正文 ≥13px、关键数值 ≥14px。
- 状态信息默认可见或一级可达，禁止为留白折叠、隐藏关键数值与状态。
- HUD/名牌的 emoji 与图标用高清（Twemoji 缩放），只有地图上的远景精灵做像素化；HUD/名牌禁用 `image-rendering: pixelated`。
- 一屏的组件状态、动效时长、字号档位与对比度门槛一律按规范执行，不按个人喜好改。

完整规范（色彩 token 表、组件状态矩阵、动效、可操作性底线、界面到 token 映射、验收流程）见 `docs/ui/design-language.md`。
