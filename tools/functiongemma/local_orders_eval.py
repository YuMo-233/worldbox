"""Select a local FunctionGemma GGUF on dev, then score the frozen winner on holdout."""

import argparse
import json
import math
import os
import secrets
import socket
import subprocess
import tempfile
import time
from collections import Counter
from contextlib import contextmanager
from pathlib import Path

import release
from dataset import TOOLS, load_rows, strict_json
from evaluate import (
    DEPLOYMENT_PROMPT_SHA256, NATIVE_CONTEXT, NATIVE_MAX_TOKENS, ORDERS_TOTAL, Endpoint,
    accuracy_gate, build_java_fixture, expected_call, load_tokenizer, native_predict, native_response, parse_qwen,
    post_json, qwen_payload, render_deployment_prompt, request_json, run_case, summarize, token_ids,
    verify_endpoint_tokens,
)
from train import encode_row

LOOPBACK = "127.0.0.1"
DEFAULT_QWEN = (Path(__file__).resolve().parents[2] / "run" / "yumoai-ai" / "models"
                / "Qwen3.5-4B-Q4_K_M.gguf")
GEMMA_OPTIONS = ("--device", "none", "-ngl", "0", "--special")
QWEN_OPTIONS = ("-ngl", "99", "--jinja", "--reasoning", "off", "--alias", "qwen")
INCOMPLETE = 75
SCORED_STATUSES = {"exact", "invalid_arguments", "invalid_syntax", "no_call", "unknown_tool",
                   "wrong_arguments", "wrong_tool"}


@contextmanager
def server(engine, model, port, context, timeout, options):
    with socket.socket() as reservation:
        if os.name == "nt":
            reservation.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        reservation.bind((LOOPBACK, port))
        port = reservation.getsockname()[1]
    key = secrets.token_hex(24)
    base = f"http://{LOOPBACK}:{port}"
    threads = max(1, min(4, (os.cpu_count() or 1) // 2))
    command = [str(engine), "-m", str(model), "--host", LOOPBACK, "--port", str(port),
               "--api-key", key, "--parallel", "1", "-t", str(threads), "-c", str(context),
               "--no-webui", "--no-context-shift", *options]
    environment = {name: value for name, value in os.environ.items()
                   if not name.upper().startswith("LLAMA_ARG_")}
    flags = subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
    with subprocess.Popen(command, cwd=engine.parent, env=environment, creationflags=flags,
                          stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                          stderr=subprocess.DEVNULL) as process:
        try:
            deadline = time.monotonic() + timeout
            while process.poll() is None and (remaining := deadline - time.monotonic()) > 0:
                try:
                    request_json(base + "/health", None, min(2, remaining), key)
                    props = request_json(base + "/props", None, min(2, remaining), key)
                except (OSError, ValueError):
                    time.sleep(0.2)
                    continue
                served = props.get("model_path")
                if not isinstance(served, str) or Path(served).resolve() != model:
                    raise ValueError("local llama-server did not report the requested model path")
                if process.poll() is None:
                    yield base, key, props
                    return
            raise ValueError(f"llama-server did not become ready for {model.name} on port {port}")
        finally:
            if process.poll() is None:
                process.kill()


@contextmanager
def gemma_endpoint(args, paths, tokenizer, fixture, template):
    with server(paths["gemma_engine"], paths["gemma_model"], args.gemma_port, NATIVE_CONTEXT,
                args.timeout, GEMMA_OPTIONS) as (base, key, props):
        release.verify_runtime_template(props.get("chat_template"), template, "FunctionGemma runtime")
        markers = verify_endpoint_tokens(base, tokenizer, args.timeout, key)
        probe = {"content": fixture, "add_special": False, "parse_special": True}
        if token_ids(post_json(base + "/tokenize", probe, args.timeout, key)) != tokenizer.encode(
                fixture, add_special_tokens=False):
            raise ValueError("runtime tokenizer disagrees with the Java deployment prompt")

        def predict(row, timeout):
            prompt = render_deployment_prompt(fixture, row["messages"][1]["content"])
            return native_predict(base, prompt, NATIVE_MAX_TOKENS, timeout, key, tokenizer=tokenizer)

        yield Endpoint(predict, lambda response: native_response(response, markers))


@contextmanager
def qwen_endpoint(args, paths):
    with server(paths["qwen_engine"], paths["qwen_model"], args.qwen_port, release.QWEN_CONTEXT,
                args.timeout, QWEN_OPTIONS) as (base, key, _):
        def predict(row, timeout):
            payload = qwen_payload(row, "qwen", NATIVE_MAX_TOKENS)
            return post_json(base + "/v1/messages", payload, timeout, key)

        yield Endpoint(predict, parse_qwen)


def candidate_paths(common, model, adapter, manifest):
    adapter = Path(adapter).resolve()
    return {**common, "gemma_model": Path(model).resolve(),
            "training_metrics": adapter / "metrics.json",
            "adapter_weights": adapter / "adapter_model.safetensors",
            "export_manifest": Path(manifest).resolve()}


def verify_provenance(paths, hashes):
    if hashes["base_gemma"] != release.BASE_GEMMA_SHA256:
        raise ValueError("base GGUF does not match the published FunctionGemma BF16 revision")
    if hashes["qwen_model"] != release.QWEN_BASELINE_SHA256:
        raise ValueError("Qwen GGUF does not match the registered Qwen3.5 4B Q4_K_M baseline")
    if len({hashes[role] for role in ("base_gemma", "gemma_model", "qwen_model")}) != 3:
        raise ValueError("base, candidate and baseline must be distinct GGUFs")
    max_length = release.verify_training_metrics(paths["training_metrics"], hashes)
    release.verify_export_manifest(paths["export_manifest"], hashes)
    return max_length


def verify_unchanged(paths, hashes):
    for role, expected in hashes.items():
        if release.sha256_file(paths[role]) != expected:
            raise ValueError(f"artifact changed during evaluation: {role}")


def load_sealed(path, train, dev, tokenizer, fixture):
    data = release.verify_holdout(path)
    try:
        rows = release.sealed_rows(data)
        unique_inputs = {row["messages"][1]["content"] for row in rows}
        if len(rows) != ORDERS_TOTAL or len(unique_inputs) != ORDERS_TOTAL:
            raise ValueError("incorrect holdout size")
        release.verify_split_independence(train, dev, rows)
        for row in rows:
            release.verify_row_prompt(tokenizer, fixture, row)
    except ValueError:
        raise ValueError("sealed holdout failed corpus, split or deployment validation") from None
    return rows


def publish(destination, report, lock=None):
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as temp:
        staging = Path(temp) / destination.name
        staging.mkdir()
        (staging / "summary.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                                             encoding="utf-8")
        if lock is not None:
            (staging / "release-lock.json").write_text(json.dumps(lock, sort_keys=True, indent=2) + "\n",
                                                      encoding="utf-8")
        staging.rename(destination)


@contextmanager
def sealed_guard(directory):
    directory.mkdir(parents=True, exist_ok=True)
    with (directory / "guard").open("a+b") as guard:
        guard.seek(0)
        try:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(guard.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(guard, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            raise ValueError("a sealed evaluation is already using this output root") from None
        yield


def new_tally():
    return {"counts": {}, "by_tool": {}, "latency_ms_histogram": {}}


def completed(tally):
    return sum(tally["counts"].values())


def record(tally, result):
    status, tool = result["status"], result["gold"]["name"]
    by_tool = tally["by_tool"].setdefault(tool, {})
    for counts in (tally["counts"], by_tool):
        counts[status] = counts.get(status, 0) + 1
    histogram = tally["latency_ms_histogram"]
    latency = str(result["latency_ms"])
    histogram[latency] = histogram.get(latency, 0) + 1


def summarize_tally(tally):
    total = completed(tally)
    latencies = sorted(float(value) for value, count in tally["latency_ms_histogram"].items()
                       for _ in range(count))
    return {"total": total, "exact_rate": tally["counts"].get("exact", 0) / total,
            "counts": tally["counts"], "by_tool": tally["by_tool"],
            "latency_ms": {label: latencies[math.ceil(quantile * total) - 1]
                           for label, quantile in (("p50", 0.50), ("p95", 0.95))}}


def load_progress(path, identity, rows):
    models = ("qwen", "functiongemma")
    if not path.exists():
        return {"identity": identity, "models": {model: new_tally() for model in models}}
    try:
        state = strict_json(path.read_text(encoding="utf-8"))
        if state["identity"] != identity:
            raise ValueError("sealed progress uses a different lock, corpus or inference protocol")
        if set(state["models"]) != set(models):
            raise TypeError
        for model in models:
            tally = state["models"][model]
            if set(tally) != set(new_tally()) or set(tally["counts"]) - SCORED_STATUSES:
                raise TypeError
            combined = Counter()
            histogram = tally["latency_ms_histogram"]
            for counts in (tally["counts"], histogram, *tally["by_tool"].values()):
                if any(type(count) is not int or count < 1 for count in counts.values()):
                    raise TypeError
            for counts in tally["by_tool"].values():
                combined.update(counts)
            done = completed(tally)
            expected_tools = Counter(release.ORDERS_ERRATA if row.get("delivery_erratum") else expected_call(row)["name"]
                                     for row in rows[:done])
            actual_tools = {tool: sum(counts.values()) for tool, counts in tally["by_tool"].items()}
            if (dict(combined) != tally["counts"] or sum(histogram.values()) != done
                    or done > len(rows) or actual_tools != dict(expected_tools)
                    or any(not math.isfinite(float(value)) or float(value) < 0 for value in histogram)):
                raise TypeError
    except (AttributeError, KeyError, TypeError):
        raise ValueError("invalid sealed progress aggregates") from None
    return state


def write_progress(path, state):
    staging = path.with_suffix(".tmp")
    staging.write_text(json.dumps(state, sort_keys=True) + "\n", encoding="utf-8")
    staging.replace(path)


def run_sealed(args, destination, report, name, paths, hashes, rows, tokenizer, fixture, template):
    progress_dir = destination.parent / ".sealed-progress"
    checkpoint = progress_dir / "aggregates.json"
    identity = {"format": 2, "protocol": release.ORDERS_PROTOCOL, "artifact_sha256": hashes,
                "errata": release.ORDERS_ERRATA,
                "holdout_git_blob": release.orders_holdout_blob(), "java_prompt_sha256": DEPLOYMENT_PROMPT_SHA256,
                "gemma_context": NATIVE_CONTEXT, "qwen_context": release.QWEN_CONTEXT,
                "max_tokens": NATIVE_MAX_TOKENS, "gemma_options": list(GEMMA_OPTIONS),
                "qwen_options": list(QWEN_OPTIONS)}
    remaining = args.max_cases if args.max_cases is not None else len(rows) * 2
    with sealed_guard(progress_dir):
        if destination.exists():
            raise ValueError(f"output already exists: {destination}")
        state = load_progress(checkpoint, identity, rows)
        for model, open_endpoint in (
                ("qwen", lambda: qwen_endpoint(args, paths)),
                ("functiongemma", lambda: gemma_endpoint(args, paths, tokenizer, fixture, template))):
            tally = state["models"][model]
            start = completed(tally)
            end = min(start + remaining, len(rows))
            if start == end:
                continue
            with open_endpoint() as endpoint:
                for row in rows[start:end]:
                    result = run_case(row, endpoint, args.timeout)
                    if result["status"] == "endpoint_error":
                        raise ValueError(f"{model} request failed; saved sealed progress can be resumed")
                    record(tally, release.mark_erratum(row, result))
                    write_progress(checkpoint, state)
            remaining -= end - start
        verify_unchanged(paths, hashes)
        if any(completed(tally) != len(rows) for tally in state["models"].values()):
            return None, INCOMPLETE
        gemma = summarize_tally(state["models"]["functiongemma"])
        qwen = summarize_tally(state["models"]["qwen"])
        passed = accuracy_gate(gemma, qwen)
        report.update({"candidate": name, "errata": release.ORDERS_ERRATA,
                       "models": {"functiongemma": gemma, "qwen": qwen},
                       "holdout_git_blob": identity["holdout_git_blob"],
                       "artifact_sha256": hashes, "accuracy_gate": passed})
        publish(destination, report)
        checkpoint.unlink()
        return report, 0 if passed else 1


def run(args):
    output_root = args.output_root.resolve()
    destination = output_root / args.mode
    if destination.exists():
        raise ValueError(f"output already exists: {destination}")
    common = {name: getattr(args, name).resolve() for name in (
        "train", "dev", "base_gemma", "gemma_engine", "qwen_engine", "qwen_model", "original_template")}
    candidates = {name: candidate_paths(common, model, adapter, manifest)
                  for name, model, adapter, manifest in args.candidate}
    locks = {}
    max_lengths = []
    if args.mode == "sealed":
        name, paths = next(iter(candidates.items()))
        lock_path = args.lock or output_root / "dev" / "release-lock.json"
        locks[name] = release.verify_assets(lock_path, paths)
        max_lengths.append(verify_provenance(paths, locks[name]))
    else:
        common_hashes = {role: release.sha256_file(path) for role, path in common.items()}
        for name, paths in candidates.items():
            hashes = {**common_hashes, **{role: release.sha256_file(paths[role])
                                         for role in release.ASSETS if role not in common}}
            max_lengths.append(verify_provenance(paths, hashes))
            locks[name] = hashes

    template = common["original_template"].read_bytes().decode("utf-8")
    fixture = build_java_fixture(template)
    tokenizer = load_tokenizer(args.tokenizer.resolve())
    release.verify_deployment_prompt(tokenizer, template, fixture)
    train, dev = load_rows(common["train"]), load_rows(common["dev"])
    release.verify_split_independence(train, dev, ())
    for row in (*train, *dev):
        release.verify_row_prompt(tokenizer, fixture, row)
        encode_row(tokenizer, row, min(max_lengths))

    report = {"protocol": release.ORDERS_PROTOCOL, "mode": args.mode,
              "java_prompt_sha256": DEPLOYMENT_PROMPT_SHA256}
    if args.mode == "sealed":
        name, paths = next(iter(candidates.items()))
        rows = load_sealed(args.holdout.resolve(), train, dev, tokenizer, fixture)
        report["counts"] = {"train": len(train), "dev": len(dev), "holdout": len(rows)}
        return run_sealed(args, destination, report, name, paths, locks[name], rows, tokenizer, fixture, template)

    with qwen_endpoint(args, common) as endpoint:
        qwen = summarize([run_case(row, endpoint, args.timeout) for row in dev])
    summaries = {}
    for name, paths in candidates.items():
        with gemma_endpoint(args, paths, tokenizer, fixture, template) as endpoint:
            summaries[name] = summarize([run_case(row, endpoint, args.timeout) for row in dev])
        verify_unchanged(paths, {role: digest for role, digest in locks[name].items() if role not in common})
    verify_unchanged(common, {role: next(iter(locks.values()))[role] for role in common})

    complete = not any(summary["counts"].get("endpoint_error") for summary in (qwen, *summaries.values()))
    winner = max(summaries, key=lambda name: summaries[name]["counts"].get("exact", 0)) if complete else None
    report.update({"qwen": qwen, "candidates": summaries, "selected_candidate": winner})
    if winner is None:
        return report, 1
    publish(destination, report, locks[winner])
    return report, 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest="mode", required=True)
    common = argparse.ArgumentParser(add_help=False)
    for option in ("train", "dev", "base-gemma", "gemma-engine", "original-template", "tokenizer", "output-root"):
        common.add_argument("--" + option, type=Path, required=True)
    common.add_argument("--qwen-engine", type=Path, help="defaults to --gemma-engine")
    common.add_argument("--qwen-model", type=Path, default=DEFAULT_QWEN, help=f"default: {DEFAULT_QWEN}")
    common.add_argument("--gemma-port", type=int, default=0, help="loopback port, 0 selects a free port")
    common.add_argument("--qwen-port", type=int, default=0, help="loopback port, 0 selects a free port")
    common.add_argument("--timeout", type=float, default=120, help="startup and per-request timeout in seconds")
    common.add_argument("--candidate", nargs=4, action="append", required=True,
                        metavar=("NAME", "GGUF", "ADAPTER_DIR", "EXPORT_MANIFEST"),
                        help="repeat in dev; ties keep the first candidate in command order")
    modes.add_parser("dev", parents=[common], help="score development data and write the winner lock")
    sealed = modes.add_parser("sealed", parents=[common], help="apply the release gate to the locked winner")
    sealed.add_argument("--holdout", type=Path, required=True)
    sealed.add_argument("--lock", type=Path, help="defaults to OUTPUT_ROOT/dev/release-lock.json")
    sealed.add_argument("--max-cases", type=int, help="advance at most this many requests; exit 75 if unfinished")
    args = parser.parse_args()
    if not math.isfinite(args.timeout) or args.timeout <= 0:
        parser.error("--timeout must be positive and finite")
    if not all(0 <= port <= 65535 for port in (args.gemma_port, args.qwen_port)):
        parser.error("ports must be between 0 and 65535")
    if args.gemma_port and args.gemma_port == args.qwen_port:
        parser.error("use different explicit ports for FunctionGemma and Qwen")
    if args.mode == "sealed" and args.max_cases is not None and args.max_cases <= 0:
        parser.error("--max-cases must be positive")
    names = [name for name, *_ in args.candidate]
    if len(set(names)) != len(names) or (args.mode == "sealed" and len(names) != 1):
        parser.error("candidate names must be distinct; sealed requires exactly one candidate")
    args.qwen_engine = args.qwen_engine or args.gemma_engine
    try:
        report, status = run(args)
    except KeyboardInterrupt:
        return 130
    except (ImportError, OSError, ValueError) as error:
        parser.error(str(error))
    if report is not None:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    return status


if __name__ == "__main__":
    raise SystemExit(main())
