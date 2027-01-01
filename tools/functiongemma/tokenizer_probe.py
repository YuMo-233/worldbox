"""Check whether a local tokenizer preserves distinct Chinese orders before scoring a model."""

import argparse
import hashlib
import json
from collections import Counter, defaultdict
from pathlib import Path

from tokenizers import Tokenizer


PROBES = (("进攻A点", "撤离A点"), ("派人砍树", "先别派人砍树"), ("开门", "不要开门"))


def audit(tokenizer_path, dev_file, tool_file):
    blob = tokenizer_path.read_bytes()
    tokenizer = Tokenizer.from_str(blob.decode("utf-8"))

    def ids(text):
        return tuple(tokenizer.encode(text, add_special_tokens=False).ids)

    pairs = [{word: ids(word) for word in pair} for pair in PROBES]
    tools = [item["function"] for item in json.loads(tool_file.read_text(encoding="utf-8"))]
    groups = defaultdict(Counter)
    widths = []
    schema = json.dumps(tools, ensure_ascii=False, separators=(",", ":"))
    for line in dev_file.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        messages = json.loads(line)["messages"]
        text = messages[1]["content"]
        gold = messages[-1]["tool_calls"][0]["function"]
        groups[ids(text)][json.dumps(gold, sort_keys=True)] += 1
        prompt = ("<|im_start|>system\n" + schema + "\n<|im_end|>\n<|im_start|>user\n"
                  + text + "\n<|im_end|>\n<|im_start|>assistant\n")
        widths.append(len(ids(prompt)))
    return {
        "sha256": hashlib.sha256(blob).hexdigest(), "cases": pairs,
        "preserves_contrasts": all(all(p.values()) and len(set(p.values())) == 2 for p in pairs),
        "dev_examples": len(widths), "distinct_user_encodings": len(groups),
        "best_possible_exact_if_only_user_tokens_vary": sum(max(g.values()) for g in groups.values()),
        "compact_chatml_tokens": [min(widths), max(widths)],
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tokenizer_json", type=Path)
    parser.add_argument("dev_jsonl", type=Path)
    parser.add_argument("tools_json", type=Path)
    args = parser.parse_args()
    result = audit(args.tokenizer_json, args.dev_jsonl, args.tools_json)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    raise SystemExit(0 if result["preserves_contrasts"] else 1)
