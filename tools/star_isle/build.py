"""Usage: python build.py <new world directory> [path to 1.21.1 client jar]."""
from pathlib import Path
import sys, zipfile
import numpy as np
from scipy.ndimage import label
import anvil, island, tree, dragon, garden, relic
from world import vox, names, spawn, villagers, put

def tidy():
    # Remove detached leaf pixels and fragments cut off by paths and roofs.
    parts,n=label(vox!=0)
    sizes=np.bincount(parts.ravel()); isolated=sizes<120
    print("Detached fragments:",n,"small blocks:",sizes[isolated].sum(),"largest:", sorted(sizes)[-12:])
    for i in range(len(parts)): vox[i][isolated[parts[i]]]=0

def check(folder):
    v,b,s=anvil.load(folder)
    assert s==spawn
    canonical=[anvil._state_name(anvil._block_state(name)) for name in names]
    lut=np.array([b.index(n) if n in b else 65535 for n in canonical],np.uint16)
    assert all(np.array_equal(lut[a],c) for a,c in zip(vox,v))
    print("Non-air blocks:",np.count_nonzero(v),"states:",len(b))
    for x,y,z in villagers+[s]:
        j,k=z+224,x+272
        assert v[y+63,j,k] and not v[y+64:y+66,j,k].any(),(x,y,z)
    path=(v[148]!=0)&(v[149]==0)&(v[150]==0)
    regions,_=label(path); start=regions[s[2]+224,s[0]+272]
    for x,z in island.doors+[(7,30),(-14,-9)]:
        assert regions[z+224,x+272]==start,(x,z)
    print("All 11 entrances, root arch and inner shrine accessible on foot.")

def main():
    site=island.land(); island.shards(); dragon.build(put)
    tree.tree(); relic.axe(); garden.garden(site); garden.paving(); island.cliff_gardens(); tidy()
    if len(sys.argv)>2:
        with zipfile.ZipFile(sys.argv[2]) as jar:
            ids={s.split("[")[0] for s in names}
            bad=[n for n in ids if f"assets/minecraft/blockstates/{n}.json" not in jar.namelist()]
            assert not bad,bad
    folder=Path(sys.argv[1])
    anvil.save(folder,vox,names,spawn,villagers)
    check(folder)

if __name__=="__main__": main()
