import numpy as np
from PIL import Image
from pathlib import Path
d = Path(r'C:/Users/Administrator/AppData/Local/Temp/vart/worldbox/waterfall-particles/shots')
def luma(im): return 0.2126*im[...,0]+0.7152*im[...,1]+0.0722*im[...,2]
for n in ['p-off.png','p-curtain.png','p-on.png','p-hero.png']:
    im = np.asarray(Image.open(str(d/n)).convert('RGB'), dtype=np.float64)
    h = im.shape[0]
    L = luma(im)
    regions = {'TOP': im[:int(h*0.4)], 'MID': im[int(h*0.4):int(h*0.6)], 'BOT': im[int(h*0.6):]}
    print(n)
    for rn, a in regions.items():
        ll = luma(a)
        print('  ', rn, 'nonblack', round(float((ll>6).mean()),3), 'meanRGB', [round(float(x),1) for x in a.reshape(-1,3).mean(axis=0)], 'meanLuma', round(float(ll.mean()),1))
    botL = luma(im[int(h*0.6):])
    print('   BOT luma<1', round(float((botL<1).mean()),3), 'luma<6', round(float((botL<6).mean()),3), 'luma6-20', round(float(((botL>=6)&(botL<20)).mean()),3), 'luma>=20', round(float((botL>=20).mean()),3))