from world import *
from math import sin,cos,pi,hypot

wood="spruce_wood"
def trunk(y):
    t=y-89
    return -16+6*sin(t/28)-.041*t,-18+4*sin(t/19)

def hanging(x,y,z,length):
    for h in range(length):
        if get(x,y-h,z)!="air": break
        tip=h==length-1 or get(x,y-h-1,z)!="air"
        berry=(h%8==4 or tip) and random.random()<.7
        put(x,y-h,z,("cave_vines" if tip else "cave_vines_plant")+"[berries="+str(berry).lower()+"]")
        if tip: break

def crown(x,y,z,s,shade):
    # Asymmetric sprays and overlapping groups of shaded leaves with exposed tips.
    species=["spruce","dark_oak","oak","azalea","birch","flowering_azalea"]
    for j in range(11):
        a=j*2.4
        r=s*(j/11)**.5*.94
        u,v=x+cos(a)*r,z+sin(a)*r
        h=y+random.uniform(-.21,.19)*s-r*.28
        size=s*random.uniform(.35,.75)
        tone=int(np.clip(shade+random.choice([-1,0,0,0,1]),0,4))
        if random.random()<.027: tone=5
        oval(u,h,v,size,.63*size,size*.93,leaf(species[tone]),.33)
        for i in range(4):
            b=random.random()*6.28
            oval(u+cos(b)*size*.87,h+random.uniform(-.24,.41)*size,v+sin(b)*size*.87,.36*size,.29*size,.4*size,leaf(species[tone]),.43)

def tree():
    nodes=[]
    for y,r in [(82,27),(101,22),(128,17),(150,17),(172,18),(206,13),(245,9),(273,6),(293,1)]:
        x,z=trunk(y); nodes.append((x,y,z,r))
    curve(nodes,wood)
    # Ribbed buttresses. Gaps between the arches are high enough to walk under.
    for i in range(19):
        a=2*pi*i/19+.14
        size=random.uniform(.69,1.22)
        reach=random.uniform(51,79)
        if sin(a)>.71: reach=52 if cos(a)>.16 else 64
        if cos(a)<-.75: reach=min(reach,63)
        roots=[]
        for j,(y,d,r) in enumerate([(199,10,3),(162,15,5),(132,16,6),(110,21,7),(98,30,6),(91,40,4.8),(87,reach*.9,2.9),(82,reach,1)]):
            if j==5 and i in (2,5,9,14,17): y+=7
            ang=a+(y-93)*.007+sin(j*1.43+i)*.082
            x,z=trunk(max(y,89))
            roots.append((x+cos(ang)*d,y,z+sin(ang)*d,r*size))
        curve(roots,wood,(1,1.18,1))
        for j in (4,5,6):
            x,y,z,r=roots[j]; b=a+random.choice([-1,1])*.65
            curve([(x,y,z,r*.74),(x+7*cos(b),y-3,z+7*sin(b),r*.6),(x+14*cos(b),85,z+14*sin(b),1.7),(x+18*cos(b+.4),81,z+18*sin(b+.4),1)],wood)
    # Primary scaffold limbs, each with a fan of secondary branches and forks.
    groups=[]
    for i in range(27):
        a=i*2.39996+.34
        lev=i//9
        y0=141+lev*35+random.randint(-7,9)
        reach=random.uniform(.78,1.08)*[95,89,61][lev]
        rise=random.randint(47,66)
        if sin(a)>.28 and lev==0: rise+=12; reach*=.82
        if cos(a)>.71: reach*=.86
        x,z=trunk(y0)
        def limb(d,h,b,r): return (x+reach*d*cos(a+b),y0+h*rise,z+reach*d*sin(a+b),r)
        branch=[limb(0,0,0,11-lev*2),limb(.25,.36,.14,8-lev),limb(.53,.49,.05,6-lev),limb(.79,.71,-.09,4),limb(1,1,0,2)]
        curve(branch,wood)
        for j in range(6):
            sgn=1 if j%2 else -1
            p,q,w,r=branch[1+j//2]
            b=a+sgn*random.uniform(.49,1.16)
            size=random.uniform(.75,1.16)*(35-lev*5)
            h=random.uniform(13,35)
            def twig(d,dh,o,rr):return p+size*d*cos(b+o),q+dh*h,w+size*d*sin(b+o),rr
            curve([(p,q,w,r*.78),twig(.47,.29,.1,3.2),twig(.83,.59,-.06,2),twig(1,1,.03,1)],wood)
            for k in [-1,1]:
                tip=twig(random.uniform(.98,1.29),random.uniform(.82,1.26),k*.32,.99)
                curve([twig(.47,.29,.1,2),twig(.81,.55,k*.22,1.3),tip],wood)
                groups.append((*tip[:3],random.uniform(8.3,14.3),random.choice([1,2,2,3])))
        groups.append((*branch[-1][:3],17,3))
    for i in range(17):
        a=i*2.4; t=38*(i/17)**.55; y=297-.55*t+random.uniform(-4,4)
        x,z=trunk(280); u=x+t*cos(a); v=z+t*sin(a)
        curve([(x,241,z,6),((u+x)/2,266,(v+z)/2,4),(u,y,v,1)],wood)
        groups.append((u,y,v,17,3))
    bark=palette("dark_oak_wood spruce_wood spruce_wood spruce_wood oak_wood stripped_spruce_wood stripped_oak_wood")
    # Meandering longitudinal flutes, with moss on upward facing shelves.
    for y in range(81,301):
        a=vox[y+64]; j,i=np.where(a==bid(wood)); x,z=i-272,j-224
        u,v=trunk(y); phi=np.arctan2(z-v,x-u)
        d=(np.hypot(z-v,x-u)-17)*.15
        groove=1.45*np.sin(31*phi-.22*y+.32*np.sin(y*.22))+.77*np.sin(x*.84+z*.49-y*.11)+.8*np.sin(phi*11-y*.16)
        level=2.25+groove+.6*np.clip(d,0,2)+rng.random(len(i))*.63
        a[j,i]=bark[np.clip(level.astype(int),0,6)]
        if y<176:
            exposed=(vox[y+65,j,i]==0)&(np.sin(x*.29)+np.sin(z*.45)+rng.random(len(i))>.42)
            a[j[exposed],i[exposed]]=bid("moss_block")
    for x,y,z,s,t in groups:
        if z>15 and y<225: s*=.76
        crown(x,y,z,s,t)
    # Woody brackets, glints of resin and leafy epiphytes growing out of the trunk.
    for i in range(168):
        y=random.randint(98,177); x,z=trunk(y); a=random.random()*6.28
        for d in range(33,10,-1):
            u,w=round(x+cos(a)*d),round(z+sin(a)*d)
            if "wood" in get(u,y,w): break
        else: continue
        s=random.uniform(1.6,4.8)
        if i%3:
            oval(u,y,w,s,1.25,s,"moss_block",.16,True)
            oval(u,y+1,w,s*.93,s*.55,s*.8,leaf(random.choice(["oak","azalea","flowering_azalea"])),.32,True)
        else:
            oval(u,y,w,s,.94,s,"shroomlight" if i%4==0 else "stripped_oak_wood",.15,True)
            oval(u,y+1,w,s+.3,1.03,s+.3,"brown_mushroom_block",.21,True)
    for i in range(1580):
        x=random.randint(-132,94); z=random.randint(-133,94)
        col=vox[172:326,z+224,x+272]; p=np.flatnonzero(col)
        if len(p)==0: continue
        y=108+int(p[0]); b=get(x,y,z)
        if y<124 or "leaves" not in b and "wood" not in b: continue
        if z>7 and abs(x+15)<56 and i%6: continue
        length=min(y-96,int(4+random.expovariate(.10)))
        if i%9==0:
            for k in range(length): put(x,y-k-1,z,"mangrove_roots")
            oval(x,y-length,z,2.7,4,2.5,leaf("azalea"),.34)
            length//=2; y-=length*2+4
            if get(x,y,z)=="air": continue
        hanging(x,y-1,z,length)
