"""Run an offline NF4 gradient check before acquiring full Qwen3.5 weights."""
import json
import torch
import bitsandbytes as bnb
from peft import LoraConfig, get_peft_model, prepare_model_for_kbit_training
from transformers import Qwen3_5TextConfig, Qwen3_5ForCausalLM, BitsAndBytesConfig
from pathlib import Path
import tempfile


def nf4():
    return BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4",
                               bnb_4bit_use_double_quant=True, bnb_4bit_compute_dtype=torch.bfloat16)


def attach(model):
    model.config.use_cache = False
    model = prepare_model_for_kbit_training(model, use_gradient_checkpointing=True,
                         gradient_checkpointing_kwargs={"use_reentrant": False})
    # Keep frozen embeddings in BF16. PEFT expands them to FP32 during preparation.
    for block in (model.get_input_embeddings(), model.get_output_embeddings()):
        if block is not None and not isinstance(block, bnb.nn.Linear4bit):
            block.to(torch.bfloat16)
    model = get_peft_model(model, LoraConfig(task_type="CAUSAL_LM", r=4, lora_alpha=8,
                                           target_modules=["q_proj", "v_proj"], lora_dropout=0.0))
    modules = [m for m in model.modules() if isinstance(m, bnb.nn.Linear4bit)]
    assert modules and all(m.weight.quant_state and m.weight.quant_state.quant_type == "nf4"
                           and m.weight.quant_state.nested for m in modules)
    trainable = {n: p for n,p in model.named_parameters() if p.requires_grad}
    assert trainable and all("lora_" in n for n in trainable)
    print(json.dumps({"nf4":len(modules),"trainable":sum(p.numel() for p in trainable.values())}), flush=True)
    return model, trainable


def main():
    torch.manual_seed(42)
    assert torch.cuda.is_available() and torch.cuda.is_bf16_supported()
    config = Qwen3_5TextConfig(vocab_size=512,hidden_size=128,intermediate_size=256,num_hidden_layers=2,
             num_attention_heads=4,num_key_value_heads=2,head_dim=32,linear_num_key_heads=2,
             linear_num_value_heads=2,linear_key_head_dim=32,linear_value_head_dim=32,
             layer_types=["linear_attention", "full_attention"], tie_word_embeddings=True)
    with tempfile.TemporaryDirectory() as tiny:
        Qwen3_5ForCausalLM(config).save_pretrained(tiny)
        base = Qwen3_5ForCausalLM.from_pretrained(tiny,device_map={"":0},local_files_only=True,
                                                 dtype=torch.bfloat16,quantization_config=nf4())
        model, layers = attach(base)
        ids = torch.randint(0,512,(1,64),device="cuda")
        opt = torch.optim.AdamW(layers.values(),lr=0.0001)
        with torch.autocast("cuda", dtype=torch.bfloat16):
            loss = model(input_ids=ids, labels=ids).loss
        loss.backward()
        assert torch.isfinite(loss) and any(p.grad is not None and p.grad.abs().max().item()>0 for p in layers.values())
        opt.step()
        print(json.dumps({"loss":loss.item(), "gpu":torch.cuda.get_device_name(),
                          "peak":torch.cuda.max_memory_allocated()}))


if __name__ == "__main__":
    main()
