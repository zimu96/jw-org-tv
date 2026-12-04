# JW.ORG TV

App per **Android TV / Google TV** (pensata per la Chromecast con Google TV HD) che mostra il sito **jw.org** a schermo intero, con il telecomando, e rende **veloci i video**.

## Perché
Sulla Chromecast HD il sito jw.org è lentissimo per i video: gli elenchi e il lettore sono JavaScript pesante e passano anche uno o due minuti. L'app tiene il sito per tutto il resto (pubblicazioni, audio, articoli) e prende i video dal **servizio pubblico** `b.jw-cdn.org/apis/mediator`, che risponde in meno di un secondo.

## Com'è fatta
- **Schermo intero vero**: nessuna barra né menu in vista; in cima solo una sottile **barra blu di caricamento** che avanza da sinistra a destra mentre la pagina carica.
- **Sito bloccato su jw.org**: i collegamenti verso altri siti non si aprono.
- **D-pad = mouse**: una freccia sullo schermo si muove con le frecce del telecomando (più veloce se tieni premuto), il centro clicca, ai bordi scorre la pagina. La freccia **si nasconde da sola** dopo circa 3 secondi di quiete e ricompare appena muovi il D-pad. Nei video non compare mai.
- **Indietro** torna alle pagine precedenti (usando le pagine già scaricate, quindi subito); dalla home chiede «Uscire dall'app?» (Sì/No).
- **Menu nascosto**: tasto **Menu** del telecomando (o **Indietro** tenuto premuto): Home, Video (elenco veloce), Ricarica, Freccia accesa/spenta, Esci.
- **Elenchi dei video nativi e veloci**: la pagina dei video del sito e le sue categorie si aprono in un elenco fatto dall'app (categorie, miniature, durata). Si naviga con il D-pad.
- **Lettore video nativo** (ExoPlayer) al posto di quello del sito: un solo clic sul video e parte a tutto schermo.
  - **Risoluzione**: parte con la più alta che il sito offre per quel video (720p, o 1080p se c'è); il pulsante **Risoluzione** la cambia al volo mantenendo il punto del video.
  - **D-pad**: a barra nascosta, centro = play/pausa, sinistra/destra = ∓10 secondi (30 e 60 tenendo premuto), su/giù = mostra la barra. Con la barra visibile i pulsanti (−10 s, Play/Pausa, +10 s, Risoluzione, Sottotitoli) si scorrono con sinistra/destra e si premono con il centro; giù la nasconde. Indietro chiude il video.
  - Barra di avanzamento **blu**, sottotitoli (se il video li ha), tasti multimediali del telecomando.
- **Leggera**: nessun framework grafico pesante, codice e risorse ridotti (R8), buffer video corto, cache su disco di soli 20 MB, nessun video salvato.

## Limiti (per ora)
Solo italiano. Nessun download dei video. L'audio e le pubblicazioni restano sul sito. La pagina «Cosa c'è di nuovo» è una pagina del sito (non un elenco di video): per i video recenti c'è «Video (elenco veloce)» → «Ultimi video».

## Installazione sulla TV
Scarica `JW-ORG-TV-x.y.z.apk` dalle Releases (repository privato) o dal NAS e installalo, per esempio con l'app **Downloader** o con `adb install -r`. Alla prima installazione la TV chiede di consentire le «app sconosciute» all'app usata.

## Compilare
Con GitHub Actions (`.github/workflows/build.yml`): a ogni modifica, oppure a mano da **Actions → Build APK → Run workflow** (con **Pubblica** l'APK va nelle Releases). Firma con la stessa chiave dell'altra app (secret `ISESU_KEYSTORE_B64` e `ISESU_KEYSTORE_PASSWORD`).

## Licenza
GNU GPL v3 (file `LICENSE`).
