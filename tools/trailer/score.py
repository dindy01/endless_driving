"""Trailer score at 150 bpm (24 frames of 60 fps per beat), 48 kHz, written for the cut: python3 score.py out.wav"""
import numpy as np, sys
from scipy.signal import butter, sosfilt, fftconvolve
from scipy.io import wavfile
SR=48000; F=SR//60; BEAT=24*F; S16=BEAT//4
rng=np.random.default_rng(5)
N=(1800+90)*F
hz=lambda m:440*2**((m-69)/12)
t_=lambda n:np.arange(n)/SR
def filt(x,kind,f,o=2):
    return sosfilt(butter(o,np.array(f)/(SR/2),kind,output='sos'),x,axis=0)
def sweep(x,f0,f1,kind='low',curve=1.0,o=2,q=256):
    """time-varying filter: blocks with state carried over"""
    out=np.empty_like(x); z=None; n=len(x)
    for a in range(0,n,q):
        k=(a/n)**curve; f=f0*(f1/f0)**k
        s=butter(o,min(f,SR*.45)/(SR/2),kind,output='sos')
        if z is None: z=np.zeros((s.shape[0],2)+x.shape[1:])
        out[a:a+q],z=sosfilt(s,x[a:a+q],axis=0,zi=z)
    return out
def saw(f,n,ph=0.):
    """band-limited saw (polyBLEP); f scalar or array"""
    dt=np.broadcast_to(np.asarray(f,float)/SR,(n,)); p=(ph+np.cumsum(dt))%1; y=2*p-1
    a=p<dt; u=p[a]/dt[a]; y[a]-=u+u-u*u-1
    b=p>1-dt; u=(p[b]-1)/dt[b]; y[b]-=u*u+u+u+1
    return y
def env(n,a,d,s=0.,r=.02,hold=None):
    t=t_(n); e=np.minimum(1,t/max(a,1e-4))*(s+(1-s)*np.exp(-np.maximum(0,t-a)/d))
    k=int(r*SR); 
    if k<n: e[-k:]*=np.linspace(1,0,k)
    return e
def noise(n): return rng.standard_normal(n)*.35
class Bus:
    def __init__(s): s.x=np.zeros((N,2))
    def add(s,frame,y,g=1.,pan=0.,samp=0):
        i=int(frame*F)+samp
        if y.ndim==1: y=np.stack([y*np.cos((pan+1)*np.pi/4),y*np.sin((pan+1)*np.pi/4)],1)*1.414
        if i<0: y=y[-i:]; i=0
        k=min(len(y),N-i)
        if k>0: s.x[i:i+k]+=y[:k]*g
# ---- instruments
def kick():
    n=int(.34*SR); t=t_(n); f=47+150*np.exp(-t*34)+500*np.exp(-t*260)
    y=np.sin(2*np.pi*np.cumsum(f)/SR)*np.exp(-t*8.5)*np.minimum(1,(n-np.arange(n))/900)
    return np.tanh(y*2.2)*.85+filt(noise(n),'high',3000)*np.exp(-t*300)*.5
def snare():
    n=int(.30*SR); t=t_(n); b=np.sin(2*np.pi*np.cumsum(185+90*np.exp(-t*60))/SR)*np.exp(-t*22)
    y=.8*b+1.5*filt(noise(n),'band',[1400,9500])*np.exp(-t*17)
    return np.tanh(y*1.6)*.7
def clap():
    n=int(.25*SR); t=t_(n); e=sum(np.where(t>=d,np.exp(-(t-d)*(260 if d<.03 else 26)),0) for d in(0,.011,.022,.033)); return filt(noise(n),'band',[900,5200])*e*1.5
def hat(op=False):
    n=int((.20 if op else .055)*SR); t=t_(n); return filt(noise(n),'high',7800,4)*np.exp(-t*(15 if op else 75))*1.3
def tom(m,l=.5):
    n=int(l*SR); t=t_(n); y=np.sin(2*np.pi*np.cumsum(hz(m)*(1+.9*np.exp(-t*28)))/SR)*np.exp(-t*7)
    return np.tanh((y+.35*filt(noise(n),'band',[200,2400])*np.exp(-t*24))*1.9)*.7
def boom(l=2.6):
    n=int(l*SR); t=t_(n); y=np.sin(2*np.pi*np.cumsum(31+75*np.exp(-t*6.5))/SR)*np.exp(-t*2.0)
    y+=filt(noise(n),'low',900)*np.exp(-t*7)*1.3+filt(noise(n),'band',[2000,9000])*np.exp(-t*9)*.35
    return np.tanh(y*1.5)*.8*np.minimum(1,(n-np.arange(n))/4000)
def crash(l=2.2):
    n=int(l*SR); t=t_(n); x=np.stack([noise(n),noise(n)],1); x=filt(x,'high',3600,2); m=sum(np.sin(2*np.pi*f*t+i)for i,f in enumerate((3370,4210,5530,6890,8120)))*.05
    return (x+m[:,None])*np.exp(-t*2.3)[:,None]*.6
def riser(frames,f0=300,f1=9000,tone=None,g=1.):
    n=int(frames*F); t=np.linspace(0,1,n); x=np.stack([noise(n),noise(n)],1); y=sweep(x,f0,f1,'low',1.2)-sweep(x,f0*.35,f1*.35,'low',1.2)
    y*=(t**2.2)[:,None]*.9
    if tone:
        f=hz(tone)*2**(t**1.5*1.0); s=sum(saw(f*d,n,i*.31) for i,d in enumerate((.993,1,1.007)))/3
        s=sweep(s,400,7000,curve=1.3)*t**1.6*.30*(.75+.25*np.sign(np.sin(2*np.pi*np.cumsum(4+14*t)/SR))); y+=s[:,None]
    y[-200:]*=np.linspace(1,0,200)[:,None]
    return y*g
def bass(m,n,cut=1.,drive=1.6):
    f=hz(m); y=saw(f*.997,n)+saw(f*1.003,n,.4)+.8*np.sin(2*np.pi*f*t_(n))
    e=env(n,.003,.10,.35,.012); t=t_(n)
    lo=filt(y,'low',260*cut,2); mid=filt(y,'low',min(9000,1500*cut),2)-lo
    return np.tanh((lo*.9+mid*(.25+.75*np.exp(-t*16)))*drive*.45)*e*.8
def pluck(m,n,bright=1.):
    f=hz(m); t=t_(n); y=saw(f*1.004,n)+saw(f*.996,n,.5)+.5*saw(f*2.001,n,.2)
    a=filt(y,'low',900*bright); b=filt(y,'low',5200*bright); k=np.exp(-t*22)
    return (a*(1-k)+b*k)*env(n,.002,.12,.05,.03)*.30
def stab(ms,n,bright=1.,dec=.22,sus=.25):
    L=np.zeros(n);R=np.zeros(n)
    for m in ms:
        for i,d in enumerate((-.17,-.10,-.04,0,.05,.11,.18)):
            s=saw(hz(m+d),n,rng.random()); q=i/6; L+=s*(1-q*.8); R+=s*(.2+q*.8)
    y=np.stack([L,R],1)/(len(ms)*4.2); y=filt(y,'high',180); t=t_(n)
    a=filt(y,'low',1600*bright); b=filt(y,'low',min(15000,8500*bright)); k=np.exp(-t*7)[:,None]
    return (a*(1-k)+b*k)*env(n,.003,dec,sus,.03)[:,None]
def lead(m,n,frm=None,vib=.0):
    t=t_(n); f=hz(m)*np.ones(n)
    if frm: f=hz(frm)+(hz(m)-hz(frm))*(1-np.exp(-t*45))
    f=f*(1+vib*.006*np.sin(2*np.pi*5.6*t)*np.minimum(1,t*4))
    y=saw(f*.996,n)+saw(f*1.004,n,.3)+.7*saw(f*.5,n,.6); y=np.tanh(filt(y,'low',4200)*.8)
    return y*env(n,.006,.5,.6,.03)*.30
def pad(ms,n,f0=500,f1=1400):
    y=stab(ms,n,1.2,9.,1.); y=sweep(y,f0,f1); return y*np.minimum(1,t_(n)/.25)[:,None]
def reverb(x,l=2.4,bright=6000,pre=.02):
    n=int(l*SR); t=t_(n); ir=np.stack([rng.standard_normal(n),rng.standard_normal(n)],1)*np.exp(-t*6.9/l)[:,None]
    ir=filt(filt(ir,'low',bright),'high',220); ir=np.concatenate([np.zeros((int(pre*SR),2)),ir]); ir/=np.sqrt((ir**2).sum(0))
    return np.stack([fftconvolve(x[:,c],ir[:,c])[:len(x)] for c in(0,1)],1)
def delay(x,frames,fb=.42,n=6):
    y=np.zeros_like(x); d=int(frames*F); g=1.; s=x
    for k in range(1,n):
        g*=fb if k>1 else .6; s=s[:,::-1]; y[d*k:]+=filt(s,'low',5200/k**.4)[:-d*k]*g
    return y
K,SN,CL,HH,OH,CR,BM=kick(),snare(),clap(),hat(),hat(True),crash(),boom()
# Am F C G (roots, chords voiced close, top line from the menu theme)
ROOT=[33,29,36,31]; CH=[[57,60,64,69],[57,60,65,69],[55,60,64,67],[55,59,62,67]]
class Song:
    def __init__(s): s.dr,s.bs,s.mu,s.fx,s.wet=Bus(),Bus(),Bus(),Bus(),Bus(); s.kicks=[]
    def k(s,f,g=1.): s.dr.add(f,K,.95*g); s.kicks.append(int(f*F))
    def s(s,f,g=1.): s.dr.add(f,SN,.62*g); s.dr.add(f,CL,.38*g,.1); s.wet.add(f,SN,.10*g)
    def hats(s,f0,f1,g=1.):
        i=0;f=f0
        while f<f1-1: 
            s.dr.add(f,OH if i%4==2 else HH,(.30 if i%4==2 else .24 if i%2==0 else .13)*g,.25 if i%2 else -.15); f+=6;i+=1
    def groove(s,f0,beats,chord0=0,per=4,fill=True,g=1.,riff=True,bright=1.):
        """driving beat: four on the floor, gallop bass, chord stabs, hook line"""
        s.hats(f0,f0+beats*24,g)
        for b in range(beats):
            f=f0+b*24; c=(chord0+b//per)%4
            s.k(f,g)
            if b%2==1: s.s(f,g)
            for q in range(4):
                if q==0: continue
                m=ROOT[c]+(12 if q==2 else 0); s.bs.add(f+q*6,bass(m,S16-60,1.1*bright),.95*g)
            s.bs.add(f,bass(ROOT[c],S16-60,.8),.55*g)
            if b%per==0: s.mu.add(f,stab([m+12 for m in CH[c]],int(BEAT*1.4),bright),.62*g)
            elif b%per in(1,2): s.mu.add(f+(12 if b%per==1 else 6),stab([m+12 for m in CH[c]],int(BEAT*.6),bright*.8),.42*g)
        if riff:
            line=[(0,81),(3,76),(6,81),(9,84),(12,83),(14,79),(16,81),(19,77),(22,76),(24,77),(28,81),(30,84)]
            for st,m in line:
                if st<beats*4:
                    c=(chord0+(st//4)//per)%4
                    y=lead(m,int(S16*2.6)); s.mu.add(f0+st*6,y,.42*g); s.wet.add(f0+st*6,y,.16*g)
        if fill:
            e=f0+beats*24
            for i,st in enumerate((18,12,6)): s.s(e-st,.5+.15*i)
    def arp(s,f0,f1,c0,per,g=1.,bright=1.):
        i=0;f=f0
        while f<f1-1:
            c=CH[(c0+int((f-f0)//per))%4]; m=c[(0,2,1,3,2,1,3,2)[i%8]]+(24 if i%8>4 else 12)
            y=pluck(m,int(S16*1.8),bright); s.mu.add(f,y,.36*g,.5*np.sin(i*.9)); s.wet.add(f,y,.22*g); f+=6;i+=1
    def hit(s,f,g=1.,cym=True):
        s.fx.add(f,BM,.9*g); s.wet.add(f,BM,.12*g)
        if cym: s.fx.add(f,CR,.55*g); s.wet.add(f,CR,.10*g)
    def roll(s,f0,f1,g=1.):
        f=f0; n=f1-f0
        while f<f1-.5:
            k=(f-f0)/n; s.dr.add(f,SN,(.16+.5*k*k)*g); f+=12 if k<.33 else 6 if k<.75 else 3
    def mix(s,mutes=()):
        duck=np.ones(N); d=np.exp(-t_(int(.30*SR))*11); 
        for a in s.kicks:
            k=min(len(d),N-a); duck[a:a+k]=np.minimum(duck[a:a+k],1-.72*d[:k]*np.minimum(1,np.arange(k)/60+.3))
        mu=s.mu.x+delay(s.mu.x,18)*.34; tonal=(s.bs.x*1.0+mu*.9)*duck[:,None]
        wet=reverb(s.wet.x)*1.0
        dry=np.tanh(s.dr.x*1.05)*.95+tonal
        for a,b,to in mutes:   # dead stops: everything but the tails and effects
            i,j=int(a*F),int(b*F); r=min(480,j-i); g=np.full(j-i,to); g[:r]=np.linspace(1,to,r); dry[i:j]*=g[:,None]
        return dry+wet*.8+s.fx.x*.8
def landscape():
    s=Song()
    # 0-192 the hook: pulse under the engine, everything drops away as time stops
    for b in range(0,3):
        for q in range(4): s.bs.add(b*24+q*6,bass(33,S16-60,.35+.22*b+.04*q),.8)
        s.k(b*24,.8); s.dr.add(b*24+12,HH,.2)
    s.hit(0,.75,False); s.fx.add(12,riser(58,300,7000,57,.7))
    s.hit(70,.9,False)
    s.mu.add(72,pad([45,57,60,64,71],int(108*F),300,2600),.55); s.wet.add(72,pad([69,76,83],int(100*F),600,3000),.25)
    for f in(84,96,120,132): s.fx.add(f,tom(28,.5),.55 if f%36 else .42)          # heartbeat
    s.fx.add(130,riser(60,400,12000,57,1.0))
    # 192 gameplay
    s.hit(192); s.groove(192,8,0)
    # 384 coins: the floor drops out, bells run
    s.arp(384,432,0,48,1.3,1.6); s.k(384,.9); s.k(408,.9); s.bs.add(384,bass(33,BEAT,1),.8); s.bs.add(408,bass(33,BEAT,1),.8); s.hats(384,432)
    # 432 the smash
    s.k(432); s.bs.add(432,bass(29,BEAT-900,1.4),.9); s.fx.add(434,riser(20,900,9000,None,.6))
    s.hit(454,1.15); s.mu.add(456,pad([53,60,65,69],int(60*F),2600,500),.40)
    for i in range(4): s.dr.add(504+i*6,tom(45-i*3,.3),.45+.08*i)
    # 528 ignition, 576 nitro
    s.fx.add(528,riser(48,250,13000,57,1.25)); s.roll(528,570,.9); s.k(528); s.k(540,.7); s.k(552); s.k(564,.7)
    s.hit(576,1.1); s.groove(576,4,0,per=2,bright=1.35,fill=False)
    # 672 the clock: half time, one chord and one hit per change of light
    prog=[([45,57,64,72,76],33),([41,57,60,69,77],29),([48,55,64,72,79],36),([43,55,62,71,74],31)]
    for i,(c,r) in enumerate(prog):
        f=672+72*i; s.hit(f,.62 if i else .85,True); s.mu.add(f,pad(c,int(76*F),700+300*i,2600+500*i),.62); s.bs.add(f,bass(r,int(BEAT*1.4),.7),.8); s.bs.add(f+48,bass(r+12,BEAT//2,.8),.6); s.k(f); s.s(f+36,.9) ; s.k(f+54,.7)
        s.dr.add(f+66,HH,.2)
    s.arp(672,960,0,72,.85,1.0)
    for st,m in [(0,76),(24,81),(48,84),(72,83),(96,81),(120,84),(144,86),(168,88),(192,91),(216,86),(240,83),(264,79)]:
        y=lead(m,int(26*F),vib=1); s.mu.add(672+st,y,.34); s.wet.add(672+st,y,.22)
    s.fx.add(912,riser(48,400,10000,57,.9)); s.roll(924,957,.8)
    # 960 faster, closer
    s.hit(960); s.groove(960,8,2,per=2,fill=False,bright=1.2); s.fx.add(960,riser(288,200,14000,45,1.25)); s.roll(1056,1152,.55)
    for i in range(4):
        f=1152+24*i; s.k(f); s.k(f+12,.8); s.hit(f,.45,False); s.mu.add(f,stab([m+12 for m in CH[3]],int(BEAT*.8),1.4),.6); s.s(f+12,.8)
        for q in range(4): s.bs.add(f+q*6,bass(31+(12 if q%2 else 0),S16-60,1.5),.9); s.dr.add(f+q*6,tom(38+2*i+q,.25),.30)
    # 1250 the crash: silence, ringing ears
    s.hit(1250,1.2,True); n=int(110*F); t=t_(n)
    s.fx.add(1256,(np.sin(2*np.pi*3150*t)*.035+np.sin(2*np.pi*3167*t)*.025)*np.minimum(1,t*3)*np.exp(-t*1.5),1.)
    s.mu.add(1262,pad([45,52,57],int(120*F),160,420),.55)
    for f in(1286,1296,1322,1332,1358,1368): s.fx.add(f,tom(28,.5),.5)
    # 1392 retry is pressed
    s.fx.add(1392,riser(24,500,12000,69,1.1)); s.roll(1398,1416,.8)
    # 1416 again; 1536 the card
    s.hit(1416,1.1); s.groove(1416,5,0,per=2,fill=True,bright=1.3)
    s.hit(1536,1.1); s.groove(1536,8,0,per=2,fill=False,bright=1.0,g=.80)
    for i,st in enumerate((18,12,6)): s.s(1728-st,.6+.15*i)
    s.hit(1728,1.15); s.mu.add(1728,stab([45,57,64,69,76,81],int(80*F),1.3,1.0,.0),1.1); s.wet.add(1728,stab([57,64,69,76],int(40*F),1.3,.8,.0),.7); s.bs.add(1728,bass(33,int(60*F),.7),.8)
    return s.mix([(70,192,0.9),(1250,1258,0.)])
def upright():
    s=Song()
    for b in range(0,2):
        for q in range(4): s.bs.add(b*24+q*6,bass(33,S16-60,.4+.3*b+.04*q),.8)
        s.k(b*24,.8); s.dr.add(b*24+12,HH,.2)
    s.hit(0,.75,False); s.fx.add(4,riser(52,300,7000,57,.7)); s.hit(57,.9,False)
    s.mu.add(58,pad([45,57,60,64,71],int(80*F),300,2600),.55); s.wet.add(58,pad([69,76,83],int(76*F),600,3000),.25)
    for f in(70,81,104,115): s.fx.add(f,tom(28,.5),.5)
    s.fx.add(96,riser(46,400,12000,57,1.0))
    s.hit(144); s.groove(144,4,0,per=2,fill=False)
    s.arp(240,288,2,48,1.3,1.6); s.k(240,.9); s.k(264,.9); s.bs.add(240,bass(36,BEAT,1),.8); s.bs.add(264,bass(36,BEAT,1),.8); s.hats(240,288)
    s.k(288); s.bs.add(288,bass(31,BEAT-900,1.4),.9); s.fx.add(290,riser(18,900,9000,None,.6)); s.hit(309,1.15); s.mu.add(311,pad([55,59,62,67],int(44*F),2600,500),.40)
    for i in range(4): s.dr.add(336+i*6,tom(45-i*3,.3),.45+.08*i)
    s.hit(360,1.1); s.groove(360,3,0,per=2,bright=1.35,fill=True)
    for i,(c,r) in enumerate([([41,57,60,69,77],29),([48,55,64,72,79],36),([43,55,62,71,74],31)]):
        f=432+48*i; s.hit(f,.65); s.mu.add(f,pad(c,int(52*F),900+300*i,3200+500*i),.62); s.bs.add(f,bass(r,int(BEAT*1.2),.7),.8); s.k(f); s.s(f+24,.9); s.k(f+36,.7); s.dr.add(f+42,HH,.2)
    s.arp(432,576,1,48,.85,1.0)
    for st,m in [(0,81),(24,84),(48,86),(72,88),(96,91),(120,88)]:
        y=lead(m,int(26*F),vib=1); s.mu.add(432+st,y,.34); s.wet.add(432+st,y,.22)
    s.fx.add(528,riser(48,400,12000,57,1.0)); s.roll(528,574,.8)
    s.hit(578,1.2); n=int(80*F); t=t_(n); s.fx.add(584,(np.sin(2*np.pi*3150*t)*.035+np.sin(2*np.pi*3167*t)*.025)*np.minimum(1,t*3)*np.exp(-t*1.8))
    s.mu.add(588,pad([45,52,57],int(74*F),160,420),.55)
    for f in(604,614,636,646): s.fx.add(f,tom(28,.5),.5)
    s.fx.add(656,riser(16,500,12000,69,1.1)); s.roll(658,672,.8)
    s.hit(672,1.1); s.groove(672,2,0,per=2,fill=True,bright=1.3)
    s.hit(720,1.1); s.groove(720,4,0,per=2,fill=False,g=.8)
    for i,st in enumerate((18,12,6)): s.s(816-st,.6+.15*i)
    s.hit(816,1.15); s.mu.add(816,stab([45,57,64,69,76,81],int(80*F),1.3,1.0,.0),1.1); s.wet.add(816,stab([57,64,69,76],int(40*F),1.3,.8,.0),.7); s.bs.add(816,bass(33,int(60*F),.7),.8)
    return s.mix([(56,144,0.9),(578,586,0.)])
if __name__=='__main__':
    y={'landscape':landscape,'upright':upright}[sys.argv[2] if len(sys.argv)>2 else 'landscape']()
    y=filt(y,'high',28); p=np.abs(y).max(); print('peak',p); wavfile.write(sys.argv[1],SR,(y/p*.9).astype(np.float32))
