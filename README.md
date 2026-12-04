# JW.ORG TV

App per **Android TV / Google TV** (pensata per la Chromecast con Google TV HD) che mostra il sito **jw.org** a schermo intero, con il telecomando, e rende **veloci i video**.

## Perché
Sulla Chromecast HD il sito jw.org è lentissimo per i video: gli elenchi, le pagine dei video e il lettore sono JavaScript pesante e passano anche uno o due minuti. L'app tiene il sito per tutto il resto (pubblicazioni, audio, articoli) e prende i video dal **servizio pubblico** `b.jw-cdn.org/apis/mediator`, che risponde in meno di un secondo.

## Com'è fatta
- **Schermo intero vero**: nessuna barra né menu in vista; in cima solo una sottile **barra blu di caricamento** che avanza da sinistra a destra mentre la pagina carica.
- **Sito bloccato su jw.org**: i collegamenti verso altri siti non si aprono.
- **D-pad = mouse**: la freccia si muove in modo **continuo e libero** su tutta la pagina, come un mouse (parte lenta per puntare con precisione e accelera tenendo premuto), il centro clicca su qualunque cosa ci sia sotto la punta, contro i bordi la pagina scorre. Quando clicchi, attorno alla punta gira una **rotellina blu sottile** che conferma il clic. La freccia **si nasconde da sola** dopo circa 3 secondi di quiete e ricompare appena la muovi; nei video non compare mai.
- **Immagini**: cliccando un'immagine di una pagina si apre un visualizzatore: centro = ingrandisce (2x, 3,5x, poi torna intera), frecce = sposta, Indietro = chiude. Le immagini dentro un collegamento verso un'altra pagina restano normali (il clic apre la pagina).
- **Indietro** torna alle pagine precedenti usando quelle già scaricate; dalla home chiede «Uscire dall'app?» (Sì/No).
- **Menu nascosto**: tasto **Menu** del telecomando (o **Indietro** tenuto premuto): Home, Video (elenco veloce), Video scaricati, Ricarica, Freccia accesa/spenta, Esci.
- **Elenchi dei video nativi e veloci**: la pagina dei video del sito e le sue categorie si aprono in un elenco fatto dall'app (categorie, miniature, durata, «Scaricato»). Si naviga con il D-pad.
- **Lettore video nativo** (ExoPlayer) al posto di quello del sito: un solo clic sul video e parte a tutto schermo.
  - **Risoluzione**: parte con la più alta che il sito offre per quel video (720p, o 1080p se c'è); il pulsante **Qualità** la cambia al volo mantenendo il punto del video.
  - **D-pad**: a barra nascosta, centro = play/pausa, sinistra/destra = ∓10 secondi (30 e 60 tenendo premuto), su/giù = mostra la barra. Con la barra visibile i pulsanti (−10 s, Play/Pausa, +10 s, Qualità, Sottotitoli, Scarica/Elimina, Pagina) si scorrono con sinistra/destra e si premono con il centro; giù la nasconde. Barra di avanzamento blu, sottotitoli (se il video li ha), tasti multimediali del telecomando.
- **Pagina del video** (ibrido): il video parte subito; quando premi **Indietro** compare la pagina di quel video, già pronta, con miniatura, titolo, durata, descrizione e i **video correlati** della stessa categoria. Da lì: Riproduci, Scarica/Elimina, oppure un video correlato (anche lui parte subito). Indietro porta all'elenco o al sito.
- **Video offline**: il pulsante **Scarica** (nel lettore o nella pagina del video) salva il video dentro l'app; si ritrova negli elenchi segnato «Scaricato» e in «Video scaricati», parte da quello salvato anche senza rete e il lettore dice «(offline)». **Elimina download** lo toglie (dalla pagina del video o dal lettore). Non finisce nella memoria della TV né in nessuna cartella da cercare. Un download interrotto riprende da dove era arrivato.
- **Leggera**: nessun framework grafico pesante, codice e risorse ridotti (R8), buffer video corto, cache su disco di soli 20 MB.

## Limiti (per ora)
Solo italiano. L'audio e le pubblicazioni restano sul sito (non hanno download dentro l'app: sulla TV non c'è un lettore di documenti). La pagina «Cosa c'è di nuovo» è una pagina del sito (non un elenco di video): per i video recenti c'è «Video (elenco veloce)» → «Ultimi video». La pagina del video è una pagina dell'app con le stesse informazioni di quella del sito, non la pagina del sito stessa (che è la parte lenta). Niente passaggio del mouse sopra gli elementi (hover): il sito vede un tocco.

## Installazione sulla TV
Scarica `JW-ORG-TV-x.y.z.apk` dalle Releases (repository privato) o dal NAS e installalo, per esempio con l'app **Downloader** o con `adb install -r`. Alla prima installazione la TV chiede di consentire le «app sconosciute» all'app usata.

## Compilare
Con GitHub Actions (`.github/workflows/build.yml`): a ogni modifica, oppure a mano da **Actions → Build APK → Run workflow** (con **Pubblica** l'APK va nelle Releases). Firma con la stessa chiave dell'altra app (secret `ISESU_KEYSTORE_B64` e `ISESU_KEYSTORE_PASSWORD`).

## Licenza
GNU GPL v3 (file `LICENSE`).
