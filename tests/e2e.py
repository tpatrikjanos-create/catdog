# Két "telefon" (Patrik és Dorina) végigpróbálja az appot. Hiba esetén nem készül APK.
# Helyben: pip install playwright && playwright install chromium && python3 tests/e2e.py [képmappa]
import asyncio, datetime as dt, json, os, subprocess, sys, time, urllib.request
from playwright.async_api import async_playwright
HERE = os.path.dirname(os.path.abspath(__file__)); WEB = os.path.join(HERE, "..", "app", "src", "main", "assets", "web")
DBP, WP = 8791, 8792; DB = f"http://127.0.0.1:{DBP}"; SHOTS = sys.argv[1] if len(sys.argv) > 1 else ""
fails = []
def ok(c, name):
    print(("OK    " if c else "HIBA  ") + name)
    if not c: fails.append(name)
def put(path, v): urllib.request.urlopen(urllib.request.Request(f"{DB}/h/{path}.json?auth=x", data=json.dumps(v).encode(), method="PUT")).read()
def get(path): return json.loads(urllib.request.urlopen(f"{DB}/h/{path}.json?auth=x").read())
D = lambda n=0: (dt.date.today() + dt.timedelta(days=n)).isoformat()
now = int(time.time() * 1000); M = 60000
NATIVE = """window.__push=[];window.CatDog={token:()=>'TOK_'+'%s',push:(t,d)=>window.__push.push(JSON.parse(d)),syncState:s=>{window.__sync=JSON.parse(s)},refreshWidget:()=>{},vibrate:()=>{},setBuzzPattern:()=>{},previewBuzz:()=>{},schedule:(...a)=>{(window.__sched=window.__sched||[]).push(a)},cancel:()=>{},
diag:()=>JSON.stringify({firebase:true,token:'TOK_%s',notifOn:true,lastPush:'OK',lastRecv:''}),version:()=>'teszt',retryFirebase:()=>{},setWidgetStyle:()=>{},isNight:()=>false,setDark:()=>{},micReady:()=>true,setMorning:(...a)=>{window.__morn=a},checkUpdate:()=>setTimeout(()=>window.__upd&&cdUpdate(window.__upd),50),installUpdate:u=>{window.__inst=u}};"""
async def phone(b, uid, user, theme="light"):
    ctx = await b.new_context(viewport={"width": 390, "height": 844}, device_scale_factor=2, has_touch=True, permissions=["microphone"])
    pg = await ctx.new_page(); errs = []
    pg.on("pageerror", lambda e: errs.append(str(e)))
    await pg.route("https://securetoken.googleapis.com/**", lambda r: r.fulfill(status=200, content_type="application/json", body='{"id_token":"I","refresh_token":"R","expires_in":"3600"}'))
    await pg.route("**/cdn.mindmegette.hu/**", lambda r: r.abort())
    await pg.add_init_script(NATIVE % (uid, uid) + f"if(!localStorage.getItem('cd.auth')){{localStorage.setItem('cd.auth',JSON.stringify({{uid:'{uid}',rt:'R',id:'I',exp:Date.now()+3e6,user:'{user}'}}));localStorage.setItem('cd.cfg2',JSON.stringify({{db:'{DB}',sp:'main',me:'{uid}'}}));localStorage.setItem('cd.theme','\"{theme}\"');localStorage.setItem('cd.clog','99')}}")
    await pg.goto(f"http://127.0.0.1:{WP}/index.html"); await pg.wait_for_timeout(1200)
    return pg, errs
async def shot(pg, n):
    if SHOTS: await pg.wait_for_timeout(350); await pg.screenshot(path=f"{SHOTS}/{n}.png")
async def tab(pg, t): await pg.click(f"nav.nav >> text={t}"); await pg.wait_for_timeout(250)
async def closes(pg): await pg.evaluate("sheetClose&&sheetClose()"); await pg.wait_for_timeout(350)
txt = lambda pg: pg.inner_text("body")
async def press(pg, sel, ms=600):
    b = await pg.locator(sel).last.bounding_box(); await pg.mouse.move(b["x"] + b["width"] / 2, b["y"] + b["height"] / 2); await pg.mouse.down(); await pg.wait_for_timeout(ms); await pg.mouse.up(); await pg.wait_for_timeout(400)
async def main():
    put("main", {"members": {"u1": {"name": "Patrik", "pet": "dog", "joined": 1, "user": "patrik"}, "u2": {"name": "Dorina", "pet": "cat", "joined": 2, "user": "dorina"}},
      "chat": {"a1": {"type": "msg", "from": "u2", "t": now - 95 * M, "text": "Hazafelé beugrasz a piacra?"}, "a2": {"type": "msg", "from": "u1", "t": now - 93 * M, "text": "Igen, 6 körül ott leszek"}, "a3": {"type": "buzz", "from": "u2", "t": now - 80 * M}, "a4": {"type": "event", "from": "u2", "t": now - 60 * M, "event": "e1", "text": "Mozi"}},
      "events": {"e1": {"title": "Mozi a Cornerben", "date": D(0), "time": "23:58", "who": "all", "by": "u2", "remind": 0}, "e2": {"title": "Anyáéknál ebéd", "date": D(2), "time": "12:00", "who": "all", "by": "u1"}},
      "tasks": {"t1": {"title": "Porszívózás", "to": "all", "by": "u1", "due": D(0), "status": "open", "repeat": "weekly"}, "t3": {"title": "Autó műszaki", "to": "u1", "by": "u1", "due": D(4), "status": "open"}},
      "list": {"l1": {"name": "Tej", "by": "u2", "at": 1, "note": "2 literes, laktózmentes"}, "l2": {"name": "Kenyér", "by": "u1", "at": 2}, "l3": {"name": "Paradicsom", "by": "u2", "at": 3, "note": "fürtös, 1 kg"}},
      "buys": {"alma": {"n": "Alma", "c": 9, "t": now - 5 * 864 * 10**5}, "zabpehely": {"n": "Zabpehely", "c": 4, "t": now - 8 * 864 * 10**5}},
      "topics": {"old": {"title": "Nappali színe", "by": "u2", "created": now - 20 * 864 * 10**5, "until": now - 19 * 864 * 10**5, "votes": {"u1": 1, "u2": 1}}},
      "swipes": {"u2": {"s1": 1}}, "settings": {"budget": 320000},
      "spend": {D()[:7]: {"s1": {"amount": 48210, "merchant": "Spar", "date": D()[:7] + "-01", "cat": "élelmiszer"}, "s2": {"amount": 27900, "merchant": "MVM", "date": D()[:7] + "-01", "cat": "rezsi"}, "s3": {"amount": 12400, "merchant": "Bisztró", "date": D()[:7] + "-01", "cat": "étterem"}}}})
    async with async_playwright() as p:
        b = await p.chromium.launch(args=["--use-fake-ui-for-media-stream", "--use-fake-device-for-media-stream", "--autoplay-policy=no-user-gesture-required"])
        a, ea = await phone(b, "u1", "patrik"); d, ed = await phone(b, "u2", "dorina")
        try:
            t = await txt(a); ok("Dorina" in t and "Várjuk" not in t and "Hívd meg" not in t, "a chat fejléce a társat mutatja")
            # üzenet oda-vissza
            for pg, m in ((a, "Szia Dorina!"), (d, "Szia Patrik!")):
                await pg.fill("input[aria-label=Üzenet]", m); await pg.keyboard.press("Enter"); await pg.wait_for_timeout(700)
            ok("Szia Patrik!" in await txt(a) and "Szia Dorina!" in await txt(d), "üzenet mindkét irányban")
            ok(any(x["type"] == "msg" and x["body"] == "Szia Dorina!" for x in await a.evaluate("__push")), "üzenetről értesítés megy")
            # nem villog: a régi buborék ugyanaz az elem marad
            await a.evaluate("window.__b=document.querySelector('.bub')")
            await d.fill("input[aria-label=Üzenet]", "Még egy"); await d.keyboard.press("Enter"); await a.wait_for_timeout(800)
            ok(await a.evaluate("document.querySelector('.bub')===window.__b"), "új üzenetnél a régiek nem rajzolódnak újra")
            # reakció és válasz
            await press(a, "text=Még egy"); await shot(a, "reakcio"); await a.click("[aria-label='Reakció ❤️']"); await a.wait_for_timeout(700)
            ok(await d.locator(".rx").count() == 1, "reakció átmegy")
            await press(d, "text=Szia Dorina!"); await d.click("text=Válaszolok rá"); await d.wait_for_timeout(500); await d.fill("input[aria-label=Üzenet]", "Erre válaszolok"); await d.keyboard.press("Enter"); await a.wait_for_timeout(800)
            ok("Patrik: Szia Dorina!" in await a.inner_text(".msgs"), "válasz idézettel átmegy")
            # gyors egymás utáni írások (szülő+gyerek útvonal) nem akadnak el
            await a.evaluate("()=>{const i='q1';write({['tasks/'+i]:{title:'Gyors',to:'u1',by:'u1',status:'open',due:fmt(new Date())}});write({['tasks/'+i+'/status']:'done'});write({['tasks/'+i+'/note']:'x'})}"); await a.wait_for_timeout(900)
            g = get("main/tasks/q1"); ok(g and g["status"] == "done" and g["note"] == "x" and not await a.evaluate("Object.keys(pending).length"), "gyors módosítások összevonva mentődnek")
            # hangüzenet
            bb = await a.locator(".compose .rb.p").bounding_box(); await a.mouse.move(bb["x"] + 20, bb["y"] + 20); await a.mouse.down(); await a.wait_for_timeout(1700); await shot(a, "felvetel"); await a.mouse.up(); await a.wait_for_timeout(1500)
            ok(await d.locator(".vo").count() == 1, "hangüzenet átmegy")
            await d.click(".vo button"); await d.wait_for_timeout(700); ok(await d.evaluate("AU.currentTime>0||AU.ended||auId===null"), "hangüzenet lejátszható")
            # kép + emlékek
            await a.evaluate("()=>{const c=document.createElement('canvas');c.width=300;c.height=220;const x=c.getContext('2d');x.fillStyle='#7FB49B';x.fillRect(0,0,300,220);x.fillStyle='#F08A3C';x.beginPath();x.arc(150,110,60,0,7);x.fill();const u=c.toDataURL('image/jpeg'),i=uid();IMG.set(i,u);write({['img/'+i]:u});sendMsg('chat',{img:i},null)}"); await d.wait_for_timeout(1200)
            ok(await d.evaluate("[...document.querySelectorAll('.bub.media img')].some(i=>i.naturalWidth===300)"), "fotó átmegy és betölt")
            await d.click("[aria-label=Kettőnk]"); await d.wait_for_timeout(400); await d.click("text=Emlékek"); await d.wait_for_timeout(900)
            ok(await d.locator(".alb img").count() == 1, "a fotó az Emlékek között van"); await d.click("[aria-label=Vissza]")
            # hangulat
            await d.click("[aria-label=Kettőnk]"); await d.wait_for_timeout(400); await shot(d, "kettonk"); await d.click(".pk >> text=Éhes"); await a.wait_for_timeout(900)
            ok("Éhes" in await a.inner_text(".hd") and "cat_hungry" in await a.locator(".hd img").first.get_attribute("src"), "hangulat látszik a másiknál")
            # téma, szavazás
            await a.click("[aria-label=Továbbiak]"); await a.wait_for_timeout(350); await a.click(".sheet >> text=Új téma"); await a.wait_for_timeout(400)
            await a.fill(".sheet input >> nth=0", "Szilveszter a Balatonon?"); await a.click("text=Téma indítása"); await a.wait_for_timeout(900); await shot(a, "tema"); await a.click("[aria-label=Vissza]"); await a.wait_for_timeout(300)
            await a.click(".seg >> text=Témák"); await a.wait_for_timeout(300); t = await txt(a)
            ok("Dorinára vár" in t and "Nappali színe" in t, "régi, lejárt téma is látszik, és tudni, kire vár"); await shot(a, "temak_a")
            ok("1" in await d.inner_text(".seg"), "új téma jelzése a másiknál"); await d.click(".seg >> text=Témák"); await d.wait_for_timeout(300); ok("Te jössz" in await txt(d), "a másiknál: te jössz"); await shot(d, "temak")
            await d.click(".tl >> text=Szilveszter"); await d.wait_for_timeout(500); await d.fill(".page input[aria-label=Üzenet]", "Nézek apartmant"); await d.keyboard.press("Enter"); await d.click("text=Benne vagyok"); await a.wait_for_timeout(1200)
            t = await a.inner_text(".tl"); ok(t.count("Megbeszélve") == 2 and "Dorina: Nézek apartmant" in t and await a.locator(".tl .un").count() == 1, "téma: üzenet, döntés, olvasatlan jelzés"); await shot(d, "tema_lap")
            await a.click(".tl >> text=Szilveszter"); await a.wait_for_timeout(1300); await a.click("[aria-label=Vissza]"); await a.wait_for_timeout(400); ok(await a.locator(".tl .un").count() == 0, "megnyitás után olvasott")
            await a.click(".tl >> text=Nappali"); await a.wait_for_timeout(300); await a.click("[aria-label='Téma törlése']"); await a.wait_for_timeout(350); await a.click(".sheet >> text=Törlöm"); await d.wait_for_timeout(900); ok("old" not in get("main/topics"), "téma törlése")
            await d.click("[aria-label=Vissza]"); ok(await a.evaluate("cdBack()") is True, "vissza gomb a beszélgetéshez visz"); await d.click(".seg >> text=Beszélgetés"); await a.wait_for_timeout(400)
            await shot(a, "chat")
            # közös nap
            await a.evaluate("write({'days/n1':{title:'Évfordulónk',date:'2020-'+fmt(addDays(new Date(),3)).slice(5),yearly:true,by:'u1'}})"); await a.wait_for_timeout(300)
            ok(await a.evaluate("nextDays()[0].left") == 3, "visszaszámlálás")
            # naptár + új feladat kérése
            await tab(a, "Naptár"); await a.click("[aria-label='Új feladat vagy esemény']"); await a.wait_for_timeout(400); await a.fill(".sheet input >> nth=0", "Csekket befizetni"); await shot(a, "uj_feladat"); await a.click("text=Megkérem rá"); await a.wait_for_timeout(700)
            t = await txt(a); ok("Csekket befizetni" in t and "Évfordulónk" in t and "Porszívózás" in t, "naptárban feladat és közös nap"); await shot(a, "naptar")
            await tab(d, "Naptár"); await tab(d, "Chat"); await d.wait_for_timeout(300); await d.click("text=Elvállalom"); await a.wait_for_timeout(700)
            ok([x for x in get("main/tasks").values() if x["title"] == "Csekket befizetni"][0]["status"] == "accepted", "feladat elvállalása")
            m0 = await a.inner_text(".hd h1"); [await a.click("[aria-label='Következő hét']") for _ in range(5)]; ok(m0 != await a.inner_text(".hd h1"), "lapozásnál vált a hónap neve")
            # teendők: fül, gyors felvétel, ismétlődés, szűrő
            await a.click(".seg >> text=Teendők"); await a.wait_for_timeout(300); t = await txt(a); ok("Autó műszaki" in t and "Porszívózás" in t, "teendők listája"); await shot(a, "teendok")
            await a.fill("[aria-label='Új teendő']", "Szemetet kivinni"); await a.click(".qs button >> nth=2"); await a.wait_for_timeout(400); await a.click(".sheet >> text=Hetente"); await a.wait_for_timeout(500); await a.click(".qs >> text=Részletek"); await a.wait_for_timeout(500)
            on = await a.evaluate("[...document.querySelectorAll('.wd button')].map(b=>b.className)"); ok(on.count("on") == 1, "hét napjai választhatók")
            for i in (1, 4):
                if on[i] != "on": await a.click(f".wd button >> nth={i}")
            cur = on.index("on")
            if cur not in (1, 4): await a.click(f".wd button >> nth={cur}")
            await shot(a, "ismetlodes"); await a.click(".sheet button:text-is('Felveszem')"); await a.wait_for_timeout(700)
            tk = lambda n: [x for x in get("main/tasks").values() if x["title"] == n][0]
            x = tk("Szemetet kivinni"); ok(x["repeat"] == "days:2,5" and dt.date.fromisoformat(x["due"]).isoweekday() in (2, 5) and x["due"] >= D(0), "kedd és péntek: " + x["due"])
            await a.click("[aria-label='Szemetet kivinni kész']"); await a.wait_for_timeout(900); y = tk("Szemetet kivinni"); ok(y["due"] > x["due"] and dt.date.fromisoformat(y["due"]).isoweekday() in (2, 5) and y["status"] == "open", "kipipálva a következő alkalomra lép")
            await a.click("text=Kész ("); await a.wait_for_timeout(300); await a.click(".li.off >> [aria-label=Visszanyitom] >> nth=0"); await a.wait_for_timeout(900); ok(tk("Szemetet kivinni")["due"] == x["due"], "visszavonva visszaáll a nap")
            r = await a.evaluate("[stepRep('monthly','2027-01-31',31),stepRep('monthly','2027-02-28',31),stepRep('yearly','2028-02-29',29),stepRep('weekdays','2027-01-01'),stepRep('2weekly','2026-12-30'),stepRep('daily','2026-12-31')]")
            ok(r == ["2027-02-28", "2027-03-31", "2029-02-28", "2027-01-04", "2027-01-13", "2027-01-01"], "ismétlődési szabályok " + str(r))
            await a.click(".fl >> text=Dorina"); await a.wait_for_timeout(300); ok("Porszívózás" not in await a.inner_text(".main") and "Csekket befizetni" in await a.inner_text(".main"), "szűrés személyre"); await a.click(".fl >> text=Mind"); await a.click(".seg >> text=Naptár")
            # reggeli kártya: naponta egy, mindkét telefonon ugyanaz, onnan is pipálható
            await a.evaluate("write({'settings/morning':{on:false,t:'07:30'}})"); await a.wait_for_timeout(700); await a.evaluate("write({['chat/day_'+fmt(new Date())]:null})"); await a.wait_for_timeout(700)
            await a.evaluate("(()=>{T.settings.morning={on:true,t:'07:30'};const D0=Date,at=h=>{window.Date=class extends D0{getHours(){return h}};addDayCard();window.Date=D0};at(6);window.__early=Object.keys(T.chat).some(k=>k.startsWith('day_'));at(8);at(9)})()"); await a.wait_for_timeout(900)
            dc = [k for k in get("main/chat") if k.startswith("day_")]; ok(not await a.evaluate("__early") and dc == ["day_" + D(0)] and any(x["title"] == "Porszívózás" for x in get("main/chat")[dc[0]]["items"]), "a kártya csak a beállított idő után jön létre, egyszer")
            await a.evaluate("write({['chat/day_'+fmt(new Date())]:{type:'day',d:fmt(new Date()),t:Date.now(),items:[{k:'task',id:'t1',title:'Porszívózás',to:'all'},{k:'ev',id:'nincs',title:'Törölt program',time:'10:00',who:'all'},{k:'meal',id:'',title:'Lecsó'}]}})"); await a.wait_for_timeout(500)
            for q in (a, d): await tab(q, "Chat")
            await d.wait_for_timeout(500); c = await d.inner_text(".dc"); ok("Porszívózás" in c and "Lecsó" in c and "Törölt program" not in c, "reggeli kártya a másiknál is"); await shot(a, "reggeli")
            await d.click(".dc [aria-label='Porszívózás kész']"); await a.wait_for_timeout(900); ok(await a.locator(".dc .r.off >> text=Porszívózás").count() == 1, "a kártyán kipipálva a másiknál is kész"); await shot(a, "reggeli_kesz")
            ok(await a.evaluate("Object.keys(T.chat).filter(k=>k.startsWith('day_')).length") == 1, "naponta egy kártya")
            # lista: javaslat, vásárlás kérdés, visszavonás
            await tab(a, "Lista"); await tab(d, "Lista"); qs = await a.inner_text(".qs"); ok(qs.strip().startswith("Alma"), "a javaslat a saját vásárlásokból jön"); await shot(a, "lista")
            await a.click("[aria-label='Kenyér megvan']"); await a.wait_for_timeout(800); ok("Éppen bevásárolsz?" in await txt(a), "kipipálásnál rákérdez"); await shot(a, "vasarlas_kerdes")
            await a.click(".sheet button:text-is('Igen')"); await d.wait_for_timeout(900)
            ok("Patrik éppen vásárol" in await txt(d) and any(x["type"] == "shop" for x in await a.evaluate("__push")), "a másik látja és értesítést kap")
            await d.fill("[aria-label='Új tétel']", "Vaj, Sajt"); await d.keyboard.press("Enter"); await a.wait_for_timeout(1700)
            t = await txt(a); ok("Vaj" in t and "Sajt" in t and any(x.get("urgent") for x in await d.evaluate("__push")), "vásárlás közbeni kérés azonnal megérkezik"); await shot(d, "vasarlas_masik")
            await a.click("[aria-label='Tej megvan']"); await a.wait_for_timeout(600); ok("Éppen bevásárolsz?" not in await txt(a), "egy vásárlás alatt nem kérdez újra")
            await a.click(".toast >> text=Vissza"); await a.wait_for_timeout(600); ok("Tej" in await a.inner_text(".main"), "visszavonás")
            # menü -> egyezés -> naptár -> hozzávalók
            await tab(a, "Menü"); await shot(a, "menu"); await a.click("[aria-label=Kérem]"); await a.wait_for_timeout(900); ok("Mindketten kéritek" in await txt(a), "közös étel"); await shot(a, "egyezes")
            await a.click("text=Beteszem a naptárba"); await a.wait_for_timeout(500); await a.click(".sheet .li >> nth=1"); await a.wait_for_timeout(800); ok("Mi kell hozzá?" in await txt(a), "felajánlja a hozzávalókat"); await shot(a, "hozzavalok")
            await a.click("text=tétel a listára"); await a.wait_for_timeout(600); ok(any(x["name"] == "Marhahús" for x in get("main/list").values()) and get("main/menu")[D(1)]["name"] == "Gulyásleves", "hozzávalók a listán, vacsora a naptárban")
            # költés, ismétlődő, keret
            await tab(a, "Költés"); await a.evaluate("write({'rspend/r1':{merchant:'Telekom',amount:12990,day:1,cat:'rezsi',from:fmt(new Date()).slice(0,7)}})"); await a.wait_for_timeout(1200)
            its = get("main/spend/" + D()[:7]); ok("r_r1" in its and its["r_r1"]["amount"] == 12990, "ismétlődő kiadás magától bekerül"); await shot(a, "koltes")
            await a.evaluate("write({['spend/'+fmt(new Date()).slice(0,7)+'/r_r1']:null})"); await a.wait_for_timeout(900); ok("r_r1" not in get("main/spend/" + D()[:7]), "törölt ismétlődő tétel nem jön vissza")
            await a.click("[aria-label='Új tétel']"); await a.wait_for_timeout(350); await a.fill(".sheet input >> nth=0", "180000"); await a.click(".sheet button:text-is('Mentés')"); await a.wait_for_timeout(700)
            ok(any(x["type"] == "spend" for x in await a.evaluate("__push")), "80%-nál mindketten értesülnek")
            # beállítások, frissítés, kulcs
            await a.evaluate("window.__upd={build:99,url:'https://github.com/tpatrikjanos-create/CatDog/x'};checkUpdate(true)"); await a.wait_for_timeout(300); await tab(a, "Chat"); ok("Új CatDog-verzió jött" in await txt(a), "frissítés jelzése"); await a.click("text=Frissítem"); ok(await a.evaluate("!!window.__inst"), "frissítés indul"); await a.evaluate("cdUpdate(null)")
            await a.click("[aria-label=Beállítások]"); await a.wait_for_timeout(400); ok("Minden rendben" in await txt(a), "értesítések állapota"); await shot(a, "beallitasok"); await a.click("[aria-label=Vissza]")
            await a.evaluate("write({'cfg/sa':'{\"private_key\":\"x\"}'})"); await d.wait_for_timeout(900); ok("private_key" in (await d.evaluate("__sync.sa")), "az új kulcs a másik telefonra is eljut")
            # újratöltés után minden megvan, minden fül megnyílik
            await d.reload(); await d.wait_for_timeout(1300)
            for x in ["Naptár", "Lista", "Menü", "Költés", "Chat"]: await tab(d, x)
            ok("Erre válaszolok" in await txt(d), "újraindítás után is megvan minden")
            if SHOTS:
                await d.evaluate("localStorage.setItem('cd.theme','\"dark\"');applyTheme()")
                for x, n in [("Chat", "sotet_chat"), ("Naptár", "sotet_naptar"), ("Lista", "sotet_lista"), ("Költés", "sotet_koltes")]: await tab(d, x); await shot(d, n)
                await d.click("[aria-label=Beállítások]"); await shot(d, "sotet_beall"); await d.click("[aria-label=Vissza]")
            # changelog: frissítés után egyszer felugrik, utána nem
            await a.evaluate("localStorage.setItem('cd.clog','1')"); await a.reload(); await a.wait_for_timeout(2300); ok("Frissült a CatDog" in await txt(a) and "Új kinézet és 12" not in await txt(a), "frissítés után látszik, mi változott"); await shot(a, "changelog")
            await a.reload(); await a.wait_for_timeout(2300); ok("Frissült a CatDog" not in await txt(a), "másodszor nem ugrik fel")
        except Exception as e:
            fails.append("megszakadt: " + str(e)[:600]); print("HIBA  megszakadt:", str(e)[:600])
            for pg, n in ((a, "hiba_a"), (d, "hiba_d")):
                if SHOTS: await pg.screenshot(path=f"{SHOTS}/{n}.png")
        ok(not ea and not ed, "nincs programhiba " + str(ea + ed)[:400])
        # belépőképernyő
        c = await b.new_context(viewport={"width": 390, "height": 844}, device_scale_factor=2); g = await c.new_page(); await g.goto(f"http://127.0.0.1:{WP}/index.html"); await g.wait_for_timeout(400); ok("Belépés" in await txt(g), "belépőképernyő"); await shot(g, "belepes")
        await b.close()
ps = [subprocess.Popen([sys.executable, os.path.join(HERE, "fakedb.py"), str(DBP)]), subprocess.Popen([sys.executable, "-m", "http.server", str(WP), "--bind", "127.0.0.1", "-d", WEB], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)]
time.sleep(1.2)
try: asyncio.run(main())
finally: [x.kill() for x in ps]
print("\n" + (f"{len(fails)} HIBA: " + "; ".join(fails) if fails else "Minden rendben."))
sys.exit(1 if fails else 0)
