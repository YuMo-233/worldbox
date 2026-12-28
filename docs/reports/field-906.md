# Field 906 · 沙盘与御前议事实机验收

## 看图与编辑

在同一世界、1280 × 720 客户端、界面缩放 1 至 3 档下验收。使用本机 Qwen3.5 4B 和匹配的视觉投影。沙盘与 YumoAI 需要配套使用。仅安装模组不会为另一个实例提供视觉模型。

| 验收项 | 可复查的结果 | 本机截图路径 |
| --- | --- | --- |
| 取景 | 取景时能看清地貌，实际发出的图片没有沙盘工具栏、名牌和取景框 | `docs/debug_shots/field-906/photo-frame.png`、`docs/debug_shots/field-906/photo-caption.png` |
| 保存草稿 | 先写前半句、连拍三张、补完问题，关面板后再按 V。三张照片和问题都保留。追加要求并删除首图后，后两张仍按原顺序排列 | `docs/debug_shots/field-906/final-reopen.png`、`docs/debug_shots/field-906/final-remove.png` |
| 视觉识别 | 全景、两座城、全景依次发出，模型选中第 1 和第 4 张。单图能描述中央蓝色水域和右下红棕色地块 | `docs/debug_shots/field-906/draft-4.png`、`docs/debug_shots/field-906/reply-4.png`、`docs/debug_shots/field-906/photo-answer.png` |
| 小屏文字 | 两图下的两行文案可完整读完，模型认出第一张有房屋。上翻和回底都可操作 | `docs/debug_shots/field-906/chat-history.png`、`docs/debug_shots/field-906/chat-caption.png`、`docs/debug_shots/field-906/chat-back.png` |
| 无视觉能力 | 发送受阻时仍可查看原图、修改文案或重新选择模型 | `docs/debug_shots/field-906/photo-no-vision.png` |
| 生成中回看 | 859 字回复生成约 10 秒。按 Page Up 后相隔 3 秒正文停在同一行，点“回到最新”能读到第 12 条末尾 | `docs/debug_shots/field-906/s1-reading.png`、`docs/debug_shots/field-906/s1-still.png`、`docs/debug_shots/field-906/s1-last.png` |

图片传输另用本地 HTTP 接收端核验。在首次请求和工具调用后的请求中解码 PNG，逐张比较原始字节及顺序。实机回答可用于检查图文是否对应，不能据此判定模型每次都答对。

## 沙盘与调试环境

- 第 67 天的 5 号城云杉港8 显示人口 26、存粮 140、驻军 2。核对资源数字用局势和粮储页，特别注意区分存粮数量和可维持天数。截图见 `docs/debug_shots/field-906/small-supply.png` 和 `docs/debug_shots/field-906/final-reopen.png`。
- 近景走动、动物与远景交接可参照 `docs/debug_shots/field-906/town-walk.png`、`docs/debug_shots/field-906/herd-a.png` 和 `docs/debug_shots/field-906/atlas-s3.png`。窄巷与木梯口仍可能拥挤。
- 隔离客户端在 Windows 任务栏最小化时可截图、发送文字和触发按键。该行为依赖配套的 mcadb 启动脚本。

## 覆盖范围

沙盘 378 项、YumoAI 149 项、mcadb 18 项相关测试通过。9 项隔离 GameTest 通过，含绕墙、堵路后放弃旧目标和近远景交接。整组 222 项 GameTest 曾超时，未得到全量结论。未覆盖所有弹窗、外部模型节点、多玩家同时操作和所有缩放组合。截图只保存在本机。
