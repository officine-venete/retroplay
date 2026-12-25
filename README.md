# RetroPlay

Lettore musicale leggero in stile hi-fi anni '80/'90: tasti fisici con spie LED, display verdi e 7 stili di visualizzatore.

Tre interfacce a scelta, sotto la playlist: **Alluminio** (spazzolato), **Grigio** (piatta e scura, stile Windows 95) e **Chiaro** (metallo chiarissimo).

**Prova subito la versione web:** https://officine-venete.github.io/retroplay/

**Scarica Android e Windows:** dalla sezione [Releases](https://github.com/officine-venete/retroplay/releases).

Tre versioni, stessa grafica:

| Versione | Dove | Come si ottiene |
|---|---|---|
| **Android** | cartella principale | APK compilato automaticamente da GitHub Actions |
| **Web** | `web/index.html` | una sola pagina, si apre nel browser |
| **Windows** | `windows/` | `RetroPlay.exe` da circa 3 MB, costruito dalla versione web con Neutralino |

## Funzioni
- Play, pausa, stop, precedente/successivo, avanzamento, volume
- Playlist: aggiungi singoli file o **cartelle intere con le sottocartelle** (ordinati per nome)
- **Web radio**: dal tasto RADIO scopri stazioni da tutto il mondo del catalogo gratuito [radio-browser.info](https://www.radio-browser.info): generi a tasti (jazz, lounge, classica, anni '80…), filtro per paese, ordine per voti, ascolti o qualità audio, preferite con la ☆; oppure cerchi per nome o incolli un link .m3u/.pls; equalizzatore e spettro funzionano anche sulla radio (sul web solo con le stazioni che lo consentono)
- Equalizzatore con ON, RESET e preset BASSI, VOCE, ALTI
- Visualizzatore a 7 stili: LED, Neon, Specchio, Onda, Montagne, Particelle, Spento (tocca per cambiare)
- Shuffle e ripeti (no / tutta la playlist / un brano)
- Android: riproduzione in background, comandi in notifica, schermata di blocco e cuffie; playlist salvata
- Formati: MP3, M4A/AAC, FLAC, OGG, Opus, WAV

## Android
Richiede Android 8.0 o successivo.

- **Da GitHub:** scarica l'APK dalla sezione **Releases**. In più, a ogni modifica il workflow `.github/workflows/build-apk.yml` compila l'APK. Lo trovi in *Actions › ultima esecuzione › Artifacts › RetroPlay-apk*.
- **Da Android Studio:** apri la cartella, attendi la sincronizzazione di Gradle e fai *Build › Build APK(s)*.

L'APK è firmato con la chiave di debug: va bene per installarlo sul proprio telefono. Per il Play Store serve una chiave di firma propria.

Il visualizzatore chiede il permesso "microfono": Android lo richiede per leggere l'audio in uscita, l'app non registra nulla.

## Web
Apri `web/index.html` nel browser, oppure pubblicalo su un qualsiasi hosting statico (anche GitHub Pages).

## Windows
```
npm i -g @neutralinojs/neu
cd windows && ./build.sh
```
Il risultato è `windows/out/RetroPlay.exe` (Windows 10/11, usa WebView2 già presente nel sistema).

## Sostieni il progetto
Se RetroPlay ti piace puoi offrirmi un caffè: [paypal.me/ManuelScapin](https://www.paypal.com/paypalme/ManuelScapin)

## Licenza
RetroPlay è software libero sotto **licenza MIT** (vedi `LICENSE`): puoi usarlo, modificarlo e ridistribuirlo liberamente, anche per scopi commerciali, mantenendo l'avviso di copyright.

Componenti di terze parti:
- Font **Rubik** – SIL Open Font License 1.1 (`licenses/OFL-Rubik.txt`)
- **Neutralinojs** (solo versione Windows) – licenza MIT
- Le texture metalliche (`alu.jpg` e `metal.jpg`, in `web/` e in `app/src/main/res/drawable-xhdpi/`) sono usate con licenza d'uso e **non** sono coperte dalla licenza MIT: chi riusa il progetto deve sostituirle o procurarsi una licenza propria.
