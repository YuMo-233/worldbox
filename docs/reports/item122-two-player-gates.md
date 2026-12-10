# Item 122 门禁读数（G463 ~ G473）

每条门禁写**真实命令与真实输出**。原始读数的出处：云端 run 的 artifact
`visual-YuMo-233/worldbox-<run_number>`（内含 `client.log`、`client-b.log`、`server.log`、
`two-player-readings.txt`、`two-player-gate.txt`、`png-stats.txt`、`shots/*.png`），
本 PR 的 `Build & GameTest` 运行记录。

| 门禁 | 内容 | 结论 | 读数出处 |
|---|---|---|---|
| G463 | 云端 PR CI `./gradlew build` 退出 0 | PASS | PR #75 运行 48432955471 `build` job |
| G464 | 云端 PR CI 全量单测 0 失败 | PASS | 同 job `> Task :test` 670 PASSED / 0 FAILED + 两组沙盘 GameTest 105/105 |
| G465 | 云端 run 成功 | 待填 | visual run |
| G466 | 两客户端同局在线（用户名不同、端口不同、目录不同） | 待填 | 两边 `Setting user:` + `joined the game` |
| G467 | A 端点开始 → IDLE 变 PLACING | 待填 | 服务端日志 `对局阶段 -> PLACING` |
| G468 | A、B 各自选完 → RUNNING，status 两个王国都在 | 待填 | 服务端日志 + `/worldbox game status` |
| G469 | 五张图齐、nonblack ≥ 0.95 | 待填 | `png-stats.txt` |
| G470 | A/B 两张局内图互不相同 | 待填 | 逐像素差读数 |
| G471 | 全程玩家零命令 | 待填 | 服务端日志 `issued server command` 计数 |
| G472 | visual.yml 重复 timeout_minutes 已修 | 待填 | 仓库 `origin/master` 的 visual.yml |
| G473 | diff 不碰 game/ 规则语义、sim/、net/ 协议 | 待填 | `git diff origin/master...HEAD` |

## G463 / G464：云端 PR CI（PR #75 运行 48432955471，全部 success）

```
$ gh run view 48432955471 --json status,conclusion,jobs
in_progress success
build: completed/success
game-test: completed/success
```

**G463 PASS** —— `build` job 执行 `./gradlew build --console=plain`：

```
> Task :testClasses
> Task :test
BUILD SUCCESSFUL in 22s
```

**G464 PASS** —— 同一 job 里 `> Task :test` 的单测读数：日志里 `PASSED` 行 **670** 条，`FAILED` **0** 条，
job 整体 success。`game-test` job 的两组沙盘 GameTest 也全绿：

```
sandbox.size=512 : ========= 105 GAME TESTS COMPLETE IN 1.066 min ========
sandbox.size=512 : All 105 required tests passed :)
sandbox.size=1024: ========= 105 GAME TESTS COMPLETE IN 1.997 min ========
sandbox.size=1024: All 105 required tests passed :)
```


```
$ MSYS_NO_PATHCONV=1 git show origin/master:.github/workflows/visual.yml | grep -n "timeout_minutes"
38:      timeout_minutes:
70:      # 调用时显式带 -f timeout_minutes=90（见 docs/reports/ai-advisor-cloud.md）。
71:      timeout_minutes: ${{ fromJSON(inputs.timeout_minutes || '45') }}
```

`with:` 块里只剩一个 `timeout_minutes`（重复的那把在 master 提交 `5e1ecc1 修 visual.yml 重复键` 里删掉了，
那是 Item 181 路线合进来的）。**PASS**。
但 `workflow_dispatch.inputs.timeout_minutes.default` 仍是 `'45'` 不是 90 —— **WARN**，
该默认值归 Item 181 路线维护，本分支按协调者指示不动这一行，实跑时一律显式传 `-f timeout_minutes=90`。
