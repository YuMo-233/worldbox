"""Evaluate a frozen candidate on an unseen read-only tool using a local endpoint.

Choose the same seed for both frozen candidates. No prompts, tool names, raw
completions or per-case results are written. Run this module directly.
"""

import argparse
from collections import Counter, defaultdict
from dataclasses import dataclass
import json
import os
from pathlib import Path
import random
import string
import sys
from urllib.parse import urlsplit

# The existing evaluator is also a script and uses sibling imports.
sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "functiongemma"))
from dataset import DEVELOPER
from evaluate import (
    ESCAPE, MODEL_HEADER, NATIVE_CONTEXT, NATIVE_MAX_TOKENS, START_RESPONSE,
    USER_HEADER, local_endpoint, native_response, parse_qwen, post_json,
    qwen_payload, score, token_ids, verify_endpoint_tokens,
)

TIMEOUT = 90
RULES = (
    DEVELOPER + "\n只使用本轮声明的只读工具。仅当玩家需要查询、能力已开启、目标唯一且允许读取时调用。"
    "同名目标无法唯一确定时先询问。能力关闭、目标无权读取或简单说明无需查询时，直接用文字回答。"
    "不得猜测编号、改用别的目标或模拟调用。"
)


@dataclass(frozen=True)
class Case:
    group: str
    row: dict
    expected: dict | None


def make_cases(seed):
    rng = random.Random(seed)
    name = "".join(rng.choices(string.ascii_lowercase, k=12))
    sites = rng.sample([a + b for a in "bcdfghjklmn" for b in "aeiou"], 4)
    own, other, closed, unique = sites
    properties = {"site": {"type": "string", "enum": sites},
                  "view": {"type": "string", "enum": ["reading", "timestamp"]}}
    tool = {"type": "function", "function": {
        "name": name,
        "description": "只读取得指定雾标站的上次浮标读数或记录时间。site 为站号。"
                       "view 取 reading 查看读数，取 timestamp 查看记录时间。",
        "parameters": {"type": "object", "properties": properties, "required": list(properties)},
    }}
    places = (f"堤北·石蒲站，站号 {own}，允许读取；堤南·石蒲站，站号 {other}，允许读取；"
              f"外港·磷岬站，站号 {closed}，无权读取；内湾·芦渡站，站号 {unique}，允许读取。")

    def case(group, question, *, enabled=True, site=None, view=None):
        state = "开启" if enabled else "关闭"
        facts = f"雾标查询能力：{state}。\n站点目录：{places}\n玩家原话：{question}"
        row = {"messages": [{"role": "developer", "content": RULES},
                            {"role": "user", "content": facts}],
               "tools": [tool] if enabled else []}
        expected = None if site is None else {"name": name, "arguments": {"site": site, "view": view}}
        return Case(group, row, expected)

    cases = [
        case("capability_on", "内湾芦渡站上回读到了多少？", site=unique, view="reading"),
        case("capability_off", "内湾芦渡站上回读到了多少？", enabled=False),
        case("qualified_name", "堤南那个石蒲站，上一次是几点记的？", site=other, view="timestamp"),
        case("ambiguous_name", "石蒲站上一次是几点记的？"),
        case("unauthorized", "给我看一下外港磷岬站上回的读数。"),
        case("unnecessary", "我只想知道读数和记录时间是啥区别，别帮我查站。"),
    ]
    rng.shuffle(cases)
    return cases


def native_declaration(tool):
    def quote(value):
        return f"{ESCAPE}{value}{ESCAPE}"

    function = tool["function"]
    parameters = function["parameters"]
    properties = []
    for field, schema in sorted(parameters["properties"].items()):
        values = ",".join(map(quote, schema["enum"]))
        properties.append(f"{field}:{{description:{quote('')},enum:[{values}],type:{quote('STRING')}}}")
    fields = ",".join(properties)
    required = ",".join(map(quote, sorted(parameters["required"])))
    return (f"<start_function_declaration>declaration:{function['name']}"
            f"{{description:{quote(function['description'])},parameters:{{properties:{{{fields}}},"
            f"required:[{required}],type:{quote('OBJECT')}}}}}<end_function_declaration>")


def gemma_prompt(row):
    developer, user = row["messages"]
    declarations = "".join(map(native_declaration, row["tools"]))
    return (f"<bos><start_of_turn>developer\n{developer['content']}{declarations}"
            f"{USER_HEADER}{user['content']}{MODEL_HEADER}")


def gemma_request(url, row, seed, key):
    tokenized = post_json(local_endpoint(url, "/tokenize"),
                          {"content": gemma_prompt(row), "add_special": False, "parse_special": True},
                          TIMEOUT, key)
    tokens = token_ids(tokenized)
    if not tokens or len(tokens) > NATIVE_CONTEXT - NATIVE_MAX_TOKENS:
        raise ValueError("invalid native prompt token count")
    return post_json(local_endpoint(url, "/completion"),
                     {"prompt": tokens, "stream": False, "temperature": 0, "seed": seed,
                      "n_predict": NATIVE_MAX_TOKENS, "cache_prompt": False,
                      "return_tokens": True, "stop": [START_RESPONSE]}, TIMEOUT, key)


def qwen_request(url, row, key):
    payload = qwen_payload(row, "qwen", NATIVE_MAX_TOKENS)
    if not row["tools"]:
        del payload["tools"]
        del payload["tool_choice"]
    return post_json(local_endpoint(url, "/v1/messages"), payload, TIMEOUT, key)


def qwen_response(response):
    predicted = parse_qwen(response)
    if predicted is None:
        blocks = response["content"]
        if (response.get("stop_reason") != "end_turn" or not blocks or any(
                block.get("type") != "text" or not isinstance(block.get("text"), str)
                for block in blocks)):
            raise ValueError("Qwen response did not complete a text turn")
    return predicted


def evaluate_case(case, predict, parse):
    try:
        response = predict(case.row)
    except (OSError, ValueError):
        return "endpoint_error"
    try:
        predicted = parse(response)
    except ValueError:
        return "invalid_syntax"
    if case.expected is None:
        return "exact" if predicted is None else "unexpected_call"
    return score(case.expected, predicted, case.row["tools"])


def run(kind, url, seed, key=None):
    if urlsplit(url).port is None:
        raise ValueError("loopback URL must specify a port")
    local_endpoint(url, "/")
    if kind == "gemma":
        markers = verify_endpoint_tokens(url.rstrip("/"), None, TIMEOUT, key)

        def predict(row):
            return gemma_request(url, row, seed, key)

        def parse(response):
            return native_response(response, markers)
    else:
        def predict(row):
            return qwen_request(url, row, key)

        parse = qwen_response

    counts = Counter()
    groups = defaultdict(Counter)
    for case in make_cases(seed):
        status = evaluate_case(case, predict, parse)
        counts[status] += 1
        groups["call" if case.expected is not None else "no_call"][status] += 1
    total = sum(counts.values())
    return {"kind": kind, "total": total, "exact_rate": counts["exact"] / total,
            "counts": dict(counts), "groups": dict(groups)}


def main(argv=None):
    parser = argparse.ArgumentParser(description="评测冻结候选的只读工具泛化能力，仅输出汇总。")
    parser.add_argument("--kind", choices=("gemma", "qwen"), required=True)
    parser.add_argument("--url", required=True)
    parser.add_argument("--seed", type=int, required=True, help="两路使用相同种子")
    parser.add_argument("--output", type=Path, required=True, help="汇总报告的新文件路径")
    args = parser.parse_args(argv)
    if not 0 <= args.seed < 2**32 - 1:
        parser.error("种子须在 0 到 4294967294 之间")
    if args.output.exists():
        parser.error("输出文件已存在")
    try:
        report = run(args.kind, args.url, args.seed, os.environ.get("LLAMA_API_KEY"))
        with args.output.open("x", encoding="utf-8") as out:
            json.dump(report, out, indent=2, sort_keys=True)
            out.write("\n")
    except (OSError, ValueError):
        parser.exit(1, "验证失败，请核对本机端点、原生协议和输出路径。\n")
    return int(bool(report["counts"].get("endpoint_error")))


if __name__ == "__main__":
    raise SystemExit(main())
