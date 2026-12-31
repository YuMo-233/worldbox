"""Offline ray photographs from an Anvil world. Requires moderngl, Pillow and a local 1.21.1 client."""
import io,sys,zipfile,time
from pathlib import Path
import numpy as np
from PIL import Image, ImageFilter
from scipy.ndimage import maximum_filter1d
import moderngl as gl
import anvil

def atlas(names,jar):
    # Store the side, end and base texture and a shape code per state.
    layers=[]; params=[]; blocks="assets/minecraft/textures/block/"
    textures={p[len(blocks):-4] for p in jar.namelist() if p.startswith(blocks) and p.endswith(".png")}
    for state in names:
        n=state.split("[")[0]; b=n; shape=0; light=0; top=base=None; tint=None
        if n=="air": b="stone"
        if n.endswith("_wood"): b=n[:-5]+"_log"
        if n.endswith("_log"): top=base=b+"_top"; shape={"x":21,"z":22}.get(state.split("axis=")[-1][:1],0)
        if n.endswith("_slab") or n.endswith("_stairs"):
            b=n.rsplit("_",1)[0]
            if b not in textures: b=b+"s" if b+"s" in textures else b+"_planks"
            shape=1+int("=top" in state)
            if n.endswith("_stairs"): shape=3+4*int("half=top" in state)+next(i for i,d in enumerate(("north","east","south","west")) if "facing="+d in state)
        if n.endswith("_carpet"): shape=11; b=n[:-7]+"_wool" if n!="moss_carpet" else "moss_block"
        if n.endswith("_fence"): shape=12; b="dark_oak_planks"
        if n.endswith("_wall"): shape=13; b="polished_tuff"
        if n in ("chain","lightning_rod","ladder"): shape=14
        if n=="lantern": shape=15+int("hanging=true" in state); light=1
        if n in "short_grass fern poppy oxeye_daisy allium blue_orchid azure_bluet lily_of_the_valley pink_tulip cornflower cave_vines cave_vines_plant".split(): shape=17
        if n in ("azalea","flowering_azalea"): b=n+"_side"; top=base=n+"_top"
        if n=="grass_block": b="grass_block_side"; top="grass_block_top"; base="dirt"
        if "berries=true" in state: b+="_lit"; light=.84
        if n in ("quartz_block","smooth_quartz"): b="quartz_block_side" if n=="quartz_block" else "quartz_block_bottom"; top="quartz_block_top"; base="quartz_block_bottom"
        if n in ("deepslate","blackstone","mangrove_roots"): top=base=n+"_top"
        if n in ("basalt","polished_basalt","chiseled_tuff","chiseled_tuff_bricks") or n.endswith("froglight"): b=n+"_side" if n+"_side" in textures else n; top=base=n+"_top"
        if n=="mangrove_roots": b="mangrove_roots_side"
        if n=="smooth_sandstone": b="sandstone_top"
        if n=="bone_block": b="bone_block_side"; top=base="bone_block_top"
        if n=="waxed_oxidized_copper": b="oxidized_copper"
        if n=="magma_block": b="magma"
        if n=="bookshelf": top=base="oak_planks"
        if n=="water": b="water_still"; shape=18; tint=(.31,.73,1.)
        if n=="white_stained_glass": shape=19
        if n=="lava": b="lava_still"; light=1.6
        if n in ("sea_lantern","shroomlight") or n.endswith("froglight"): light=1
        if n in ("oak_leaves","dark_oak_leaves","birch_leaves","spruce_leaves","short_grass","fern"):
            tint={"spruce_leaves":(.38,.61,.53),"birch_leaves":(.72,.85,.42),"dark_oak_leaves":(.40,.71,.33)}.get(n,(.52,.83,.34))
        for texture in (b,top or b,base or b):
            if texture not in textures: raise ValueError((state,texture))
            im=Image.open(io.BytesIO(jar.read(blocks+texture+".png"))).convert("RGBA").crop((0,0,16,16))
            arr=np.array(im,dtype=np.uint8).copy()
            if tint or texture=="grass_block_top": arr[:,:,:3]=arr[:,:,:3]*(tint or (.57,.82,.34))
            layers.append(arr)
        params.append([shape,light,0,0])
    return np.stack(layers),np.array(params,"f4")

def people(folder,jar):
    pos=[]; textures=[]
    def skin(part):
        data=jar.read("assets/minecraft/textures/entity/villager/"+part+".png")
        return Image.open(io.BytesIO(data)).convert("RGBA")
    for path in sorted((Path(folder)/"entities").glob("r.*.mca")):
        for _,chunk in anvil._read_region(path,*map(int,path.name.split(".")[1:3])):
            for e in chunk["Entities"]:
                if e["id"]!="minecraft:villager":continue
                outfit=e["VillagerData"]["profession"].split(":")[1]
                pic=skin("villager");pic.alpha_composite(skin("type/plains"));pic.alpha_composite(skin("profession/"+outfit))
                textures.append(np.array(pic));pos.append([*e["Pos"],float(e["Rotation"][0])])
    return np.array(pos,"f4"),np.stack(textures)

def glowmap(v,params):
    a=np.zeros((192,224,272),"f4")
    for i in range(192): a[i]=params[v[2*i:2*i+2],1].reshape(2,224,2,272,2).max(axis=(0,2,4))
    for k in range(6):
        a=np.maximum.reduce([a]+[maximum_filter1d(a,3,axis=i)-.165 for i in range(3)])
    return a

views={
    "cover":((58,419,900),(18,109,0),.817),
    "spawn":((5.5,86.62,127.5),(-15,136,-18),2.12),
    "root":((7.5,86.62,45),(6,103,26),2.22),
    "dragon":((-62,14,284),(-107,9,151),1.36),
    "skull":((-112,12,296),(-104,9,150),1.20),
    "bones":((21,-13,309),(16,-3,108),1.47),
    "profile":((-246,20,225),(-97,10,153),.95),
    "coil":((174,-20,359),(22,0,95),1.39),
    "ribs":((18,-36,213),(8,-19,116),1.35),
    "arch":((-3.5,86.62,61.5),(6,99,29),2.05),
    "court":((1.5,86.62,82),(-5,110,-16),2.18),
    "blade":((100,89,36),(146,181,-67),1.98),
    "vista":((-40,88,77),(-8,129,-25),2.10),
    "detail":((3,86.62,112),(-9,130,-18),2.20),
    "street":((3.5,86.62,101),(-8,127,-23),2.14),
    "terrace":((11,86.62,79),(-26,129,-25),2.35),
    "gate":((1,86.62,97),(-18,113,-19),1.84),
    "heart":((-6,86.62,-4),(-15,91,-17),1.91),
    "hall":((6,89,104),(39,94,89),1.1),
}
def render(path,jar,out,width,samples,shots):
    ctx=gl.create_standalone_context(require=430)
    v,b,_=anvil.load(path)
    with zipfile.ZipFile(jar) as source:
        a,p=atlas(b,source); coords,skins=people(path,source)
    prog=ctx.program(vertex_shader="#version 430\nvoid main(){gl_Position=vec4(vec2((gl_VertexID<<1)&2,gl_VertexID&2)*2.-1.,0.,1.);}",fragment_shader=Path(__file__).with_name("light.glsl").read_text())
    vao=ctx.vertex_array(prog,[])
    light=glowmap(v,p)
    cells=v.reshape(48,8,56,8,68,8).any(axis=(1,3,5)).astype("u1")
    tex=[ctx.texture3d((544,448,384),1,v,dtype="u2"),ctx.texture_array((16,16,len(a)),4,a),ctx.texture((len(p),1),4,p,dtype="f4"),ctx.texture3d((272,224,192),1,light,dtype="f4"),ctx.texture3d((68,56,48),1,cells,dtype="u1")]
    for i,(t,name) in enumerate(zip(tex,["scene","atlas","meta","lamps","cells"])):
        t.filter=(gl.LINEAR,gl.LINEAR) if i==3 else (gl.NEAREST,gl.NEAREST)
        t.use(i); prog[name]=i
    actors=ctx.texture_array((64,64,len(skins)),4,skins);actors.filter=(gl.NEAREST,gl.NEAREST);actors.use(5)
    prog["skins"]=5; prog["actors"].write(coords.tobytes())
    h=width*9//16
    fb=ctx.simple_framebuffer((width,h),components=4,dtype="f4"); fb.use()
    prog["resolution"]=(width,h)
    out=Path(out); out.mkdir(parents=True,exist_ok=True)
    for name in shots:
        start=time.time(); eye,target,fov=views[name]
        prog["eye"]=eye;prog["target"]=target;prog["fov"]=fov
        prog["wide"]=int(name in ("cover","dragon","skull","bones","profile","coil","ribs"))
        buf=np.zeros((h,width,3),"f4")
        for i in range(samples):
            prog["sampleID"]=i
            for y in range(0,h,96):
                ctx.scissor=(0,y,width,min(96,h-y));vao.render(vertices=3);ctx.finish()
            buf+=np.frombuffer(fb.read(components=3,dtype="f4"),"f4").reshape(h,width,3)[::-1]
        buf/=samples
        buf=.73+np.tanh((buf-.73)*3.45)*.27+(buf-.73-np.tanh((buf-.73)*3.45)*.27)*(buf<.73)
        bright=Image.fromarray(np.clip((buf-.84)*100,0,255).astype("uint8"))
        for r,gain in [(4,.27),(17,.28),(44,.18)]: buf+=np.asarray(bright.filter(ImageFilter.GaussianBlur(r*width/1600)))*gain/255
        pic=Image.fromarray(np.uint8(np.clip(buf,0,1)*255+.5))
        pic.save(out/(name+".png")); print(name,time.time()-start,flush=True)

if __name__=="__main__": render(*sys.argv[1:4],int(sys.argv[4]),int(sys.argv[5]),sys.argv[6:])
