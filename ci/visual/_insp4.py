import numpy as np
from PIL import Image
import os
D=os.path.join(r'C:/Users/Administrator/orca/workspaces/小游戏mod/522lod/docs/reports/shots/item522')
def L(n): return np.asarray(Image.open(os.path.join(D,n)).convert('RGB')).astype(np.float64)
def profile(n,label):
    a=L(n); lm=a.mean(axis=2); col=lm[:,400]
    print('==',label,n)
    for i in range(0,480,24):
        print('  y%3d mean %.1f min %.1f max %.1f  r%d g%d b%d'%(i,col[i].mean(),col[i].min(),col[i].max(),int(a[i,400,0]),int(a[i,400,1]),int(a[i,400,2])))
profile('iris-city.png','city')
profile('iris-far.png','far')
