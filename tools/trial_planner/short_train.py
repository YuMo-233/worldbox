"""Small local Qwen3.5 text-only NF4 pilot. No game installation or network use."""
import argparse
import hashlib
import importlib.metadata
import math
import json
from pathlib import Path
import random
import shutil
import time

import bitsandbytes as bnb
import psutil
import torch
from transformers import AutoTokenizer, Qwen3_5ForCausalLM

from examples import SYSTEM, training_rows
from fetch_qwen import ASSETS, verify
from nf4_check import attach, nf4


def tokens(tokenizer, system, user):
    prompt = tokenizer.apply_chat_template([{"role":"system", "content":system},
                                             {"role":"user", "content":user}],
                                            tokenize=False, add_generation_prompt=True, enable_thinking=False)
    return tokenizer.encode(prompt, add_special_tokens=False)


def batches(tokenizer, steps):
    records = []
    for row in training_rows():
        prompt = tokens(tokenizer, row["system"], row["user"])
        reply = tokenizer.encode(row["assistant"], add_special_tokens=False) + [tokenizer.eos_token_id]
        records.append((prompt, reply))
    if len(records) != 32: raise ValueError("unexpected pilot corpus")
    records.sort(key=lambda pair:sum(map(len,pair)))
    if steps==1: records = records[:1]
    elif steps==32: random.Random(42).shuffle(records)
    else: raise ValueError("only one step or 32 steps allowed")
    lengths = [len(p)+len(a) for p,a in records]
    if max(lengths) > (256 if steps==1 else 512): raise ValueError(f"oversized examples {min(lengths)}-{max(lengths)}")
    print({"steps":steps,"total_tokens":sum(lengths),"min":min(lengths),"max":max(lengths)},flush=True)
    return records


def resources():
    torch.cuda.synchronize()
    return {"allocated":torch.cuda.max_memory_allocated(), "reserved":torch.cuda.max_memory_reserved(),
            "cuda_free":torch.cuda.mem_get_info()[0], "host_free":psutil.virtual_memory().available,
            "peak_rss":getattr(psutil.Process().memory_info(), "peak_wset", None)}


class TensorSlice:
    """Materialize one tensor at a time without mapping a multi-GB shard on Windows."""
    def __init__(self, path, start, meta):
        self.path = path
        lo, hi = meta["data_offsets"]
        self.offset = start + lo
        self.dtype = {"BF16": torch.bfloat16, "F32": torch.float32}[meta["dtype"]]
        self.shape = tuple(meta["shape"])
        self.length = hi - lo
        if lo < 0 or start + hi > path.stat().st_size or self.length != math.prod(self.shape) * self.dtype.itemsize:
            raise ValueError("bad tensor extent")
        self.loaded = False

    def __getitem__(self, key):
        if key is not Ellipsis: raise ValueError("expected a whole tensor")
        data = bytearray(self.length)
        with self.path.open("rb", buffering=0) as src:
            src.seek(self.offset)
            if src.readinto(data) != self.length: raise EOFError(self.path)
        self.loaded = True
        return torch.frombuffer(data, dtype=self.dtype).view(self.shape)


def text_weights(root, index):
    expected = {key for key in index if key.startswith("model.language_model.")}
    weights = {}
    for name in sorted(set(index.values())):
        if name not in ASSETS or not name.endswith(".safetensors"): raise ValueError("unexpected shard")
        path = root / name
        with path.open("rb") as src:
            size = int.from_bytes(src.read(8), "little")
            if not 0 < size < 2**24: raise ValueError("invalid header")
            header = json.loads(src.read(size))
        for key, meta in header.items():
            if not key.startswith("model.language_model."): continue
            if key in weights or index.get(key) != name: raise ValueError("inconsistent text index")
            weights[key] = TensorSlice(path, 8 + size, meta)
    if weights.keys() != expected or len(weights) != 426: raise ValueError("incomplete text weights")
    return weights


def base_model(root):
    index=json.loads((root/"model.safetensors.index.json").read_text(encoding="utf-8"))["weight_map"]
    config=json.loads((root/"config.json").read_text(encoding="utf-8"))["text_config"]
    if not config["tie_word_embeddings"] or "model.language_model.embed_tokens.weight" not in index:
        raise ValueError("unexpected embedding layout")
    weights = text_weights(root, index)
    cfg = Qwen3_5ForCausalLM.config_class.from_pretrained(root, local_files_only=True)
    model, report = Qwen3_5ForCausalLM.from_pretrained(None, config=cfg, state_dict=weights, local_files_only=True,
                         quantization_config=nf4(),dtype=torch.bfloat16,device_map={"":0},output_loading_info=True)
    if any(report.values()):
        raise ValueError({k: (len(v),list(v)[:2]) for k,v in report.items() if v})
    if not all(t.loaded for t in weights.values()): raise ValueError("skipped a text weight")
    embedding = model.get_input_embeddings()
    head = model.get_output_embeddings()
    if (head.weight is not embedding.weight or embedding.weight.dtype!=torch.bfloat16
            or isinstance(head,bnb.nn.Linear4bit) or len(model.model.layers)!=32
            or tuple(embedding.weight.shape)!=(248320,2560)):
        raise ValueError("incorrect Qwen text base or tied weights")
    return model


def generate(model, tokenizer, system, user, limit=180):
    ids=torch.tensor([tokens(tokenizer,system,user)],device="cuda")
    with torch.inference_mode(), torch.autocast("cuda",dtype=torch.bfloat16):
        out=model.generate(input_ids=ids, attention_mask=torch.ones_like(ids),do_sample=False,
                           max_new_tokens=limit,max_time=80,use_cache=True,
                           pad_token_id=tokenizer.eos_token_id, eos_token_id=tokenizer.eos_token_id)
    return tokenizer.decode(out[0,ids.size(1):],skip_special_tokens=True)


def fit(root, out, steps):
    if out.exists(): raise FileExistsError(out)
    torch.manual_seed(42)
    if not torch.cuda.is_available() or not torch.cuda.is_bf16_supported():
        raise RuntimeError("CUDA BF16 unavailable")
    tokenizer=AutoTokenizer.from_pretrained(root,local_files_only=True)
    records=batches(tokenizer,steps)
    if torch.cuda.mem_get_info()[0]<4*2**30: raise RuntimeError("insufficient free VRAM")
    for name,(size,digest,_) in ASSETS.items(): verify(root/name,size,digest)
    out.mkdir(parents=True)
    stats={"versions":{n:importlib.metadata.version(n) for n in ("torch","peft","bitsandbytes","transformers")},
           "steps":steps, "gpu":torch.cuda.get_device_name(),"disk_free_before":shutil.disk_usage(out).free,
           "data_sha256":hashlib.sha256(json.dumps(training_rows(),sort_keys=True).encode()).hexdigest()}
    def mark(phase):
        stats[phase]=resources()
        print(phase,stats[phase],flush=True)
        torch.cuda.reset_peak_memory_stats()
    mark("initial")
    started=time.perf_counter()
    base=base_model(root)
    mark("load")
    model,layers=attach(base)
    if len(layers)!=32: raise ValueError("expected 8 full attention layers, 2 projections, A/B adapters")
    if model.get_input_embeddings().weight is not model.get_output_embeddings().weight:
        raise ValueError("untied embeddings")
    model.train()
    optimizer=torch.optim.AdamW(layers.values(),lr=0.00015,weight_decay=0.0,foreach=False)
    mark("attached")
    before={n:p.detach().clone() for n,p in layers.items()}
    stats["load_seconds"]=time.perf_counter()-started
    losses=[]
    started=time.perf_counter()
    for step,(prompt,reply) in enumerate(records,1):
        optimizer.zero_grad(set_to_none=True)
        ids=torch.tensor([prompt+reply[:-1]],device="cuda")
        labels=torch.tensor(reply,device="cuda")
        with torch.autocast("cuda",dtype=torch.bfloat16):
            logits=model(input_ids=ids,logits_to_keep=len(reply),use_cache=False).logits[0]
            loss=torch.nn.functional.cross_entropy(logits.float(),labels)
        loss.backward()
        norm=torch.nn.utils.clip_grad_norm_(list(layers.values()),1.0,error_if_nonfinite=True)
        if not (torch.isfinite(loss) and norm>0) or any(p.grad is not None for p in model.parameters() if not p.requires_grad):
            raise ValueError("invalid loss or gradients")
        optimizer.step()
        losses.append(loss.item())
        del loss, logits, ids, labels
        print("step",step,losses[-1],time.perf_counter()-started,flush=True)
    mark("training")
    seconds=time.perf_counter()-started
    changed=sum(not torch.equal(p,before[n]) for n,p in layers.items())
    if not changed: raise RuntimeError("adapter did not change")
    count=sum(len(p)+len(a)-1 for p,a in records)
    stats.update(tokens=count,token_per_second=count/seconds,train_seconds=seconds,losses=losses,
                 changed_tensors=changed,trainable=sum(p.numel() for p in layers.values()))
    model.save_pretrained(out/"adapter",safe_serialization=True,save_embedding_layers=False)
    model.eval()
    model.gradient_checkpointing_disable()
    sample=training_rows()[0]
    prompt=torch.tensor([tokens(tokenizer,SYSTEM,sample["user"])],device="cuda")
    def last():
        with torch.inference_mode(),torch.autocast("cuda",dtype=torch.bfloat16):
            return model(input_ids=prompt,logits_to_keep=1,use_cache=False).logits.detach().cpu()
    original=last()
    model.load_adapter(str(out/"adapter"),adapter_name="reloaded",is_trainable=False,local_files_only=True)
    model.set_adapter("reloaded")
    model.eval()
    torch.testing.assert_close(last(),original,rtol=0.001,atol=0.001)
    answer=generate(model,tokenizer,SYSTEM,sample["user"])
    if not answer.strip(): raise RuntimeError("empty generation after reload")
    try:
        parsed=json.loads(answer)
        stats["sample_json"]=isinstance(parsed,dict) and set(parsed)=={"kind","query","target","text","evidence"}
    except ValueError: stats["sample_json"]=False
    stats["reloaded"]=True
    stats["adapter_bytes"]=(out/"adapter"/"adapter_model.safetensors").stat().st_size
    stats["disk_free_after"]=shutil.disk_usage(out).free
    mark("reloaded_model")
    (out/"metrics.json").write_text(json.dumps(stats,indent=2),encoding="utf-8")
    print(json.dumps({k:v for k,v in stats.items() if k not in {"losses"}}),flush=True)


if __name__ == "__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("root",type=Path)
    cli.add_argument("output",type=Path)
    cli.add_argument("--steps",type=int,required=True,choices=(1,32))
    args=cli.parse_args()
    fit(args.root,args.output,args.steps)
