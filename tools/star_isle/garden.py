from world import *
from island import front,doors
from tree import hanging
from math import sin,cos,pi,hypot
import halls

def shrine():
    # Hollow heart of the tree, connected to the village through a natural vault.
    rho=np.hypot(X+14,Z+16)
    walk=np.maximum(abs(X-(-14+21*np.clip((Z+10)/31,0,1))),np.maximum(-16-Z,Z-23))
    dist=np.minimum(walk-4.4,rho-12.8)
    for y in range(85,111):
        ceiling=np.maximum(92+np.sqrt(np.maximum(0,25-(walk*.94)**2)),94+np.sqrt(np.maximum(0,183-rho**2)))
        vox[64+y,(dist<0)&(y<ceiling)]=0
    for y in range(81,85): vox[64+y,dist<0]=bid("polished_tuff")
    vox[148,(dist<0)&(rho<10)]=bid("dark_prismarine")
    vox[148,(dist<0)&(abs(rho-8)<.48)]=bid("chiseled_tuff_bricks")
    for j in range(10):
        a=j*pi/5; x,z=round(-14+11*cos(a)),round(-16+11*sin(a))
        if abs(x+8)<5 and z>-13: continue
        for k,mat in enumerate(["chiseled_tuff_bricks","polished_blackstone","gold_block","ochre_froglight","dark_prismarine","stone_brick_slab"]): put(x,85+k,z,mat)
        hanging(x,98,z,random.randint(3,7)) if get(x,99,z)!="air" else None
    for i in range(4):
        a=i*pi/2
        curve([(-14+cos(a+t*.57)*r,85+t,-16+sin(a+t*.57)*r,w) for t,r,w in [(0,4,1.45),(3,2,1.3),(6,3,1),(9,2,1),(12,1,1)]],"waxed_oxidized_copper" if i%2 else "raw_gold_block")
    oval(-14,91,-16,2.4,5.3,2.4,"sea_lantern")
    for z in range(16,52):
        for x in range(-5,19):
            d=abs(x-front(z))
            if d>4: continue
            vox[149:155+round((16-d*d)**.5),z+224,x+272]=0
            put(x,84,z,random.choice(["andesite","stone","stone_bricks"]))
    for z in (21,28,36):
        for s in (-1,1):
            x=front(z)+s*4
            for h,b in enumerate(["chiseled_stone_bricks","polished_tuff","ochre_froglight","dark_prismarine_slab"]): put(x,85+h,z,b)

def lamp(x,z,tall):
    stone="polished_tuff"
    if tall:
        for i,m in enumerate(["chiseled_tuff_bricks",stone,"stripped_dark_oak_log","stripped_dark_oak_log","stripped_dark_oak_log","dark_oak_planks","dark_prismarine","dark_prismarine_slab"]): put(x,85+i,z,m)
        s=1 if x<front(z) else -1
        for k in [-1,1,2]: put(x+s*k,90,z,"dark_oak_log[axis=x]")
        put(x+s*2,89,z,"chain");put(x+s*2,88,z,"ochre_froglight");put(x+s*2,87,z,"red_nether_brick_slab[type=top]")
        put(x-s,91,z,"dark_prismarine_slab")
    else:
        for dy,b in enumerate(["mossy_stone_bricks","polished_tuff_wall[up=true]","chiseled_tuff","ochre_froglight","deepslate_tile_slab"]): put(x,85+dy,z,b)

def sapling(x,y,z,s,pink):
    tree="cherry" if pink else random.choice(["oak","azalea","birch"])
    log="cherry_wood" if pink else "oak_wood"
    curve([(x,y,z,1.48),(x-1,y+.36*s,z,1.2),(x+1,y+.64*s,z,1)],log)
    for j in range(7):
        a=j*2.4+x; r=s*random.uniform(.22,.48)
        dx=cos(a)*r; dz=sin(a)*r
        h=y+s*(.57+j*.068)
        curve([(x,y+s*.45,z,1),(x+dx*.7,h-2,z+dz*.7,1),(x+dx,h,z+dz,1)],log)
        oval(x+dx,h,z+dz,s*.32,s*.21,s*.34,leaf(tree),.37,True)
        if not pink: oval(x+dx*1.22,h-1,z+dz*1.22,s*.21,s*.14,s*.26,leaf("flowering_azalea" if j%4==0 else tree),.4,True)

def garden(keep):
    # Restore a three-block clearance along secondary trails where roots cross them.
    for j,k in zip(*np.where((road<-.55)&(H==84))):
        x,z=k-272,j-224
        for y in range(85,90):
            if get(x,y,z)!="air" and not water[j,k]: put(x,y,z,0)
    shrine()
    reserved=np.zeros_like(keep)
    courtyards=[]
    for (x,z,k,t),access in zip(plots,doors):
        u,v=[(19,15),(13,11),(8,8),(11,11)][k]
        if t%2: u,v=v,u
        area=(abs(X-x)<=u)&(abs(Z-z)<=v)
        reserved|=area
        vox[145:149,area]=bid("stone_bricks")
        vox[148,area]=bid("polished_andesite")
        vox[149:149+[33,18,17,50][k],area]=0
        H[area]=84
        assert halls.build(put,x,84,z,k,t)==access
        # Preserve open galleries as well as solid rafters when the surrounding trees grow.
        stop=149+[33,18,17,50][k]
        courtyards.append((area,stop,vox[149:stop,area].copy()))
    for z in [117,103,84,69,47]:
        for s in [-1,1]:
            x=front(z)+s*6
            if not reserved[z+224,x+272] and height(x,z)==84: lamp(x,z,z in (117,84,47))
    for x,z in [(-9,111),(20,108),(-16,80),(26,64),(-32,62),(-67,86),(62,90),(72,33),(-22,32),(-112,32),(-123,-12),(-76,-64),(50,-69)]:
        y=height(x,z)
        if y>82 and not reserved[z+224,x+272] and road[z+224,x+272]>1: sapling(x,y,z,random.randint(10,16),True)
    centres=[]
    for i in range(880):
        x,z=random.randint(-174,174),random.randint(-135,135)
        j,k=z+224,x+272; y=height(x,z)
        if keep[j,k] or y<82 or road[j,k]<5 or hypot(x+14,z+16)<51 or get(x,y+1,z)!="air": continue
        if min([hypot(x-a,z-b) for a,b in centres]+[100])<12: continue
        if abs(x)<45 and z>50 or x>100 and -90<z<90: continue
        centres.append((x,z)); sapling(x,y,z,random.randint(7,15),random.random()<.13)
    for i in range(1700):
        x,z=random.randint(-182,182),random.randint(-143,143); j,k=z+224,x+272; y=height(x,z)
        if y<81 or reserved[j,k] or road[j,k]<1.9 or water[j,k] or get(x,y+1,z)!="air": continue
        s=random.uniform(1.1,3.2)
        if i%4==0:
            oval(x,y,z,s,s*.93,s*.87,random.choice(["andesite","mossy_cobblestone","tuff"]),.35,True)
        else:
            oval(x,y+1,z,s,1.55,s*.86,leaf(random.choice(["azalea","oak","flowering_azalea"])),.39,True)
    # Patchy drifts of flowers and fern undergrowth follow the ground and sunny roots.
    patch=noise(H.shape,5); tint=noise(H.shape,9)
    flowers=["cornflower","blue_orchid","oxeye_daisy","allium","azure_bluet","lily_of_the_valley","pink_tulip","poppy"]
    for j,k in zip(*np.where((H>79)&~reserved&(road>.65))):
        x,z=k-272,j-224; y=height(x,z)
        if get(x,y+1,z)!="air" or get(x,y,z).split("[")[0] not in ("grass_block","moss_block","dirt"): continue
        r=random.random()+.15*patch[j,k]
        if r>.91: plant=flowers[round(tint[j,k]*2)%len(flowers)]
        elif r>.69: plant=random.choice(["short_grass","short_grass","fern"])
        elif r>.58: plant="moss_carpet"
        elif r<-.11: plant=random.choice(["azalea","flowering_azalea"])
        else: continue
        put(x,y+1,z,plant)
    for y in range(87,142):
        m=(vox[y+64]==bid("moss_block"))&(vox[y+65]==0)&(road>0)
        j,i=np.where(m);r=rng.random(len(j));sel=r<.37
        vox[y+65,j[sel],i[sel]]=rng.choice(palette("fern short_grass moss_carpet flowering_azalea azalea"),sel.sum())
    understorey()
    for mask,stop,blocks in courtyards:
        vox[149:stop,mask]=blocks
    for x,y,z in villagers+[spawn]:
        for dy in range(3): put(x,y+dy,z,0)
        if get(x,y-1,z)=="air": put(x,y-1,z,"stone_bricks")

def understorey():
    # A broken pair of high root arches rising from the two sides of the processional way.
    for s in (-1,1):
        def at(x,y,z,r):return (front(z)+s*x,y,z,r)
        bark="spruce_wood" if s==1 else "dark_oak_wood"
        curve([at(20,82,45,3),at(15,88,41,3.9),at(13,97,37,3.6),at(10,106,36,2.8),at(3,112,34,2.2),at(-5,115,26,1.5),at(-14,129,5,2.9)],bark)
        curve([at(22,83,39,1.4),at(15,91,40,2.3),at(11,98,39,1.9),at(12,104,37,1.4),at(4,113,35,1)],"oak_wood")
        for i in range(8):
            x,y,z,_=at(12-i,102+i*1.4,36,1)
            oval(x,y,z,3.1,2.3,3.1,leaf("flowering_azalea" if i%3 else "oak"),.34,True)
        for i in range(40):
            x,z=front(36)+s*random.randint(5,15),random.randint(32,40)
            for y in range(92,118):
                if get(x,y,z)!="air":
                    hanging(x,y-1,z,min(y-90,random.randint(4,13)));break
    # Light strings under the arch, secured into the overhead roots.
    for x,z,y in [(4,34,100),(12,34,103),(8,33,105),(-4,8,93),(-9,5,94),(-15,-8,95),(-8,-18,96),(-21,-17,95)]:
        for h in range(y+1,122):
            if get(x,h,z)!="air" and "cave_vines" not in get(x,h,z):break
        else:continue
        if h-y<3:continue
        for k in range(y+1,h):put(x,k,z,"chain")
        put(x,y+2,z,"dark_prismarine_slab[type=top]")
        put(x,y+1,z,"red_nether_bricks")
        put(x,y,z,"ochre_froglight");put(x,y-1,z,"red_nether_brick_slab[type=top]")
        put(x,y-2,z,"chain");put(x,y-3,z,"lantern[hanging=true]")
    # Low, spreading shelf fungi, with ferns and draped roots over the ceiling of the nave.
    for i in range(670):
        x,z=random.randint(-45,27),random.randint(-37,38); y=random.randint(90,121)
        if not ("wood" in get(x,y,z) or get(x,y,z)=="moss_block"):continue
        if get(x,y,z+1)!="air" and get(x,y-1,z)!="air":continue
        if get(x,y-1,z)=="air":
            hanging(x,y-1,z,min(random.randint(2,8),y-89))
        else:
            r=random.uniform(1.8,3.7)
            oval(x,y,z,r,1.17,r*.75,"moss_block",.26,True)
            oval(x,y+1,z,r*.86,1.35,r*.61,leaf("flowering_azalea" if i%3 else "azalea"),.35,True)
            if get(x,y-1,z+1)=="air" and get(x,y,z+1)=="moss_block":
                if i%4==0: put(x,y,z+1,"shroomlight")
                hanging(x,y-1,z+1,min(random.randint(2,6),y-89))
    # Install low plinth lights along the vaulted passage.
    for z in range(-3,18,5):
        for s in [-1,1]:
            x=round(-14+21*(z+10)/31)+s*4
            for dy,m in enumerate(["polished_blackstone_bricks","gold_block","ochre_froglight","dark_prismarine_slab"]): put(x,85+dy,z,m)
    for z in range(-27,26):
        for x in range(-28,15):
            if get(x,84,z)=="polished_tuff" and abs(x+14-21*np.clip((z+10)/31,0,1))<3:
                put(x,84,z,"dark_prismarine" if (x+z)%7 else "oxidized_copper")

def paving():
    # Inlaid compass roses at the threshold, crossroads, and foot of the tree.
    for z0 in (123,94,73,51,25):
        x0=front(z0)
        for u in range(-4,5):
            for v in range(-4,5):
                x,z=x0+u,z0+v; d=abs(u)+abs(v)
                if d>4 or get(x,85,z)!="air" or height(x,z)!=84: continue
                if d in (2,4): m="polished_tuff" if d==4 else "dark_prismarine"
                elif u*v==0: m="waxed_oxidized_copper" if d==3 else "raw_gold_block"
                else: m="smooth_stone"
                if u==v==0: m="ochre_froglight"
                if d==4 and abs(u)==2: m="chiseled_tuff_bricks"
                put(x,84,z,m)
    for z in range(39,133):
        for s in [-1,1]:
            x=front(z)+s*4
            if get(x,85,z)!="air" or get(x,84,z) not in ("stone","stone_bricks","andesite","tuff_bricks","polished_tuff","mossy_stone_bricks"):continue
            if z%13==0: put(x,84,z,"ochre_froglight")
            elif z%13 in (1,12):put(x,84,z,"dark_prismarine")
            elif z%4==0:put(x,84,z,"chiseled_stone_bricks")
    # Low lights at intervals on shaded paths and inside the hollow tree.
    for j,k in zip(*np.where((road<-1.0)&(Z<75)&((X+3*Z)%13==0)&((Z-2*X)%7==0))):
        x,z=k-272,j-224
        if get(x,85,z)!="air" or get(x,84,z) not in ("stone","stone_bricks","andesite","tuff_bricks","polished_tuff","mossy_stone_bricks"):continue
        put(x,84,z,"ochre_froglight")
        put(x,85,z,"moss_carpet")
    for x,z in [(-13,113),(16,114),(12,77),(-12,91),(-14,65),(-13,52),(-1,36),(17,37)]:
        if any(get(x,h,z)!="air" for h in range(85,89)) or get(x,84,z)=="air": continue
        lamp(x,z,False)
    for x,z in [(-8,118),(20,116),(-14,86),(14,80),(-18,70),(20,63),(-12,42)]:
        for i in range(135):
            a=x+random.randint(-6,6);c=z+random.randint(-6,6)
            if get(a,84,c) in ("grass_block[snowy=false]","moss_block") and get(a,85,c) in ("air","short_grass"):
                put(a,85,c,random.choice(["fern","allium","pink_tulip","azure_bluet","flowering_azalea","azalea"]))
