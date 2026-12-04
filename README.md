# JW-LibriX TV

App per **Android TV / Google TV** (pensata per la Chromecast con Google TV HD) che mostra il sito **jw.org** a schermo intero, con il telecomando.

## Com'è fatta
- **Schermo intero vero**: nessuna barra né menu in vista; in cima solo una sottile **barra blu di caricamento** che avanza da sinistra a destra mentre la pagina carica.
- **Sito bloccato su jw.org**: i collegamenti verso altri siti non si aprono.
- **D-pad = mouse**: una freccia sullo schermo si muove con le frecce del telecomando (più veloce se tieni premuto), il tasto centrale clicca, ai bordi scorre la pagina. La freccia **si nasconde da sola** dopo circa 3 secondi di quiete e ricompare appena muovi il D-pad.
- **Indietro** torna alle pagine precedenti fino alla home del sito e lì si ferma.
- **Menu nascosto**: tasto **Menu** del telecomando (o **Indietro** tenuto premuto): Home, Ricarica, Freccia accesa/spenta, Esci. Con la freccia spenta il D-pad naviga tra i link della pagina.
- Leggera: nessuna libreria grafica pesante, codice e risorse ridotti (R8), nessun file salvato.

## Prossime fasi
1. ✅ Base (questa versione)
2. Lettore video nativo (ExoPlayer) al posto di quello pesante del sito, con la risoluzione più alta disponibile e cambio al volo
3. Elenchi dei video nativi e veloci (servizio pubblico `b.jw-cdn.org/apis/mediator`)
4. Rifinitura

## Installazione sulla TV
Scarica `JW-LibriX-TV-x.y.z.apk` dalle Releases (repository privato) o dal NAS e installalo, per esempio con l'app **Downloader** o con `adb install -r`. Alla prima installazione la TV chiede di consentire le «app sconosciute» all'app usata.

## Compilare
Con GitHub Actions (`.github/workflows/build.yml`): a ogni modifica, oppure a mano da **Actions → Build APK → Run workflow** (con **Pubblica** l'APK va nelle Releases). Firma con la stessa chiave dell'altra app (secret `ISESU_KEYSTORE_B64` e `ISESU_KEYSTORE_PASSWORD`).

## Licenza
GNU GPL v3 (file `LICENSE`).
