# 客户端堆上限 -Xmx2G（item 72 第 1 件）

日期：2026-12-05 · 分支 `YuMo-233/heap-check` · 基线 `3efa740`

> 已过时：2G 在 M6 十分钟自跑下报过 6 条 `OutOfMemoryError: Java heap space`，
> 同一天已抬到 3G，见 `docs/reports/population-cap.md` 与 `GATES.md` 的 G-MEM-1。
> 本文件保留当时 2G 的取证过程。

## 结论

`build.gradle` 的 `runs.client` 现在显式带 `-Xmx2G -Xms512M`，`prepareClientRun` 生成的
`build/moddev/clientRunVmArgs.txt` 已确认这两个参数会传给客户端 JVM。静态验证全过；
实机 `jcmd VM.flags` 与「进世界跑 60 tick」这次被机器排队挡住，留给下一次有窗口时跑（见末节）。

## 改了什么

1. `build.gradle`（`neoForge.runs.client`）：
   ```groovy
   jvmArguments = ['-Xmx2G', '-Xms512M']
   ```
   没动 `runData` / `runGameTestServer` / 单测，它们仍是默认堆。
2. `GATES.md` 末尾新增「内存门禁（G-MEM-1，2026-12-05）」一节：
   `G-MEM-1` 静态检查（已过）+ `G-MEM-1-live` 实机检查（待跑）。

为什么不用 `memoryMaximumSize`：本仓库用的 ModDevGradle 2.0.149 里，`RunModel` 这个 DSL 只有
`jvmArguments` / `jvmArgument`，没有 `memoryMaximumSize` / `memoryMinimumSize`。反编译确认：

```
$ javap -p -classpath ~/.gradle/caches/.../moddev-gradle-2.0.149.jar net.neoforged.moddevgradle.dsl.RunModel
  ... public final void jvmArguments(String...);
  ... public final void jvmArgument(String);
```

所以只能走 JVM 参数。`prepareClientRun` 产物（实测）：

```
$ sed -n '/User JVM Arguments/,/^$/p' build/moddev/clientRunVmArgs.txt
# User JVM Arguments
-Xmx2G
-Xms512M
```

## 最大堆值

- 配置值：`-Xmx2G` = 2 × 1024³ = **2147483648 字节**；初始堆 `-Xms512M` = 536870912 字节。
- 实测值：这次没起客户端，所以没有 `jcmd` 读数。**实机断言留给下一窗口**（见下）。
- 改前的默认值：这台机器 15.7 GB 物理内存，JVM 默认 `MaxHeapSize = 物理内存/4`，约 4G；
  item 72 记录的原样客户端私有提交 4744MB、工作集约 2G。

下一窗口起来后，一条命令判：

```bash
jcmd <客户端pid> VM.flags | grep -o -- '-XX:MaxHeapSize=[0-9]*'
# 期望：-XX:MaxHeapSize=2147483648
```

（`jcmd` 用客户端同版本 JDK 的，这里是 `C:\Program Files\Java\jdk-21.0.11\bin\jcmd.exe`；
客户端跑在 Java 21 toolchain 上。）

## 客户端在世界内工作集消耗

这次没有实机数据，不编数字。历史基线（item 72，未改堆上限时）：私有提交 4744MB、工作集约 2G。
钉 2G 后，堆的上限从约 4G 降到 2G，世界内堆占用不可能超过 2147483648 字节；
工作集（堆 + 元空间 + 直接缓冲 + 本地库）会比堆上限略高，具体数值等下一窗口一起量：

```powershell
Get-CimInstance Win32_Process -Filter "ProcessId=<pid>" |
  Select-Object WorkingSetSize, PrivatePageCount
```

## 门禁复跑

已跑（静态，全部通过）：

```bash
./gradlew runClient --dry-run --console=plain   # BUILD SUCCESSFUL in 8s
./gradlew prepareClientRun --console=plain      # BUILD SUCCESSFUL
sed -n '/User JVM Arguments/,/^$/p' build/moddev/clientRunVmArgs.txt
# → -Xmx2G / -Xms512M
```

未跑（实机）：`G-MEM-1-live`。2026-12-05 10:35–10:50 排队记录：两个 `visual` 槽分别被
`view-state`（续到约 2.5 小时）和 `pixel-sprites`（约 41 分钟）占着，机器上跑着 1–2 个客户端、
空闲内存 0.7–5 GB，按机器闸规则（起第二个客户端要空闲 ≥6 GB）不能硬起；协调者决定这次先不做实跑，
代码和文档照交，实机检查由鲼鲼在下一次窗口统一跑。排队循环已停，没有占着槽位，也没有 `gradlew --stop`。

## 备注

- 本 worktree 的 aiscaffold 端口用 **25614**：25613 已被另一个在跑的客户端占用，25602 是主人开发端，没碰。
  配置在 `run/config/aiscaffold-common.toml`（`run/` 不进库）。
- 机器闸：`mcgate acquire --holder heap-check --kind visual --hold 30`，没拿到，已停循环；`release` 报
  `nothing released (holder='heap-check' holds no slot of kind visual)`，确认没占槽。
- 未 push、未开 PR。