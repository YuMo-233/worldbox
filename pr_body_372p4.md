## Item 372 P4 · 后期质感层

全屏后期链只在沙盘维度生效：暗角 + 轻微对比度/暖沙色调 + 亮部（≥0.75）泛光 + 交战冲击闪白。

### 改动
- 新增 `client/postfx/PostFxState.java`：读 `SimSnapshot.events()` 里的 `SimEventKind.BATTLE`（与 P1 BattleAtmosphere 同一事件源），每来一条新事件把冲击强度打到 1，按墙钟 300ms 线性衰减到 0。
- 新增 `client/postfx/PostFxLayer.java`：`RenderLevelStageEvent.Stage.AFTER_LEVEL` 挂 `PostChain`（`worldbox:shaders/post/sandbox_post.json`），载入失败记日志并停用。
- 新增资源 `assets/worldbox/shaders/post/sandbox_post.json`（blit main→swap，然后 `worldbox:sandbox_fx` swap→main）、`shaders/program/sandbox_fx.{json,vsh,fsh}`（单 pass 内 9 抽亮部提取+模糊 + 分级 + 暗角 + Shock 闪白）。
- 新增场景 `ci/visual/scenario/worldbox/post-fx.sh` / `post-fx-gate.sh` / `post_fx_gate.py` / `tools/post_fx_scene.py`：同一机位拍平静帧与交战帧，判三条数值。
- 无 sim 门面/玩法/旧门禁判据改动；无新依赖。

### 三条数值判据（写死在 post_fx_gate.py）
1. 暗角：四角各 8×8 平均亮度 ≤ 中心 40×40 平均亮度的 85%（平静帧）
2. 亮像素（亮度 ≥ 220）数：交战帧 > 平静帧
3. 平均亮度：交战帧 − 平静帧 ≥ +10

### 读数
（云端跑完后回填）

`python -X utf8 tools/sim_surface_report.py`：sim_public_type_count 40 / reverse_edge_count 0 / sim_production_outbound_file_count 0。
