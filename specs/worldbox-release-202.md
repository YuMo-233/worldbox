# 工单 202：发布件流水线（release.yml）

## 背景

worldbox 到目前为止只有 `build.yml`（编译 + 单测 + GameTest），没有任何「能直接给玩家」的产物。
想给朋友一份，得手工凑三样东西：worldbox 自己的 jar、yumoai 的 jar、ApricityUI 的 jar——
后两个仓库都没有 release，yumoai 只能从源码 `publishToMavenLocal` 现构建，ApricityUI 只在
`maven.sighs.cc` 上（本机连不上）。

所以发布件只能在云端 runner 上组装。

## 范围

一条新的 workflow `.github/workflows/release.yml`，两种触发，同一条组装链路：

1. `workflow_dispatch`，`version` 输入留空时取 `gradle.properties` 的 `mod_version`；
2. push tag `v*`，版本取标签名去掉 `v`。

链路顺序（顺序本身就是设计要求）：

1. 取出 worldbox 自己 jar 的版本号；
2. **先**下载 ApricityUI 的 jar —— 这一步失败就当场停，别浪费 5 分钟构建 yumoai；
3. 检出 yumoai 源码（ref 从 `build.yml` 的 `YUMOAI_REF` 读，不另钉一份）并 `publishToMavenLocal`；
4. 构建 worldbox jar；
5. 组装 zip；
6. 建 GitHub Release（draft + prerelease）并挂 zip。

同时把「版本三处对齐」做成硬断言（见下）。

## 交付物

- `.github/workflows/release.yml`
- README 的安装段（版本与真实依赖一致，并指向安装说明）
- `INSTALL.md`：给朋友的安装说明，含「没有显卡时 AI 参谋降级」与「联机时服务端装什么」

zip 结构：

```
worldbox-<version>/
  mods/worldbox-<version>.jar
  mods/yumoai-<yumoai 版本>.jar
  mods/ApricityUI-neoforge-1.21.1-<aui 版本>.jar
  安装说明.md
  README.md
```

ArchiGenX 是客户端和服务端的必需依赖，不在上述 zip 内；安装时要另行下载 NeoForge 1.21.1 构建，放进各端的 `mods/`。

## 门禁

`G202-1` 版本三处一致，任一处不一致 workflow 必须红（不许警告放过）：

| 处 | 取法 |
| --- | --- |
| `build.gradle` 的 yumoai 坐标 | `com.yumo233:yumoai:X.Y.Z` |
| zip 里 yumoai jar 的文件名 | `mods/yumoai-X.Y.Z.jar`，且不许有第二个 yumoai jar |
| README / 安装说明写的 yumoai 版本 | 文中**每一处** `yumoai` 后面跟的版本号都必须等于 X.Y.Z |

ApricityUI 同样三处对齐（坐标 / zip 内文件名 / 文档）。

`G202-2` yumoai 源码版本必须等于 `build.gradle` 坐标：检出后读 `yumoai-src/gradle.properties`
的 `mod_version`，不等就红（同 `ci/visual/scenario/worldbox/prep-yumoai.sh` 的判据）。

`G202-3` ApricityUI jar 必须真的下来：HTTP 失败 / 0 字节 / 不是 zip 都算红，
**不许**回退到手工塞 jar、本地路径或仓库内文件。

`G202-4` worldbox jar 名必须等于 `worldbox-<version>.jar`（`-Pmod_version` 传进去的那个版本）。

## 不许做的事

- 不许把 yumoai / ApricityUI 的 jar 提交进仓库（能从源码与上游仓库重现，属临时产物）。
- 不许在 workflow 里把 yumoai 版本号写成字面量——唯一事实源是 `build.gradle`。
- 不许在 `build.yml` 之外再钉一份 yumoai 的 commit ref（ref 只从 `build.yml` 读）。
- 不许把 release 直接建成正式版：先 draft + prerelease，人看过再对外。
