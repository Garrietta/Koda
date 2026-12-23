"""Three logo concepts for Rondo, each as icon, one-colour glyph and adaptive icon.
Everything is drawn on Android's 108-unit adaptive canvas; the centre 72 is the
part a launcher shows and the centre 66 circle is never cut."""
import cmath, math, pathlib, sys
OUT=pathlib.Path(sys.argv[1] if len(sys.argv)>1 else '.')
n=lambda v:f"{v:.2f}".rstrip('0').rstrip('.')
C=54
def poly(f,steps=96):
    """A smooth closed curve through f(t), t in 0..1, as cubic Beziers (tangents taken numerically)."""
    P=[f(i/steps) for i in range(steps)]; h=1e-4
    T=[(f(i/steps+h)-f(i/steps-h))/(2*h)/steps/3 for i in range(steps)]
    d=f"M{n(P[0].real)},{n(P[0].imag)}"
    for i in range(steps):
        a,b=P[i]+T[i],P[(i+1)%steps]-T[(i+1)%steps]; e=P[(i+1)%steps]
        d+=f"C{n(a.real)},{n(a.imag)} {n(b.real)},{n(b.imag)} {n(e.real)},{n(e.imag)}"
    return d+"z"
def circle(x,y,r): return f"M{n(x-r)},{n(y)}a{n(r)},{n(r)} 0 1 1 {n(2*r)},0a{n(r)},{n(r)} 0 1 1 {n(-2*r)},0z"
def pill(x,y,w,h):
    r=min(w,h)/2
    return f"M{n(x+r)},{n(y)}h{n(w-2*r)}a{n(r)},{n(r)} 0 0 1 {n(r)},{n(r)}v{n(h-2*r)}a{n(r)},{n(r)} 0 0 1 {n(-r)},{n(r)}h{n(-(w-2*r))}a{n(r)},{n(r)} 0 0 1 {n(-r)},{n(-r)}v{n(-(h-2*r))}a{n(r)},{n(r)} 0 0 1 {n(r)},{n(-r)}z"
# 1. Return: one line that leaves the ring twice and comes back to it.
A,B=15.1,14.8
ret=poly(lambda t: complex(C,C)+(A*cmath.exp(2j*math.pi*t)+B*cmath.exp(6j*math.pi*t))*cmath.exp(-1j*math.pi/4),64)
# 2. Note: a lower-case r whose ear is the song.
stem=pill(33.5,31,13,47)
arm="M40,58C40,45 48,38.5 58,38.5"
ball=circle(66,42,11.5)
# 3. Form: A B A C A. The theme stands three times; the two episodes are different.
form=[pill(27.5,35.5,9,37),pill(49.5,35.5,9,37),pill(71.5,35.5,9,37)]
eps=[circle(43,44.5,4.6),circle(65,63.5,4.6)]
CONCEPTS={
 'return':dict(title='Return',bg='#201238',ink='#FFB59B',hot='#FF6B4A',parts=[('s',ret,'ink',5.6)]),
 'note':dict(title='Note',bg='#FF6B4A',ink='#2B0A1C',hot='#FFF1E6',parts=[('f',stem,'ink',0),('s',arm,'ink',12),('f',ball,'hot',0)]),
 'form':dict(title='Form',bg='#0E3B36',ink='#C8F2DC',hot='#FFC24B',parts=[('f',p,'ink',0) for p in form]+[('f',e,'hot',0) for e in eps]),
}
def part(p,col):
    k,d,_,w=p
    return f'<path d="{d}" fill="{col}"/>' if k=='f' else f'<path d="{d}" fill="none" stroke="{col}" stroke-width="{n(w)}" stroke-linecap="round" stroke-linejoin="round"/>'
def group(c,mono=None): return ''.join(part(p,mono or c[p[2]]) for p in c['parts'])
def svg(vb,body,title): return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}" role="img" aria-label="{title}"><title>{title}</title>{body}</svg>\n'
SQ="M54,0C95,0 108,13 108,54S95,108 54,108S0,95 0,54S13,0 54,0Z"
def vector(c,mono):
    out=['<?xml version="1.0" encoding="utf-8"?>','<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">']
    for k,d,role,w in c['parts']:
        col='#FFFFFF' if mono else c[role]
        out.append(f'    <path android:pathData="{d}" android:fillColor="{col}" />' if k=='f' else f'    <path android:pathData="{d}" android:strokeColor="{col}" android:strokeWidth="{n(w)}" android:strokeLineCap="round" android:strokeLineJoin="round" />')
    return '\n'.join(out+['</vector>',''])
if __name__=='__main__':
    for key,c in CONCEPTS.items():
        d=OUT/key; d.mkdir(parents=True,exist_ok=True); t=f"Rondo, {c['title']}"
        big=f'<g transform="translate(54 54) scale(1.32) translate(-54 -54)">{group(c)}</g>'
        (d/'icon.svg').write_text(svg('0 0 108 108',f'<path d="{SQ}" fill="{c["bg"]}"/>{big}',t))
        (d/'glyph.svg').write_text(svg('18 18 72 72',group(c,'currentColor'),t+' glyph'))
        guide='<circle cx="54" cy="54" r="33" fill="none" stroke="#fff" stroke-opacity=".7" stroke-width=".6" stroke-dasharray="2 2"/><rect x="18" y="18" width="72" height="72" rx="20" fill="none" stroke="#fff" stroke-opacity=".45" stroke-width=".6"/>'
        (d/'adaptive_safe_zone.svg').write_text(svg('0 0 108 108',f'<rect width="108" height="108" fill="{c["bg"]}"/>{group(c)}{guide}',t+' adaptive layers with safe zone'))
        (d/'ic_foreground.xml').write_text(vector(c,False)); (d/'ic_monochrome.xml').write_text(vector(c,True))
