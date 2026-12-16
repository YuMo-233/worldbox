# WorldBox 接口收口（Stage 3）：GameTest 全面转向公开面

对应 ADR：`docs/adr/0027-sim-external-contract.md`（公开面三扇门 `SimHost` / `SimView` / `SimControl`）。

## 结论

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

- Stage 4：把 `SandboxSim`（含嵌套 `Snap`）挪进 `sim.internal`，届时 `SimControl` 里 `SandboxSim.Spot`/`ResidentSpot`/`ColonyTarget`/`ColonyChoice` 的签名限定名需同步处理。
- 仓库内未找到 `CLAUDE.md` 引用的 `GATES.md`（`docs/` 下只有 `adr`/`debug_md`/`reports`），本阶段未新增门禁条目，仅报告。

`.claude` 相关：无。
