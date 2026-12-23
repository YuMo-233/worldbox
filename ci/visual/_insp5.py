import numpy as np
from PIL import Image
import os
D=os.path.join(r'C:/Users/Administrator/orca/workspaces/小游戏mod/522lod/docs/reports/shots/item522')
def L(n): return np.asarray(Image.open(os.path.join(D,n)).convert('RGB')).astype(np.float64)
a=L('iris-city.png'); lm=a.mean(axis=2)
# per-row std across width (structure detector): high std = features/buildings in that row
rs=lm.std(axis=1)
print('city row-std (per 20 rows):')
for i in range(0,480,20): print('  y%3d std %.2f mean %.1f'%(i,rs[i:i+20].mean(),lm[i:i+20].mean()))
