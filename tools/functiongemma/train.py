"""Fine-tune a locally available FunctionGemma checkpoint with LoRA."""

import argparse
from hashlib import file_digest
from importlib.metadata import version
import json
from pathlib import Path
import time

from dataset import load_rows
from evaluate import END_TURN, parse_native


SLICE_HISTORY = "training_slices.json"
CUDA_PEAKS = ("peak_cuda_allocated_bytes", "peak_cuda_reserved_bytes")
UNKNOWN = "unknown"


def load_training_slices(checkpoint):
    if checkpoint is None:
        return 0, []
    checkpoint = Path(checkpoint)
    state = json.loads((checkpoint / "trainer_state.json").read_text(encoding="utf-8"))
    step = state["global_step"]
    history = checkpoint / SLICE_HISTORY
    if not history.is_file():
        return step, []
    slices = json.loads(history.read_text(encoding="utf-8"))
    end = slices[0]["start_step"] if slices else step
    for segment in slices:
        if segment["start_step"] != end or segment["end_step"] < end:
            raise ValueError(f"Non-contiguous training slices in {history}")
        end = segment["end_step"]
    if end != step:
        raise ValueError(f"Training slices in {history} do not reach checkpoint step {step}")
    return step, slices


def save_training_slices(checkpoint, slices):
    history = checkpoint / SLICE_HISTORY
    staging = history.with_suffix(".tmp")
    staging.write_text(json.dumps(slices, indent=2) + "\n", encoding="utf-8")
    staging.replace(history)


def aggregate_training_slices(slices, trainer_metrics, use_cuda):
    unrecorded_steps = slices[0]["start_step"]
    completed_steps = slices[-1]["end_step"]
    recorded_seconds = sum(segment["seconds"] for segment in slices)
    total_seconds = UNKNOWN if unrecorded_steps else recorded_seconds
    train_metrics = dict(trainer_metrics, train_runtime=total_seconds)
    train_metrics["train_steps_per_second"] = (
        completed_steps / recorded_seconds if not unrecorded_steps and recorded_seconds else UNKNOWN
    )
    if unrecorded_steps or len(slices) > 1:
        # Trainer only returns the final invocation’s values for loss and sample throughput.
        train_metrics["train_loss"] = UNKNOWN
        train_metrics["train_samples_per_second"] = UNKNOWN
    summary = {
        "segments": slices,
        "completed_steps": completed_steps,
        "unrecorded_steps": unrecorded_steps,
        "recorded_steps": completed_steps - unrecorded_steps,
        "recorded_seconds": recorded_seconds,
        "total_seconds": total_seconds,
    }
    metrics = {"train": train_metrics, "training_slices": summary}
    if use_cuda:
        for key in CUDA_PEAKS:
            recorded_peak = max(segment[key] for segment in slices)
            summary[f"recorded_{key}"] = recorded_peak
            metrics[key] = UNKNOWN if unrecorded_steps else recorded_peak
    return metrics


def encode_row(tokenizer, row, max_length):
    messages = row["messages"]
    tools = row["tools"]
    call = messages[-1]["tool_calls"][0]["function"]

    prompt = tokenizer.apply_chat_template(
        messages[:-1], tools=tools, tokenize=False, add_generation_prompt=True
    )
    full = tokenizer.apply_chat_template(
        messages, tools=tools, tokenize=False, add_generation_prompt=False
    )
    if not full.startswith(prompt):
        raise ValueError("chat template produces different training and generation prefixes")
    completion = full[len(prompt):]
    # The native single-call template cues the tool response after the call.
    rendered_call = completion.rstrip().removesuffix("<start_function_response>")
    rendered_call = rendered_call.rstrip().removesuffix(END_TURN).rstrip()
    if parse_native(rendered_call) != call:
        raise ValueError("chat template changed the expected FunctionGemma call or its arguments")

    prefix_ids = tokenizer.encode(prompt, add_special_tokens=False)
    token_ids = tokenizer.encode(full, add_special_tokens=False)
    prefix_length = len(prefix_ids)
    if len(token_ids) <= prefix_length or token_ids[:prefix_length] != prefix_ids:
        raise ValueError("chat tokenization does not preserve the supervised answer boundary")
    if len(token_ids) > max_length:
        raise ValueError(f"{len(token_ids)} tokens exceed --max-length {max_length}")
    return {
        "input_ids": token_ids,
        "labels": [-100] * prefix_length + token_ids[prefix_length:],
    }


def encode_rows(path, rows, tokenizer, max_length):
    examples = []
    for row in rows:
        try:
            examples.append(encode_row(tokenizer, row, max_length))
        except ValueError as error:
            raise ValueError(f"{path}: {row['id']}: {error}") from error
    return examples


def check_split(train_rows, dev_rows):
    keys = {
        "row IDs": lambda row: row["id"],
        "paraphrase families": lambda row: row["family"],
        "player requests": lambda row: row["messages"][1]["content"].split("\n", 1)[0].strip(),
    }
    for label, key in keys.items():
        overlap = {key(row) for row in train_rows} & {key(row) for row in dev_rows}
        if overlap:
            raise ValueError(f"train and dev share {label}: {sorted(overlap)[:5]}")


def sha256(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def collate(rows, pad_token_id):
    import torch

    width = max(len(row["input_ids"]) for row in rows)
    input_ids = torch.full((len(rows), width), pad_token_id, dtype=torch.long)
    labels = torch.full_like(input_ids, -100)
    attention_mask = torch.zeros_like(input_ids)
    for index, row in enumerate(rows):
        length = len(row["input_ids"])
        input_ids[index, :length] = torch.tensor(row["input_ids"])
        labels[index, :length] = torch.tensor(row["labels"])
        attention_mask[index, :length] = 1
    # Keep every context token in attention. Only project the tail through the 262k vocabulary.
    # Causal loss shifts labels by one, so keep the last prompt position as well.
    first = min(row["labels"].index(next(label for label in row["labels"] if label != -100)) for row in rows)
    start = max(0, first - 1)
    return {"input_ids": input_ids, "labels": labels[:, start:], "attention_mask": attention_mask,
            "logits_to_keep": width - start}


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path, required=True, help="Local HF model directory")
    parser.add_argument("--train", type=Path, required=True, help="Training JSONL")
    parser.add_argument("--tools", type=Path, help="Optional shared tool dictionary JSON")
    parser.add_argument("--source-gguf", type=Path, help="Original GGUF used to reconstruct the local HF checkpoint")
    parser.add_argument("--dev", type=Path, help="Optional development JSONL")
    parser.add_argument("--output", type=Path, required=True, help="New adapter directory")
    parser.add_argument("--device", choices=("cuda", "cpu"), default="cuda")
    parser.add_argument("--max-length", type=int, default=2048)
    parser.add_argument("--epochs", type=float, default=3)
    parser.add_argument("--max-steps", type=int, default=-1)
    parser.add_argument("--slice-seconds", type=int, default=0,
                        help="Save optimizer and sampler state here between bounded local runs")
    parser.add_argument("--batch-size", type=int, default=1)
    parser.add_argument("--gradient-accumulation", type=int, default=8)
    parser.add_argument("--learning-rate", type=float, default=2e-4)
    parser.add_argument("--rank", type=int, default=8)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()
    if args.slice_seconds < 0:
        parser.error("--slice-seconds cannot be negative")
    if not args.model.is_dir():
        parser.error("--model must be an existing local directory")
    if args.source_gguf is not None and not args.source_gguf.is_file():
        parser.error("--source-gguf must be an existing local file")
    if args.output.exists():
        parser.error("--output must be a new directory")
    for name in ("max_length", "epochs", "batch_size", "gradient_accumulation", "learning_rate", "rank"):
        if getattr(args, name) <= 0:
            parser.error(f"--{name.replace('_', '-')} must be positive")
    if args.max_steps != -1 and args.max_steps <= 0:
        parser.error("--max-steps must be -1 or a positive integer")
    return args


def main():
    args = parse_args()
    from functools import partial
    import tempfile

    import torch
    from peft import LoraConfig, get_peft_model
    from transformers import (
        AutoModelForCausalLM, AutoTokenizer, Trainer, TrainingArguments, set_seed,
    )

    use_cuda = args.device == "cuda"
    if use_cuda and not torch.cuda.is_available():
        raise SystemExit("CUDA is unavailable. Use the CUDA lock or explicitly select --device cpu.")
    if use_cuda and not torch.cuda.is_bf16_supported():
        raise SystemExit("The CUDA training path needs bfloat16 support.")
    set_seed(args.seed)
    model_path = args.model.resolve()
    tokenizer = AutoTokenizer.from_pretrained(model_path, local_files_only=True)
    if tokenizer.pad_token_id is None:
        raise ValueError("model tokenizer must have a pad token")
    training_examples = load_rows(args.train, args.tools)
    train_rows = encode_rows(args.train, training_examples, tokenizer, args.max_length)
    dev_rows = None
    if args.dev is not None:
        development_examples = load_rows(args.dev, args.tools)
        check_split(training_examples, development_examples)
        dev_rows = encode_rows(args.dev, development_examples, tokenizer, args.max_length)
    model = AutoModelForCausalLM.from_pretrained(
        model_path, local_files_only=True, use_safetensors=True,
        dtype=torch.bfloat16 if use_cuda else torch.float32,
    )
    model.config.use_cache = False
    model = get_peft_model(model, LoraConfig(
        task_type="CAUSAL_LM", r=args.rank, lora_alpha=2 * args.rank,
        target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"],
    ))
    model.print_trainable_parameters()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    checkpoint_dir = args.output.with_name(args.output.name + ".resume")
    resume = None
    callbacks = []
    if args.slice_seconds:
        from transformers import TrainerCallback
        from transformers.trainer_utils import get_last_checkpoint
        checkpoint_dir.mkdir(exist_ok=True)
        inputs = {k: str(v) for k, v in vars(args).items() if k != "slice_seconds"}
        for key in ("train", "dev", "tools", "source_gguf"):
            if path := getattr(args, key):
                inputs[key] = sha256(path)
        spec = checkpoint_dir / "inputs.json"
        if spec.exists():
            if json.loads(spec.read_text(encoding="utf-8")) != inputs:
                raise ValueError("Training inputs changed since checkpoint")
            resume = get_last_checkpoint(str(checkpoint_dir))
        else:
            if any(checkpoint_dir.iterdir()):
                raise ValueError("Unknown checkpoint directory")
            spec.write_text(json.dumps(inputs, sort_keys=True), encoding="utf-8")
        deadline = time.monotonic() + args.slice_seconds

        class TimeSlice(TrainerCallback):
            def on_step_end(self, args, state, control, **kwargs):
                if time.monotonic() >= deadline and state.global_step < state.max_steps:
                    control.should_save = True
                    control.should_training_stop = True
                return control

        callbacks.append(TimeSlice())
    start_step, slices = load_training_slices(resume)
    # Keep incomplete adapter files out of the requested output directory.
    with tempfile.TemporaryDirectory(prefix=".functiongemma-", dir=args.output.parent) as temp:
        staging = Path(temp) / "adapter"
        trainer = Trainer(
            model=model,
            callbacks=callbacks,
            args=TrainingArguments(
                output_dir=str(checkpoint_dir if args.slice_seconds else staging),
                save_total_limit=2,
                use_cpu=not use_cuda, bf16=use_cuda,
                gradient_checkpointing=use_cuda,
                gradient_checkpointing_kwargs={"use_reentrant": False},
                per_device_train_batch_size=args.batch_size,
                per_device_eval_batch_size=args.batch_size,
                gradient_accumulation_steps=args.gradient_accumulation,
                num_train_epochs=args.epochs, max_steps=args.max_steps,
                learning_rate=args.learning_rate, seed=args.seed,
                logging_steps=1, save_strategy="no", report_to="none", disable_tqdm=True,
                remove_unused_columns=False, dataloader_pin_memory=use_cuda,
                prediction_loss_only=True,
            ),
            train_dataset=train_rows, eval_dataset=dev_rows,
            data_collator=partial(collate, pad_token_id=tokenizer.pad_token_id),
        )
        if use_cuda:
            torch.cuda.reset_peak_memory_stats()
        started = time.monotonic()
        result = trainer.train(resume_from_checkpoint=resume)
        end_step = trainer.state.global_step
        segment = {"start_step": start_step, "end_step": end_step, "seconds": time.monotonic() - started}
        if use_cuda:
            segment[CUDA_PEAKS[0]] = torch.cuda.max_memory_allocated()
            segment[CUDA_PEAKS[1]] = torch.cuda.max_memory_reserved()
        slices.append(segment)
        if end_step < trainer.state.max_steps:
            save_training_slices(checkpoint_dir / f"checkpoint-{end_step}", slices)
            print(json.dumps({"paused_at": end_step, "total_steps": trainer.state.max_steps}))
            return
        trainer.save_model(staging)
        tokenizer.save_pretrained(staging)
        metrics = {
            **aggregate_training_slices(slices, result.metrics, use_cuda),
            "train_sha256": sha256(args.train),
            "base_weights_sha256": {
                path.name: sha256(path) for path in sorted(model_path.glob("*.safetensors"))
            },
            "versions": {name: version(name) for name in ("torch", "transformers", "peft", "accelerate")},
            "settings": {name: value for name, value in vars(args).items() if not isinstance(value, Path)},
        }
        if args.source_gguf is not None:
            metrics["base_gguf_sha256"] = sha256(args.source_gguf)
        if args.dev is not None:
            metrics["dev_sha256"] = sha256(args.dev)
        if args.tools is not None:
            metrics["tools_sha256"] = sha256(args.tools)
        if dev_rows is not None:
            metrics["dev"] = trainer.evaluate()
        (staging / "metrics.json").write_text(json.dumps(metrics, indent=2) + "\n", encoding="utf-8")
        staging.rename(args.output)


if __name__ == "__main__":
    main()
