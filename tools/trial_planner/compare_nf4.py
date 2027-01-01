"""Frozen, aggregate-only A/B on the identical NF4 base, with one PEFT adapter."""
import argparse
import hashlib
import json
from pathlib import Path

from peft import PeftModel
import torch
from transformers import AutoTokenizer

from short_train import SYSTEM, base_model, generate, resources
import paired


def run(args):
    blob = args.cases.read_bytes()
    if hashlib.sha256(blob).hexdigest() != args.sha256: raise ValueError("blind input changed")
    rows = json.loads(blob)
    paired._batch(rows)
    if args.output.exists(): raise FileExistsError(args.output)
    args.output.mkdir(parents=True)
    tokenizer = AutoTokenizer.from_pretrained(args.root,local_files_only=True)
    base = base_model(args.root)
    model = PeftModel.from_pretrained(base,args.adapter,is_trainable=False,local_files_only=True)
    model.eval()
    digest=hashlib.sha256((args.adapter/"adapter_model.safetensors").read_bytes()).hexdigest()
    def evaluate(label):
        torch.manual_seed(42)
        torch.cuda.reset_peak_memory_stats()
        def respond(system,user):
            return generate(model,tokenizer,system,user)
        report = paired.evaluate(rows,respond,SYSTEM)
        report.update(label=label, cases_sha256=args.sha256, adapter_sha256=digest, gpu=resources())
        with (args.output/(label+".json")).open("x",encoding="utf-8") as fp:
            json.dump(report,fp,indent=2)
        print(label,report["total"],flush=True)
    with model.disable_adapter():
        evaluate("base")
    evaluate("adapter")


if __name__ == "__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    for flag in ("root","adapter","cases","output"): cli.add_argument("--"+flag,type=Path,required=True)
    cli.add_argument("--sha256", required=True)
    run(cli.parse_args())
