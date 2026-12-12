import sys,glob,re
from PIL import Image, ImageDraw
d=sys.argv[1]; out=sys.argv[2]; cols=int(sys.argv[3]) if len(sys.argv)>3 else 6
fs=sorted(glob.glob(d+'/s_*.png'),key=lambda f:float(re.search(r's_(\d+(?:\.\d+)?)',f).group(1)))
ims=[(re.search(r's_(\d+(?:\.\d+)?)',f).group(1),Image.open(f)) for f in fs]
w=360; ims=[(t,i.resize((w,int(i.height*w/i.width)))) for t,i in ims]; h=ims[0][1].height
rows=(len(ims)+cols-1)//cols; s=Image.new('RGB',(cols*w,rows*(h+18)),(20,20,20)); dr=ImageDraw.Draw(s)
for k,(t,i) in enumerate(ims): x=(k%cols)*w; y=(k//cols)*(h+18); s.paste(i,(x,y+18)); dr.text((x+4,y+3),t+'s',fill=(255,255,255))
s.save(out); print(s.size)
