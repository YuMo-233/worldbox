#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""云端判据：把 g104_war_gates.py 落下的 readings.json 读成人能看的一栏，并判红绿。

为什么单独一份：`tools/g104_war_gates.py measure` 只负责算，main 永远 return 0；
门禁要一个「非 0 即失败」的退出码，所以由这里读回读数、逐条打印、有问题就 exit 1。
判据口径与工具里 `measure_*` 完全一致（这里**只读不算**，一个阈值都不带）。

用法：
    python tools/g104_cloud_gate.py [readings.json]

退出码：0 全绿；1 有未通过项；2 readings.json 不存在（场景没跑完）。
"""
from __future__ import annotations

import json
import os
import sys

PASS = "通过"
DOUBT = "存疑"
FAIL = "未通过"
UNKNOWN = "未判定"


def load(path: str) -> dict:
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)


def fmt(value) -> str:
    if value is None:
        return "-"
    if isinstance(value, float):
        return ("%.3f" % value).rstrip("0").rstrip(".")
    return str(value)


def main(argv: list[str]) -> int:
    out_dir = os.environ.get("VB_OUT_DIR") or "build/cloud-war"
    default = os.path.join(os.environ.get("VB_SHOT_DIR") or os.path.join(out_dir, "shots"),
                           "readings.json")
    path = argv[1] if len(argv) > 1 else default
    if not os.path.exists(path):
        print("【失败】没有 readings.json：%s（场景没跑完/崩了）" % path, file=sys.stderr)
        return 2

    data = load(path)
    measured = data.get("measured") or {}
    lines: list[str] = []
    red: list[str] = []

    def say(text: str = "") -> None:
        print(text)
        lines.append(text)

    def verdict_of(gate: str) -> str:
        val = measured.get(gate) or {}
        return val.get("verdict") or ""

    def battle_verdicts() -> dict:
        val = measured.get("battle") or {}
        return val.get("verdicts") or {}

    say("# Item104 G168–G172 云端读数（%s）" % path)
    meta = data.get("meta") or {}
    if meta:
        say("meta: %s" % json.dumps(meta, ensure_ascii=False)[:400])
    say()

    # ---------------------------------------------------------------- G168
    g168 = measured.get("g168")
    if not g168:
        red.append("g168 没读数")
        say("G168 领土/战线（宣战前后）：【缺读数】")
    else:
        v = verdict_of("g168")
        say("G168 宣战前后窗口内纯红像素：前 %s → 后 %s（期望 0 → >0）｜全帧旁证 %s → %s｜scale=%s ｜判定 %s"
            % (fmt(g168.get("before_window_frontline_px")), fmt(g168.get("after_window_frontline_px")),
               fmt(g168.get("before_abs_frontline_px")), fmt(g168.get("after_abs_frontline_px")),
               fmt(g168.get("scale_px_per_block")), v or "无"))
        say("     差分：%s" % json.dumps(g168.get("diff") or {}, ensure_ascii=False)[:300])
        if v != PASS:
            red.append("g168 判定=%s" % (v or "无"))

    # ---------------------------------------------------------------- G171
    g171 = measured.get("g171")
    if not g171:
        red.append("g171 没读数")
        say("G171 军队行军（几何端点）：【缺读数】")
    else:
        v = verdict_of("g171")
        geo = g171.get("geometry") or {}
        say("G171 行军几何：基线 %s 格（开拍前已走 %s 格）｜线缩短 %s 格｜军队端位移 %s 格｜线长误差 %s｜终点钉住=%s｜判定 %s"
            % (fmt(geo.get("base_length_blocks")), fmt(geo.get("pre_march_blocks")),
               fmt(g171.get("tip_delta_blocks")), fmt(g171.get("army_move_blocks")),
               json.dumps(g171.get("length_error_blocks") or {}, ensure_ascii=False),
               fmt(g171.get("endpoint_fixed")), v or "无"))
        if geo.get("warning"):
            say("     警告：%s" % geo["warning"])
        if g171.get("why"):
            say("     未通过原因：%s" % g171["why"])
        for name in ("t0", "t1"):
            entry = geo.get(name) or {}
            if entry:
                say("     %s：marchq=%s 线长 %s 格（预期 %s）军队端到目标城 %s 格"
                    % (name, fmt(entry.get("marchq")), fmt(entry.get("length_blocks")),
                       fmt(entry.get("expected_length_blocks")), fmt(entry.get("from_to_front_blocks"))))
        if v != PASS:
            red.append("g171 判定=%s" % (v or "无"))

    # ---------------------------------------------------------------- G169/G170/G172 + 附加
    battle = measured.get("battle")
    if not battle:
        red.append("battle 没读数")
        say("G169/G170/G172 战斗： 【缺读数】")
    else:
        bv = battle_verdicts()
        noise = battle.get("g169_noise") or {}
        say("G169 血迹 2s→13s：2s %s px，13s %s px｜噪声基线 %s px｜stains(2s/13s)=%s/%s｜判定 %s"
            % (fmt(battle.get("blood_2s_px")), fmt(battle.get("blood_13s_px")),
               fmt(noise.get("baseline_diff_px")), fmt((battle.get("stains") or {}).get("s2")),
               fmt((battle.get("stains") or {}).get("s13")), bv.get("g169") or "无"))
        say("     基线判读：within_baseline=%s（13s 有 ≤ 基线的 1~2px 记存疑，不改判据）"
            % fmt(noise.get("within_baseline")))
        diag = battle.get("g170_diag") or {}
        say("G170 破城火焰：captured=%s｜火焰色带 px=%s（全帧 %s）｜热点 %s px｜年代 %ss｜三重条件(色带∩差分∩bbox)=%s"
            % (fmt(battle.get("captured")), fmt(battle.get("flame_px")), fmt(diag.get("flame_full_px")),
               fmt(battle.get("flame_hot_px")), fmt(diag.get("captured_age_s")), diag.get("state") or "-"))
        say("     flame_bbox=%s｜2s/13s/近景/遮挡帧火焰 px=%s/%s/%s/%s｜判定 %s"
            % (json.dumps(diag.get("flame_box") or battle.get("flame_box"), ensure_ascii=False),
               fmt(diag.get("flame_2s_px")), fmt(diag.get("flame_13s_px")),
               fmt(diag.get("flame_near_px")), fmt(diag.get("flame_occl_px")), bv.get("g170") or "无"))
        say("G172 近景不画战线、地上有血：近景纯红差分 %s px｜footprint 内血迹 %s px｜判定 %s"
            % (fmt(battle.get("near_frontline_diff_px")), fmt(battle.get("near_blood_px")), bv.get("g172") or "无"))
        say("三处血读数字典（bloodq / nearq / flameq / marchq / captured）：")
        for key in ("bloodq", "nearq", "flameq", "marchq", "capturedq"):
            say("     %-10s %s" % (key, json.dumps(battle.get(key) or {}, ensure_ascii=False)))
        fq = battle.get("flameq") or {}
        say("     flameq 明细：%s" % json.dumps(fq, ensure_ascii=False)[:400])
        say("遮挡组（新墙，footprint 内血迹必须 0 且 footprint 变化 ≥0.3）：%s"
            % json.dumps(battle.get("occl") or {}, ensure_ascii=False)[:400])
        say("叠加（同一帧 bloodq 与 nearq 不许同时 >0）：%s"
            % json.dumps(battle.get("overlay") or {}, ensure_ascii=False)[:300])
        for key in ("zfight", "zfight8"):
            if battle.get(key):
                say("%s（烧痕与地面贴合的抖动基线；frozen=true 才有效——两帧 alpha 一致才测得到抖动）：%s"
                    % (key, json.dumps(battle.get(key), ensure_ascii=False)[:300]))
        say("zfight 衰减时钟开关（两帧都必须 on，拍完关回 off）：%s"
            % json.dumps(battle.get("zfight_freeze") or {}, ensure_ascii=False)[:300])
        say("footprint：%s" % json.dumps(battle.get("footprint") or {}, ensure_ascii=False)[:300])

        for gate in ("g169", "g170", "g172"):
            v = bv.get(gate) or ""
            if v == FAIL or v == UNKNOWN or not v:
                red.append("%s 判定=%s" % (gate, v or "无"))
            elif v.startswith(DOUBT):
                say("     [注意] G169 记存疑：%s" % v)
        for gate in ("overlay", "zfight", "occl"):
            v = bv.get(gate)
            if v is None:
                continue
            if v != PASS:
                red.append("%s 判定=%s" % (gate, v))

    say()
    say("== 判定汇总：%d 项未通过 ==" % len(red))
    for item in red:
        say("  × %s" % item)

    with open(os.path.join(out_dir, "war-gate.txt"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as fh:
            fh.write("### Item104 战争视觉门禁：%s\n```\n%s\n```\n"
                     % ("通过" if not red else "未通过", "\n".join(lines)))

    return 0 if not red else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
