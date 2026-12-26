"""The cut: which shot runs when, what is written over it, where the picture is hit."""
import json,os
S=os.environ['TRAILER_WORK']   # holds shots/, hud/, snd/, titles/
LX,LY=1425,468   # middle of the Retry button on the 1920x1080 game-over screen (FilmHudTest prints it)
NOTE=['For Android. In-engine footage; some camera angles are not playable.']
def seq(l):
    r=[];f=0
    for n,k in l: r.append((n,f,k)); f+=k
    return r,f
L,LF=seq([('hook',192),('dodge',192),('grab',48),('smash',96),('ignite',48),('nitro',96),('clock',288),('storm',48),('wheel',48),('face',48),('gap',48),('cut1',24),('cut2',24),('cut3',36),('crash',108),('over',72),('again',120),('card',264)])
PLANS={'landscape':dict(w=1920,h=1080,frames=LF,shots=L,note=NOTE,noteY=1012,noteS=31,over=(1392,),
  items=[dict(kind='miss',at=80,len=84,x=110,y=880,size=135),
   dict(kind='word',at=192,len=44,text='DODGE.',x=100,y=330,size=210),
   dict(kind='word',at=384,len=46,text='GRAB.',x=100,y=330,size=210),
   dict(kind='word',at=456,len=66,text='SMASH.',x=100,y=980,size=210),
   dict(kind='word',at=552,len=46,text='BOOST.',x=100,y=330,size=210),
   dict(kind='word',at=744,len=126,text='THE ROAD\nNEVER ENDS.',x=100,y=330,size=150),
   dict(kind='word',at=1008,len=46,text='FASTER.',x=100,y=330,size=210),
   dict(kind='word',at=1056,len=46,text='CLOSER.',x=100,y=330,size=210),
   dict(kind='tap',at=1392,x=LX+150,y=LY+6,r=54),
   dict(kind='word',at=1422,len=84,text='ONE MORE RUN.',x=960,y=375,size=170,al='center'),
   dict(kind='card',at=1536,x=110,y=470,size=190,icon=[110,130,170],btn=[114,800,560,132])],
  punch={192:1,384:.6,432:.5,576:1,960:1,1008:.6,1056:.6,1104:.6,1152:.8,1176:.8,1200:.8,1251:1.2,1416:1,1536:.6},
  jolt={454:.8,1251:1.5},flash={454:.42,576:.18,1416:.40})}
V,VF=seq([('v_hook',144),('v_dodge',96),('v_grab',48),('v_smash',72),('v_nitro',72),('v_clock',138),('v_crash',54),('v_over',48),('v_again',48),('v_card',180)])
PLANS['upright']=dict(w=1080,h=1920,frames=VF,shots=V,note=['For Android, played in landscape.','In-engine footage; some camera','angles are not playable.'],noteY=1470,noteS=34,over=(656,),
  items=[dict(kind='miss',at=76,len=62,x=540,y=440,size=150,al='center'),
   dict(kind='word',at=144,len=52,text='DODGE.',x=540,y=640,size=230,al='center'),
   dict(kind='word',at=240,len=46,text='GRAB.',x=540,y=640,size=230,al='center'),
   dict(kind='word',at=310,len=46,text='SMASH.',x=540,y=1480,size=230,al='center'),
   dict(kind='word',at=362,len=46,text='BOOST.',x=540,y=640,size=230,al='center'),
   dict(kind='word',at=440,len=126,text='THE ROAD\nNEVER ENDS.',x=540,y=560,size=150,al='center'),
   dict(kind='tap',at=656,x=720,y=1229,r=52),
   dict(kind='word',at=674,len=44,text='ONE MORE\nRUN.',x=540,y=600,size=180,al='center'),
   dict(kind='card',at=720,x=540,y=575,size=196,al="center",icon=[430,160,220],btn=[190,900,700,160])],
  punch={144:1,240:.6,288:.5,360:1,578:1.2,672:1,720:.6},
  jolt={309:.8,578:1.5},flash={309:.42,360:.15,672:.38})
if __name__=='__main__':
    for k,p in PLANS.items(): json.dump(p,open(f'{S}/{k}.json','w'))
