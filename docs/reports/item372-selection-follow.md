# Item 372 · 选中详情跟随验收

## 判定口径

- 俯瞰段用同一块城内空地作对照。比较目标与面板在同一个布局坐标系中的横向位移。目标在屏幕外仍应保留选中身份，回到原机位无须再点。
- 近景段分开检查镜头和人物。暂停世界再转镜头，只看投影变化。恢复世界后固定镜头，只看人物走动。
- 检查资源行时保持同一落点和机位，直接比较外框高度。地利中的岩地比例不能当作现存矿石。

## 本机交互实测

独立存档，种子 20261206，窗口 1280×720。俯瞰相机高度 220，横移 64 格、448 格，再回到原位。坐标按布局像素，横向位移取面板左边。

| GUI 档 | 目标横坐标 | 面板左边 | 面板宽高 | 出画与返回 |
|---|---|---|---|---|
| 1 | 640.0 → 823.3 | 650 → 833 | 236 × 134 | 隐藏，回到 650，再点收起 |
| 2 | 640.0 → 823.3 | 650 → 833 | 236 × 134 | 隐藏，回到 650，再点收起 |
| 3 | 639.0 → 822.3 | 649 → 832 | 236 × 134 | 隐藏，回到 649，再点收起 |

- 近景居民在镜头转动 18° 时，面板左边从 680 移至 564。转到 170° 隐藏，转回原朝向恢复至 680。相机静止、居民继续行动时，左边移至 610、485。
- 靠右地块横坐标 1086，面板右边 1076。平移并缩放后，目标横坐标 932.6，面板左边 943。修改客户端方向偏好后，同一落点 534 对应左边 288 或 544。
- 城内同一列放入露天铁矿后可直接选地块，旁边空地仍选中城市。选中另一处矿点后移除铁矿，面板高由 94 降至 74，其他无资源地块最低实测 54。

## 验证范围

本机专项测试 70 项，失败、错误、跳过均为 0。中文目录的测试进程使用系统兼容编码。

```bash
export JAVA_TOOL_OPTIONS="-Dfile.encoding=COMPAT"
./gradlew.bat test --offline --no-configuration-cache --tests "*.SelectionPlacementTest" --tests "*.InspectionCardTest" --tests "*.IndividualSelectionTest" --tests "*.InspectionPickingTest" --tests "*.LandInspectionTest" --tests "*.SelectionFoldTest" --tests "*.SimClientStateTest" --tests "*.ScreenRayOrthoTest" --tests "*.ScreenProjectorTest" --tests "*.FieldLayoutTest" --tests "*.LangKeysTest" --tests "*.ResidentMotionTest" --tests "*.ResidentSpriteGroundTest"
```

实机依据点击结果、目标投影和实际面板边界判定。云端场景的两份脚本通过语法检查，未执行云端截图、像素对比或人眼观感验收。行军插值和个体身份由专项用例覆盖，未实测交战中军旗。
