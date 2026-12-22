from PIL import Image
import os
D='evidence-448/run-50960981374/visual-worldbox-1091/worldbox/city-plan/shots'
os.makedirs('evidence-448/crops', exist_ok=True)
jobs=[('city-plan-tier4-street.png',(420,40,854,360),'t4street-right.png'),
      ('city-plan-tier4-street.png',(200,100,600,400),'t4street-mid.png'),
      ('city-plan-tier1-street.png',(200,100,600,330),'t1street-mid.png'),
      ('city-plan-tier4-overview.png',(300,140,600,380),'t4ov-center.png'),
      ('city-plan-tier1-overview.png',(330,200,570,380),'t1ov-center.png')]
for src,box,dst in jobs:
    im=Image.open(os.path.join(D,src)).convert('RGB').crop(box)
    im=im.resize((im.width*2, im.height*2), Image.LANCZOS)
    im.save('evidence-448/crops/'+dst)
    print(dst, im.size)