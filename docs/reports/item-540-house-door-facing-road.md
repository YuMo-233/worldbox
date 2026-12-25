# Item 540 · 房屋门口对齐临街道路

## 问题

ArchiGenX 生成的房屋此前按种子随机旋转 + 镜像（坐标级变体），门口方向与临街道路无关，经常门背对道路。

## 修法

- `ArchigenxHouses.place()` 新增 `facing` 入参：在 Plan 层用 `PlanRotation.rotateClockwise()` 把门口旋转到指定方向。
- 该旋转是 state-aware 的：门 / 楼梯 / 方块朝向（含 `DoorBlock.FACING`）随位置一起转，不是只挪坐标。
- 删除了坐标级随机变体；外观 variety 由种子与模板提供，不再靠乱转。
- 门口的 `DoorBlock.FACING` 是**朝外**的法向（模板里门在临街边上、门廊在 FACING 一侧，如门 FACING=north、门廊在 -Z/北），所以目标条件是「**门 FACING == 道路方向**」，此时门正对街道、落在临街那面墙上。此前一度误判为「朝屋内、应取反方向」，结果整栋多转 180°、门背对道路。
- 立面方向不按「最近边」猜：占地 bbox 里的外凸/台基与门口所在角会带偏最近边，曾把朝南的门读成朝西、整栋多转 90°。门 FACING 读不到（previewState 不可用）时才退回「门口最近边」的兜底。
- `CityLayout.buildHouse()` 把 `house.doorFacing()` 换算成方向索引（北 0 / 东 1 / 南 2 / 西 3）传进去。
- 无临街上下文的调用方（测试、预烘焙）走 `defaultFacing()`，保持确定性回放。

## 验收

- GameTest `archigenx_door_faces_road`：tier 1–4 × facing 0–3 共 16 组。主入口门用生成器的 `entranceIndex` 定位——新增 `ArchigenxHouses.entranceDoorWorldPos()` 返回其绝对世界坐标——断言该门 `DoorBlock.FACING` 正对道路方向、且落在临街半区。房屋含内部门（朝向任意），不再用「离临街墙最近的门」猜主门：多门房屋会误选成内部门，造成假红/假绿。
- 视觉判据：门口一侧应正对街道，台阶接上门。

## 模板差异：入口不一定是门方块

- `timber` / `default` 等模板的 `door` 部件是真正的 `DoorBlock`，`DoorBlock.FACING` 可直接读。
- `brick` 模板的入口是 `polished_diorite_stairs`（`StairBlock`），整栋没有 `DoorBlock`。
  这时 `orientTo` 自动退到 `facadeDir()`（按入口块相对 footprint 的边缘反推立面朝向），
  依然是 state-aware 的：旋转会把入口块一起搬到对应边上。
- 因此 GameTest 不再要求「一定存在 DoorBlock」：只有入口块确实是门时才校验 `DoorBlock.FACING`，
  否则只校验「入口块落在临街半区」。

## 相关文件

- `src/main/java/com/yumo233/worldbox/build/ArchigenxHouses.java`
- `src/main/java/com/yumo233/worldbox/build/CityLayout.java`
- `src/main/java/com/yumo233/worldbox/gametest/ArchigenxHouseGameTest.java`