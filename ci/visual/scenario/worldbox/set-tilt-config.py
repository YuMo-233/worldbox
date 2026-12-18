#!/usr/bin/env python3
"""把 worldbox-common.toml 里的俯瞰视角倾角两项改成给定值（只改这两行，保留注释与其余配置）。

NeoForge 的 toml 是按段写的（[sandbox] / [sim] / ...），键名是叶子名（overviewTiltPitch），
所以不能按 "sandbox.overviewTiltPitch" 平铺去匹配；这里按「= 左边的最后一段 == 键名」定位。
"""
import pathlib
import sys


def main() -> int:
    if len(sys.argv) != 5:
        print("用法: set-tilt-config.py <toml> <pitch> <yaw> <读数文件>", file=sys.stderr)
        return 2
    cfg = pathlib.Path(sys.argv[1])
    pitch, yaw = sys.argv[2], sys.argv[3]
    readings = pathlib.Path(sys.argv[4])
    lines = cfg.read_text(encoding="utf-8").splitlines(keepends=True)

    def patch(key: str, value: str) -> bool:
        for i, line in enumerate(lines):
            stripped = line.strip()
            if not stripped or stripped.startswith("#") or "=" not in stripped:
                continue
            leaf = stripped.split("=", 1)[0].strip().split(".")[-1]
            if leaf != key:
                continue
            indent = line[: len(line) - len(line.lstrip())]
            eol = "\n" if line.endswith("\n") else ""
            lines[i] = f"{indent}{leaf} = {value}{eol}"
            return True
        return False

    if not patch("overviewTiltPitch", pitch) or not patch("overviewTiltYaw", yaw):
        print(f"【配置写入失败】{cfg} 里找不到 overviewTiltPitch / overviewTiltYaw", file=sys.stderr)
        with readings.open("a", encoding="utf-8") as fh:
            fh.write("【配置写入失败】找不到 overviewTiltPitch / overviewTiltYaw\n")
            fh.write("".join(lines[:80]))
        return 1

    cfg.write_text("".join(lines), encoding="utf-8")
    out = [ln for ln in lines if ln.strip().split("=", 1)[0].strip().split(".")[-1] in ("overviewTiltPitch", "overviewTiltYaw")]
    text = "".join(out)
    with readings.open("a", encoding="utf-8") as fh:
        fh.write(text)
    print(text, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
