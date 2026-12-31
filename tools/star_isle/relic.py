from world import *
from PIL import Image,ImageDraw
from scipy.ndimage import distance_transform_edt

def axe():
    # The blade curves under a shouldered socket. Local u runs down the haft.
    y,x=np.mgrid[65:313,0:271]
    u=.76*(x-146)-.65*(y-191)
    v=.65*(x-146)+.76*(y-191)
    blade=[(63,76),(76,112),(83,139),(84,152),(78,169),(90,162),(101,163),(112,174),(114,189),(103,211),(90,222),(82,247),(99,253),(110,267),(114,242),(124,228),(141,223),(166,212),(175,198),(175,175),(163,154),(158,137),(163,122),(179,108),(156,108),(133,104),(108,96),(83,84)]
    def mask(poly):
        image=Image.new("L",(271,248))
        ImageDraw.Draw(image).polygon([(a,b-65) for a,b in poly],1)
        return np.asarray(image)>0
    shape=mask(blade)
    dist=distance_transform_edt(shape)
    inset=mask([(91,116),(101,133),(102,152),(117,164),(117,197),(97,225),(109,232),(122,216),(136,211),(156,193),(155,170),(144,151),(145,128),(119,127)])
    rune=distance_transform_edt(inset)
    steel=palette("quartz_block iron_block smooth_stone polished_andesite tuff polished_deepslate deepslate_tiles polished_blackstone")
    for z in range(-119,-16):
        depth=abs(z-(-72+u*.17))
        face=shape&(depth<=np.minimum(dist*.72+1,8.6)+np.minimum(rune*.84,5))
        a=vox[129:377,z+224,272:543]
        index=np.clip((dist*.51+.61*np.sin(v*.16)+.4*np.sin(u*.52)+.2).astype(int),0,7)
        a[face]=steel[index[face]]
        a[face&(dist>9)&(dist<11)]=bid("polished_basalt")
        a[face&(rune>0)&(rune<=2.4)]=bid("raw_gold_block")
        a[face&(rune>2.4)&(rune<=5)]=bid("polished_blackstone_bricks")
        a[face&(rune>5)]=bid("polished_deepslate")
        a[face&(abs(u+9)<1.4)&(v<-25)&(rune>5)]=bid("oxidized_copper")
        r=np.hypot(depth,v)
        shaft=(u>=-142)&(u<158)&(r<np.minimum(9.5+1.1*np.cos(np.arctan2(depth,v)*8),(158-u)*.54))
        a[shaft]=bid("dark_oak_wood")
        a[shaft&(np.cos(np.arctan2(depth,v)*8)>.34)]=bid("spruce_wood")
        for c,w,b in [(-134,7,14),(-112,3,10),(-49,6,13),(-34,9,15),(0,26,17),(33,8,15),(48,4,13),(115,4,11),(127,7,13),(138,5,11)]:
            d=abs(u-c)
            ring=(d<w)&(r<b-np.maximum(0,d-w+2))
            a[ring]=bid("polished_blackstone")
            a[ring&(d>w-3)]=bid("polished_andesite")
            a[ring&(d<1.15)]=bid("raw_gold_block")
        gem=abs(u+2)*1.23+abs(v+6)*.81+np.maximum(0,depth-19)*1.46
        for radius,mat in [(27,"deepslate_tiles"),(24,"raw_gold_block"),(21,"polished_blackstone"),(16,"gold_block"),(14,"dark_prismarine"),(11,"oxidized_copper"),(8,"diamond_block"),(4,"sea_lantern")]:
            a[(gem<27)&(abs(u+2)*1.23+abs(v+6)*.81<radius)]=bid(mat)
    for i in range(24):
        x=73+random.randint(-10,15); z=-82+random.randint(-9,10)
        curve([(x,78,z,3),(x,86,z,2.6),(x+random.randint(-8,8),random.randint(90,101),z+random.randint(-7,7),1)],random.choice(["calcite","smooth_quartz","amethyst_block","sea_lantern"]))
