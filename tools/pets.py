# A CatDog állatok rajza egy helyen: minden állat minden hangulattal (SVG az appnak, PNG a widgetnek/értesítésnek, ikon).
# Futtatás: python3 tools/pets.py   (kell hozzá: pip install playwright)
import os
R=os.path.join(os.path.dirname(os.path.abspath(__file__)),"..","app","src","main")
INK="#231A14"
def ln(d,w=3.2,c=INK): return f'<path d="{d}" fill="none" stroke="{c}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round"/>'
def eye(x,y,m,side):
    if m=="happy": return ln(f"M{x-8} {y+3}q8-11 16 0",4)
    if m=="tired": return ln(f"M{x-8} {y}q8 8 16 0",4)
    if m=="love":  return f'<path d="M{x} {y+10}c-7-5-11-9-11-14a5.6 5.6 0 0 1 11-2 5.6 5.6 0 0 1 11 2c0 5-4 9-11 14z" fill="#E2483D"/>'
    dy=-3 if m=="hungry" else 2 if m=="sad" else 0
    e=f'<ellipse cx="{x}" cy="{y}" rx="7.5" ry="9" fill="{INK}"/><circle cx="{x+(0 if m=="hungry" else 2.6)}" cy="{y-3.4+dy*.6}" r="2.9" fill="#fff"/>'
    if m=="sad":
        e+=ln(f"M{x-9} {y-14+(5 if side<0 else 0)}L{x+9} {y-14+(0 if side<0 else 5)}",3.4)
        if side>0: e+=f'<path d="M{x+4} {y+12}c4 6 5 8 5 10a5 5 0 0 1-10 0c0-2 1-4 5-10z" fill="#7DB7E8"/>'
    return e
Z='<g fill="none" stroke="#5F6B64" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"><path d="M160 34h16l-16 18h16"/><path d="M180 8h10l-10 12h10" stroke-width="4"/></g>'
def tongue(y): return f'<path d="M91 {y}h18v13c0 6-4 10-9 10s-9-4-9-10z" fill="#EF8585"/>'+ln(f"M100 {y+2}v11",2,"#D66C6C")
def mouth(kind,m):
    if kind=="dog":
        base=ln("M80 143c6 8 15 8 20 2 5 6 14 6 20-2",3.6)
        if m=="sad": return ln("M86 152c8-7 20-7 28 0",3.6)
        if m=="tired": return ln("M88 147c6 4 18 4 24 0",3.6)
        if m=="hungry": return '<path d="M82 143q18 8 36 0c0 17-8 25-18 25s-18-8-18-25z" fill="#3A1714"/><path d="M89 160c3-6 19-6 22 0-2 5-6 8-11 8s-9-3-11-8z" fill="#EF8585"/>'
        return tongue(147)+base
    st=ln("M100 135v5M87 142c3 6 10 6 13 0 3 6 10 6 13 0")
    if m=="sad": return ln("M100 135v5M89 149c6-6 16-6 22 0")
    if m=="tired": return ln("M100 135v5M92 143q8 4 16 0")
    if m=="hungry": return ln("M100 135v4")+'<path d="M87 141q13 5 26 0c0 12-5 18-13 18s-13-6-13-18z" fill="#3A1714"/><path d="M92 154c2-4 14-4 16 0-2 4-5 5-8 5s-6-1-8-5z" fill="#EF8585"/>'
    return st
DOG='''<path d="M44 210c0-40 20-62 56-62s56 22 56 62z" fill="#3B322D"/><path d="M74 210c0-28 8-46 26-46s26 18 26 46z" fill="#DDA061"/>
<path d="M52 92C40 58 41 28 50 17c3-4 8-4 11 0 15 16 27 38 31 60z" fill="#3B322D"/><path d="M148 92c12-34 11-64 2-75-3-4-8-4-11 0-15 16-27 38-31 60z" fill="#3B322D"/>
<path d="M56 80c-6-22-5-40 0-49 9 11 17 26 21 42z" fill="#DDA061"/><path d="M144 80c6-22 5-40 0-49-9 11-17 26-21 42z" fill="#DDA061"/>
<path d="M100 60c34 0 54 20 54 50 0 14-4 24-11 33-10 15-25 27-43 27s-33-12-43-27c-7-9-11-19-11-33 0-30 20-50 54-50z" fill="#E6AD6E"/>
<path d="M100 60c33 0 51 18 54 45-9-9-20-14-31-13-9 1-15 7-23 7s-14-6-23-7c-11-1-22 4-31 13 3-27 21-45 54-45z" fill="#3B322D"/>
<ellipse cx="78" cy="95" rx="8" ry="5" fill="#E6AD6E" transform="rotate(-12 78 95)"/><ellipse cx="122" cy="95" rx="8" ry="5" fill="#E6AD6E" transform="rotate(12 122 95)"/>
<path d="M100 104c12 0 17 9 20 20 3 10 1 21-6 28-4 4-8 6-14 6s-10-2-14-6c-7-7-9-18-6-28 3-11 8-20 20-20z" fill="#4A3F38"/>'''
DOG2='<path d="M88 124c0-6 5-9 12-9s12 3 12 9c0 7-7 12-12 12s-12-5-12-12z" fill="#1B1410"/><ellipse cx="96" cy="120" rx="4" ry="2" fill="#fff" opacity=".35"/>'
CAT='''<path d="M46 210c0-40 20-60 54-60s54 20 54 60z" fill="#E98B3E"/><path d="M76 210c0-26 8-42 24-42s24 16 24 42z" fill="#FFF3E6"/>
<path d="M44 104C36 74 38 46 45 35c3-4 7-5 11-2 14 9 26 21 33 35z" fill="#E98B3E"/><path d="M156 104c8-30 6-58-1-69-3-4-7-5-11-2-14 9-26 21-33 35z" fill="#E98B3E"/>
<path d="M51 82c-3-14-2-26 1-33 9 7 17 15 22 24z" fill="#F7B7A3"/><path d="M149 82c3-14 2-26-1-33-9 7-17 15-22 24z" fill="#F7B7A3"/>
<path d="M100 62c38 0 62 22 62 54 0 33-27 53-62 53s-62-20-62-53c0-32 24-54 62-54z" fill="#F29C4F"/>
<path d="M96 62h8l-1 25c0 4-6 4-6 0zM78 66l8-2 3 18c1 4-4 5-6 2zM122 66l-8-2-3 18c-1 4 4 5 6 2z" fill="#D4732A"/>
<path d="M39 108l17 3c4 1 4 6 0 6l-18-1zM41 128l15-1c4 0 5 5 1 6l-13 4zM161 108l-17 3c-4 1-4 6 0 6l18-1zM159 128l-15-1c-4 0-5 5-1 6l13 4z" fill="#D4732A"/>
<path d="M100 126c6-6 26-5 28 11 1 16-14 27-28 27s-29-11-28-27c2-16 22-17 28-11z" fill="#FFF3E6"/>'''
BUN='''<path d="M50 210c0-38 18-58 50-58s50 20 50 58z" fill="#D9D3CB"/><path d="M78 210c0-24 7-40 22-40s22 16 22 40z" fill="#fff"/>
<path d="M66 88C54 60 52 26 60 10c4-7 13-7 17 0 9 18 13 46 13 72z" fill="#D9D3CB"/><path d="M134 88c12-28 14-62 6-78-4-7-13-7-17 0-9 18-13 46-13 72z" fill="#D9D3CB"/>
<path d="M70 78c-7-20-8-44-3-56 8 14 11 34 11 53z" fill="#F4B9B0"/><path d="M130 78c7-20 8-44 3-56-8 14-11 34-11 53z" fill="#F4B9B0"/>
<path d="M100 70c34 0 54 20 54 48 0 31-24 51-54 51s-54-20-54-51c0-28 20-48 54-48z" fill="#EDE8E1"/>
<path d="M100 130c6-5 23-4 25 9 1 14-12 24-25 24s-26-10-25-24c2-13 19-14 25-9z" fill="#fff"/>'''
NOSE='<path d="M93 128c0-3 3-4 7-4s7 1 7 4-4 7.5-7 7.5-7-4.5-7-7.5z" fill="#E8776F"/>'
MOODS=["","happy","love","tired","hungry","sad"]
def pet(k,m):
    x1,x2,y={"dog":(74,126,113),"cat":(73,127,114),"bunny":(74,126,115)}[k]
    b={"dog":DOG,"cat":CAT,"bunny":BUN}[k]
    b+=mouth("dog",m)+DOG2 if k=="dog" else NOSE+mouth(k,m)
    return b+eye(x1,y,m,-1)+eye(x2,y,m,1)+(Z if m=="tired" else "")
# --- simogatás: 4 képkocka (kutya: farokcsóválás, cica: dorombolás, nyuszi: fülmozgatás), felszálló szívekkel
HEART="M0 9c-8-5.500-13-10-13-16a6.600 6.600 0 0 1 13-2.500 6.600 6.600 0 0 1 13 2.500c0 6-5 10.500-13 16z"
def hearts(i):
    o=""
    for n,(x,y,s,c) in enumerate([(22,70,.95,"#E2483D"),(180,58,1.15,"#E2483D"),(100,50,.7,"#EF7F78")]):
        t=((i+n*1.4)%4)/4;o+=f'<path transform="translate({x+(6 if i%2 else -6)*.6:.1f} {y-t*38:.1f}) scale({s*(.75+.35*t):.2f})" d="{HEART}" fill="{c}" opacity="{1-.65*t:.2f}"/>'
    return o
def frame(k,i):
    rot=lambda a,x,y,b:f'<g transform="rotate({a} {x} {y})">{b}</g>'
    x1,x2,y={"dog":(74,126,113),"cat":(73,127,114),"bunny":(74,126,115)}[k]
    face=(mouth("dog","")+DOG2 if k=="dog" else NOSE+mouth(k,""))+eye(x1,y,"happy" if k!="cat" else "tired",-1)+eye(x2,y,"happy" if k!="cat" else "tired",1)
    b={"dog":DOG,"cat":CAT,"bunny":BUN}[k];ps=["<"+q for q in b.replace("\n","").split("<") if q]
    body,head="".join(ps[:2]),ps[2:]
    if k=="dog":
        a=[-34,-8,14,-8][i];tail=rot(a,140,192,ln("M140 192c26-2 40-20 38-52",21,"#3B322D")+ln("M176 158c2-6 2.500-11 2-18",12,"#DDA061"))
        return tail+body+rot([-2,0,2,0][i],100,170,"".join(head)+face)+hearts(i)
    if k=="cat":
        tail=rot([-5,0,5,0][i],142,194,ln("M142 194c30 0 44-18 38-40-3-12-17-12-18-1",15,"#E98B3E"))
        w=2.6 if i%2 else 0;pr="".join(ln(f"M{x} {yy+w}q4-6 8 0t8 0",3,"#B4541B") for x,yy in ((4,150),(180,112)))
        return tail+body+rot([-2.5,-1,2.5,1][i],100,170,"".join(head)+face)+pr+hearts(i)
    L,Rr=[-14,-4,3,-4][i],[-3,4,14,4][i]
    ears=rot(L,75,88,head[0])+rot(Rr,125,88,head[1])+rot(L,75,88,head[2])+rot(Rr,125,88,head[3])
    return body+ears+"".join(head[4:])+face+hearts(i)
svg=lambda b,vb="0 0 200 200":f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}">{b}</svg>'
if __name__=="__main__":
    from playwright.sync_api import sync_playwright
    for f in ("dog","cat","bunny"):
        for x in (f"{R}/assets/web/pets/{f}.png",):
            if os.path.exists(x): os.remove(x)
    with sync_playwright() as p:
        b=p.chromium.launch();g=b.new_page()
        def png(s,w,h,out,bg=""):
            g.set_viewport_size({"width":w,"height":h});g.set_content(f'<body style="margin:0;{bg}"><div style="width:{w}px;height:{h}px;overflow:hidden">{s.replace("<svg ",f"""<svg width={w} height={h} style="display:block" """,1)}</div>')
            os.makedirs(os.path.dirname(out),exist_ok=True);g.screenshot(path=out,omit_background=True)
        for k in ("dog","cat","bunny"):
            for m in MOODS:
                n=k+("_"+m if m else "");s=svg(pet(k,m))
                open(f"{R}/assets/web/pets/{n}.svg","w").write(s);png(s,360,360,f"{R}/res/drawable-nodpi/pet_{n}.png")
        for k in ("dog","cat","bunny"):
            for i in range(4): png(svg(frame(k,i)),300,300,f"{R}/res/drawable-nodpi/anim_{k}{i}.png")
        # ikon: kutya és cica egymás mellett (adaptív előtér 108dp, a középső 66dp biztosan látszik)
        duo='<g transform="translate(-4 66) scale(.98)">'+pet("dog","")+'</g><g transform="translate(112 72) scale(.98)">'+pet("cat","")+'</g>'
        circ='<clipPath id="c"><path d="M-20 0H350V262H-20z"/></clipPath>'
        fgs=svg(circ+'<g transform="translate(41 71) scale(.88)"><g clip-path="url(#c)">'+duo+'</g></g>',"0 0 360 360")
        for d,s in dict(mdpi=1,hdpi=1.5,xhdpi=2,xxhdpi=3,xxxhdpi=4).items():
            png(fgs,int(108*s),int(108*s),f"{R}/res/mipmap-{d}/ic_launcher_fg.png")
        b.close()
