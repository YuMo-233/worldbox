#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Item 442 A方案：把 ArchiGenX fat jar 里 ai/onnxruntime/ 开头的条目整段剥掉，确定性重打包。

用法：python3 scripts/repack_archigenx.py <输入.jar> <输出.jar>

为什么剥除而不是重定位：重定位（PR #282/#286）改的是类名，JNI 桥接库（.dll/.so）里的
Java_ai_onnxruntime_* 静态符号改不到，实测生成全挂（UnsatisfiedLinkError）。剥掉之后
FQN 不变，运行期直接共享 yumoai 带的那份 onnxruntime（com.microsoft.onnxruntime:onnxruntime,
单 jar 自带全平台 native），JNI 符号天然对上。

确定性：条目按名排序；时间戳固定 1980-01-01 00:00:00（ZIP 纪元下限）；逐条目保留原压缩
方式（STORED 仍 STORED、DEFLATED 仍 DEFLATED）与外部属性。同样输入 -> 字节相同输出；
脚本自身把重打包做两遍并比对 SHA-256 验证这一点。

断言（任一不满足即非零退出，CI 直接红）：
  A1 输出 jar 内不存在任何以 ai/onnxruntime/ 开头的条目；
  A2 输入 jar 的每个条目：ai/onnxruntime/ 开头的被剥掉，其余原样保留（条目集合相等）；
  A3 ArchiGenX 自有条目（com/archigenx/、data/archigenx/、assets/archigenx/ 前缀）
     数量剥除前后一致；
  A4 两次重打包产物 SHA-256 相同（确定性）。
"""
import hashlib
import sys
import zipfile
from pathlib import Path

STRIP_PREFIX = "ai/onnxruntime/"
OWN_PREFIXES = ("com/archigenx/", "data/archigenx/", "assets/archigenx/")
FIXED_DATE_TIME = (1980, 1, 1, 0, 0, 0)


def repack(src: Path, dst: Path) -> dict:
    """读 src、剥掉 ai/onnxruntime/*、按确定性规则写 dst。返回统计。"""
    with zipfile.ZipFile(src) as zin:
        names = zin.namelist()
        stripped = [n for n in names if n.startswith(STRIP_PREFIX)]
        kept = sorted(n for n in names if not n.startswith(STRIP_PREFIX))
        with zipfile.ZipFile(dst, "w") as zout:
            for name in kept:
                info = zin.getinfo(name)
                data = zin.read(name)
                new = zipfile.ZipInfo(filename=name, date_time=FIXED_DATE_TIME)
                new.compress_type = info.compress_type
                new.external_attr = info.external_attr
                new.create_system = info.create_system
                zout.writestr(new, data)
    return {"total": len(names), "kept": len(kept), "stripped": len(stripped)}


def sha256_of(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def count_prefix(names, prefix: str) -> int:
    return sum(1 for n in names if n.startswith(prefix))


def fail(msg: str) -> None:
    print("[repack] ::error:: " + msg, flush=True)
    sys.exit(1)


def main() -> None:
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(2)
    src, dst = Path(sys.argv[1]), Path(sys.argv[2])
    if not src.is_file():
        fail(f"输入 jar 不存在：{src}")

    stats = repack(src, dst)
    out_names = zipfile.ZipFile(dst).namelist()

    # 输入侧条目集合（含重复名按出现次数计）
    with zipfile.ZipFile(src) as zin:
        in_names = zin.namelist()
    expected_kept = sorted(n for n in in_names if not n.startswith(STRIP_PREFIX))

    print(f"[repack] 输入条目总数：{stats['total']}")
    print(f"[repack] 剥掉 {STRIP_PREFIX}* 条目：{stats['stripped']}")
    print(f"[repack] 保留条目：{stats['kept']}")
    for p in OWN_PREFIXES:
        before = count_prefix(in_names, p)
        after = count_prefix(out_names, p)
        print(f"[repack] 自有条目 {p}* 剥除前={before} 剥除后={after}")
        if before != after:
            fail(f"自有条目 {p}* 数量不一致：剥除前 {before}，剥除后 {after}")
    # 报告项（不判失败）：其他带 onnxruntime 字样的条目、module-info 是否存在
    others = [n for n in out_names if "onnxruntime" in n.lower()]
    if others:
        print(f"[repack] 注意：输出 jar 仍有 {len(others)} 个含 onnxruntime 字样的条目（非 ai/onnxruntime/ 前缀），前 5 个：{others[:5]}")
    if "module-info.class" in out_names:
        print("[repack] 注意：输出 jar 含 module-info.class（自动模块假设不成立，需人工复核）")

    # A1：产物不得有任何 ai/onnxruntime/ 条目
    leftovers = [n for n in out_names if n.startswith(STRIP_PREFIX)]
    if leftovers:
        fail(f"断言 A1 失败：输出 jar 仍有 {len(leftovers)} 个 ai/onnxruntime/ 条目，例：{leftovers[:5]}")
    print("[repack] 断言 A1 通过：输出 jar 无任何 ai/onnxruntime/ 条目")

    # A2：非剥除条目集合与输入一致（原样保留）
    if sorted(out_names) != expected_kept:
        missing = set(expected_kept) - set(out_names)
        extra = set(out_names) - set(expected_kept)
        fail(f"断言 A2 失败：条目集合不一致 missing={sorted(missing)[:5]} extra={sorted(extra)[:5]}")
    print("[repack] 断言 A2 通过：除 ai/onnxruntime/ 外条目与输入完全一致")

    # A4：确定性——同一输入再打包一遍，SHA-256 必须相同
    dst2 = dst.with_suffix(dst.suffix + ".determinism-check")
    repack(src, dst2)
    sha1, sha2 = sha256_of(dst), sha256_of(dst2)
    dst2.unlink()
    if sha1 != sha2:
        fail(f"断言 A4 失败：两次重打包 SHA-256 不同 {sha1} != {sha2}")
    print(f"[repack] 断言 A4 通过：两次重打包字节相同 sha256={sha1}")

    size = dst.stat().st_size
    print(f"[repack] 产物：{dst} entries={len(out_names)} size={size} sha256={sha1}")


if __name__ == "__main__":
    main()
