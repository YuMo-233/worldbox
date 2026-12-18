# WorldBox 接口收口（Stage 3）：GameTest 全面转向公开面

对应 ADR：`docs/adr/0027-sim-external-contract.md`（公开面三扇门 `SimHost` / `SimView` / `SimControl`）。

## 结论

以下结论与门禁读数记录 Stage 3 的验收时点；后续包迁移与 GameTest 例外见「遗留 / 下一步」。

- GameTest 对**内部类型**（`SandboxSim`、`DiplomacyOffice`、`CreatureLedger`、`SimTerrain`）的 import 已归零，只保留契约数据与 `SimControl` / `SimView` / `SimHost`。
- `SimControl` 扩为 `extends SimView`，成为 GameTest 唯一句柄：一次取到读写面，不必区分两个接口。
- 读方法按「快照能否承载」分流：`SimView` 只收纯值读（`settleMinDistance` / `seed` / `playerPolityId` 两版 / `nearestCity`），活体读（居民、地形、外交院、生物）与全部写方法只放 `SimControl`。
- 因此 `SandboxSim.Snap` 只实现 `SimView`，**不需**深拷贝居民表/地形/外交院——这是本阶段避免客户端快照静默空值的落地方式。
- 行为、数值、存档格式零改动：生产侧只在入口把形参放宽为 `SimControl`，方法体首行强转回 `SandboxSim`，其余原样。

## 变更清单

| 位置 | 变更 |
| --- | --- |
| `sim/SimControl.java` | `extends SimView`；新增写方法与活体读方法；保留原有 14 个方法签名不变 |
| `sim/SimView.java` | 未改（新增读方法一律进 `SimControl`，避免 `Snap` 背上居民深拷贝） |
| `sim/SandboxSim.java` | `recordAllianceFormed(String,String,String)` 由 package-private 提为 `public`（本阶段允许开公开面口子） |
| `sim/SimHost.java` | 新增 `detachedSandbox(long,int)`、`detachedSandbox(long,int,SimTerrain)`、`spot(double,double)`、`control(MinecraftServer)` |
| `advisor/AiActionService` | `handle`(4 参) / `apply`(两重载) 形参改 `SimControl` |
| `net/DiplomacyService` | `view` 形参改 `SimControl` |
| `sandbox/SetupService` | `gridOf` 形参改 `SimControl` |
| `sim/DiplomacyOffice` | `send`/`respond`(两重载)/`requestVassal`/`rootPolityOf`/`vassalsOf`/`tributeDeltaOf`/`declareWar` 形参改 `SimControl` |
| `sim/CreatureLedger` | `startRaid` 形参改 `SimControl` |
| `gametest/*`（21 文件） | `new SandboxSim(...)` → `SimHost.detachedSandbox(...)`；`SimHost.get` → `SimHost.control`；类型名/形参/返回值 → `SimControl`；`DiplomacyOffice.Result`/`CreatureLedger`/`ResidentSpot` 局部声明 → `var`；`new SandboxSim.Spot` → `SimHost.spot`；`ColonyChoice` 比较改 `.name().equals(...)` |

## 门禁实测

命令（纯静态，无需 JVM）：

```
python tools/sim_surface_report.py
```

关键读数：

```
reverse_edge_count: 0
gametest_sim_import_count: 111        # 全部 sim import；ADR 通过线是「内部类型归零」，非总数为 0
```

gametest 的内部类型 import 逐项核对（脚本枚举 `com.yumo233.worldbox.sim.*` import）：

```
INTERNAL-type imports found: none (gate clean)
```

现阶段 gametest 仍在 import 的 sim 类型只有契约数据（`City`/`Polity`/`Army`/`Resident`/`Stance`/`MailType`/`MailStatus`/`Alliance`/`DiplomacyMail`/`SimRules`/`SimEvent` 等）与公开面（`SimControl`/`SimView`/`SimHost`）。

## 未验证

- 本机不起 JVM（`no-local-jvm`），**未做任何编译/测试**，正确性依赖签名逐条比对（`SimControl` 55 条声明 vs `SandboxSim` public 方法，仅 `SandboxSim.X` 限定名差异，属同类型）。
- 需云端两档 CI 复跑确认；`SimControl extends SimView` 后 `SandboxSim implements SimView, SimControl` 为冗余但合法。

## 遗留 / 下一步

- Stage 4 包迁移：`SandboxSim` 位于 `sim.internal`，快照由同包的独立类 `SimSnapshot` 实现。`SimControl` 随包迁移调整导入；契约类型提升仍见 ADR 0028 §3.3。
- GameTest 内部导入例外：`Item310WarRoundsGameTest` 直接 import `sim.internal.WarState`，因此 Stage 3 的「内部类型归零」读数不代表迁移后的状态。
- 仓库内未找到 `CLAUDE.md` 引用的 `GATES.md`（`docs/` 下只有 `adr`/`debug_md`/`reports`），本阶段未新增门禁条目，仅报告。

`.claude` 相关：无。

## 验收（云端两档 CI，run 49909887707 attempt 2）

```
512 : ========= 149 GAME TESTS COMPLETE IN 7.541 min ======================
      All 149 required tests passed :)
1024: ========= 149 GAME TESTS COMPLETE IN 26.00 min ======================
      All 149 required tests passed :)
```

`] FAIL` 真实命中 0（日志里唯一的 `] FAIL ` 是 CI 自己那条 `grep -aE` 的回显），`LogTestReporter ... failed at` 0 行，两档均 `BUILD SUCCESSFUL`；build 档 `BUILD SUCCESSFUL`、无 `error:`。

### 已知抖动（复跑即绿，与本阶段改动无因果）

| 用例 | 失败原文 | 判断依据 |
|---|---|---|
| `g211_tick_budget_with_64_entities` | 摆完 64 个真身：在场真身应是 64，实际 62 | 只用 `ResidentEntityService.residentsIn`，不 import 任何 sim 类型；同一世界其他批次也在刷人 |
| `far_mesh_height_matches_terrain` | 格子 (64,64) 高度图 63，维度里最高固体方块上方是 66（差 3） | 地形/远景网格用例，不碰 sim 门面 |
| `cityplaterefreshstepstayswithinbudget`（master `5b095a02` 自己挂的） | 这台 JVM 拿不到线程 CPU 时间 | 云端负载读不到线程 CPU 时间 |

同一 commit 重跑两档即全绿 → 判定为云端负载抖动，不是回归。特性分支 push 不触发 CI（`.github/workflows/build.yml` 只有 `push: master` + `pull_request`），复跑只能对已存在的 run 做 `rerun-failed-jobs`。
