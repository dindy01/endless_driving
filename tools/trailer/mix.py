"""mix.py plan out.wav : score + the game's engine and effects, ducked, limited to -1.2 dB true peak around -14 LUFS"""
import sys,numpy as np,subprocess as sp,re
from scipy.io import wavfile
from scipy.signal import resample_poly
from scipy.ndimage import maximum_filter1d,uniform_filter1d
from plan import PLANS,S
from score import SR,F,filt,sweep,noise,t_
name,out=sys.argv[1:3]; P=PLANS[name]; n=P['frames']*F
m=wavfile.read(f'{S}/snd/score_{name}.wav')[1][:n].astype(float)
fx=np.zeros((n,2)); G=dict(hook=1.,dodge=.62,grab=.7,smash=1.,ignite=1.15,nitro=.7,clock=.5,storm=.7,wheel=.95,face=.9,gap=.7,cut1=.9,cut2=.9,cut3=.9,cut4=.9,crash=1.35,again=.62,card=.32)
SLOW=dict(hook=(72,168),smash=(28,72),v_hook=(60,124),v_smash=(28,66),crash=(28,108),v_crash=(18,54))
for s,at,ln in P['shots']:
    b=s.replace('v_','')
    if b=='over': continue
    sr,x=wavfile.read(f'{S}/snd/{s}.wav'); x=resample_poly(x/32768.,3,2,axis=0)[:ln*F]
    if s in SLOW:   # time slows: the world sounds as if under water, then snaps back
        a,c=[int(q*F) for q in SLOW[s]]; c=min(c,len(x)); L=filt(x,'low',420,4)*1.1; k=np.zeros(len(x)); r=int(6*F); k[a:c]=1; k=uniform_filter1d(k,r)[:,None]; x=x*(1-k)+L*k
    e=np.ones(len(x)); q=200; e[:q]=np.linspace(0,1,q); e[-q:]=np.linspace(1,0,q)
    if b=='card': e*=np.linspace(1,0,len(x))**1.2
    fx[at*F:at*F+len(x)]+=x*e[:,None]*G[b]
def whoosh(l,f0,f1,pan0,pan1):
    k=int(l*F); t=np.linspace(0,1,k); y=sweep(filt(noise(k),'high',250),f0,f1)*np.sin(np.pi*t**.8)**2; p=np.linspace(pan0,pan1,k); return np.stack([y*np.cos((p+1)*np.pi/4),y*np.sin((p+1)*np.pi/4)],1)*1.6
def put(f,y,g):
    i=int(f*F); y=y[-i:] if i<0 else y; i=max(0,i); k=min(len(y),n-i); fx[i:i+k]+=y[:k]*g
for it in P['items']:
    if it['kind'] in('word','miss'): put(it['at']-5,whoosh(16,700,6500,-.8,.2),.55); put(it['at']+it['len']-10,whoosh(12,900,7000,0,.9),.35)
    if it['kind']=='card':
        put(it['at']-5,whoosh(18,700,6500,-.8,.3),.6)
        k=int(.25*SR);t=t_(k); put(it['at']+50,(np.sin(2*np.pi*880*t)+.5*np.sin(2*np.pi*1320*t))[:,None]*np.exp(-t*22)[:,None]*np.ones(2),.18)
    if it['kind']=='tap': k=int(.12*SR);t=t_(k); put(it['at'],((np.sin(2*np.pi*880*t)+.5*np.sin(2*np.pi*1760*t))*np.exp(-t*50)+filt(noise(k),'band',[1500,6000])*np.exp(-t*180))[:,None]*np.ones(2),.6)
# tone: less sub, more body and presence so that it survives a phone speaker; width from a side signal that cancels in mono
lo=filt(m,'low',110); hi=filt(m,'high',900); m=m-lo*.55+hi*.45+filt(m,"band",[260,5000])*.55; low2=filt(m,'band',[45,110]); m=m+.30*np.tanh(filt(low2,'band',[45,110])*3)**2*np.sign(low2)
mid=filt(m.mean(1),'high',320); side=np.zeros_like(mid); d1,d2=int(.0113*SR),int(.0197*SR); side[d1:]+=mid[:-d1]*.60; side[d2:]-=mid[:-d2]*.48
m=m+np.stack([side,-side],1)
x=m*1.0+fx*.68
def lufs(y,p=S+'/loudness.wav'):
    wavfile.write(p,SR,y.astype(np.float32)); r=sp.run(['ffmpeg','-hide_banner','-i',p,'-af','loudnorm=print_format=summary','-f','null','-'],capture_output=True,text=True).stderr
    return float(re.search(r'Input Integrated:\s+(\S+)',r)[1]),float(re.search(r'Input True Peak:\s+(\S+)',r)[1])
def limit(y,c=10**(-1.6/20)):
    pk=np.abs(resample_poly(y,4,1,axis=0)).max(1).reshape(-1,4).max(1); need=np.minimum(1,c/np.maximum(pk,1e-6)); w=int(.004*SR)|1
    g=-maximum_filter1d(-need,2*w+1); g=uniform_filter1d(g,w)
    r=np.empty_like(g); a=np.exp(-1/(.09*SR)); v=1.
    for i in range(len(g)): v=g[i] if g[i]<v else g[i]+(v-g[i])*a; r[i]=v
    return y*r[:,None]
gain=1.
for _ in range(6):
    y=limit(x*gain); l,p=lufs(y); gain*=10**((-14-l)/20)
y=limit(x*gain); e=int(.35*SR); y[-e:]*=np.linspace(1,0,e)[:,None]
print(name,'LUFS %.1f  true peak %.1f'%lufs(y)); wavfile.write(out,SR,y.astype(np.float32))
