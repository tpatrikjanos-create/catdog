# CatDog

Közös app pároknak és családoknak: chat képekkel, megrezgetés, feladatok és közös naptár, bevásárlólista, swipe-os menüválasztás és havi költés bankkivonatból. Kezdőképernyő-widgettel.

## Telepítés
A legfrissebb APK a **Releases** alatt van (`CatDog.apk`). Telefonon nyisd meg, és engedélyezd az ismeretlen forrásból való telepítést.

## Első beállítás
1. **Firebase Realtime Database**: hozz létre egyet a Firebase konzolban, a címét add meg az appban („Új háztartás”).
2. **Szabályok**: az appban Beállítások → Firebase-szabályok másolása → Realtime Database → Rules → Publish.
3. **Meghívó**: Beállítások → Meghívó küldése. A másik a „Csatlakozom” gombbal és a kóddal lép be.
4. **Értesítések** (egyszer, egy telefonon):
   - Firebase konzol → Projekt beállítások → *Android app hozzáadása*, csomagnév: `com.catdog.catdog` → töltsd le a `google-services.json`-t, és másold be a tartalmát az appba.
   - Google Cloud konzol → IAM → Szolgáltatásfiókok → új fiók *Firebase Cloud Messaging API Admin* szereppel → Kulcsok → JSON kulcs. A tartalmát másold be az appba.
   - Ezek a háztartás adatbázisában tárolódnak, nem ebben a repóban.
5. **Bankkivonat**: Beállítások → Claude API-kulcs. A PDF-et a Claude Haiku olvassa.

## Felépítés
- `app/src/main/assets/web/` – a felület (egy HTML-fájl, receptek, kedvencek képei)
- `app/src/main/java/com/tpj/catdog/` – natív réteg: WebView, widget, push (FCM), rezgés, emlékeztetők
- Minden `main`-re küldött változásból a GitHub Actions APK-t épít.
