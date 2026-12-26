"""comp.py plan shotdir titledir out.mp4 [every] [crf] [from] [to]: puts picture, HUD, titles together."""
import sys,subprocess as sp,numpy as np,os
from numba import njit,prange
from PIL import Image
from plan import PLANS,S
name,sd,td,out=sys.argv[1:5]; every=int(sys.argv[5]) if len(sys.argv)>5 else 1; crf=sys.argv[6] if len(sys.argv)>6 else '20'
P=PLANS[name]; A=int(sys.argv[7]) if len(sys.argv)>7 else 0; B=int(sys.argv[8]) if len(sys.argv)>8 else P['frames']
W,H=P['w'],P['h']; hud=f'{S}/hud'
@njit(parallel=True,fastmath=True,cache=True)
def zoom(a,z,dx,dy):
    h,w,_=a.shape; o=np.empty_like(a); cx=w*.5;cy=h*.52
    for y in prange(h):
        sy=min(max((y-cy)/z+cy+dy,0.),h-1.001); y0=int(sy); fy=sy-y0
        for x in range(w):
            sx=min(max((x-cx)/z+cx+dx,0.),w-1.001); x0=int(sx); fx=sx-x0
            for c in range(3): o[y,x,c]=(a[y0,x0,c]*(1-fx)+a[y0,x0+1,c]*fx)*(1-fy)+(a[y0+1,x0,c]*(1-fx)+a[y0+1,x0+1,c]*fx)*fy
    return o
@njit(parallel=True,fastmath=True,cache=True)
def over(a,o,k,pre):
    h,w,_=a.shape
    for y in prange(h):
        for x in range(w):
            q=o[y,x,3]
            if q==0: continue
            t=q/255.*k
            for c in range(3): a[y,x,c]=a[y,x,c]*(1-t)+(o[y,x,c]*k if pre else o[y,x,c]*t)
@njit(parallel=True,fastmath=True,cache=True)
def grade(a,g,lift,sc,scx,scy,fl):
    """gamma-ish lift for dark shots; scrim (dark falloff) under text; flash"""
    h,w,_=a.shape
    for y in prange(h):
        for x in range(w):
            s=1.
            if sc>0:
                u=x/w/scx if scx>0 else 0.; v=(1-y/h)/scy if scy>0 else 0.
                s=1-sc*max(0.,1-min(1.,u))**1.4 if scx>0 else 1-sc*max(0.,1-(abs(y/h-.36)/.34)**2)
            for c in range(3):
                q=a[y,x,c]/255.; q=q*g/(1+q*(g-1)); q=(q+lift*(1-q))*s; q=q+fl*(1-q)*(1. if c==0 else .96 if c==1 else .88); a[y,x,c]=q*255.
def rd(path,pix,n0=0):
    ch=4 if 'a' in pix else 3
    p=sp.Popen(['ffmpeg','-loglevel','error','-i',path,'-f','rawvideo','-pix_fmt',pix,'-s',f'{W}x{H}','-'],stdout=sp.PIPE,bufsize=W*H*ch)
    return p,ch
def frames(path,pix):
    p,ch=rd(path,pix)
    while True:
        b=p.stdout.read(W*H*ch)
        if len(b)<W*H*ch: return
        yield np.frombuffer(b,np.uint8).reshape(H,W,ch)
def hudframes(path):
    if name=='landscape': yield from frames(path,'rgba'); return
    h=1480; p=sp.Popen(['ffmpeg','-loglevel','error','-i',path,'-f','rawvideo','-pix_fmt','rgba','-'],stdout=sp.PIPE,bufsize=W*h*4)
    while True:
        b=p.stdout.read(W*h*4)
        if len(b)<W*h*4: return
        q=np.zeros((H,W,4),np.uint8); y=np.frombuffer(b,np.uint8).reshape(h,W,4); q[120:120+h]=y; q[:120]=y[0,0]; yield q
def stack(im):
    """the same panel for a tall screen: the app's own figures and buttons, one above the other"""
    i=Image.fromarray(im); o=Image.new('RGBA',(W,H),(0,0,0,0)); from PIL import ImageDraw
    y0=330; col=tuple(im[240,960]); ImageDraw.Draw(o).rounded_rectangle((50,y0,1030,y0+1262),80,fill=col)
    def put(b,x,y,k): c=i.crop(b); c=c.resize((int(c.width*k),int(c.height*k)),Image.LANCZOS); o.paste(c,(x,y))
    put((195,285,800,812),110,y0+40,1.38); put((1105,392,1745,544),110,y0+795,1.345); put((1105,560,1745,712),110,y0+1024,1.345); return np.asarray(o)
NIGHT={'ignite':1.45,'nitro':1.5,'face':1.45,'cut3':1.45,'cut4':1.45,'crash':1.5,'over':1.5,'storm':1.18,'v_nitro':1.5,'v_crash':1.5,'v_over':1.5,'v_face':1.45}
enc=sp.Popen(['ffmpeg','-y','-loglevel','error','-f','rawvideo','-pix_fmt','rgb24','-s',f'{W}x{H}','-r',str(60//every),'-i','-','-c:v','libx264','-preset','medium' if every==1 else 'veryfast','-crf',crf,'-pix_fmt','yuv420p','-colorspace','bt709','-color_primaries','bt709','-color_trc','bt709','-vf','scale=out_color_matrix=bt709:out_range=tv',out],stdin=sp.PIPE)
last=None
def panel(pressed): return np.asarray(Image.open(f"{hud}/{'over_pressed' if pressed else 'over'}.png").convert('RGBA'))
for n,at,ln in P['shots']:
    if at+ln<=A or at>=B: continue
    base=n.replace('v_','')
    if base=='over':
        pics=None
    else: pics=frames(f'{sd}/{n}.mp4','rgb24')
    hs=hudframes(f'{hud}/{n}.mov') if os.path.exists(f'{hud}/{n}.mov') else None
    pst=max(1,round(60*0+1)); fps=sp.run(['ffprobe','-v','error','-select_streams','v','-show_entries','stream=r_frame_rate','-of','csv=p=0',f'{sd}/{n}.mp4'],capture_output=True,text=True).stdout.strip() if pics else ''
    step=60//int(fps.split('/')[0]) if fps else 1
    img=None
    for i in range(ln):
        f=at+i
        if pics and i%step==0:
            q=next(pics,None); img=q if q is not None else img
        h=next(hs,None) if hs else None
        if f<A or f>=B or f%every: continue
        a=(img if pics else last).astype(np.float32)
        pz=sum(v*.05*np.exp(-(f-k)/5.) for k,v in P['punch'].items() if 0<=f-k<30)
        sh=sum(v*np.exp(-(f-k)/6.) for k,v in P['jolt'].items() if 0<=f-k<36)
        if pz>.0015 or sh>.01: a=zoom(a,1+pz+.022*sh,W*.011*sh*np.sin(f*2.1),W*.009*sh*np.sin(f*2.9+1))
        fl=sum(v*np.exp(-(f-k)/4.) for k,v in P['flash'].items() if 0<=f-k<24)
        sc=(0.,0.,0.)
        if base=='card': sc=(.62*min(1,i/20),.75,0.) if name=='landscape' else (.34*min(1,i/20),0.,-1.)
        if base=='clock' and name=='landscape': sc=(.30*min(1,max(0,i-66)/16)*(1-min(1,max(0,i-190)/16)),.7,0.)
        if base=='wheel' and name=='landscape': sc=(.45,.75,0.)
        g=NIGHT.get(base,1.)
        if base=='clock':
            t=i/60.; r=lambda p,q: min(1,max(0,(t-p)/(q-p)))
            g=1+.62*(r(2.2,2.6)*(1-r(3.35,3.75)) if name=='landscape' else r(.66,.95)*(1-r(1.46,1.75)))
        grade(a,g if pics else 1.,0.,*sc,fl)
        if pics: last_clean=a.copy()
        if h is not None: over(a,h,1.,True)
        if base=='over':
            k=min(1,(i+1)/10); k=1-(1-k)**3
            from PIL import ImageFilter
            pr=f>=P['over'][0]-1
            im=panel(pr) if name=='landscape' else stack(panel(pr)); s=1.
            pi=Image.fromarray(im); z=s*(.92+.08*k); pw,ph=int(pi.width*z),int(pi.height*z); pi=pi.resize((pw,ph),Image.LANCZOS)
            cv=Image.new('RGBA',(W,H),(0,0,0,0)); cv.paste(pi,((W-pw)//2,(H-ph)//2)); ov=np.asarray(cv)
            a*=1-.45*k; over(a,ov,k,False)
        tp=f'{td}/f{f:04d}.png'
        if os.path.exists(tp): over(a,np.asarray(Image.open(tp).convert('RGBA')),1.,False)
        enc.stdin.write(np.clip(a+.5,0,255).astype(np.uint8).tobytes())
    if pics: last=last_clean
enc.stdin.close(); enc.wait()
