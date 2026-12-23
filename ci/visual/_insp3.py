import numpy as np
from PIL import Image
import os
D=os.path.join(r'C:/Users/Administrator/orca/workspaces/小游戏mod/522lod/docs/reports/shots/item522')
def L(n): return np.asarray(Image.open(os.path.join(D,n)).convert('RGB')).astype(np.float64)
a=L('iris-city.png'); bo=L('iris-city-off.png')
H,W,_=a.shape
print('size',W,H)
d=np.abs(a-bo).mean(axis=2)
print('A/B full diff mean',round(d.mean(),3),'max',round(d.max(),1))
# row-band distribution of A/B diff (top=sky/board, bottom=water)
for lo,hi,tag in [(0,0.15,'sky'),(0.15,0.35,'board?'),(0.35,0.60,'mid'),(0.60,0.80,'water?'),(0.80,1.0,'nearwater')]:
    seg=d[int(lo*H):int(hi*H)]
    print('A/B diff band',tag.ljust(10),'mean',round(seg.mean(),3),'max',round(seg.max(),1))
# Is the city/board visible? Look at color variety in upper half (buildings=varied)
upper=a[:int(0.45*H)]
print('upper-half lum mean/std',round(upper.mean(),1),round(upper.std(),1))
# Detect structure: horizontal gradient energy in upper half
gy=np.abs(np.diff(upper.mean(axis=2),axis=0)).mean()
gx=np.abs(np.diff(upper.mean(axis=2),axis=1)).mean()
print('upper grad y/x',round(gy,2),round(gx,2))
