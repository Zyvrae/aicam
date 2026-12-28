#!/usr/bin/env python3
"""Pretend bursts of a cheap phone: linear light, colour mosaic, grain, the phone's own light cleaning and sharpening, JPEG.

    testset/bursts.py <folder with the test pictures> <folder for the bursts> [sharp|phone]

With `sharp` every pixel holds detail of its own, as from a good lens. Without it the pictures are twice as large and softer.
With `phone` the grain is as measured on photos of a real budget phone after its own cleaning, sharpening and JPEG: wormy and
blotchy, as strong over two and four pixels as in single ones, with dark specks and hardly any colour.
Needs numpy and opencv-python-headless. Eight frames for each scene: the hand moves, someone walks, and one frame is shaken.
truth.png is the mean of thirty more without movement, or of 200 with TRUTH=deep, to measure what little grain is left. Keep the results out of this repo.
"""
import cv2,numpy as np,glob,os,sys
from concurrent.futures import ProcessPoolExecutor
P=os.path.join(sys.argv[1],'') if len(sys.argv) in (3,4) else sys.exit(__doc__); O=os.path.join(sys.argv[2],'')
Z=1 if sys.argv[3:]==['sharp'] else 2
phone=sys.argv[3:]==['phone']
# name: picture, grain (read, shot), clipped highlights?
deep=os.environ.get('TRUTH')=='deep'  # a mean of 200, whose own grain is far below what is measured
SC={'day_sky':('7f50b6',.004,.00035,0),'day_leaves':('736a48',.004,.00035,0),'day_bright':('2b681f',.004,.00035,1),'day_face':('5dca02',.005,.0005,0),
    'in_text':('0dbd35',.010,.0016,0),'in_faces':('6fdf51',.010,.0018,0),'in_dark_skin':('a50590',.010,.0016,0),
    'in_cloth':('cloth',.010,.0018,0),
    'night_bar':('48fbe1',.018,.0045,0),'night_street':('926e32',.016,.004,0)}
def enc(x): x=np.clip(x,0,1); return np.where(x<=.0031308,12.92*x,1.055*x**(1/2.4)-.055)
def dec(v): return np.where(v<=.04045,v/12.92,((v+.055)/1.055)**2.4)
def blotch(rng,h,w,parts):
    g=np.zeros((h,w),np.float32)
    for size,much in parts: n=cv2.GaussianBlur(rng.standard_normal((h,w),np.float32),(0,0),size); g+=n*(much/n.std())
    return g
def real(lin,rng,much,dx,dy,turn,walk,blur):
    """A frame of a phone that has cleaned, sharpened and packed the photo itself. The faintest detail is gone, blotches are left."""
    h,w=lin.shape[:2]; src=lin
    if walk: src=lin.copy(); a,b=int(w*.42),int(w*.58); t=int(h*.35); src[t:,a:b]=np.roll(lin,-walk,1)[t:,a:b]
    M=cv2.getRotationMatrix2D((w/2,h/2),np.degrees(turn),1); M[0,2]+=dx; M[1,2]+=dy
    x=cv2.warpAffine(src,M,(w,h),flags=cv2.INTER_CUBIC,borderMode=cv2.BORDER_REFLECT)[24:-24,24:-24]
    if blur: k=np.zeros((19,19),np.float32); cv2.line(k,(1,4),(17,14),1.); x=cv2.filter2D(x,-1,k/k.sum())
    yc=cv2.cvtColor(enc(x).astype(np.float32),cv2.COLOR_BGR2YCrCb); y=yc[...,0]*255; h,w=y.shape
    if much:
        g=blotch(rng,h,w,((1.15,6.6),(2.4,4.3),(5,2.6))); g-=.018*(g*g-(g*g).mean())
        y=y+g*much*np.interp(y,(0,25,90,160,235,255),(.25,.9,1.05,.85,.45,.1)).astype(np.float32)
        for c in (1,2): yc[...,c]+=blotch(rng,h,w,((2.5,1.1),(7,1.2)))*much/255
    y=y+.35*(y-cv2.GaussianBlur(y,(0,0),1.6)); yc[...,0]=y/255
    return np.clip(cv2.cvtColor(yc,cv2.COLOR_YCrCb2BGR),0,1)
def frame(lin,rng,read,shot,dx,dy,turn,walk,blur,gain):
    h,w=lin.shape[:2]
    src=lin
    if walk:
        src=lin.copy(); a,b=int(w*.42),int(w*.58); t=int(h*.35)
        src[t:,a:b]=np.roll(lin,-walk,1)[t:,a:b]
    M=cv2.getRotationMatrix2D((w/2,h/2),np.degrees(turn),1); M[0,2]+=dx; M[1,2]+=dy
    x=cv2.warpAffine(src,M,(w,h),flags=cv2.INTER_CUBIC,borderMode=cv2.BORDER_REFLECT)[24:-24,24:-24]
    if blur: k=np.zeros((19,19),np.float32); cv2.line(k,(1,4),(17,14),1.); x=cv2.filter2D(x,-1,k/k.sum())
    x=np.clip(x,0,None)*gain; wb=np.array([1.9,1.,1.6],np.float32)  # b g r
    raw=x/wb; h,w=raw.shape[:2]
    m=np.empty((h,w),np.float32); m[0::2,0::2]=raw[0::2,0::2,0]; m[0::2,1::2]=raw[0::2,1::2,1]; m[1::2,0::2]=raw[1::2,0::2,1]; m[1::2,1::2]=raw[1::2,1::2,2]
    m=m+rng.standard_normal(m.shape,np.float32)*np.sqrt(read**2+shot*np.clip(m,0,None))*np.sqrt(1)
    m=np.clip(m+.03,0,1.03)
    c=cv2.demosaicing((m/1.03*65535).astype(np.uint16),cv2.COLOR_BayerRG2BGR).astype(np.float32)/65535*1.03-.03
    y=enc(np.clip(c*wb,0,1)).astype(np.float32)
    # the phone's own cleaning: leaves soft, blotchy grain behind; then its sharpening
    yc=cv2.cvtColor(y,cv2.COLOR_BGR2YCrCb); yc[...,0]=cv2.GaussianBlur(yc[...,0],(0,0),.75); yc[...,1:]=cv2.GaussianBlur(yc[...,1:],(0,0),1.6)
    y0=yc[...,0]; yc[...,0]=y0+.5*(y0-cv2.GaussianBlur(y0,(0,0),1.2))
    return np.clip(cv2.cvtColor(yc,cv2.COLOR_YCrCb2BGR),0,1)
def one(n):
    id_,read,shot,hdr=SC[n]; rng=np.random.default_rng(len(n)*7+3); d=O+n; os.makedirs(d,exist_ok=True)
    # Cloth in dim light is a picture of your own, cloth.jpg. Without it that scene is left out.
    if not glob.glob(P+id_+'*'): return (n,'no picture')
    p=cv2.imread(glob.glob(P+id_+'*')[0]).astype(np.float32)/255; h,w=p.shape[:2]
    cw,ch=(min(w,824),min(h,624)) if w>h else (min(w,624),min(h,824)); y0=(h-ch)//2 if n!='in_dark_skin' else 40; p=p[y0:y0+ch,(w-cw)//2:(w-cw)//2+cw]
    p=cv2.resize(p,None,fx=Z,fy=Z,interpolation=cv2.INTER_CUBIC); lin=dec(np.clip(p,0,1)).astype(np.float32)
    if n=='night_street': lin*=.5
    if phone and hdr: return n,'not for phone'
    if hdr: L=lin.max(2,keepdims=True); lin=lin*(1+4*np.clip((L-.35)/.65,0,1)**2)
    true=enc(lin[24:-24,24:-24]) if not hdr else None
    if phone: true=real(lin,rng,0,0,0,0,0,0); cv2.imwrite(d+'/truth.png',np.round(true*255).astype(np.uint8))
    elif hdr: np.save(d+'/hdr.npy',lin[24:-24,24:-24])
    else: true=sum(frame(lin,rng,read,shot,0,0,0,0,0,1) for _ in range(200 if deep else 30))/(200 if deep else 30); cv2.imwrite(d+'/truth.png',np.round(true*255).astype(np.uint8))
    moves=[(0,0,0,0,0),(3.4,-2.2,.002,10,0),(-6.7,4.1,-.003,20,0),(9.3,7.6,.004,30,0),(5,5,.001,36,1),(-4.2,-8.3,.002,44,0),(2.6,9.1,-.002,48,0),(-8.8,-1.7,.001,52,0)]
    for i,(dx,dy,t,wk,bl) in enumerate(moves):
        w_=wk if 'face' in n or 'bar' in n else 0
        f=real(lin,rng,{'d':.35,'i':1,'n':1.3}[n[0]],dx,dy,t,w_,bl) if phone else frame(lin,rng,read,shot,dx,dy,t,w_,bl,1)
        cv2.imwrite(d+f'/f{i}.jpg',np.round(f*255).astype(np.uint8),[cv2.IMWRITE_JPEG_QUALITY,92 if phone else 96])
    if hdr: cv2.imwrite(d+'/short.jpg',np.round(frame(lin,rng,read,shot,6,-5,.001,0,0,.25)*255).astype(np.uint8),[cv2.IMWRITE_JPEG_QUALITY,96])
    if true is not None:
        a=cv2.imread(d+'/f0.jpg').astype(float); return n,a.shape,round(10*np.log10(255**2/np.mean((a-true*255)**2)),2),round(float((a-true*255).std()),2)
    return n,p.shape
if __name__=='__main__':
    with ProcessPoolExecutor(4) as e:
        for r in e.map(one,SC): print(*r)
