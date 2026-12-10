# 发布流水线（release.yml）交付报告

工单：`specs/worldbox-release-202.md`。PR：[#88](https://github.com/YuMo-233/worldbox/pull/88)。

## 结论

一条 workflow 能把「直接丢进 `mods/` 的三件套」打成 zip 挂到 Release，并在云端实测跑通
（run **48616209399**，`success`，1 分 9 秒）。版本三处对齐做成硬断言，全部 PASS。
Release 按工单建成 **draft + prerelease**，未对外。

组装只能在云端做的原因没变：yumoai 与 ApricityUI 都没有 release，yumoai 只能源码
`publishToMavenLocal` 现构建，ApricityUI 只在 `maven.sighs.cc`（本机连不上）。

## 云端实测读数（run 48616209399）

三个 jar 的文件名与字节数（`unzip -l` 读数，与 release 里的 zip 一致）：

| 文件 | 字节数 |
| --- | --- |
| `worldbox-1.0.0.jar` | 1,420,972 |
| `ApricityUI-neoforge-1.21.1-1.3.2.jar` | 2,933,091 |
| `yumoai-1.1.10.jar` | 54,950,761 |

zip：`worldbox-1.0.0.zip` 59,061,836 字节，
sha256 `0d2b72b95c988faeb5706a0ec525f7a82653af0b7bebe45e89115d7beab038bd`。

ApricityUI 那一步是本机唯一验证不了的：云端下载成功，**2,933,091 字节**，与本机
`~/.gradle/caches/modules-2/files-2.1/com.sighs/ApricityUI-neoforge-1.21.1/1.3.2/` 里那份
字节数一致（旁证：上游产物在两台机器上是同一个）。日志原文：

```
下载完成：dist/ApricityUI-neoforge-1.21.1-1.3.2.jar  2933091 字节
校验通过：确实是带 mods.toml 的模组 jar
```

版本断言输出（原文）：

```
PASS yumoai 源码版本 1.1.10 == build.gradle 坐标 1.1.10
PASS m2 制品：/home/runner/.m2/repository/com/yumo233/yumoai/1.1.10/yumoai-1.1.10.jar  54950761 字节
PASS worldbox jar：build/libs/worldbox-1.0.0.jar  1420972 字节
PASS 处1 build.gradle yumoai 坐标 = 1.1.10
PASS 处1 build.gradle ApricityUI 坐标 = 1.3.2
PASS 处2 zip 内 mods/yumoai-1.1.10.jar
PASS 处2 zip 内只有 1 个 yumoai jar（不存在第二个版本）
PASS 处2 zip 内 mods/ApricityUI-neoforge-1.21.1-1.3.2.jar
PASS 处2 zip 内 mods/worldbox-1.0.0.jar
PASS 处2 zip 内 mods/ 下恰好 3 个 jar
PASS 处3 README.md 的 yumoai 版本全部 = 1.1.10（2 处）
PASS 处3 README.md 的 yumoai jar 名 = yumoai-1.1.10.jar
PASS 处3 README.md 的 ApricityUI 版本全部 = 1.3.2（1 处）
PASS 处3 README.md 的 ApricityUI jar 名 = ApricityUI-neoforge-1.21.1-1.3.2.jar
PASS 处3 安装说明.md 的 yumoai 版本全部 = 1.1.10（4 处）
PASS 处3 安装说明.md 的 yumoai jar 名 = yumoai-1.1.10.jar
PASS 处3 安装说明.md 的 ApricityUI 版本全部 = 1.3.2（1 处）
PASS 处3 安装说明.md 的 ApricityUI jar 名 = ApricityUI-neoforge-1.21.1-1.3.2.jar
全部断言通过
```

## 两个别踩回去的点

**1）`workflow_dispatch` 要求 workflow 文件已经在默认分支上。**
在 PR 分支上 dispatch 会直接 404（原文：`HTTP 404: workflow release.yml not found on
the default branch`）。所以本轮用 **tag 推送**触发（`push: tags: v*`），它按 tag 那棵树里的
workflow 跑，不要求先进 master。合并进 master 之后，`gh workflow run release.yml` 才可用。

**2）文档版本扫描只能扫人看的交付文档，不能上 glob。**
断言扫 `README.md` 与 `INSTALL.md`（zip 里的 `安装说明.md`）。**不要**扩成 `docs/**/*.md`：
`docs/reports/` 里留着各轮历史读数（1.0.2 / 1.1.2 / 1.1.4 …），一扩就必红。历史报告是当时的实测
记录，不该为新版本改。

## 实现要点

- 版本优先级：`workflow_dispatch` 的 `version` 输入 > tag 名去掉 `v` > `gradle.properties` 的
  `mod_version`。最终经 `-Pmod_version` 传给 Gradle，jar 名与 `mods.toml` 的 version 都跟它走。
- 步骤顺序：**先下 ApricityUI，再构建 yumoai**。前者是本机唯一验证不了的一环，先撞它，
  失败时十几秒就能看清；反过来要等 5 分钟编译才知道。
- yumoai 的 ref 只从 `build.yml` 的 `YUMOAI_REF` 读（唯一事实源），版本号只从 `build.gradle` 抠
  （判据抄 `ci/visual/scenario/worldbox/prep-yumoai.sh`）。workflow 里没有第二个版本字面量。
- `gh release create` 必须带 `--target "$GITHUB_SHA"`：不加的话新 tag 会落在默认分支 HEAD 上，
  而 zip 是用当前分支代码构建的，对不上。

## 留下的东西与待决

- `tag v1.0.0` 现在指向 PR 分支的提交（本轮触发的副产品）。合并后若要重新出正式件，
  删掉该 tag 再跑即可；下次跑时 workflow 走「已存在同名 release ⇒ 覆盖上传」那条分支。
- draft release 的链接是 temporary 形态
  （`https://github.com/YuMo-233/worldbox/releases/tag/untagged-ee45aefdaaaf1a112dba`），
  点「发布」之后才会变成 `/releases/tag/v1.0.0`。
- 对外发布与否，等人决定。
