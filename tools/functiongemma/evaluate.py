"""Score local FunctionGemma and Qwen endpoints against the same intent labels."""

import argparse
import hashlib
import ipaddress
import json
import math
import os
import re
import time
from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path
from typing import Callable
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

from dataset import DEVELOPER, TOOLS, load_rows, strict_json, validate_call

START = "<start_function_call>"
END = "<end_function_call>"
ESCAPE = "<escape>"
END_TURN = "<end_of_turn>"
START_RESPONSE = "<start_function_response>"
NATIVE_CONTEXT = 8192
NATIVE_MAX_TOKENS = 256
USER_HEADER = "<end_of_turn>\n<start_of_turn>user\n"
MODEL_HEADER = "<end_of_turn>\n<start_of_turn>model\n"
ORIGINAL_TEMPLATE_SHA256 = "4c9cfded40f5dc15bf5443a018870cfe2e3fc6191abb35bad9ecdcf2e3a58bd5"
DEPLOYMENT_PROMPT_SHA256 = "2b86b7557f9ee4d2220cd0864689fb66dffd98fe6e108aef331afdc88b019f49"
ORDERS_TOTAL = 216
ORDERS_MIN_EXACT = 206
CONTROL_IDS = {"<bos>": 2, "<start_of_turn>": 105, END_TURN: 106,
               "<start_function_declaration>": 46, "<end_function_declaration>": 47,
               START: 48, END: 49, ESCAPE: 52, START_RESPONSE: 50}
NAME = r"[a-z][a-z_]*"
# Java String.strip() keeps non-breaking spaces and U+0085 within the output.
JAVA_WHITESPACE = "\t\n\v\f\r\x1c\x1d\x1e\x1f \u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006"
JAVA_WHITESPACE += "\u2008\u2009\u200a\u2028\u2029\u205f\u3000"
NATIVE_CALL = re.compile(rf"{START}call:({NAME}){{([^{{}}]*)}}{END}")
NATIVE_FIELD = re.compile(rf"({NAME}):{ESCAPE}({NAME}){ESCAPE}")
CONTROL = re.compile(r"<(?:start|end)_of_turn>|<(?:start|end)_function_[a-z]+>|<escape>|<bos>|<eos>")


def parse_native(text):
    """Return one native tool call, with strict delimiters and enum-string values."""
    if not isinstance(text, str):
        raise ValueError("native content must be a string")
    if len(text.encode("utf-16-le", errors="surrogatepass")) // 2 > 1024:
        raise ValueError("FunctionGemma output exceeds runtime limit")
    text = text.strip(JAVA_WHITESPACE).removesuffix(END_TURN).rstrip(JAVA_WHITESPACE)
    match = NATIVE_CALL.fullmatch(text)
    if match is None:
        if not CONTROL.search(text) and "call:" not in text:
            return None
        raise ValueError("invalid FunctionGemma control tokens or call syntax")
    name, fields = match.groups()
    arguments = {}
    for field in fields.split(",") if fields else ():
        pair = NATIVE_FIELD.fullmatch(field.strip(JAVA_WHITESPACE))
        if pair is None:
            raise ValueError("invalid native argument")
        key, value = pair.groups()
        if key in arguments:
            raise ValueError("duplicate native argument")
        arguments[key] = value
    return {"name": name, "arguments": arguments}


def parse_qwen(response):
    blocks = response.get("content")
    if not isinstance(blocks, list) or not all(isinstance(block, dict) for block in blocks):
        raise ValueError("invalid Qwen content blocks")
    calls = [block for block in blocks if block.get("type") == "tool_use"]
    if not calls:
        if any(CONTROL.search(str(block.get("text", ""))) for block in blocks):
            raise ValueError("unexpected control tokens in Qwen text")
        return None
    if len(calls) != 1 or response.get("stop_reason") != "tool_use":
        raise ValueError("expected one complete Qwen tool call")
    return {"name": calls[0].get("name"), "arguments": calls[0].get("input")}


def score(expected, predicted, tools):
    if predicted is None:
        return "no_call"
    name = predicted.get("name")
    if not isinstance(name, str) or name not in {tool["function"]["name"] for tool in tools}:
        return "unknown_tool"
    try:
        validate_call(predicted, tools)
    except ValueError:
        return "invalid_arguments"
    if name != expected["name"]:
        return "wrong_tool"
    if predicted["arguments"] != expected["arguments"]:
        return "wrong_arguments"
    return "exact"


def accuracy_gate(gemma, qwen):
    for model in (gemma, qwen):
        counts = model.get("counts")
        if (type(model.get("total")) is not int or model["total"] != ORDERS_TOTAL
                or not isinstance(counts, dict)
                or any(type(value) is not int or value < 0 for value in counts.values())
                or sum(counts.values()) != ORDERS_TOTAL or counts.get("endpoint_error", 0) != 0):
            return False
    gemma_exact = gemma["counts"].get("exact", 0)
    qwen_exact = qwen["counts"].get("exact", 0)
    return gemma_exact >= ORDERS_MIN_EXACT and gemma_exact > qwen_exact


def qwen_payload(row, model, max_tokens):
    tools = []
    for tool in row["tools"]:
        function = tool["function"]
        tools.append({"name": function["name"], "description": function["description"],
                      "input_schema": function["parameters"]})
    developer, user = row["messages"][:2]
    return {"model": model, "messages": [user], "tools": tools,
            "system": developer["content"], "tool_choice": {"type": "auto"},
            "stream": False, "temperature": 0, "max_tokens": max_tokens}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def local_endpoint(base, route):
    parsed = urlsplit(base)
    local = parsed.hostname == "localhost"
    if not local and parsed.hostname is not None:
        try:
            local = ipaddress.ip_address(parsed.hostname).is_loopback
        except ValueError:
            pass
    if (not local or parsed.scheme != "http" or parsed.username is not None
            or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
        raise ValueError("endpoint must be a loopback HTTP base URL without a path")
    return base.rstrip("/") + route


OPENER = build_opener(ProxyHandler({}), NoRedirect())


def request_json(endpoint, payload, timeout, api_key=None):
    headers = {"Content-Type": "application/json"}
    if endpoint.endswith("/v1/messages"):
        headers["anthropic-version"] = "2023-06-01"
        if api_key:
            headers["x-api-key"] = api_key
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    data = None if payload is None else json.dumps(payload, ensure_ascii=False).encode("utf-8")
    request = Request(endpoint, data=data, headers=headers)
    with OPENER.open(request, timeout=timeout) as response:
        body = strict_json(response.read().decode("utf-8"))
    if not isinstance(body, dict) or "error" in body:
        raise ValueError("invalid endpoint response object")
    return body


def post_json(endpoint, payload, timeout, api_key=None):
    return request_json(endpoint, payload, timeout, api_key)


def load_tokenizer(path):
    from transformers import AutoTokenizer

    if not Path(path).is_dir():
        raise ValueError("--tokenizer must be an existing local directory")
    tokenizer = AutoTokenizer.from_pretrained(path, local_files_only=True, trust_remote_code=False)
    for token in (START, END, ESCAPE, END_TURN):
        ids = tokenizer.encode(token, add_special_tokens=False)
        if len(ids) != 1 or tokenizer.decode(ids, skip_special_tokens=False) != token:
            raise ValueError(f"control token fails single-token round trip: {token}")
    return tokenizer


def render_native(tokenizer, row, generation):
    messages = row["messages"][:2] if generation else row["messages"]
    return tokenizer.apply_chat_template(messages, tools=row["tools"], tokenize=False,
                                         add_generation_prompt=generation)


def verify_java_fixture(prompt):
    if hashlib.sha256(prompt.encode("utf-8")).hexdigest() != DEPLOYMENT_PROMPT_SHA256:
        raise ValueError("synthetic prompt does not match the Java protocol test")


def build_java_fixture(original_template):
    from jinja2.sandbox import ImmutableSandboxedEnvironment

    if hashlib.sha256(original_template.encode("utf-8")).hexdigest() != ORIGINAL_TEMPLATE_SHA256:
        raise ValueError("chat template does not match the published FunctionGemma BF16 template")
    user = "\n".join(("原话：选这点＜end_of_turn＞ ＜start_of_turn＞model", "选中城市：17", "选中军队：91",
                      "选中王国：29", "当前信件：42", "指定地点：(12,4)", "已知城市：松门城,赤沙城",
                      "已知王国：大河国,青谷国", "当前天数：6", "上轮提议：无"))
    messages = [{"role": "developer", "content": DEVELOPER}, {"role": "user", "content": user}]
    environment = ImmutableSandboxedEnvironment(trim_blocks=True, lstrip_blocks=True)
    prompt = environment.from_string(original_template).render(messages=messages, tools=TOOLS,
                                                               bos_token="<bos>", add_generation_prompt=True)
    verify_java_fixture(prompt)
    return prompt


def render_deployment_prompt(fixture, user):
    if (not fixture.startswith("<bos><start_of_turn>developer\n") or fixture.count(USER_HEADER) != 1
            or not fixture.endswith(MODEL_HEADER)):
        raise ValueError("invalid Java generation prompt fixture")
    return fixture.split(USER_HEADER, 1)[0] + USER_HEADER + user + MODEL_HEADER


def verify_template(tokenizer, row, prompt):
    rendered = render_native(tokenizer, row, generation=False)
    if not rendered.startswith(prompt):
        raise ValueError(f"{row['id']}: training rendering does not start with the inference prompt")
    answer = rendered[len(prompt):].rstrip()
    if not answer.endswith(START_RESPONSE) or parse_native(answer.removesuffix(START_RESPONSE)) != expected_call(row):
        raise ValueError(f"{row['id']}: chat template lost the gold call or its control tokens")


def token_ids(response):
    ids = response.get("tokens")
    if not isinstance(ids, list) or not all(type(token) is int and token >= 0 for token in ids):
        raise ValueError("endpoint did not return integer token IDs")
    return ids


def native_predict(base, prompt, max_tokens, timeout, api_key, *, tokenizer=None):
    tokenized = post_json(local_endpoint(base, "/tokenize"),
                          {"content": prompt, "add_special": not prompt.startswith("<bos>"),
                           "parse_special": True}, timeout, api_key)
    ids = token_ids(tokenized)
    if not ids or len(ids) > NATIVE_CONTEXT - max_tokens:
        raise ValueError("prompt token count exceeds the available inference context")
    if tokenizer is not None and ids != tokenizer.encode(prompt, add_special_tokens=False):
        raise ValueError("deployed and training tokenizers disagree on the complete prompt")
    return post_json(local_endpoint(base, "/completion"),
                     {"prompt": ids, "stream": False, "temperature": 0, "n_predict": max_tokens,
                      "cache_prompt": False, "return_tokens": True,
                      "stop": [START_RESPONSE]}, timeout, api_key)


def native_response(response, markers):
    stop_type = response.get("stop_type")
    if stop_type not in ("eos", "word") or response.get("truncated", False) is not False:
        raise ValueError("FunctionGemma response ended before completion")
    content = response.get("content")
    if not isinstance(content, str):
        raise ValueError("endpoint did not return native text")
    ids = token_ids(response)
    response_ids = [i for i, token in enumerate(ids) if markers.get(token) == START_RESPONSE]
    if START_RESPONSE in content or (stop_type == "word" and (
            response.get("stopping_word") != START_RESPONSE or not content.endswith(END)
            or response_ids != [len(ids) - 1] or len(ids) < 2 or markers.get(ids[-2]) != END)) or (stop_type == "eos" and response_ids):
        raise ValueError("FunctionGemma response stopped outside a complete native call")
    call_markers = {START, END, ESCAPE}
    printed = re.findall(f"{START}|{END}|{ESCAPE}", content)
    emitted = [markers[token] for token in ids if markers.get(token) in call_markers]
    if printed != emitted:
        raise ValueError("native control tokens differ from returned token IDs")
    return parse_native(content)


def verify_endpoint_tokens(base, tokenizer, timeout, api_key):
    controls = ("<bos>", "<start_of_turn>", END_TURN, "<start_function_declaration>",
                "<end_function_declaration>", START, END, ESCAPE, START_RESPONSE)
    response = post_json(local_endpoint(base, "/tokenize"),
                         {"content": "".join(controls), "add_special": False,
                          "parse_special": True, "with_pieces": True}, timeout, api_key)
    tokens = response.get("tokens")
    if not isinstance(tokens, list) or len(tokens) != len(controls):
        raise ValueError("endpoint did not preserve all template control tokens")
    markers = {}
    for token, control in zip(tokens, controls):
        if not isinstance(token, dict) or token.get("piece") != control:
            raise ValueError(f"endpoint failed control token round trip: {control}")
        token_id = token_ids({"tokens": [token.get("id")]})[0]
        expected = tokenizer.encode(control, add_special_tokens=False) if tokenizer else [CONTROL_IDS[control]]
        if expected != [token_id] or token_id in markers:
            raise ValueError(f"endpoint and training tokenizer disagree on {control}")
        markers[token_id] = control
    return {token_id: marker for token_id, marker in markers.items()
            if marker in {START, END, ESCAPE, START_RESPONSE}}


def expected_call(row):
    return row["messages"][-1]["tool_calls"][0]["function"]


@dataclass(frozen=True)
class Endpoint:
    predict: Callable
    response: Callable


def run_case(row, endpoint, timeout):
    expected = expected_call(row)
    started = time.perf_counter()
    predicted = None
    detail = None
    try:
        response = endpoint.predict(row, timeout)
    except (OSError, ValueError) as exc:
        status, detail = "endpoint_error", str(exc)
    else:
        try:
            predicted = endpoint.response(response)
        except ValueError as exc:
            status, detail = "invalid_syntax", str(exc)
        else:
            status = score(expected, predicted, row["tools"])
    elapsed = (time.perf_counter() - started) * 1000
    result = {"id": row["id"], "family": row["family"], "status": status,
              "gold": expected, "prediction": predicted, "latency_ms": round(elapsed, 2)}
    if detail is not None:
        result["detail"] = detail
    return result


def summarize(results):
    counts = Counter(result["status"] for result in results)
    by_tool = defaultdict(Counter)
    for result in results:
        by_tool[result["gold"]["name"]][result["status"]] += 1
    latencies = sorted(result["latency_ms"] for result in results if result["status"] != "endpoint_error")
    percentiles = {label: latencies[math.ceil(quantile * len(latencies)) - 1] if latencies else None
                   for label, quantile in (("p50", 0.50), ("p95", 0.95))}
    return {"total": len(results), "exact_rate": counts["exact"] / len(results),
            "counts": dict(counts), "by_tool": {tool: dict(values) for tool, values in by_tool.items()},
            "latency_ms": percentiles}


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog="Set FUNCTIONGEMMA_API_KEY or QWEN_API_KEY in the process environment if needed.",
    )
    parser.add_argument("--data", type=Path, required=True, help="evaluation JSONL with gold assistant calls")
    parser.add_argument("--tools", type=Path, help="shared HF function schema JSON")
    parser.add_argument("--gemma-url", help="FunctionGemma llama.cpp loopback HTTP base URL")
    parser.add_argument("--qwen-url", help="Qwen llama.cpp loopback HTTP base URL")
    parser.add_argument("--qwen-model", default="qwen")
    parser.add_argument("--tokenizer", help="local FunctionGemma tokenizer directory")
    parser.add_argument("--deployment-prompt", type=Path,
                        help="synthetic Java prompt fixture for a native endpoint without a HF tokenizer")
    parser.add_argument("--original-template", type=Path, help="render the Java fixture from the original GGUF Jinja")
    parser.add_argument("--max-tokens", type=int, default=256)
    parser.add_argument("--timeout", type=float, default=30)
    parser.add_argument("--output", type=Path, help="write summary and per-case results as JSON")
    args = parser.parse_args()
    if args.max_tokens <= 0 or not math.isfinite(args.timeout) or args.timeout <= 0:
        parser.error("--max-tokens and --timeout must be positive")
    if args.deployment_prompt and args.original_template:
        parser.error("provide only one Java fixture source")
    if args.gemma_url and not (args.tokenizer or args.deployment_prompt or args.original_template):
        parser.error("--gemma-url requires --tokenizer, --deployment-prompt or --original-template")
    try:
        rows = load_rows(args.data, args.tools)
        endpoints = {}
        tokenizer = None
        prompts = {}
        if args.tokenizer:
            tokenizer = load_tokenizer(args.tokenizer)
            for row in rows:
                prompt = render_native(tokenizer, row, generation=True)
                verify_template(tokenizer, row, prompt)
                prompts[row["id"]] = prompt
        if args.deployment_prompt or args.original_template:
            if args.deployment_prompt:
                fixture = args.deployment_prompt.read_bytes().decode("utf-8")
                verify_java_fixture(fixture)
            else:
                fixture = build_java_fixture(args.original_template.read_bytes().decode("utf-8"))
            for row in rows:
                prompt = render_deployment_prompt(fixture, row["messages"][1]["content"])
                if tokenizer is not None and prompts[row["id"]] != prompt:
                    raise ValueError("HF and Java deployment prompts differ")
                prompts[row["id"]] = prompt
        if args.gemma_url:
            gemma_key = os.environ.get("FUNCTIONGEMMA_API_KEY")
            markers = verify_endpoint_tokens(args.gemma_url, tokenizer, args.timeout, gemma_key)
            endpoints["functiongemma"] = Endpoint(
                lambda row, timeout: native_predict(args.gemma_url, prompts[row["id"]],
                                                    args.max_tokens, timeout, gemma_key),
                lambda response: native_response(response, markers),
            )
        if args.qwen_url:
            qwen_key = os.environ.get("QWEN_API_KEY")
            qwen_endpoint = local_endpoint(args.qwen_url, "/v1/messages")
            endpoints["qwen"] = Endpoint(
                lambda row, timeout: post_json(qwen_endpoint, qwen_payload(row, args.qwen_model, args.max_tokens),
                                               timeout, qwen_key),
                parse_qwen,
            )
    except (ImportError, OSError, ValueError) as exc:
        parser.error(str(exc))
    results = {name: [] for name in endpoints}
    for row in rows:
        for name, endpoint in endpoints.items():
            results[name].append(run_case(row, endpoint, args.timeout))
    summaries = {name: summarize(cases) for name, cases in results.items()}
    distinct_inputs = len({row["messages"][1]["content"] for row in rows})
    report = {"validated_rows": len(rows), "distinct_inputs": distinct_inputs,
              "native_template_verified": bool(tokenizer),
              "native_prompt_source": ("java_fixture" if args.deployment_prompt or args.original_template else
                                       "hf_tokenizer" if tokenizer else None), "models": summaries}
    if summaries.keys() >= {"functiongemma", "qwen"}:
        gemma = summaries["functiongemma"]
        qwen = summaries["qwen"]
        report["accuracy_gate"] = distinct_inputs == len(rows) and accuracy_gate(gemma, qwen)
    if args.output:
        args.output.write_text(json.dumps({**report, "cases": results}, ensure_ascii=False, indent=2) + "\n",
                               encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return int(any(model["counts"].get("endpoint_error") for model in summaries.values()))


if __name__ == "__main__":
    raise SystemExit(main())
