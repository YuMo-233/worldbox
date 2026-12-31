"""Shared integer grid for Star Isle. Coordinates everywhere outside the array are XYZ."""
from functools import lru_cache
import random, math
import numpy as np
from scipy.ndimage import map_coordinates
from scipy.interpolate import CubicSpline

vox = np.zeros((384,448,544), np.uint16)
names = []
rng = np.random.default_rng(73291)
random.seed(680)

@lru_cache(None)
def bid(s):
    names.append(s)
    return len(names)-1

bid("air")
def put(x,y,z,b):
    if -272<=x<272 and -224<=z<224 and -64<=y<320:
        vox[y+64,z+224,x+272] = bid(b) if isinstance(b,str) else b

def get(x,y,z):
    return names[vox[y+64,z+224,x+272]]

def noise(shape,scale):
    coords = np.indices(shape,dtype=np.float32)/scale
    return map_coordinates(rng.standard_normal([int(n/scale)+3 for n in shape]),coords+1,order=3)

def palette(items):
    return np.array([bid(b) for b in items.split()], np.uint16)

def oval(x,y,z,rx,ry,rz,mat,fuzz=0,empty=False):
    x,y,z=x+272,y+64,z+224
    def span(c,r,m): return slice(max(0,math.ceil(c-r)),min(m,math.floor(c+r)+1))
    sx,sy,sz=span(x,rx,544),span(y,ry,384),span(z,rz,448)
    a=vox[sy,sz,sx]
    if not a.size: return
    dy,dz,dx=np.ogrid[sy,sz,sx]
    d=((dy-y)/ry)**2+((dz-z)/rz)**2+((dx-x)/rx)**2
    if fuzz: d+=rng.random(a.shape)*fuzz
    mask=d<=1
    if empty: mask &= a==0
    if isinstance(mat,np.ndarray): a[mask]=rng.choice(mat,int(mask.sum()))
    else: a[mask]=bid(mat) if isinstance(mat,str) else mat

def curve(nodes,mat,ratio=(1,1,1),empty=False):
    """Cubic centreline with interpolated radii, sampled densely for thin tips."""
    k=np.r_[0,np.cumsum(np.linalg.norm(np.diff(np.array(nodes)[:,:3],axis=0),axis=1))]
    path=CubicSpline(k,nodes,bc_type="natural")
    t=0
    while True:
        x,y,z,r=path(t)
        r=max(0.91,r)
        oval(x,y,z,r*ratio[0],r*ratio[1],r*ratio[2],mat,empty=empty)
        if t==k[-1]: break
        t=min(t+max(0.52,r*0.33),k[-1])

def leaf(tree): return tree+"_leaves[distance=1,persistent=true,waterlogged=false]"
X,Z=np.meshgrid(np.arange(-272,272),np.arange(-224,224))
H=np.full(X.shape,84,dtype=int)
def height(x,z): return int(H[z+224,x+272])
road=np.full(X.shape,999.)
water=np.zeros_like(X,dtype=bool)
plots=[(-106,-43,0,0),(-99,52,1,0),(-22,97,1,3),(40,91,0,1),
       (103,42,1,1),(-134,13,2,3),(-64,-98,3,0),(36,-102,1,0),
       (8,57,2,0),(109,-14,2,1),(6,-108,2,0)]
spawn=(5,85,127)
villagers=[(7,85,120),(1,85,95),(4,85,72),(-7,85,55),(-63,85,72),(81,85,49),(8,85,30)]
