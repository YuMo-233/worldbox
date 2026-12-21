import numpy as np
from PIL import Image
from pathlib import Path
d = Path(r'C:/Users/Administrator/AppData/Local/Temp/vart/worldbox/waterfall-particles/shots')
def luma(im): return 0.2126*im[...,0]+0.7152*im[...,1]+0.0722*im[...,2]
for n in ['p-off.png','p-curtain.png','p-on.png','p-flow-b.png','p-hero.png']:
    im = np.asarray(Image.open(str(d/n)).convert('RGB'), dtype=np.float64)
    L = luma(im)
    nb = (L>6.0).mean()
    h,w = L.shape
    bands = [ (L[i*h//6:(i+1)*h//6]>6.0).mean() for i in range(6) ]
    cols = [ (L[:,j*w//4:(j+1)*w//4]>6.0).mean() for j in range(4) ]
    hist = [ (L<6).mean(), ((L>=6)&(L<30)).mean(), ((L>=30)&(L<100)).mean(), (L>=100).mean() ]
    print(n, 'gate_nonblack=%.3f'%nb, 'meanLuma=%.1f'%L.mean())
    print('   rows top->bottom nonblack:', ' '.join('%.2f'%b for b in bands))
    print('   cols left->right nonblack:', ' '.join('%.2f'%c for c in cols))
    print('   luma hist [<6,6-30,30-100,>=100]:', ' '.join('%.2f'%x for x in hist))