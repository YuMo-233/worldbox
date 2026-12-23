import numpy as np
from PIL import Image
import os,sys
D=os.path.join(r'C:/Users/Administrator/orca/workspaces/小游戏mod/522lod/docs/reports/shots/item522')
def L(n):
    a=np.asarray(Image.open(os.path.join(D,n)).convert('RGB')).astype(np.float64)
    return a
def lum(a): return a.mean(axis=2)
def white(a): return ((a[:,:,0]>=250)&(a[:,:,1]>=250)&(a[:,:,2]>=250))
def water(a):
    r,g,bl=a[:,:,0],a[:,:,1],a[:,:,2]
    return ((bl-r)>=30)&(bl>=55)&(bl<=200)&(r<=150)
names=['iris-city.png','iris-city-off.png','iris-lod.png','iris-lod-flow.png','iris-far.png','iris-seam.png','iris-sea.png']
print('name'.ljust(20),'white250 full%','water%','lum mean/std','band(0.30-0.60) white%')
for n in names:
    a=L(n); w=water(a); wf=white(a)
    H=a.shape[0]; band=a[int(0.30*H):int(0.60*H)]
    print(n.ljust(20), round(wf.mean()*100,5), round(w.mean()*100,4), round(lum(a).mean(),1), round(lum(a).std(),2), round(white(band).mean()*100,5))
