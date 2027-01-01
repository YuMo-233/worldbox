"""Resume the pinned pilot shards in bounded HTTP ranges with a single local copy."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import argparse
import os
import shutil
import time
import urllib.request
from fetch_qwen import ASSETS, ROOT, verify


def transfer(directory, name, size, rev, start, end):
    part = directory / (name + f".{start}-{end}.range")
    for attempt in range(4):
        offset = start + (part.stat().st_size if part.exists() else 0)
        if offset == end: return part
        if offset > end: raise ValueError("bad range size")
        request = urllib.request.Request(ROOT + rev + "/" + name, headers={
            "Range": f"bytes={offset}-{end-1}", "Accept-Encoding":"identity"})
        try:
            with urllib.request.urlopen(request, timeout=55) as resp:
                if (resp.status != 206 or not resp.url.startswith("https://") or
                        resp.headers.get("Content-Range") != f"bytes {offset}-{end-1}/{size}"):
                    raise ValueError(f"incorrect range from server {resp.status}")
                with part.open("ab") as fp:
                    while left := end - start - fp.tell():
                        buf = resp.read(min(left, 2**20))
                        if not buf: raise OSError("short response")
                        fp.write(buf)
            print("verified range length", name, start, end, flush=True)
            return part
        except OSError as exc:
            print(type(exc).__name__, start, getattr(exc,"code",None), flush=True)
            time.sleep(2**attempt)
    raise OSError("range unavailable")


def shard(root, name, workers):
    size,digest,rev = ASSETS[name]
    dest = root/name
    if dest.exists():
        verify(dest,size,digest)
        return
    staging = root/(name+".part")
    index = root/(name+".offset")
    if not index.exists():
        index.write_text(str(staging.stat().st_size if staging.exists() else 0), encoding="ascii")
    start = int(index.read_text(encoding="ascii"))
    if not 0 <= start <= size: raise ValueError("bad prefix")
    step = 128*2**20
    bounds = [(s,min(s+step,size)) for s in range(start,size,step)]
    if shutil.disk_usage(root).free < size-start+2**30: raise OSError("disk space")
    current = staging.stat().st_size if staging.exists() else 0
    bounds = [(s,e) for s,e in bounds if e>current]
    if bounds and bounds[0][0] != current:
        with staging.open("rb+") as fp: fp.truncate(bounds[0][0])
    with ThreadPoolExecutor(max_workers=workers) as pool:
        def read(bounds): return transfer(root,name,size,rev,*bounds)
        for (s,e), path in zip(bounds,pool.map(read,bounds)):
            if path.stat().st_size != e-s: raise ValueError("truncated range")
            with staging.open("ab") as out, path.open("rb") as inp:
                if out.tell()!=s: raise ValueError("non-contiguous range")
                shutil.copyfileobj(inp,out,2**20)
                out.flush()
                os.fsync(out.fileno())
            path.unlink()
    verify(staging,size,digest)
    staging.rename(dest)
    index.unlink()
    print("verified sha256",name,size,flush=True)


if __name__ == "__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("root",type=Path)
    cli.add_argument("shard",choices=[name for name in ASSETS if name.endswith(".safetensors")])
    cli.add_argument("--workers", type=int, choices=range(1,9), default=4)
    p=cli.parse_args()
    shard(p.root,p.shard,p.workers)
