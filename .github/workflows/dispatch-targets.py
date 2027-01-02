#!/usr/bin/env python3
"""build.yml workflow_dispatch 定向 GameTest 的目标校验与 Gradle 参数生成。

plan 子命令：读取环境变量 TARGETS_JSON，校验后把 enabled / matrix 写进 GITHUB_OUTPUT。
args 子命令：读取环境变量 GRADLE_ARGS_JSON，输出 NUL 分隔的 Gradle 参数（bash mapfile -d '' 读取）。

设计约束：
  - 只做白名单映射：JSON 字段 -> build.gradle 的 gameTestServer run 明确接住的 -D 属性；
  - 参数只以 argv 数组传递，不拼 shell 字符串、不 eval；
  - 所有字段先校验再进矩阵，非法输入在 dispatch-plan job 秒级失败，不浪费 runner；
  - 这里只做语法/取值校验，测试语义仍以 Java 用例为准（取值表变更时同步改下方常量）。
"""

from __future__ import annotations

import json
import os
import re
import sys

MAX_TARGETS = 32

# 与 src/main/java/com/yumo233/worldbox/gametest 下的 switch / 校验保持一致。
LIVING_CASES = {"default", "disasters", "spectator"}
LIVING_CHOICES = {"paired", "control", "pause"}
POPULATIONS = {
    "100",
    "1000",
    "10000",
    "formula",
    "formula:100",
    "formula:1000",
    "formula:10000",
}
SANDBOX_SIZES = {"512", "1024"}

# JSON 字段 -> Gradle -D 键。仅收 build.gradle 的 gameTestServer run 显式转发的属性。
PROP_FIELDS = (
    ("living_case", "worldbox.living.case"),
    ("living_population", "worldbox.living.population"),
    ("living_choice", "worldbox.living.choice"),
    ("trial_life_seed", "worldbox.trialLife.seed"),
    ("trial_life_baseline_days", "worldbox.trialLife.baselineDays"),
    ("trial_life_observer", "worldbox.trialLife.observer"),
)
ALLOWED_FIELDS = {"ns", "sandbox"} | {name for name, _ in PROP_FIELDS}
NS_RE = re.compile(r"[a-z0-9][a-z0-9_.-]{0,63}")
INT_RE = re.compile(r"-?[0-9]+")
DIGITS_RE = re.compile(r"[0-9]+")
ALLOWED_ARG_PREFIXES = (
    "-Dworldbox.gameTestNamespace=",
    "-Dworldbox.living.",
    "-Dworldbox.trialLife.",
    "-Dsandbox.size=",
)
SENTINEL_MATRIX = [
    {
        "id": "disabled",
        "label": "disabled",
        "ns": "",
        "profile": "1024",
        "args_json": "[]",
    }
]


class TargetError(ValueError):
    pass


def _text(value, field, idx):
    if not isinstance(value, str):
        raise TargetError(f"第 {idx} 项 {field} 必须是字符串，收到 {type(value).__name__}")
    text = value.strip()
    if not text:
        raise TargetError(f"第 {idx} 项 {field} 不能为空")
    return text


def _integer(value, field, idx):
    if isinstance(value, bool):
        raise TargetError(f"第 {idx} 项 {field} 必须是整数，收到布尔值")
    if isinstance(value, int):
        return value
    if isinstance(value, str) and INT_RE.fullmatch(value.strip()):
        return int(value.strip())
    raise TargetError(f"第 {idx} 项 {field} 必须是整数，收到 {value!r}")


def _normalize_field(field, value, idx):
    if field == "living_case":
        text = _text(value, field, idx)
        if text not in LIVING_CASES:
            raise TargetError(
                f"第 {idx} 项 living_case={text!r} 不支持；可选：{', '.join(sorted(LIVING_CASES))}"
            )
        return text

    if field == "living_choice":
        text = _text(value, field, idx)
        if text not in LIVING_CHOICES:
            raise TargetError(
                f"第 {idx} 项 living_choice={text!r} 不支持；可选：{', '.join(sorted(LIVING_CHOICES))}"
            )
        return text

    if field == "living_population":
        if isinstance(value, bool):
            raise TargetError(f"第 {idx} 项 living_population 不能是布尔值")
        if isinstance(value, int):
            text = str(value)
        else:
            text = _text(value, field, idx)
        if text not in POPULATIONS:
            raise TargetError(
                f"第 {idx} 项 living_population={text!r} 不支持；可选：{', '.join(sorted(POPULATIONS))}"
            )
        return text

    if field == "trial_life_seed":
        number = _integer(value, field, idx)
        if not -(2**63) <= number <= 2**63 - 1:
            raise TargetError(f"第 {idx} 项 trial_life_seed 超出 Java long 范围：{number}")
        return str(number)

    if field == "trial_life_baseline_days":
        number = _integer(value, field, idx)
        # TrialLifeGameTest：baselineDays 必须落在 1..SPLIT_DEADLINE（当前 120）。
        if not 1 <= number <= 120:
            raise TargetError(f"第 {idx} 项 trial_life_baseline_days 必须在 1..120，收到 {number}")
        return str(number)

    if field == "trial_life_observer":
        if isinstance(value, bool):
            return "true" if value else "false"
        text = _text(value, field, idx).lower()
        if text not in {"true", "false"}:
            raise TargetError(f"第 {idx} 项 trial_life_observer 只接受 true / false，收到 {value!r}")
        return text

    raise TargetError(f"内部错误：未处理的字段 {field}")


def _normalize_sandbox(value, idx):
    number = _integer(value, "sandbox", idx)
    text = str(number)
    if text not in SANDBOX_SIZES:
        raise TargetError(
            f"第 {idx} 项 sandbox={value!r} 不支持；定向入口只开放 {' / '.join(sorted(SANDBOX_SIZES))}（与现有 CI 档位一致）"
        )
    return text


def build_matrix(parsed):
    if not isinstance(parsed, list):
        raise TargetError("targets 必须是 JSON 数组，例如 [{\"ns\":\"living_world\",\"sandbox\":512}]")
    if not parsed:
        raise TargetError("targets 是空数组；想跑原有全量 CI 请留空，定向模式至少要给一个目标")
    if len(parsed) > MAX_TARGETS:
        raise TargetError(f"targets 最多 {MAX_TARGETS} 项，收到 {len(parsed)} 项")

    entries = []
    for idx, item in enumerate(parsed, 1):
        if not isinstance(item, dict):
            raise TargetError(f"第 {idx} 项必须是 JSON 对象，收到 {type(item).__name__}")
        unknown = sorted(set(item) - ALLOWED_FIELDS)
        if unknown:
            raise TargetError(
                f"第 {idx} 项有未知字段 {unknown}；允许字段：{', '.join(sorted(ALLOWED_FIELDS))}"
            )
        if "ns" not in item:
            raise TargetError(f"第 {idx} 项缺少必填字段 ns")
        ns = _text(item["ns"], "ns", idx)
        if not NS_RE.fullmatch(ns):
            raise TargetError(
                f"第 {idx} 项 ns={ns!r} 不合法；命名空间只能是小写字母/数字/_.-，且以字母或数字开头（最长 64）"
            )

        args = [f"-Dworldbox.gameTestNamespace={ns}"]
        parts = [ns]
        for field, prop in PROP_FIELDS:
            if field not in item or item[field] is None:
                continue
            value = _normalize_field(field, item[field], idx)
            args.append(f"-D{prop}={value}")
            parts.append(f"{field}={value}")

        if "sandbox" in item and item["sandbox"] is not None:
            sandbox = _normalize_sandbox(item["sandbox"], idx)
            args.append(f"-Dsandbox.size={sandbox}")
            parts.append(f"sandbox={sandbox}")
            profile = sandbox
        else:
            # 不传 -Dsandbox.size：沿用仓库默认配置（当前 1024），堆/超时按 1024 档给。
            profile = "1024"

        entries.append(
            {
                "id": f"t{idx:02d}-{ns}",
                "label": " ".join(parts),
                "ns": ns,
                "profile": profile,
                "args_json": json.dumps(args, separators=(",", ":"), ensure_ascii=True),
            }
        )
    return entries


def _write_outputs(values):
    path = os.environ.get("GITHUB_OUTPUT")
    if not path:
        for key, value in values.items():
            print(f"{key}={value}")
        return
    with open(path, "a", encoding="utf-8") as handle:
        for key, value in values.items():
            if "\n" in value or "\r" in value:
                raise TargetError(f"GITHUB_OUTPUT 值 {key} 含换行")
            handle.write(f"{key}={value}\n")


def plan():
    raw = os.environ.get("TARGETS_JSON", "")
    if raw == "":
        _write_outputs(
            {
                "enabled": "false",
                "matrix": json.dumps(SENTINEL_MATRIX, separators=(",", ":")),
            }
        )
        print("targets 为空：沿用原有全量 CI，定向 job 全部跳过")
        return 0

    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise TargetError(f"targets 不是合法 JSON：{exc}") from exc

    entries = build_matrix(parsed)
    _write_outputs(
        {
            "enabled": "true",
            "matrix": json.dumps(entries, separators=(",", ":"), ensure_ascii=True),
        }
    )
    print(f"定向模式：{len(entries)} 个目标")
    for entry in entries:
        print(f"  {entry['id']}: {entry['args_json']}")
    return 0


def emit_args():
    raw = os.environ.get("GRADLE_ARGS_JSON", "")
    if not raw:
        raise TargetError("GRADLE_ARGS_JSON 为空")
    try:
        args = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise TargetError(f"GRADLE_ARGS_JSON 不是合法 JSON：{exc}") from exc
    if not isinstance(args, list) or not args:
        raise TargetError("GRADLE_ARGS_JSON 必须是非空字符串数组")
    for arg in args:
        if not isinstance(arg, str):
            raise TargetError("Gradle 参数必须是字符串")
        if "\0" in arg or "\n" in arg or "\r" in arg:
            raise TargetError("Gradle 参数不能含 NUL/换行")
        if not arg.startswith(ALLOWED_ARG_PREFIXES):
            raise TargetError(f"拒绝未列入白名单的 Gradle 参数：{arg!r}")
    for arg in args:
        sys.stdout.write(arg)
        sys.stdout.write("\0")
    return 0


def main():
    if len(sys.argv) != 2 or sys.argv[1] not in {"plan", "args"}:
        print("用法：dispatch-targets.py plan|args", file=sys.stderr)
        return 2
    try:
        return plan() if sys.argv[1] == "plan" else emit_args()
    except TargetError as exc:
        print(f"dispatch-targets: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
