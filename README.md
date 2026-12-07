# JW.ORG TV

App non ufficiale per **Android TV / Google TV** (i sistemi operativi delle TV e dei dispositivi come la **Chromecast HD di Google**) che mostra il sito **jw.org** a schermo intero, con il telecomando, e rende **veloci i video**.

## Perché
Su un dispositivo poco potente come la Chromecast HD il sito jw.org è lentissimo per i video: gli elenchi, le pagine dei video e il lettore sono JavaScript pesante e passano anche uno o due minuti. L'app tiene il sito per tutto il resto (pubblicazioni, audio, articoli) e prende i video dal **servizio pubblico** `b.jw-cdn.org/apis/mediator`, che risponde in meno di un secondo.

## Com'è fatta
- **Schermo intero vero**: nessuna barra né menu in vista; in cima solo una sottile **barra blu di caricamento** che avanza da sinistra a destra mentre la pagina carica.
- **Sito bloccato su jw.org** (anche `hub.jw.org` per «Accedi»): i collegamenti verso altri siti non si aprono. L'accesso resta anche dopo la chiusura dell'app (i cookie del sito durano 30 giorni).
- **D-pad = mouse**: la freccia si muove in modo **continuo e libero** su tutta la pagina, come un mouse (parte lenta per puntare con precisione, accelera con dolcezza e rallenta quando lasci il tasto); il centro clicca su qualunque cosa ci sia sotto la punta, con una **rotellina blu sottile** che conferma il clic. Vicino ai bordi la pagina **scorre lentamente e con dolcezza** (un po' più veloce verso il bordo); se il telecomando ha i tasti pagina o canale, scorrono la pagina di un tratto. La freccia è volutamente non troppo veloce, per puntare con precisione. La freccia si nasconde da sola dopo circa 3 secondi di quiete e ricompare appena la muovi; nei video non compare mai.
- **Immagini**: cliccando un'immagine grande che sul sito è cliccabile si apre un visualizzatore (centro = ingrandisce 2x / 3,5x / intera, frecce = sposta, Indietro = chiude). Le immagini dentro un collegamento verso un'altra pagina, e quelle che sul sito non si aprono (per esempio la grande in cima a una pubblicazione), restano normali.
- **Indietro** torna alle pagine precedenti usando quelle già scaricate; dalla home chiede «Uscire dall'app?» in un pannello in stile app.
- **Menu nascosto**: tasto **Menu** del telecomando (o **Indietro** tenuto premuto): **Zoom della pagina** (come Ctrl + / Ctrl − in un browser da PC, su tutta la pagina: slider piccolo: Sinistra/Destra (o Su/Giù) cambiano lo zoom, il centro torna al 100%; resta salvato anche chiudendo l'app), Home, Video (elenco veloce), Scaricati, Ricarica, Controlla aggiornamenti dell'app, Freccia accesa/spenta, Esci.
- **Pagine dei video veloci, con l'aspetto e l'HTML del sito**: la pagina principale dei video, le categorie, la pagina di ogni video e l'elenco degli scaricati sono pagine che l'app prepara al volo prendendo dal sito vero **solo l'aspetto** (stili, barra in alto con il logo e il menu, piede) e **togliendo tutto il suo JavaScript pesante**; il contenuto è scritto con le stesse classi HTML del sito (schede, titoli, pulsanti) e riempito con i dati del servizio veloce. Hanno un indirizzo del sito, quindi Indietro e Avanti funzionano come sempre. Le altre pagine (le serie come «La buona notizia secondo Gesù», i singoli video, gli articoli) restano del sito, e i loro video partono comunque nel lettore dell'app.
- **Lettore video nativo** (ExoPlayer) al posto di quello del sito: un solo clic sul video e parte a tutto schermo.
  - **Risoluzione**: parte con la più alta che il sito offre per quel video (720p, o 1080p se c'è); il pulsante **Qualità** la cambia al volo mantenendo il punto del video.
  - **D-pad**: a barra nascosta, centro = play/pausa, sinistra/destra = ∓10 secondi (30 e 60 tenendo premuto), su/giù = mostra la barra. Con la barra visibile i pulsanti (−10 s, Play/Pausa, +10 s, Qualità, Sottotitoli, Scarica/Elimina, Pagina) si scorrono con sinistra/destra e si premono con il centro; giù la nasconde. Barra di avanzamento blu, sottotitoli, tasti multimediali.
- **Pagina del video** (ibrido): il video parte subito; con **Indietro** compare la pagina di quel video, con la stessa struttura HTML del sito: locandina con il play, titolo, «Durata», pulsante Scarica, codice del file, e sotto la categoria con i **video correlati** in una fila e «Vedi tutto».
- **Download dentro l'app** (restano dopo la chiusura dell'app, non finiscono nella memoria della TV):
  - **Video**: tasto Scarica/Elimina nel lettore, nella pagina del video e, **accanto a ogni video** nelle pagine del sito, un'icona piccola (freccia = da scaricare, spunta verde = scaricato, percentuale blu = in corso). Si guardano anche senza rete («offline» nel lettore).
  - **File del sito** (MP3, PDF, EPUB...): i pulsanti di download del sito (es. «MP3 (4 MB)», «Formati per il download») scaricano dentro l'app e mostrano «scaricato»; cliccandoli di nuovo si aprono. MP3/MP4 nel lettore, **PDF** con PDF.js, **EPUB** con un lettore dell'app (sinistra/destra = capitolo).
  - **Etichetta «Scaricati: N»**: piccola e discreta, in basso a destra, compare insieme alla freccia (e resta mentre scarica); cliccata con la freccia apre l'elenco di tutto quello che è scaricato (video e file) con lo spazio occupato. **Pressione lunga** su un elemento = elimina (con conferma).
  - Un download interrotto riprende da dove era arrivato.
- **Schermata iniziale della TV (launcher)**: l'app pubblica una fila «JW.ORG: in primo piano e novità», in questo ordine: argomento del giorno/settimana (primo riquadro della home, letto per classe `billboard`), **video e audio recenti** mischiati per data, dal più nuovo (mediator `LatestVideos` e contenitore `Audio`; se esiste anche il video si tiene solo il video), novità («Scopri cosa c'è di nuovo», `/it/cosa-nuovo/`), la griglia «In primo piano» (senza «Leggi la Bibbia online») e, in fondo, gli altri riquadri a rotazione della home. Nessun doppione. **Un video o un audio toccato nella fila parte subito nel lettore (per l'audio il lettore mostra la miniatura del brano)** (anche quelli che arrivano da riquadri e griglia) e con Indietro si vede la pagina di quel video con i correlati (da lì si può continuare a navigare), poi un altro Indietro mostra «Uscire dall'app?» senza dover tornare fino alla home del sito (se si naviga in altre sezioni non collegate al video, vale la regola di sempre: l'uscita compare dalla home); gli articoli aprono la pagina del sito. La fila **si aggiorna da sola ogni 15 minuti anche con l'app chiusa** (JobScheduler, riparte dopo aggiornamento e riavvio), a ogni apertura, quando il dispositivo si risveglia (schermo acceso o fine del salvaschermo, se l'ultimo aggiornamento ha più di 10 minuti) e dalla voce **Aggiorna la fila della schermata iniziale** del menu. Per un video interrotto a metà c'è anche «Continua a guardare». La scheda dell'argomento è disegnata dall'app con lo stile del riquadro grande del sito (foto a tutto campo, fascia obliqua semitrasparente con rubrica, titolo e sottotitolo, bordo nel colore dominante della foto), letta in modo generico dai campi del riquadro. L'ordine delle file lo decide il launcher, non l'app: alcuni launcher mostrano solo una parte o nulla.
- **Velocità**: cornice HTML del sito in memoria e preparata all'avvio, miniature caricate solo quando servono, elenchi dei video salvati su disco (7 giorni, aggiornati in sottofondo) e categorie scaricate in anticipo.
- **Il collegamento «Vai direttamente al contenuto»** (per chi naviga con la tastiera) è nascosto, e tenendo premuto non compare più il menu di selezione del testo.
- **Se l'app si chiude per un errore**, lo registra e alla prossima apertura mostra cosa è successo.
- **Leggera**: nessun framework grafico pesante, codice e risorse ridotti (R8), buffer video corto, cache su disco di soli 20 MB.

## Limiti (per ora)
Solo italiano. La pagina «Cosa c'è di nuovo» e le pagine delle serie sono pagine del sito (lente quanto il sito): i loro video partono nel lettore dell'app. Le pagine veloci non hanno il JavaScript del sito: la fila di video scorre con il CSS (senza il carosello del sito) e il menu della barra in alto non si apre a tendina. Il passaggio del mouse sopra gli elementi (hover) non c'è: il sito vede un tocco. L'accesso resta, ma l'app non salva la password.

## Installazione sulla TV
Scarica `JW-ORG-TV-x.y.z.apk` dalle [Releases](https://github.com/zimu96/jw-org-tv/releases/latest) e installalo, per esempio con l'app **Downloader** o con `adb install -r`. Alla prima installazione la TV chiede di consentire le «app sconosciute» all'app usata. Aggiornando l'app (stessa firma) i download restano.

## Aggiornamenti dentro l'app
A ogni apertura l'app controlla se nelle Releases di GitHub c'è una versione più nuova; se c'è, chiede «Vuoi aggiornare?». Con «Aggiorna» scarica l'APK e lo passa all'installazione di Android (la TV chiede una volta di consentire a JW.ORG TV di installare app). Si può anche controllare a mano: tenendo premuto **Indietro** compare il menu, voce **Controlla aggiornamenti dell'app**. Il link è sempre quello dell'ultima release: non cambia quando escono versioni nuove.

## Compilare
Con GitHub Actions (`.github/workflows/build.yml`): a ogni modifica, oppure a mano da **Actions → Build APK → Run workflow** (con **Pubblica** l'APK va nelle Releases). Per firmare serve una chiave fissa, messa nei secret del repository (`ISESU_KEYSTORE_B64` e `ISESU_KEYSTORE_PASSWORD`); senza i secret la compilazione si ferma (un APK con un'altra firma non si installerebbe sopra il vecchio).

## Avvertenza
App **non ufficiale**, non affiliata né approvata da jw.org o dai suoi gestori. Mostra il sito pubblico jw.org e usa i servizi pubblici che il sito stesso usa; nessun contenuto del sito è incluso nell'app.

## Crediti
Realizzata con **Claude Code** (Anthropic) come contributore: il codice è stato scritto insieme a Claude.

## Licenza
GNU GPL v3 (file `LICENSE`). Contiene PDF.js di Mozilla (Apache 2.0), vedi `app/src/main/assets/pdfjs/LICENSE-pdfjs.txt`.
