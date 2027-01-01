"""Install the exact local FunctionGemma model cleared by both trial-orders-v2 gates."""

import argparse
import json
import os
import re
import shutil
import tempfile
from pathlib import Path

from dataset import strict_json
from evaluate import DEPLOYMENT_PROMPT_SHA256, ORDERS_TOTAL, accuracy_gate
from release import ORDERS_PROTOCOL, orders_holdout_blob, sha256_file

MODEL_NAME = "functiongemma-270m-it.gguf"
MANIFEST_NAME = MODEL_NAME + ".release.json"


def build_manifest(report, safety):
    holdout = orders_holdout_blob()
    if (not isinstance(report, dict) or report.get("protocol") != ORDERS_PROTOCOL
            or report.get("holdout_git_blob") != holdout
            or report.get("java_prompt_sha256") != DEPLOYMENT_PROMPT_SHA256
            or report.get("accuracy_gate") is not True):
        raise ValueError("a passing trial-orders-v2 release report for the pinned holdout is required")
    counts = report.get("counts")
    models = report.get("models")
    if not isinstance(counts, dict) or counts.get("holdout") != ORDERS_TOTAL or not isinstance(models, dict):
        raise ValueError("the release report must cover the complete pinned holdout")
    gemma, qwen = models.get("functiongemma"), models.get("qwen")
    if not isinstance(gemma, dict) or not isinstance(qwen, dict) or not accuracy_gate(gemma, qwen):
        raise ValueError("release scores do not pass the trial-orders-v2 accuracy gate")
    artifacts = report.get("artifact_sha256")
    digest = artifacts.get("gemma_model") if isinstance(artifacts, dict) else None
    if not isinstance(digest, str) or not re.fullmatch(r"[a-f0-9]{64}", digest):
        raise ValueError("release report must identify the evaluated GGUF by SHA-256")
    if (not isinstance(safety, dict) or safety.get("safe") is not True
            or safety.get("protocol") != ORDERS_PROTOCOL or safety.get("sha256") != digest
            or safety.get("holdout_blob") != holdout):
        raise ValueError("independent game safety evidence must pass for the same protocol, GGUF and holdout")
    return {"protocol": ORDERS_PROTOCOL, "sha256": digest, "holdout_blob": holdout,
            "exact": gemma["counts"]["exact"], "total": ORDERS_TOTAL,
            "qwen_exact": qwen["counts"].get("exact", 0), "safe": True}


def install(model, model_dir, report, safety):
    manifest = build_manifest(report, safety)
    model_dir.mkdir(parents=True, exist_ok=True)
    destination = model_dir / MANIFEST_NAME
    with tempfile.TemporaryDirectory(prefix=".trial-orders-", dir=model_dir) as temporary:
        staging = Path(temporary)
        staged_model = staging / MODEL_NAME
        shutil.copyfile(model, staged_model)
        if sha256_file(staged_model) != manifest["sha256"]:
            raise ValueError("candidate GGUF does not match the evaluated SHA-256")
        staged_manifest = staging / MANIFEST_NAME
        staged_manifest.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        # The runtime verifies the digest before loading. Publish the approval only after the model.
        os.replace(staged_model, model_dir / MODEL_NAME)
        os.replace(staged_manifest, destination)
    return destination


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report", type=Path, required=True, help="JSON from release.py")
    parser.add_argument("--safety", type=Path, required=True, help="JSON from independent game safety verification")
    parser.add_argument("--model", type=Path, required=True, help="the evaluated FunctionGemma GGUF")
    parser.add_argument("--model-dir", type=Path, required=True, help="the runtime model directory")
    args = parser.parse_args()
    try:
        report = strict_json(args.report.read_text(encoding="utf-8-sig"))
        safety = strict_json(args.safety.read_text(encoding="utf-8-sig"))
        destination = install(args.model, args.model_dir, report, safety)
    except (OSError, ValueError) as error:
        parser.error(str(error))
    print(destination.resolve())


if __name__ == "__main__":
    main()
