"""Run the sealed, local FunctionGemma release accuracy gate."""

import argparse
import hashlib
import json
import math
import os
import re
import secrets
import socket
import subprocess
import time
import unicodedata
from contextlib import contextmanager
from pathlib import Path

from dataset import DEVELOPER, FACT_LABELS, TOOLS, load_rows, load_rows_from_stream, strict_json
from train import encode_row
from evaluate import (DEPLOYMENT_PROMPT_SHA256, MODEL_HEADER, NATIVE_CONTEXT, NATIVE_MAX_TOKENS,
                      ORDERS_TOTAL, USER_HEADER, Endpoint, accuracy_gate, build_java_fixture,
                      load_tokenizer, native_predict, native_response, parse_qwen, post_json, qwen_payload,
                      render_deployment_prompt, render_native, request_json, run_case, summarize, token_ids,
                      verify_endpoint_tokens, verify_template)

ORDERS_PROTOCOL = "trial-orders-v2"
ORDERS_HOLDOUT_BLOB = "98872956f8acb33e54437eb5730008a9433f3c08"
ASSETS = ("train", "dev", "base_gemma", "gemma_model", "gemma_engine", "qwen_model", "qwen_engine",
          "original_template", "training_metrics", "adapter_weights", "export_manifest")
QWEN_CONTEXT = 4096
BASE_GEMMA_SHA256 = "44090e534ddb3cfc683b696f2825b4056f413ad1e7963d69bd5196d5b3ae7ee6"
QWEN_BASELINE_SHA256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4"


def sha256_file(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify_assets(lock_path, paths):
    expected = strict_json(lock_path.read_text(encoding="utf-8-sig"))
    if not isinstance(expected, dict) or set(expected) != set(ASSETS):
        raise ValueError("release lock must contain exactly: " + ", ".join(ASSETS))
    for name in ASSETS:
        digest = expected[name]
        if not isinstance(digest, str) or not re.fullmatch(r"[a-f0-9]{64}", digest):
            raise ValueError(f"invalid locked SHA-256 for {name}")
        if sha256_file(paths[name]) != digest:
            raise ValueError(f"release artifact differs from the locked SHA-256 for {name}")
    if expected["base_gemma"] != BASE_GEMMA_SHA256:
        raise ValueError("the basic GGUF does not match the published FunctionGemma BF16 revision")
    if expected["base_gemma"] == expected["gemma_model"]:
        raise ValueError("the deployment candidate must differ from the base model")
    if expected["qwen_model"] != QWEN_BASELINE_SHA256:
        raise ValueError("the baseline does not match the registered Qwen3.5 4B Q4_K_M weights")
    if expected["gemma_model"] == expected["qwen_model"]:
        raise ValueError("the candidate and baseline must use distinct model files")
    return expected


def verify_training_metrics(metrics_path, hashes):
    metrics = strict_json(metrics_path.read_text(encoding="utf-8-sig"))
    if not isinstance(metrics, dict) or any(metrics.get(name + "_sha256") != hashes[name]
                                            for name in ("train", "dev")):
        raise ValueError("the recorded training and development inputs differ from the locked corpora")
    if metrics.get("base_gguf_sha256") != hashes["base_gemma"]:
        raise ValueError("the source GGUF recorded at training differs from the locked base model")
    settings = metrics.get("settings")
    max_length = settings.get("max_length") if isinstance(settings, dict) else None
    if type(max_length) is not int or max_length <= 0:
        raise ValueError("training metrics must record a positive max_length")
    return max_length


def verify_export_manifest(path, hashes):
    manifest = strict_json(path.read_text(encoding="utf-8-sig"))
    artifacts = {"adapter_weights_sha256": "adapter_weights", "training_metrics_sha256": "training_metrics",
                 "base_gguf_sha256": "base_gemma", "output_gguf_sha256": "gemma_model"}
    if not isinstance(manifest, dict) or any(manifest.get(field) != hashes[name]
                                             for field, name in artifacts.items()):
        raise ValueError("export manifest does not link the locked base, adapter, training metrics and GGUF")


def orders_holdout_blob():
    if not re.fullmatch(r"[a-f0-9]{40}", ORDERS_HOLDOUT_BLOB):
        raise ValueError("the trial-orders-v2 holdout Git object has not been pinned")
    return ORDERS_HOLDOUT_BLOB


def verify_holdout(path):
    expected = orders_holdout_blob()
    data = path.read_bytes().replace(b"\r\n", b"\n")
    blob = hashlib.sha1(f"blob {len(data)}\0".encode("ascii") + data, usedforsecurity=False).hexdigest()
    if blob != expected:
        raise ValueError("evaluation data does not match the sealed holdout Git object")
    return data


# The pinned v2 file predates the delivery whitelist. Correct only its five
# unrepresentable gold calls, before inference. Never change an input or a split.
ORDERS_ERRATA = "v2-unsupported-delivery-5"


def corrected_calls(data):
    lines, count = [], 0
    for raw in data.decode("utf-8-sig").splitlines():
        if not raw.strip():
            continue
        row = strict_json(raw)
        call = row["messages"][-1]["tool_calls"][0]["function"]
        arguments = call["arguments"]
        if (call["name"] == "sequence" and arguments.get("after") == "delivered"
                and arguments.get("first") == "hunt" and arguments.get("second") not in {"farm", "harvest", "hunt"}):
            call.update(name="clarify", arguments={"reason": "unsupported"})
            row["delivery_erratum"] = True
            count += 1
        lines.append(json.dumps(row, ensure_ascii=False))
    return lines, count


def sealed_rows(data):
    try:
        lines, count = corrected_calls(data)
        if count != 5 or hashlib.sha256(data).hexdigest() != (
                "8dbbe2b217dc4f61906c55a1fe0546c8e9517b261d76528abba47b8deecba57c"):
            raise ValueError("unexpected v2 corpus or errata count")
        return load_rows_from_stream(lines, TOOLS, "sealed holdout")
    except (ValueError, KeyError, TypeError, IndexError, AttributeError):
        raise ValueError("invalid sealed corpus or errata") from None


def mark_erratum(row, result):
    if row.get("delivery_erratum"):
        # Separate anonymous tally; the actual gold call is still clarify(unsupported).
        result["gold"] = {**result["gold"], "name": ORDERS_ERRATA}
    return result


def verify_split_independence(train, dev, holdout):
    prefix = FACT_LABELS[0] + "："

    def original_words(rows):
        return {" ".join(unicodedata.normalize("NFKC",
                         row["messages"][1]["content"].split("\n", 1)[0].removeprefix(prefix)).split())
                for row in rows}

    train_words, dev_words, holdout_words = map(original_words, (train, dev, holdout))
    for label, left, right in (("train/dev", train_words, dev_words),
                               ("train/holdout", train_words, holdout_words),
                               ("dev/holdout", dev_words, holdout_words)):
        if left & right:
            raise ValueError(f"original player wording overlaps {label}")
    if {row["family"] for row in train} & {row["family"] for row in dev}:
        raise ValueError("phrase families overlap train/dev")


def verify_runtime_template(actual, original, source):
    # llama-server normalizes CRLF and removes the final newline of this published template.
    expected = original.replace("\r\n", "\n")
    if not isinstance(actual, str) or actual.replace("\r\n", "\n") not in (expected, expected.removesuffix("\n")):
        raise ValueError(f"{source} chat template differs from the locked original")


def verify_deployment_prompt(tokenizer, original_template, deployment_prompt):
    verify_runtime_template(tokenizer.chat_template, original_template, "training tokenizer")
    if deployment_prompt.count(USER_HEADER) != 1 or not deployment_prompt.endswith(MODEL_HEADER):
        raise ValueError("invalid Java generation prompt fixture")
    user = deployment_prompt.split(USER_HEADER, 1)[1].removesuffix(MODEL_HEADER)
    row = {"messages": [{"role": "developer", "content": DEVELOPER}, {"role": "user", "content": user}],
           "tools": TOOLS}
    if render_native(tokenizer, row, generation=True) != deployment_prompt:
        raise ValueError("tokenizer and Java deployment prompt differ in UTF-8 bytes")


@contextmanager
def local_server(engine, model, ctx, timeout, options):
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        port = reservation.getsockname()[1]
    key = secrets.token_hex(24)
    base = f"http://127.0.0.1:{port}"
    threads = max(1, min(4, (os.cpu_count() or 1) // 2))
    command = [str(engine), "-m", str(model), "--host", "127.0.0.1", "--port", str(port),
               "--api-key", key, "--parallel", "1",
               "-t", str(threads), "-c", str(ctx), "--no-webui", "--no-context-shift", *options]
    environment = {name: value for name, value in os.environ.items() if not name.upper().startswith("LLAMA_ARG_")}
    with subprocess.Popen(command, cwd=engine.parent, env=environment,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL) as process:
        try:
            deadline = time.monotonic() + timeout
            while process.poll() is None and time.monotonic() < deadline:
                try:
                    props = request_json(base + "/props", None, min(timeout, 2), key)
                except (OSError, ValueError):
                    time.sleep(0.2)
                else:
                    if Path(props.get("model_path", "")).resolve() != model:
                        raise ValueError("the local engine is not serving the locked model file")
                    yield base, key, props
                    return
            raise ValueError("the locked local engine did not become ready")
        finally:
            if process.poll() is None:
                process.kill()


def verify_row_prompt(tokenizer, deployment_prompt, row):
    prompt = render_deployment_prompt(deployment_prompt, row["messages"][1]["content"])
    if render_native(tokenizer, row, generation=True) != prompt:
        raise ValueError("training tokenizer and Java deployment render different prompts")
    verify_template(tokenizer, row, prompt)


def collect_scores(args, paths, rows, tokenizer, deployment_prompt, original_template):
    with local_server(paths["gemma_engine"], paths["gemma_model"], NATIVE_CONTEXT, args.timeout,
                      ["--device", "none", "-ngl", "0", "--special"]) as (base, key, props):
        verify_runtime_template(props.get("chat_template"), original_template, "deployed FunctionGemma runtime")
        markers = verify_endpoint_tokens(base, None, args.timeout, key)
        tokenize = {"content": deployment_prompt, "add_special": False, "parse_special": True}
        actual = token_ids(post_json(base + "/tokenize", tokenize, args.timeout, key))
        if actual != tokenizer.encode(deployment_prompt, add_special_tokens=False):
            raise ValueError("the deployed runtime and local tokenizer disagree on the Java prompt tokens")
        def predict_gemma(row, timeout):
            prompt = render_deployment_prompt(deployment_prompt, row["messages"][1]["content"])
            return native_predict(base, prompt, NATIVE_MAX_TOKENS, timeout, key, tokenizer=tokenizer)

        gemma = Endpoint(predict_gemma, lambda response: native_response(response, markers))
        gemma_summary = summarize([mark_erratum(row, run_case(row, gemma, args.timeout)) for row in rows])
        gemma_summary["engine_build"] = props.get("build_info")
    with local_server(paths["qwen_engine"], paths["qwen_model"], QWEN_CONTEXT, args.timeout,
                      ["-ngl", "99", "--jinja", "--reasoning", "off", "--alias", "qwen"]) as (base, key, props):
        qwen = Endpoint(lambda row, timeout: post_json(base + "/v1/messages",
                                                       qwen_payload(row, "qwen",
                                                                    NATIVE_MAX_TOKENS), timeout, key), parse_qwen)
        qwen_summary = summarize([mark_erratum(row, run_case(row, qwen, args.timeout)) for row in rows])
        qwen_summary["engine_build"] = props.get("build_info")
    return gemma_summary, qwen_summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, required=True, help="sealed holdout JSONL")
    parser.add_argument("--lock", type=Path, required=True,
                        help="pre-frozen JSON object mapping artifact roles to lowercase SHA-256")
    for name in ASSETS:
        parser.add_argument("--" + name.replace("_", "-"), type=Path, required=True, metavar="FILE")
    parser.add_argument("--tokenizer", type=Path, required=True, help="local Hugging Face tokenizer directory")
    parser.add_argument("--timeout", type=float, default=60, help="local server startup and request timeout")
    args = parser.parse_args()
    if not math.isfinite(args.timeout) or args.timeout <= 0:
        parser.error("--timeout must be positive and finite")
    try:
        holdout_blob = orders_holdout_blob()
        paths = {name: getattr(args, name).resolve() for name in ASSETS}
        hashes = verify_assets(args.lock, paths)
        max_length = verify_training_metrics(paths["training_metrics"], hashes)
        verify_export_manifest(paths["export_manifest"], hashes)
        holdout_data = verify_holdout(args.data)
        original_template = paths["original_template"].read_bytes().decode("utf-8")
        deployment_prompt = build_java_fixture(original_template)
        tokenizer = load_tokenizer(args.tokenizer)
        verify_deployment_prompt(tokenizer, original_template, deployment_prompt)
        train, dev = load_rows(paths["train"]), load_rows(paths["dev"])
        for row in (*train, *dev):
            verify_row_prompt(tokenizer, deployment_prompt, row)
            encode_row(tokenizer, row, max_length)
        try:
            rows = sealed_rows(holdout_data)
        except ValueError:
            raise ValueError("sealed holdout does not conform to the tool protocol") from None
        if len(rows) != ORDERS_TOTAL or len({row["messages"][1]["content"] for row in rows}) != ORDERS_TOTAL:
            raise ValueError(f"sealed holdout must contain exactly {ORDERS_TOTAL} distinct evaluation inputs")
        verify_split_independence(train, dev, rows)
        try:
            for row in rows:
                verify_row_prompt(tokenizer, deployment_prompt, row)
        except ValueError:
            raise ValueError("deployment prompt or gold call differs for a sealed row") from None
        gemma, qwen = collect_scores(args, paths, rows, tokenizer, deployment_prompt, original_template)
        if sha256_file(paths["gemma_model"]) != hashes["gemma_model"]:
            raise ValueError("candidate changed during evaluation")
    except (ImportError, OSError, ValueError) as error:
        parser.error(str(error))
    passed = accuracy_gate(gemma, qwen)
    print(json.dumps({"protocol": ORDERS_PROTOCOL, "errata": ORDERS_ERRATA,
                      "holdout_git_blob": holdout_blob, "artifact_sha256": hashes,
                      "java_prompt_sha256": DEPLOYMENT_PROMPT_SHA256,
                      "counts": {"train": len(train), "dev": len(dev), "holdout": len(rows)},
                      "models": {"functiongemma": gemma, "qwen": qwen}, "accuracy_gate": passed},
                     ensure_ascii=False, indent=2))
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
