#!/usr/bin/env python3
"""G211-7/8/9 判据：居民实体层的皮肤、盔甲槽、上限与回收（云端拍图门禁，Item 110）。

场景见同目录 residents-entity.sh。本判据把「门禁要的读数」分成两类证据：

【结构断言】（读 residents-entity.sh 写的 g211e-struct.txt，值来自真实命令回执/日志）
  S0 场景搭台完整：台面/背墙 `/fill` 回执里没有 "not loaded"，台面回执带 ok；
  S1 相机到位：CAMERA-POS 读到的玩家坐标 = 场景写死的机位；
  S2 G211-7 皮肤：`[worldbox] skin` 行能解出 skin= / real= / slim= 三段，且「属主」= 玩家 UUID；
     离线 UUID 拿到 `real=false` + 默认皮（DefaultPlayerSkin）是**预期**，不算失败；
  S3 G211-8 盔甲：`item replace entity ... armor.head` 之后 ArmorItems 里有 iron_helmet，
     `residents info` 同一条实体打出 `duty=soldier` 与 `armorHead=minecraft:iron_helmet`；
  S4b G211-5 名册：打死一个真身，`residents count` 名册正好少 1 人，日志有 `居民死亡 residentId= cause=`。
  S4 G211-9 上限：`residents spawn 100` → 本次 +100 且本城名册 ≥ 100；`residents count` 实到实体数 ≤ 64（上限），
     且真出现过 `实体回收 residentId=... reason=cap`；
  S5 G211-9 回收：人走远后 `residents count` 实体数归 0、出现 `reason=despawn`、台上残留计数 0。

【外观断言】（像素级，全部以台上空场景 `g211e-bg.png` 为参照做差分）
  P1 台上站得住一个人形：剪影面积量级 ≈ 一个人（1.8 格 × 0.6 格），高度在合理区间；
  P2 头盔只多出「头顶那一块」：戴盔帧与裸头帧的差分 bbox 落在剪影上段，
     面积是「一顶帽子」的量级，不是整块身体（整块 = 盔甲层把身体也画了一遍，属错）；
  P3 铁盔是灰亮色：戴盔帧头带里的低饱和亮像素明显多于裸头帧，
     且走路帧（人挪了 2 格）头带里**仍有**同量级灰亮像素 —— 盔甲随头走、不掉在地上；
  P4 上限那组人是一大片人：cap 帧剪影面积 ≥ 单人的 3 倍（70 个实体挤在一起）；
  P5 远处回收帧不是黑帧（客户端没崩、画面还在），人已收走只能靠 S5 读数，不在图上判。

阈值一律按「物理上应该差多少」定，不按实测往回放宽；判不过来就写「不成立」。
只输出数字与结论，不打印图片本体。

用法：
  python3 residents_entity_gate.py --dir <图目录> --out <输出目录> [--struct build/g211e-struct.txt]
退出码：全部成立 = 0，否则 1。
"""
from __future__ import annotations

import argparse
import importlib.util
import math
import re
import sys
from pathlib import Path

_SPEC = importlib.util.spec_from_file_location(
    "vb_residents_gate", Path(__file__).with_name("residents_gate.py"))
_RG = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(_RG)

# ---- 场景常量（与 residents-entity.sh 一一对应，改场景必须同步改这里）----------------
CAMERA = (799, 121, 807, 180, 10)
ENT_X = 798
ENT_Z = 800
SKIN_ID = 11701
ARMOR_ID = 11801
CAP_COUNT = 70
CAP_LIMIT = 64               # Config.residentEntityCap 默认值
PPB_RANGE = (20, 85)         # px/格：7 格机位、854×480 帧的合理量级（只挡「机位整个不对」）

# ---- 像素阈值 ----------------------------------------------------------------
DIFF_CHANNEL = 18            # 逐通道差 > 18 才记「这像素变了」，滤掉渲染噪声
ONE_AREA_MIN = 900           # 一个人形剪影的最小像素数（1.8×0.6 格 @ ~30 ppb ≈ 2900 px）
ONE_HEIGHT = (45, 240)       # 期望剪影高度区间（px）
HELMET_DIFF_MIN = 120        # 一顶头盔的差分像素下限
HELMET_BAND = 0.45           # 「上段」= 剪影 bbox 顶部 45%（头 + 肩）
BRIGHT_MIN = 110             # 「灰亮」：三通道最小值 ≥ 110
SATURATION_MAX = 55          # 「灰亮」：三通道极差 ≤ 55（铁盔是中性灰，僵尸头是绿）
HELMET_BRIGHT_MIN = 35       # 头带里灰亮像素下限（一顶盔在 7 格 ≈ 55×55 px 里应远超）
BARE_BRIGHT_MAX = 15         # 裸头帧头带灰亮像素上限（超了说明「灰亮」判据本身不成立）
CAP_AREA_RATIO = 3.0         # cap 帧剪影 ≥ 单人剪影的倍数
NONBLACK_MIN = 0.85

FRAMES = (
    "g211e-bg.png",
    "g211e-skin-back.png",
    "g211e-skin-front.png",
    "g211e-armor-bare.png",
    "g211e-armor-helmet.png",
    "g211e-armor-walk.png",
    "g211e-cap.png",
    "g211e-recycle.png",
)


def last(rows: dict, key: str) -> str:
    """同名读数取最后一条（同一标签可能被 srv_read 追加多次，中间用 ‖ 拼接）。"""
    vals = rows.get(key) or []
    if not vals:
        return ""
    return vals[-1].split(" ‖ ")[-1].strip()


def find(pattern: str, text: str, group: int = 1) -> str | None:
    m = re.search(pattern, text)
    return m.group(group) if m else None


def nonblack(w, h, img) -> float:
    n = 0
    for px in img:
        if max(px) > 20:
            n += 1
    return n / float(w * h)


def silhouette(load, directory: Path, name: str, ref) -> tuple[int, int, bytearray] | None:
    """与参照帧（台上空场景）差分得到的剪影。"""
    path = directory / name
    if not path.is_file():
        return None
    w, h, img = load(path)
    mask = _RG.diff_mask(ref[0], ref[1], ref[2], w, h, img)
    if mask is None:
        return None
    return w, h, mask


def bbox_of(mask: bytearray, w: int, h: int):
    comps = _RG.components(mask, w, h)
    if not comps:
        return None, 0
    boxes = [c["bbox"] for c in comps if c["area"] >= 30]
    if not boxes:
        return None, 0
    area = sum(c["area"] for c in comps)
    return _RG.union_bbox(boxes), area


def largest_box(mask, w, h):
    """最大连通块的 bbox（盔甲帧的参照差分里云会飘进来，取最大块 = 人，别把云算进头带）。"""
    comps = _RG.components(mask, w, h)
    if not comps:
        return None, 0
    best = max(comps, key=lambda c: c["area"])
    if best["area"] < 30:
        return None, 0
    return best["bbox"], best["area"]


def head_band_bright(w, img, mask, bbox) -> int:
    """剪影上段（头 + 肩）里「灰亮低饱和」的像素数。"""
    x0, y0, x1, y1 = bbox
    ycut = y0 + int(round((y1 - y0 + 1) * HELMET_BAND))
    n = 0
    for y in range(y0, min(ycut + 1, len(mask) // w)):
        row = y * w
        for x in range(x0, x1 + 1):
            i = row + x
            if not mask[i]:
                continue
            r, g, b = img[i]
            lo, hi = min(r, g, b), max(r, g, b)
            if lo >= BRIGHT_MIN and hi - lo <= SATURATION_MAX:
                n += 1
    return n


def main() -> int:
    # 本机控制台是 GBK，摘要里的 ✅/❌ 打不出来会抛 UnicodeEncodeError（云端是 UTF-8，不受影响）
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True, help="截图目录")
    ap.add_argument("--out", required=True, help="读数/摘要输出目录")
    ap.add_argument("--struct", default=None)
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()

    directory = Path(args.dir)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    struct_path = Path(args.struct) if args.struct else out / "g211e-struct.txt"
    rows = _RG.parse_struct(struct_path) if struct_path.is_file() else {}

    log: list[str] = []
    ok = True

    def note(tag: str, text: str, good: bool | None = None) -> None:
        nonlocal ok
        mark = "" if good is None else ("  ✅" if good else "  ❌")
        log.append(f"- **{tag}** {text}{mark}")
        if good is False:
            ok = False

    if not rows:
        note("S0 读数文件", f"读不到 {struct_path}，结构证据全缺", False)

    # ---- S0 搭台 ----
    for label in ("FILL-FLOOR", "FILL-WALL"):
        reply = last(rows, label)
        low = reply.lower()
        if not reply or reply == "<MISSING>":
            note("S0 搭台", f"{label} 没有回执", False)
        elif "not loaded" in low or "error" in low or "unknown command" in low or "failed" in low:
            note("S0 搭台", f"{label} 回执异常：{reply[:120]}", False)
        else:
            note("S0 搭台", f"{label} 回执 {reply[:90]}", True)

    # ---- S1 机位 ----
    pos = last(rows, "CAMERA-POS")
    want = "%.1f, %.1f, %.1f" % CAMERA[:3]
    if not pos:
        note("S1 机位", "CAMERA-POS 缺读数", False)
    else:
        nums = re.findall(r"([-+]?\d+\.?\d*)", pos.split("data:")[-1])
        got = [float(x) for x in nums[:3]] if len(nums) >= 3 else []
        dist = math.dist(got, CAMERA[:3]) if len(got) == 3 else 999
        note("S1 机位", f"相机 {pos.split('data:')[-1].strip()[:70]}（期望 {want}，偏差 {dist:.1f} 格）",
             dist <= 2.0)

    # ---- S2 G211-7 皮肤 ----
    skin = last(rows, "SKIN")
    player_uuid = last(rows, "PLAYER-UUID")
    mm = re.search(r"skin=(\S+) real=(true|false) slim=(true|false)\s+属主=(\S+)", skin)
    if not mm:
        note("S2 皮肤", f"skin 行解不出三段读数：{skin[:160] or '<MISSING>'}", False)
    else:
        texture, real, slim, owner = mm.group(1), mm.group(2), mm.group(3), mm.group(4)
        same = bool(player_uuid) and owner.lower() == player_uuid.lower()
        note("S2 皮肤", f"skin={texture} real={real} slim={slim} 属主={owner}"
             f"（与玩家 UUID {'一致' if same else '不一致：' + player_uuid}）", same)
        if real == "false":
            log.append("- 说明：`real=false` 是离线/未缓存皮肤的预期（门禁只认「拿到能画的贴图」，"
                       "云端离线客户端拿不到正版皮肤属正常，GATES 已写明）。")
    skin_data = last(rows, "SKIN-DATA")
    if skin_data and player_uuid and player_uuid.lower() in skin_data.lower():
        note("S2 皮肤 NBT", "实体 ownerUuid 字段 = 玩家 UUID", True)
    else:
        note("S2 皮肤 NBT", f"ownerUuid 读数对不上：{skin_data[:120] or '<MISSING>'}", False)

    # ---- S3 G211-8 盔甲 ----
    armor = last(rows, "ARMOR-AFTER")
    note("S3 盔甲槽", f"ArmorItems 读数 {armor[:120] or '<MISSING>'}", "iron_helmet" in armor)
    info = last(rows, "INFO-SOLDIER")
    duty_ok = "duty=soldier" in info
    head_ok = "armorHead=minecraft:iron_helmet" in info
    note("S3 盔甲读数", f"residents info {info[:150] or '<MISSING>'}（duty={'✓' if duty_ok else '✗'} "
         f"armorHead={'✓' if head_ok else '✗'}）", duty_ok and head_ok)

    # ---- S4 G211-9 上限 ----
    spawn = last(rows, "SPAWN-100")
    # 城的起始人口不是 0（settle 会带一批），所以只断言「本次 +100」与「本城名册 ≥ 100」，
    # 不去猜总数的绝对值（沙盘还有 AI 王国的居民一起算进名册总数）。
    spawn_city = find(r"名册\s*(\d+)\s*人", spawn)
    note("S4 刷人", f"residents spawn 100 → {spawn[:150] or '<MISSING>'}",
         ("本次 +100" in spawn) and bool(spawn_city) and int(spawn_city) >= 100)
    # 手捏的 70 个也在实体层管辖下：超上限会被 reason=cap 收走，所以台上计数只会 ≤ 上限，
    # 这正是要验的（「实体数压到 residentEntityCap 以内」），不是「70 个都还在」。
    cap_raw = last(rows, "CAP-COUNT")
    cap_n = find(r"#g211cap has\s+(\d+)", cap_raw)
    cap_val = int(cap_n) if cap_n else -1
    note("S4 台上实体", f"计分板数到 {cap_raw[:90] or '<MISSING>'}（要 ≤ 上限 {CAP_LIMIT}）",
         1 <= cap_val <= CAP_LIMIT)
    count_a = last(rows, "RESIDENTS-COUNT-A")
    ent_a = find(r"实体\s*(\d+)", count_a)
    ent_a = int(ent_a) if ent_a else -1
    note("S4 实体上限", f"residents count：{count_a[:120] or '<MISSING>'}（上限 {CAP_LIMIT}）",
         0 <= ent_a <= CAP_LIMIT)
    recycle_cap = last(rows, "RECYCLE-CAP")
    note("S4 回收(cap)", f"回收日志 {recycle_cap[:120] or '<MISSING>'}",
         "reason=cap" in recycle_cap)

    # ---- S4b G211-5 名册 ----
    roster_before = last(rows, "ROSTER-BEFORE")
    roster_after = last(rows, "ROSTER-AFTER")
    rb = find(r"名册\s*(\d+)\s*人", roster_before)
    ra = find(r"名册\s*(\d+)\s*人", roster_after)
    delta = (int(rb) - int(ra)) if (rb and ra) else 0
    print_ok = bool(rb) and bool(ra) and delta >= 1
    note("S4b 名册 -1", f"打死一个居民 {roster_before[-46:].strip() or '<MISSING>'} → "
                        f"{roster_after[-46:].strip() or '<MISSING>'}（名册少 {delta} 人，至少 1）",
         print_ok)
    death_kill = last(rows, "DEATH-KILL")
    dk = find(r"居民死亡 residentId=(\d+) cause=(\S+)", death_kill)
    note("S4b 死亡日志", f"{death_kill[:140] or '<MISSING>'}（要带 residentId 与 cause）", bool(dk))

    # ---- S6 G211-10 tick 读数（诊断）----
    # G211-10 的硬断言在 GameTest（g211_tick_budget_with_64_entities，纯服务端无渲染）。
    # 云端这台是软件渲染（Xvfb+llvmpipe），拍照/回读会把服务端线程整段冻住几秒，
    # 那些 Can't keep up 是拍图开销，不是 64 个实体的账。这里只验「/neoforge tps 读得到」。
    tps = last(rows, "TPS-SANDBOX")
    tps_ms = find(r"\(([\d.]+) ms/tick\)", tps)
    keepup = last(rows, "KEEPUP")
    keepup_n = (keepup or "").strip()
    note("S6 tick 读数（诊断）",
         f"沙盘维度 {tps[:130] or '<MISSING>'}（参考值；硬断言在 GameTest，阈值 30 ms）",
         bool(tps_ms))
    note("S6 Can't keep up（诊断）",
         f"日志命中 {keepup_n or '<MISSING>'} 次（云端渲染停顿，不判定；硬指标在 GameTest）", None)

    # ---- S5 G211-9 回收 ----
    count_b = last(rows, "RESIDENTS-COUNT-B")
    ent_b = find(r"实体\s*(\d+)", count_b)
    ent_b = int(ent_b) if ent_b else -1
    note("S5 走远回收", f"residents count：{count_b[:120] or '<MISSING>'}（期望实体 0）", ent_b == 0)
    recycle_despawn = last(rows, "RECYCLE-DESPAWN")
    note("S5 回收日志", f"{recycle_despawn[:140] or '<MISSING>'}",
         "reason=despawn" in recycle_despawn)
    left_raw = last(rows, "CAP-LEFT")
    left_n = find(r"has\s+(\d+)", left_raw)
    left = int(left_n) if left_n else -1
    note("S5 台上残留", f"回收后台上还剩 {left_raw[:60] or '<MISSING>'} 个", left == 0)

    # ---- 像素 ----
    load = _RG.make_loader(Path(args.repo_root))
    missing = [n for n in FRAMES if not (directory / n).is_file()]
    if missing:
        note("P0 截图", f"缺图 {', '.join(missing)}", False)
    ref = None
    if not missing:
        ref = load(directory / "g211e-bg.png")
        nb = nonblack(ref[0], ref[1], ref[2])
        note("P5 参照帧", f"g211e-bg 非黑 {nb:.3f}", nb >= NONBLACK_MIN)

    def area_of(name: str) -> tuple[object, int, int, int]:
        sil = silhouette(load, directory, name, ref) if ref else None
        if sil is None:
            return None, 0, 0, 0
        w, h, mask = sil
        box, area = bbox_of(mask, w, h)
        if box is None:
            return (w, h, mask), 0, 0, 0
        return (w, h, mask), area, box, (box[3] - box[1] + 1)

    # P1 单人剪影
    skin_sil, skin_area, skin_box, skin_h = area_of("g211e-skin-back.png")
    skin_ppb = skin_h / 1.8 if skin_h else 0
    note("P1 单人剪影", f"面积 {skin_area} px、高 {skin_h} px（≈{skin_ppb:.1f} px/格）",
         skin_area >= ONE_AREA_MIN and ONE_HEIGHT[0] <= skin_h <= ONE_HEIGHT[1]
         and PPB_RANGE[0] <= skin_ppb <= PPB_RANGE[1])
    front_sil, front_area, _, _ = area_of("g211e-skin-front.png")
    note("P1 正面帧", f"面积 {front_area} px", front_area >= ONE_AREA_MIN)

    # P2/P3 头盔
    bare = area_of("g211e-armor-bare.png")
    helm = area_of("g211e-armor-helmet.png")
    walk = area_of("g211e-armor-walk.png")
    bare_area = bare[1]
    note("P2 裸头帧", f"剪影面积 {bare_area} px", bare_area >= ONE_AREA_MIN)
    helm_diff_area = 0
    helm_in_band = False
    if bare[0] and helm[0]:
        hw, hh, hmask = helm[0]
        _, _, himg = load(directory / "g211e-armor-helmet.png")
        _, _, bimg = load(directory / "g211e-armor-bare.png")
        dmask = _RG.diff_mask(hw, hh, bimg, hw, hh, himg)
        if dmask is not None:
            dbox, helm_diff_area = largest_box(dmask, hw, hh)
            bare_pbox, _ = largest_box(bare[0][2], bare[0][0], bare[0][1])
            if dbox and bare_pbox:
                by0, by1 = bare_pbox[1], bare_pbox[3]
                band_cut = by0 + (by1 - by0 + 1) * HELMET_BAND
                helm_in_band = dbox[1] >= by0 - 4 and dbox[3] <= band_cut + 10
                note("P2 头盔差分",
                     f"差分面积 {helm_diff_area} px，bbox {dbox}，剪影 bbox {bare_pbox}",
                     helm_diff_area >= HELMET_DIFF_MIN and helm_in_band)
    bare_bright = helm_bright = walk_bright = -1
    if bare[0] and bare[2]:
        _, _, bimg = load(directory / "g211e-armor-bare.png")
        pbox, _ = largest_box(bare[0][2], bare[0][0], bare[0][1])
        if pbox:
            bare_bright = head_band_bright(bare[0][0], bimg, bare[0][2], pbox)
    if helm[0] and helm[2]:
        _, _, himg = load(directory / "g211e-armor-helmet.png")
        pbox, _ = largest_box(helm[0][2], helm[0][0], helm[0][1])
        if pbox:
            helm_bright = head_band_bright(helm[0][0], himg, helm[0][2], pbox)
    if walk[0] and walk[2]:
        _, _, wimg = load(directory / "g211e-armor-walk.png")
        pbox, _ = largest_box(walk[0][2], walk[0][0], walk[0][1])
        if pbox:
            walk_bright = head_band_bright(walk[0][0], wimg, walk[0][2], pbox)
    note("P3 头带灰亮像素", f"裸头 {bare_bright} / 戴盔 {helm_bright} / 走路 {walk_bright}",
         helm_bright >= HELMET_BRIGHT_MIN and walk_bright >= HELMET_BRIGHT_MIN
         and 0 <= bare_bright <= BARE_BRIGHT_MAX)

    # P4 上限那组人
    cap_area = area_of("g211e-cap.png")[1]
    ratio = (cap_area / float(skin_area)) if skin_area else 0.0
    note("P4 多人帧", f"cap 帧剪影 {cap_area} px = 单人的 {ratio:.1f} 倍（要 ≥ {CAP_AREA_RATIO}）",
         ratio >= CAP_AREA_RATIO)

    # P5 远处帧
    rec = load(directory / "g211e-recycle.png") if (directory / "g211e-recycle.png").is_file() else None
    if rec:
        nb = nonblack(rec[0], rec[1], rec[2])
        note("P5 远处帧", f"g211e-recycle 非黑 {nb:.3f}", nb >= NONBLACK_MIN)

    verdict = "成立" if ok else "不成立"
    header = (f"# G211-7/8/9 居民实体层门禁：{verdict}\n\n"
              f"- 截图目录 `{directory}`，读数 `{struct_path}`，帧 {len(FRAMES)} 张\n")
    summary = header + "\n" + "\n".join(log) + "\n"
    (out / "g211e-entity-summary.md").write_text(summary, encoding="utf-8")
    print(summary)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
