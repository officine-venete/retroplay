# RetroPlay

Lettore musicale leggero in stile hi-fi anni '80/'90, in tre versioni:

- **Android**: app nativa (questa cartella principale)
- **Web**: `web/index.html`, un'unica pagina che funziona nel browser
- **Windows**: `windows/`, eseguibile da circa 3 MB costruito dalla versione web con Neutralino (`windows/build.sh`)

---

## Android

Lettore MP3 leggero in stile lettori desktop anni '90. Nessuna libreria pesante: solo `androidx.core` e `androidx.media`.

## Funzioni
- Play, pausa, stop, precedente/successivo, barra di avanzamento, volume
- Playlist salvata tra un avvio e l'altro: tocco = riproduci, tocco lungo = seleziona, poi ▲ ▼ − REM per spostare o togliere
- Equalizzatore del telefono (di solito 5 bande) con ON, RESET e tre preset: BASSI, VOCE, ALTI
- Analizzatore di spettro (tocca il display dell'orologio-spettro per attivarlo: Android chiede il permesso audio, l'app non registra nulla)
- Shuffle e ripeti (spento / tutta la playlist / un brano)
- Musica in background con controlli nella notifica, nella schermata di blocco e dalle cuffie; pausa automatica quando stacchi le cuffie
- "Apri con RetroPlay" dai file audio del telefono

Richiede Android 8.0 o successivo.

## Come ottenere l'APK

**Opzione A – Android Studio**
1. Apri la cartella `RetroPlay` con Android Studio (File › Open).
2. Attendi la sincronizzazione di Gradle (scarica tutto da solo la prima volta).
3. Build › Build APK(s), oppure collega il telefono e premi ▶ Run.

**Opzione B – GitHub, senza installare niente**
1. A ogni caricamento su GitHub il workflow in `.github/workflows/build-apk.yml` compila l'APK da solo.
2. Scaricalo da Actions › ultima esecuzione › Artifacts › `RetroPlay-apk`.

L'APK è firmato con la chiave di debug: va bene per installarlo sul tuo telefono (consenti "installa app sconosciute"). Per il Play Store serve una chiave di firma tua.

## Struttura
- `PlayerService.kt` – riproduzione, playlist, equalizzatore, notifica
- `MainActivity.kt` – schermata e controlli
- `SpectrumView.kt` – barre dello spettro
- `Track.kt` – dati del brano e salvataggio playlist
