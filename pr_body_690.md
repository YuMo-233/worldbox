## Item 690 块0：群系源还原原版全量 + 温湿噪声还原原版（郁酱拍板）

**依据**：郁酱在 msg_08e3b7e6b50a 拍板——「必须得兼容，直接和原版一模一样的噪声值，生成函数」，明确为落地指令而非评估。

### 改动（2 文件）
1. `SandboxBiomeSources.java`：删除 `KEEP = {plains, forest, desert}` 三群系过滤，群系源直接沿用原版 `Preset.OVERWORLD` 全量 multi-noise 参数点表。原版全部群系都能生成；模组群系注入参数点/挂 c: 标签同样能被选中。保留 THE_END 末位显式覆盖（COMMON_OVERWORLD 参数会强制写回，`with(listOf(...))` 对末位无效）。
2. `noise_settings/sandbox.json`：温度/湿度 `shifted_noise` 的 `xz_scale` 1.25 → 0.25（原版值）。当初 1.25 是为把群系贴片缩到 1/5，现按要求还原，群系贴片半径回到原版尺度（约 5 倍大）。**此值不要再改回去。**

### 不变项
- 地形/高度生成函数保持原版噪声不变（`SandboxHeightmapFactory`/`OverworldRegionNoiseGenerator` 未动），只留棋盘边界拦截。
- 分桶兜底已核实：`BiomeTagProfile.of` 异常回退 DEFAULT 桶；无专属模板的群系（TAIGA/SAVANNA 等）`templateFor` 返回 null，`CityBuilder` 回落 `defaultTemplateId(tier)`，放开后不崩不越界。
- 判据门禁不改松不删：G179 `kinds>=3 && 平原/森林/沙漠全出现` 在原版全量下只增不减。

### 风险标注（未改判据，待云端实测）
- G179 的 `p90<=250` 跑跑字面量是按「1/5 贴片」尺度调的；还原原版噪声后贴片变大，单列连续高度可能上升。**本 PR 不动该判据**，以云端 game-test 512+1024 实测读数为准，若翻转再单独报郁酱定夺。

### 验证
- 云端 CI：game-test 512+1024 + 视觉出图，验证沙盘内群系种类明显增多（含原版全部群系）。
- 本桶其余原子项归属：611/585（烘焙池扩容）留 687；613/589（地形融合/台地衔接）留 688；612/627/586/587 视 CI 结果继续。