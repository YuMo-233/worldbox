from world import *
from math import sin,cos,pi,hypot
from scipy.ndimage import distance_transform_edt

front=lambda z: round(3+5*sin((z-112)/19)-7*math.exp(-((z-55)/18)**2))
doors=[]
def lane(nodes,width):
    # Rasterise a walkable centreline and its shoulders.
    line=np.ones_like(X,dtype=bool)
    d=np.r_[0,np.cumsum(np.linalg.norm(np.diff(nodes,axis=0),axis=1))]
    x,z=np.rint(CubicSpline(d,nodes,bc_type="natural")(np.arange(0,d[-1]+.5,.5))).astype(int).T
    line[z+224,x+272]=False
    np.minimum(road,distance_transform_edt(line)-width,out=road)

def land():
    n=lambda s: noise(X.shape,s)
    broad,fine,vein,crag=n(24),n(6),n(2),n(11)
    r=np.hypot(X/187,Z/151)+.029*crag+.012*fine+.005*vein
    top=r<1
    lane([(front(z),z) for z in range(137,19,-3)]+[(-10,14)],4.3)
    lane([(-135,21),(-111,17),(-79,32),(-61,62),(-43,76),(-13,74),(0,80),(17,91),(32,112),(58,103),(77,72),(90,44),(99,13),(94,-15),(77,-36)],2.4)
    lane([(-78,31),(-84,-5),(-86,-49),(-60,-81),(-18,-95),(33,-85),(71,-52),(77,-36)],2.2)
    lane([(-98,60),(-90,71),(-71,68),(-61,62)],2)
    lane([(0,44),(-21,53),(-37,51),(-61,62)],2.4)
    lane([(12,89),(26,71),(47,50),(80,48),(90,44)],2)
    keep=road<2
    for x,z,k,t in plots:
        u,v=[(21,17),(15,13),(10,10),(13,13)][k]
        if t%2: u,v=v,u
        keep|=(abs(X-x)<=u)&(abs(Z-z)<=v)
        dist=[15,8,8,10][k]
        a,b=x+[0,-dist,0,dist][t],z+[dist,0,-dist,0][t]
        doors.append((a,b))
        j,i=np.unravel_index(np.argmin(np.where(road<=-1,(X-a)**2+(Z-b)**2,1e7)),X.shape)
        if (a,b)!=(X[j,i],Z[j,i]): lane([(a,b),(X[j,i],Z[j,i])],1.9)
    for a,b,c in villagers+[spawn]: keep|=np.hypot(X-a,Z-c)<3
    keep|=road<1.9
    slope=np.clip(distance_transform_edt(~keep)/13,0,1)
    H[:]=84+np.rint((2.8*broad+1.1*crag+.5*fine+np.clip((-Z-45)/6,0,13)+5*np.exp(-((X+16)**2+(Z+20)**2)/2200))*slope).astype(int)
    # Three hanging rivers and the fault below the axe.
    channels=[(X+49+6*np.sin(Z/17)+2*np.sin(Z/7),Z-39,5.1),
              (X-70-6*np.sin(Z/18)-2*np.cos(Z/6),Z-8,6.4),
              (Z-43-6*np.sin(X/12),-X-112,3.3),
              (X-142-4*np.sin(Z/12),Z+66,3.6)]
    molten=np.zeros_like(top)
    for i,(d,l,w) in enumerate(channels):
        margin=np.maximum(abs(d)-w-.7*fine,-l)
        margin=np.minimum(margin,np.hypot(d,l-4)-w*1.8+fine)
        np.maximum(H,84,out=H,where=margin<8)
        H[(margin<3)|(keep)]=84
        area=margin<0
        if i==3: molten|=area
        else: water[:]|=area
    # Cut away a lip at each fall. Use a common, straight spill line per stream.
    for i,(d,l,w) in enumerate(channels):
        along=Z if i!=2 else -X
        edge=[143,136,177,95][i]
        sel=(abs(d)<w+3)&(abs(along-edge)<17)
        top[sel]=along[sel]<=edge
        fall=(abs(d)<w-.3)&(along==edge+1)
        for j,k in zip(*np.where(fall)):
            a,c=X[j,k],Z[j,k]
            end=-64 if i!=3 else -44
            if i==3 and random.random()<.45: end=random.randint(-31,41)
            liquid="lava" if i==3 else "water"
            vox[end+64:148,j,k]=bid(liquid+"[level=8]")
            vox[147,j,k]=bid(liquid+"[level=1]")
            if random.random()<.62:
                vox[end+64:145,j+(i!=2),k-(i==2)]=bid(liquid+"[level=8]")
    water[:]&=top
    molten&=top
    # Dark faceted basalt foundation with oblique bands of lighter exposed strata.
    bottom=np.rint(-58+142*np.clip((r+.026*fine+.022*vein),0,1)**1.46-abs(crag)*6).astype(int)
    bottom=np.minimum(bottom,H-9)
    rock=palette("blackstone deepslate deepslate cobbled_deepslate tuff basalt andesite stone stone")
    grain=(vein*.58+fine*.69+1.4*crag)
    for y in range(-60,H.max()+1):
        layer=vox[y+64]
        solid=top&(y>=bottom)&(y<=H)
        jj,ii=np.where(solid)
        c=grain[jj,ii]+3.15+y*.026+1.25*np.sin((X[jj,ii]+y*2+Z[jj,ii]*.6)/11)+rng.random(len(jj))*.63
        layer[jj,ii]=rock[np.clip(c.astype(int),0,len(rock)-1)]
        layer[solid&(H-y<4)]=bid("dirt")
        layer[solid&(H==y)]=np.where((fine+broad)[solid&(H==y)]>.58,bid("moss_block"),bid("grass_block[snowy=false]"))
    H[~top]=-64
    for lake,fluid,base in [(water,"water","clay"),(molten,"lava","magma_block")]:
        vox[146,lake]=bid(base)
        vox[147,lake]=bid(fluid+"[level=0]")
        vox[148,lake]=0
        H[lake]=82
    vox[148,top&~molten&(distance_transform_edt(~molten)<2.7)]=bid("blackstone")
    # Road mosaic, bridge rails and stone piers.
    path=top&(road<.34*fine+.21*vein)
    pavers=palette("tuff_bricks polished_tuff andesite andesite stone stone_bricks mossy_stone_bricks")
    vox[148,path]=pavers[np.clip((fine[path]+.54*vein[path]+rng.normal(3.5,1.2,path.sum())).astype(int),0,6)]
    H[path]=84
    bridges=path&(distance_transform_edt(~water)<2)
    vox[148,bridges]=bid("spruce_planks")
    for j,k in zip(*np.where(bridges)):
        x,z=X[j,k],Z[j,k]
        if road[j,k]>-.82:
            put(x,84,z,"dark_oak_wood")
            put(x,85,z,"spruce_slab[type=bottom]")
            if (x+z)%5==0:
                for y in range(82,86): put(x,y,z,"stripped_spruce_log")
                put(x,86,z,"lantern")
    return keep|water|molten|~top

def shards():
    rock=palette("deepslate basalt tuff deepslate blackstone")
    for x,y,z,s in [(-208,159,-98,16),(-185,142,-76,8),(-218,102,24,7),(-167,50,118,5),(195,72,-100,10),(-132,176,-200,8),(182,18,132,6),(-188,74,-173,12),(86,99,-193,11)]:
        for i in range(13):
            a=x+random.uniform(-s,s); b=z+random.uniform(-s,s); h=y+random.uniform(-s,s)
            t=random.uniform(.17,.57)*s
            curve([(a,h,b,t),(a+1,h-t*2,b,t*.8),(a+5,h-t*5,b,.9)],rock)
            if i%2==0: oval(a,h+t*.8,b,t*.82,1,t*.84,"moss_block")

def cliff_gardens():
    # Spilling moss and trailing greenery at the broken edge of the basalt.
    from tree import hanging
    rim=(H>=83)&(distance_transform_edt(H!=-64)<2.4)&(road>4)&(np.abs(X-143)>11)
    for j,k in zip(*np.where(rim)):
        x,z=k-272,j-224; y=height(x,z)
        if get(x,y,z) not in ("grass_block[snowy=false]","moss_block") or random.random()>.14:continue
        r=random.uniform(1.6,4.9)
        oval(x,y,z,r,r*.52,r,leaf(random.choice(["azalea","oak","dark_oak"])),.37,True)
        for _ in range(8):
            u,v=x+random.randint(-4,4),z+random.randint(-4,4)
            if height(u,v)!=-64:continue
            for h in range(y-4,y+2):
                if "leaves" in get(u,h,v):
                    hanging(u,h-1,v,random.randint(3,22));break
    # Stray threads of falling water breaking away from the main streams.
    for x,z,dx,dz in [(-55,144,0,1),(75,137,0,1),(-178,40,-1,0)]:
        for k in range(-15,16):
            a=x+dz*k;c=z-dx*k
            if not get(a,83,c).startswith("water"):continue
            depth=random.randint(1,4)
            for q in range(depth):
                u=a+dx*q;v=c+dz*q
                for y in range(82-q*q*2,-64,-1):
                    if get(u,y,v)=="air": put(u,y,v,"water[level=8]")
