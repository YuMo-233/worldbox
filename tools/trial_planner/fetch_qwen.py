"""Fetch only the pinned Qwen3.5-4B pilot assets. Resume partial files after verifying ranges."""
import argparse
import hashlib
from pathlib import Path
import shutil
import time
import urllib.parse
import urllib.request


ASSETS = {
    "LICENSE": [
        11343,
        "50cbab8a892c5f2993b8c7351a99182507472def3b1374558308605d99b86b32",
        "f09dfc75214c5f2f4940ae6a26c126ce93828a9b"
    ],
    "chat_template.jinja": [
        7756,
        "a4aee8afcf2e0711942cf848899be66016f8d14a889ff9ede07bca099c28f715",
        "f09dfc75214c5f2f4940ae6a26c126ce93828a9b"
    ],
    "config.json": [
        3161,
        "ddc63e1c717afa86c865bb5e01313d89d72bb53b97ad4a8a03ba8510c0621670",
        "fcb1a040bb418b0b8add6f6f6c475386abc2cb97"
    ],
    "merges.txt": [
        3353259,
        "a9d356d7bdf1ef4949e3e748e95b8e10ad9d4e2e838eddc38a0a7b6b94d1db8d",
        "fcb1a040bb418b0b8add6f6f6c475386abc2cb97"
    ],
    "model.safetensors-00001-of-00002.safetensors": [
        5329398688,
        "26a93f066e1916adb13453dae5a0c707c0fbc71299ed98779571a907b8e74c61",
        "fcb1a040bb418b0b8add6f6f6c475386abc2cb97"
    ],
    "model.safetensors-00002-of-00002.safetensors": [
        3990429408,
        "cb544bd9bfae93dc59b0f22b292f5933573854a7f9b97835c67060d7d910e188",
        "fcb1a040bb418b0b8add6f6f6c475386abc2cb97"
    ],
    "model.safetensors.index.json": [
        76196,
        "cf3f798ee02ba45f9622aa8892a47369ab667d0afbf154ee7c2212de42e6302d",
        "fcb1a040bb418b0b8add6f6f6c475386abc2cb97"
    ],
    "tokenizer.json": [
        12807982,
        "5f9e4d4901a92b997e463c1f46055088b6cca5ca61a6522d1b9f64c4bb81cb42",
        "fcb1a040bb418b0b8add6f6f6c475386abc2cb97"
    ],
    "tokenizer_config.json": [
        16710,
        "316230d6a809701f4db5ea8f8fc862bc3a6f3229c937c174e674ff3ca0a64ac8",
        "f09dfc75214c5f2f4940ae6a26c126ce93828a9b"
    ],
    "vocab.json": [
        6722759,
        "ce99b4cb2983d118806ce0a8b777a35b093e2000a503ebde25853284c9dfa003",
        "fcb1a040bb418b0b8add6f6f6c475386abc2cb97"
    ]
}
ROOT = "https://modelscope.cn/models/Qwen/Qwen3.5-4B/resolve/"


def verify(path, size, expected):
    if path.stat().st_size != size:
        raise ValueError(f"{path.name} size mismatch")
    with path.open("rb") as stream:
        value = hashlib.file_digest(stream, "sha256").hexdigest()
    if value != expected.lower():
        raise ValueError(f"{path.name} SHA-256 mismatch")


def fetch(root, name, spec):
    size, digest, rev = spec
    path = root / name
    part = path.with_suffix(path.suffix + ".part")
    if path.exists():
        verify(path, size, digest)
        return
    url = ROOT + rev + "/" + urllib.parse.quote(name)
    last_report = time.monotonic()
    errors = 0
    while not part.exists() or part.stat().st_size < size:
        start = part.stat().st_size if part.exists() else 0
        req = urllib.request.Request(url, headers={"Range":f"bytes={start}-", "Accept-Encoding":"identity"})
        try:
            with urllib.request.urlopen(req,timeout=40) as response:
                if urllib.parse.urlsplit(response.url).scheme != "https":
                    raise ValueError("non-https mirror")
                if response.status == 206:
                    if not response.headers.get("Content-Range", "").startswith(f"bytes {start}-"):
                        raise ValueError("incorrect range")
                elif response.status != 200 or start != 0:
                    raise ValueError("resume not supported")
                with part.open("ab") as out:
                    while chunk := response.read(1024 * 1024):
                        if out.tell()+len(chunk)>size: raise ValueError("unexpected length")
                        out.write(chunk)
                        if time.monotonic()-last_report>30:
                            print(name, out.tell(), size, flush=True)
                            last_report = time.monotonic()
                if part.stat().st_size == start: raise OSError("empty download")
                errors = 0
        except OSError as exc:
            errors += 1
            print(name, type(exc).__name__, getattr(exc,"code",None), flush=True)
            if errors >= 3: raise RuntimeError(f"cannot fetch {name} at offset {start}") from None
            time.sleep(errors * 2)
    verify(part, size, digest)
    part.rename(path)
    print("verified", name, size, flush=True)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root",type=Path)
    args=parser.parse_args()
    args.root.mkdir(parents=True,exist_ok=True)
    total=sum(item[0] for item in ASSETS.values())
    remaining=sum(max(0,item[0]-max((p.stat().st_size for p in (args.root/name,args.root/(name+".part")) if p.is_file()),default=0))
                  for name,item in ASSETS.items())
    if total > 10_000_000_000 or remaining+3*2**30 > shutil.disk_usage(args.root).free:
        raise RuntimeError("insufficient space or exceeded download budget")
    for name,spec in sorted(ASSETS.items(),key=lambda entry:entry[1][0]):
        fetch(args.root,name,spec)


if __name__ == "__main__":
    main()
