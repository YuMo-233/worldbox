# Item 233 · 快照编解码改用 StreamCodec

- 分支：`YuMo-233/i233-snapshot-codec`（基线 `901ec0cf`）
- PR：[#118](https://github.com/YuMo-233/worldbox/pull/118)
- 线上格式基线：**v11**

## 1. 结论

`SimSnapshot` 的编解码现在由一个 `StreamCodec<ByteBuf, SimSnapshot>` 承担，线上字节与 v11 逐字节相同。
`VERSION` 仍是 11，校验混算、字段顺序、各类上限一律未动。

**必须说清的一件事：格式核心仍然是原来那份手写的对称读写。**
`SimSnapshot.writeTo(DataOutput)` / `readFrom(DataInput)` 是唯一一份「写什么」的实现，本次只是把它从
`encode()` / `decode(byte[])` 里搬出来，让 `StreamCodec` 通过 `ByteBufOutputStream` / `ByteBufInputStream`
接到同一个核心上。所以这次**并没有**做到「不再手写对称读写」——那是本次标题想达到的目标，实际只完成了
「换成码元入口 + 唯一实现 + 线上字节不变」。这不是声明式编解码。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `net/SimSnapshotStreamCodec.java`（新增） | `public static final StreamCodec<ByteBuf, SimSnapshot> STREAM_CODEC`；`toBytes` / `fromBytes` 供生产链路取字节；`write` / `read` 两个私有方法只做 `ByteBuf` ↔ `DataInput/DataOutput` 的转接 |
| `net/SimSnapshot.java` | `encode()` 的字段写入逻辑原样搬进 `void writeTo(DataOutput)`，`decode(byte[])` 的字段读取逻辑原样搬进 `static SimSnapshot readFrom(DataInput)`；`encode()` / `decode(byte[])` 退化成薄壳。`EOFException` 的处理留在 `decode(byte[])` 这层壳里 |
| `sim/SimSyncService.java` | 发送侧 `ByteArrayCache.encode` 改走 `SimSnapshotStreamCodec.toBytes` |
| `far/WorldBoxNetwork.java` | 收包侧 `handleSnapshot` 改走 `SimSnapshotStreamCodec.fromBytes`，坏包仍只记日志、不踢连接 |
| `test/.../SimSnapshotTest.java` | 新增两条 v11 字面量往返（纯 Java，不依赖 MC/netty） |
| `gametest/SimSnapshotStreamCodecGameTest.java`（新增） | `snapshot_stream_codec_round_trip`：跑真 `StreamCodec` 往返，并校验 `SimSnapshotPayload` 的线上格式没变 |

`net/SimSnapshotPayload.java` 一行未动，仍是「变长长度前缀 + 裸字节」。

### 为什么格式核心只有一份

`StreamCodec` 的 `write` / `read` 只做 `snapshot.writeTo(new ByteBufOutputStream(buf))` 与
`SimSnapshot.readFrom(new ByteBufInputStream(buf))`，没有第二个逐字段读写的地方。反过来说，
`SimSnapshot` 里也不许出现 `StreamCodec`（计数 0），`net.minecraft` / `io.netty` 的 import 也是 0——
码元一律挂在 `net` 包的新类上。原因是单测源集只有 JUnit，看不见 MC 与 netty，码元一旦挂到快照类上，
所有单测在类初始化阶段就炸。

### 格式核心是纯搬运的核对方法

把 `origin/master` 的 `encode()` / `decode(byte[])` 方法体按 `try (` 到 `catch` 之间截出来，与新
`writeTo` / `readFrom` 的方法体逐行（去缩进）比对：

```
encode: master=125 head=125 diffs=0
decode: master=178 head=176 diffs=2   # 差的两行是搬到外层壳里的 } catch (EOFException e) { 与其 throw
```

即字段读写本身一字未改，差异只有 `EOFException` 处理位置上移。

## 3. 门禁读数

全部读数来自 PR 分支的云端 run（`build.yml`，headSha `3cb1429c`）：

```
gh run list --branch "YuMo-233/i233-snapshot-codec" --limit 1 --json databaseId,status,conclusion
[{"conclusion":"success","databaseId":49110617465,"status":"completed"}]
```

### G1 版本号与校验混算

```
$ Select-String -Path src/main/java/com/yumo233/worldbox/net/SimSnapshot.java -Pattern "public static final int VERSION|public static final int MAGIC|9E3779B97F4A7C15"
53: public static final int MAGIC = 0x57425331;
69: public static final int VERSION = 11;
931: h ^= v + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
```

### G2 码元挂在哪、快照类是否干净、varint 数量是否与 master 一致

```
codec 里 StreamCodec 出现        = 6
SimSnapshot 里 StreamCodec 出现  = 0
SimSnapshot 里 net.minecraft|io.netty import = 0
```

```
$ git show origin/master:...SimSnapshot.java  → writeVarInt 65 / readVarInt 65 / 合计 130
$ HEAD:...SimSnapshot.java                    → writeVarInt 65 / readVarInt 65 / 合计 130
```

两者逐项相同，线格式没动。

### G3 测试条数与单测结果

```
SimSnapshotTest 里 @Test            = 19   （原 17 + 新增 2）
GameTest 里 @GameTest               = 1    （snapshot_stream_codec_round_trip）
build job：全部 PASSED 行数 = 852，FAILED 行数 = 0
build job：SimSnapshotTest 的 19 条全部 PASSED（含 roundTripV11LegacyBytes / roundTripV11LegacyBytesWithPolity）
```

### G4 两档 GameTest

```
gh run view --job 151073020187 --log   # game-test
===== sandbox.size=512 =====
PASS 行数：78
========= 133 GAME TESTS COMPLETE IN 3.177 min ======================
All 133 required tests passed :)
===== sandbox.size=1024 =====
PASS 行数：78
========= 133 GAME TESTS COMPLETE IN 8.094 min ======================
All 133 required tests passed :)
[snapshot-codec] snapshot_stream_codec_round_trip ok        （两档各一行）
```

`] FAIL ` 的 grep 命中数 = 2，两条都是 `build.yml` 里那条 `grep -aE "..." || true` 命令自身被 echo 出来的
假命中，绿 run 里同样是 2 条。

133 = 基线 132 + 新增 1 条 `snapshot_stream_codec_round_trip`。

run 首次执行时 `g211_tick_budget_with_64_entities` 报「量的时候真身应还在 64，实际 62」而红，该用例不在本
PR 改动范围内（摆 64 个居民后测量时实体被同世界其他用例挤掉，属竞态），`gh run rerun 49110617465 --failed`
后两档全绿。

## 4. 已知边界

- 手写的对称读写仍在，只是被收进 `writeTo` / `readFrom` 一份。要真正消除，需要另一套序列化方案，不在本单范围。
- `SimSnapshot.encode()` / `decode(byte[])` 现在是测试与兼容用的入口，生产收发都走 `SimSnapshotStreamCodec`。
- `StreamCodec` 只能看见 `ByteBuf`；`toBytes` / `fromBytes` 存在的原因是 `SimSnapshotPayload` 的线格式是
  「长度前缀 + 裸字节」（收包侧先判长度再解，坏包能就地丢弃而不是断连），所以发送前必须先拿到一段字节。
