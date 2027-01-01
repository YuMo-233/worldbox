"""Exercise the local LoRA pipeline with a randomly initialized Gemma 3 model."""

import argparse
import json
import math
from pathlib import Path
import subprocess
import sys
import tempfile

from dataset import DEVELOPER, TOOLS, player_message
from export import CONTROL_TOKENS


# Minimal synthetic template with a native-style call boundary for this fixture.
TEMPLATE = """{{ bos_token }}{% for message in messages %}
{{- '<start_of_turn>' + ('model' if message.role == 'assistant' else message.role) + '\n' }}
{%- if message.role == 'developer' %}{{ message.content }}
{%- for tool in tools %}{{ '<start_function_declaration>' + (tool.function | tojson) + '<end_function_declaration>' }}{% endfor %}
{%- elif message.role == 'assistant' %}
{%- set call = message.tool_calls[0].function %}
{{- '<start_function_call>call:' + call.name + '{' }}
{%- for name, value in call.arguments | dictsort %}
{{- name + ':<escape>' + value + '<escape>' + (',' if not loop.last else '') }}
{%- endfor %}{{ '}<end_function_call><start_function_response>' }}
{%- else %}{{ message.content }}{{ '<end_of_turn>\n' }}{% endif %}
{%- endfor %}{% if add_generation_prompt %}{{ '<start_of_turn>model\n' }}{% endif %}"""


def write_example(path, identifier, words, topic):
    row = {
        "id": identifier, "family": identifier, "tools": TOOLS,
        "messages": [
            {"role": "developer", "content": DEVELOPER},
            {"role": "user", "content": player_message(words)},
            {"role": "assistant", "tool_calls": [{"type": "function", "function": {
                "name": "query", "arguments": {"topic": topic},
            }}]},
        ],
    }
    path.write_text(json.dumps(row, ensure_ascii=False) + "\n", encoding="utf-8")


def create_model(directory):
    import sentencepiece as spm
    import torch
    from transformers import Gemma3ForCausalLM, Gemma3TextConfig, GemmaTokenizerFast

    prefix = directory / "tokenizer"
    corpus = DEVELOPER + "\n" + json.dumps(TOOLS, ensure_ascii=False)
    corpus += "\n" + player_message("先看看我们这边最近怎么样")
    corpus += "\nmodel developer assistant user query call world supply"
    spm.SentencePieceTrainer.train(
        sentence_iterator=iter(corpus.splitlines()), model_prefix=str(prefix),
        model_type="unigram", vocab_size=512, hard_vocab_limit=False,
        unk_id=3, bos_id=2, eos_id=1, pad_id=0,
        unk_piece="<unk>", bos_piece="<bos>", eos_piece="<eos>", pad_piece="<pad>",
        user_defined_symbols=list(CONTROL_TOKENS), minloglevel=2,
    )
    tokenizer = GemmaTokenizerFast(
        vocab_file=str(prefix.with_suffix(".model")), chat_template=TEMPLATE,
        unk_token="<unk>", bos_token="<bos>", eos_token="<eos>", pad_token="<pad>",
    )
    tokenizer.add_special_tokens({"additional_special_tokens": list(CONTROL_TOKENS)})
    tokenizer.save_pretrained(directory)
    torch.manual_seed(42)
    config = Gemma3TextConfig(
        vocab_size=len(tokenizer), hidden_size=64, intermediate_size=128,
        num_hidden_layers=2, num_attention_heads=2, num_key_value_heads=1, head_dim=32,
        layer_types=["sliding_attention", "full_attention"], max_position_embeddings=4096,
        sliding_window=512, pad_token_id=tokenizer.pad_token_id,
        bos_token_id=tokenizer.bos_token_id, eos_token_id=tokenizer.eos_token_id,
    )
    Gemma3ForCausalLM(config).save_pretrained(directory)


def verify_reload(base, adapter):
    import torch
    from peft import PeftModel
    from transformers import AutoModelForCausalLM, AutoTokenizer

    tokenizer = AutoTokenizer.from_pretrained(adapter, local_files_only=True)
    input_ids = tokenizer("model query world", return_tensors="pt")["input_ids"]
    original = AutoModelForCausalLM.from_pretrained(base, local_files_only=True, use_safetensors=True)
    with torch.inference_mode():
        original_scores = original(input_ids).logits
    reloaded = PeftModel.from_pretrained(original, adapter, local_files_only=True).eval()
    with torch.inference_mode():
        adapter_scores = reloaded(input_ids).logits
        merged_scores = reloaded.merge_and_unload(safe_merge=True)(input_ids).logits
    if torch.equal(original_scores, adapter_scores):
        raise ValueError("LoRA update had no effect after independent reload")
    torch.testing.assert_close(adapter_scores, merged_scores, atol=1e-5, rtol=1e-5)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work-dir", type=Path, required=True, help="Existing temporary workspace")
    parser.add_argument("--device", choices=("cpu", "cuda"), default="cuda")
    parser.add_argument("--converter", type=Path, help="Also exercise real GGUF conversion")
    args = parser.parse_args()
    scripts = Path(__file__).resolve().parent
    with tempfile.TemporaryDirectory(prefix="smoke-", dir=args.work_dir.resolve()) as temp:
        work = Path(temp)
        base = work / "base"
        base.mkdir()
        create_model(base)
        train, dev, adapter = (work / name for name in ("train.jsonl", "dev.jsonl", "adapter"))
        write_example(train, "smoke-train", "看看附近进展", "world")
        write_example(dev, "smoke-dev", "我们粮食还够吗", "supply")
        subprocess.run([
            sys.executable, "-B", str(scripts / "train.py"), "--model", str(base),
            "--train", str(train), "--dev", str(dev), "--output", str(adapter),
            "--device", args.device, "--max-steps", "1", "--gradient-accumulation", "1",
            "--max-length", "4096",
        ], check=True)
        metrics = json.loads((adapter / "metrics.json").read_text(encoding="utf-8"))
        if not math.isfinite(metrics["train"]["train_loss"]) or not math.isfinite(metrics["dev"]["eval_loss"]):
            raise ValueError(f"non-finite smoke-test loss: {metrics}")
        verify_reload(base, adapter)
        if args.converter is not None:
            subprocess.run([
                sys.executable, "-B", str(scripts / "export.py"), "--model", str(base),
                "--adapter", str(adapter), "--converter", str(args.converter.resolve()),
                "--output", str(work / "smoke.gguf"),
            ], check=True)
    print(f"Synthetic Gemma 3 LoRA smoke test passed on {args.device}.")


if __name__ == "__main__":
    main()
