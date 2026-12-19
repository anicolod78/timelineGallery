# Timeline Gallery

Galleria per Android pensata per sostituire quella di sistema quando questa nasconde
dei file (il caso classico: i media di WhatsApp che la galleria Samsung non mostra
perche' la cartella contiene un file `.nomedia`).

* **minSdk 26** (Android 8.0 Oreo) - **targetSdk 36**
* Kotlin + Jetpack Compose (Material 3)
* Nessuna dipendenza da MediaStore: le cartelle vengono lette direttamente

## Cosa fa

**Scansione delle cartelle scelte dall'utente**
Si aggiungono una o piu' cartelle (anche su microSD). Due modalita', entrambe supportate:

| Modalita' | Come | Quando |
|---|---|---|
| SAF (`ACTION_OPEN_DOCUMENT_TREE`) | permesso persistente per albero di cartelle | sempre disponibile, nessun permesso speciale |
| Percorso diretto | `java.io.File` | Android 8-10, oppure Android 11+ con "accesso a tutti i file" |

La scansione **ignora i file `.nomedia`**: i media di WhatsApp vengono indicizzati
comunque e marcati con un'icona "nascosto al resto del sistema". Vengono saltate solo
le cartelle inutili (`.thumbnails`, `Android/data`, file `.trashed-*` ...).
Cartelle suggerite riconosciute automaticamente: DCIM, Pictures, Movies, Download,
`Android/media/com.whatsapp/WhatsApp/Media`, WhatsApp Business, Telegram, Screenshots.

**Vista per anno / mese / giorno**
Griglia continua con intestazioni di sezione, numero di elementi per periodo, barra
laterale per saltare rapidamente tra i mesi, da 2 a 6 colonne, filtri foto/video/nascosti
e ricerca per nome o cartella.

**La data giusta anche senza EXIF**
L'ordine cronologico e' il punto delicato: i file passati da WhatsApp hanno l'EXIF
rimosso e la data di modifica viene riscritta a ogni copia o backup. L'ordine usato e':

1. **nome del file** - `IMG-20231225-WA0001.jpg`, `PXL_20240704_183045123.jpg`,
   `IMG_20231225_101112.jpg`, `Screenshot_20200229-235959.png`,
   `photo_2019-11-05_08-09-10.jpg` (Telegram), `signal-2022-03-14-151617.jpg`,
   `2018-08-01.png`, timestamp unix a 13 cifre;
2. **EXIF** `DateTimeOriginal` (immagini);
3. **metadati del contenitore** (video, opzionale: rallenta la prima scansione);
4. **data di modifica** del file.

Il pannello dettagli di ogni foto dice quale delle quattro e' stata usata.
Le date assurde (anno < 1990, 13° mese, ecc.) vengono scartate.

**Spostare e riorganizzare**
Selezione multipla (pressione lunga, oppure tocco sull'intestazione del mese per
selezionare tutto il periodo), poi sposta / copia / elimina / rinomina / condividi.
Nella scheda di destinazione c'e' l'interruttore **"Ordina per data"**: crea da solo le
sottocartelle `2023/12 - dicembre` e ci distribuisce dentro i file (schema configurabile).
Dove possibile lo spostamento usa `DocumentsContract.moveDocument` o `File.renameTo`,
quindi non ricopia i byte; altrimenti copia e cancella.

**Rendere visibili i file alle altre gallerie**
Nella scheda Cartelle, pressione lunga su una cartella: "Rendi visibile alle altre
gallerie" elimina il `.nomedia` e notifica MediaStore. Da li' in poi anche la galleria
Samsung mostra quei file. L'operazione inversa e' disponibile allo stesso modo.

**Importa da WhatsApp**
Copia nella galleria principale le foto ricevute, lasciando fuori meme e cartoline
di buongiorno. Si apre dal menu della timeline o da Impostazioni.

Il filtro non usa modelli ne' rete: misura la miniatura e somma indizi.
Contano le zone di colore piatto, quanti colori diversi ci sono, il bianco o nero
pieno dietro alle scritte, la cornice a tinta unita, le proporzioni (le fotocamere
non fanno quadrati), la risoluzione, la saturazione da cartolina, i programmi di
grafica nei metadati e una fascia di scritte sovrapposta all'immagine. L'orario conta
solo se l'immagine e' gia' sospetta: da solo non scarta niente. Tre livelli di severita'.

Le immagini piatte con le scritte si riconoscono bene. Le cartoline che sono vere
fotografie con sopra una frase restano il caso difficile: per questo la schermata
mostra sempre anche gli scarti, con il motivo, e un tocco cambia la decisione, che
viene ricordata.

Niente doppioni, su tre livelli: i file gia' copiati restano ricordati anche se poi
li sposti; quelli gia' presenti in galleria con stesso nome e peso non si ricopiano;
la stessa immagine ricevuta piu' volte si riconosce anche se ricompressa o
ridimensionata, confrontando la miniatura invece dei byte.

La copia si porta dietro la data. WhatsApp toglie i dati EXIF, quindi un file
appena copiato nascerebbe "di oggi" e le altre gallerie lo metterebbero in cima:
per questo nella copia viene scritta la data che l'app ha ricostruito, come
`DateTimeOriginal`, e dove Android lo consente anche come data del file.
L'originale non si tocca mai, e se l'immagine una data EXIF ce l'ha gia' resta
la sua. Con una destinazione a percorso diretto (come `DCIM/WhatsApp`, che l'app
propone quando ha l'accesso completo ai file) la data finisce sia nel file sia
nell'indice di sistema, e tutte le gallerie ordinano giusto; con una cartella
scelta col selettore di sistema la data del file non si puo' impostare, quindi
resta solo quella nell'EXIF e l'indice di sistema puo' mostrare il giorno della
copia finche' non rilegge il file.

**Cestino**
L'eliminazione sposta i file in `.trash-timelinegallery`, una cartella nascosta creata
dentro alla stessa radice da cui proviene il file: e' una rinomina, non una copia, quindi
anche un video da un giga finisce nel cestino all'istante e non raddoppia lo spazio usato.
Del file viene registrata la provenienza, quindi "Ripristina" lo rimette esattamente dov'era.
Il cestino si svuota da solo dopo 7, 30 o 90 giorni (o mai), si puo' svuotare a mano e si
puo' disattivare del tutto per tornare all'eliminazione immediata.
Se la cartella di origine non fosse piu' scrivibile si usa come ripiego lo spazio privato
dell'app. La cartella del cestino contiene un `.nomedia` ed e' esclusa dalla scansione.

**Visualizzatore**
Scorrimento tra le foto, zoom a due dita e doppio tocco, riproduzione video con
Media3/ExoPlayer, condividi / apri con / modifica con / imposta come, dettagli file.
L'app si registra anche come visualizzatore (`ACTION_VIEW` su `image/*` e `video/*`)
e come `APP_GALLERY`, quindi puo' diventare la galleria predefinita del telefono.

## Struttura

```
app/src/main/java/it/photogallery/
├── MainActivity.kt            avvio, permessi, apertura di un singolo file
├── GalleryApp.kt              Coil (miniature immagini + fotogrammi video)
├── model/Models.kt            MediaItem, Bucket, StorageRoot, Timeline...
├── data/
│   ├── GalleryDb.kt           indice SQLite scritto a mano (niente Room/KSP) + tabella cestino
│   ├── DateResolver.kt        nome file / EXIF / metadati / data di modifica
│   ├── FileOps.kt             sposta, copia, cestino, ripristina, rinomina, riordina, .nomedia
│   ├── whatsapp/
│   │   ├── ImportClassifier.kt  regole su meme e cartoline (logica pura, con i test)
│   │   ├── ImageSignals.kt      riconosce la fascia di scritte (logica pura)
│   │   ├── ImageProbe.kt        misura colori, bordo, impronte di una immagine
│   │   ├── PerceptualHash.kt    confronto fra miniature per i quasi-doppioni
│   │   └── WhatsAppImporter.kt  candidati, deduplica, copia
│   ├── GalleryRepository.kt   sorgenti, timeline, destinazioni
│   ├── Prefs.kt               impostazioni
│   └── scan/MediaScanner.kt   scansione ricorsiva SAF e filesystem
├── ui/                        Compose: timeline, cartelle, impostazioni, viewer
└── util/                      volumi, percorsi, intent di condivisione
```

L'indice e' un singolo database SQLite: inserimenti in blocco in transazione, confronto
per `uri + data di modifica + dimensione` per non rileggere l'EXIF dei file gia' noti,
e cancellazione automatica delle righe dei file spariti.

## Compilare

Serve JDK 17 e l'SDK Android (API 36). Da questa cartella:

```powershell
.\gradlew assembleDebug
```

APK in `app/build/outputs/apk/debug/app-debug.apk`, installabile cosi':

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Per una release firmata aggiungere un `signingConfig` in `app/build.gradle.kts` e usare
`.\gradlew assembleRelease` (minify e shrink sono gia' attivi).

Test delle regole sulle date:

```powershell
.\gradlew testDebugUnitTest
```

## Note sulle versioni di Android

* **8 / 9**: `READ_EXTERNAL_STORAGE` e `WRITE_EXTERNAL_STORAGE`, accesso diretto ai percorsi.
* **10**: `requestLegacyExternalStorage` tiene attivo l'accesso diretto.
* **11+**: il selettore di sistema non permette di scegliere la radice della memoria
  interna ne' `Android/data`; vanno aggiunte le singole cartelle (DCIM, Pictures,
  `Android/media/com.whatsapp/...` e' accessibile). In alternativa si attiva
  "accesso a tutti i file" dalle impostazioni dell'app.
* **13+**: `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO`.

L'autorizzazione `MANAGE_EXTERNAL_STORAGE` e' facoltativa ma e' soggetta a forti
restrizioni sul Play Store: per una distribuzione pubblica conviene lasciare solo SAF.
