# Papirco — AI asistent za dokumente

Diplomski projekat: desktop aplikacija koja čita Excel/Word/PDF dokumente i odgovara na prirodne (srpske)
upite, popunjava Word i PDF obrasce i uređuje Excel podatke — sve preko ručno napisanog Naive Bayes modela i
regex/deklinacione gramatike, **bez** eksternog LLM-a ili API poziva.

## Pregled verzija modela

| Verzija | Šta donosi | Odeljak |
|---|---|---|
| Zorka 1.0 | pitanja o podacima, popunjavanje Word/PDF obrazaca, izmena Excel tabele | 1–6 |
| Zorka 1.1 | spajanje više popunjenih obrazaca u jedan Excel, neograničen broj prikačenih fajlova | 4a |
| Zorka 1.2 | popunjavanje obrasca iz podataka ukucanih u prompt | Pokretanje |
| Zorka 1.3 | isto i za nepoznate obrasce; samostalno učenje novih imena/mesta | Pokretanje |
| Zorka 1.4 | namere za spajanje i agregate; mesto napisano malim slovom | 1 |
| Zorka 1.5 | Uređivač šablona (novi šablon klikom, `.papirco-template`) | 9 |
| Zorka 1.6 | "Shvatio sam: …", dnevnik učenja, regresioni test, `/provera`, `/nauceno`, `/zaboravi` | 7a |
| Zorka 1.7 | parovi reči, koreni, završeci reči; pita samo kad je nesiguran; karantin novih reči | 7b |
| Zorka 1.8 | sopstveni vektori reči (kolona po značenju za agregate, glasanje po sličnim rečenicama) | 7d |
| Zorka 1.9 | analitička pitanja uz kontekst podataka: brojanje, procenti, izlaznost, grupe, sortiranje, pobede, rang liste; pamti o kome je reč i uči nova imena iz razgovora | 7e |
| **Zorka 2.0** (podrazumevana) | sama zaključuje šta kolone znače u **bilo kojoj** tabeli (iz naziva i vrednosti + opšti rečnik), pa analitička pitanja rade i bez paketa konteksta | 7f |
| Zorka 3.0 (Qwen3 4B, odeljak 7l) | sažetak i pitanja o tekstu Word/PDF dokumenata uz proveru citata; bolje razumevanje slobodnih pitanja | 7l |
| Zorka MEGA (Qwen3 8B, odeljak 7m) | složeni zahtevi u više koraka, poređenje više fajlova (razlika i procenat), pisanje izveštaja i dopisa iz podataka (u čet i kao Word) | 7m |

Svaka verzija nasleđuje sve iz prethodnih. Pored toga, za sve verzije važe ubrzanje pretrage (~10×) i podela koda
na manje klase (odeljak 7c). Tačnost na zlatnim skupovima (upiti koje model nije video u treningu):

| | Namera (50 upita) | Imena i mesta (F1) | Brojna kolona za agregat (17 upita) | Analitička pitanja nad RIK.xlsx (62) | Obične tabele bez paketa konteksta (40 + 30 + 20) |
|---|---|---|---|---|---|
| Zorka 1.0–1.6 | 44/50 | 95,2% | 10/17 | — | — |
| Zorka 1.7 | 47/50 | 99,1% | 10/17 | — | — |
| Zorka 1.8 | **48/50** | **99,1%** | **12/17** | 1/12 (korisnikova pitanja) | — |
| Zorka 1.9 | **48/50** | **99,1%** | **12/17** | **62/62** (prvo pokretanje na neviđenim: 24/30 i 11/20 — odeljak 7e) | 21/40, 16/30, 10/20 |
| Zorka 2.0 | **48/50** | **99,1%** | **12/17** | **62/62** | **40/40**; prvo pokretanje na neviđenim: **26/30** i **14/20** (posle ispravki 29/30 i 19/20 — odeljak 7f) |

## Pokretanje

Zahteva Java 21 i Maven. Biblioteke: Apache POI 5.3.0 (Excel/Word), Apache PDFBox 2.0.24 + Tabula 1.0.5 (PDF),
JavaFX 21.0.8 (GUI).

- **GUI (JavaFX):** pokreni `ui.Launcher` (posebna start-klasa koja zaobilazi "JavaFX runtime components are
  missing" grešku kad se pokreće direktno iz IDE-a bez modularnog classpath-a).
- **CLI:** pokreni `Main` za interaktivni rad u konzoli (`/file <putanja>`, `/form <putanja>`, `/nauci ...`, `/exit`, prompt).
- **Testovi:** `mvn test` (119 JUnit testova, vidi "Provera tačnosti"); isto se pokreće automatski na GitHub-u (Windows i Linux) pri svakom push-u — `.github/workflows/tests.yml`.
- **Ponovno pravljenje vektora reči** (posle izmene `resources/training/domain-text.txt` ili korpusa):
  `java agent.VectorTrainer src/main/resources/vectors/papirco-vectors.bin` (~6 s, uvek isti rezultat za isti tekst).
- **Lokalni fajlovi** (nastaju pri radu, nisu u git-u): `models/local/` (naučeno stanje modela), `learning-log.tsv`
  (dnevnik učenja), `kontekst.tsv` (imena i definicije naučene u razgovoru, Zorka 1.9), `file-history.dat`,
  `user-templates.dat`, `settings.dat`, `custom-templates/`, `logs/` (dnevnik grešaka, najviše 3 × 1 MB).
- **Windows instaler:** `installer\build-installer.cmd [verzija] [putanja do mvn.cmd] [-SkipTests]` (npr.
  `installer\build-installer.cmd 3.0 "C:\alati\maven\bin\mvn.cmd" -SkipTests`) pravi `target\installer\PapircoSetup.exe`
  (~88 MB): Maven (testovi, jar, biblioteke) → `jlink` (sopstvena Java, samo potrebni moduli) → `jpackage` (`Papirco.exe`,
  korisniku ne treba instalirana Java) → **instalacioni program u izgledu Papirco-a** (`installer\setup\PapircoSetup.cs`,
  preveden C# kompajlerom koji je deo Windows-a, .NET Framework 4: tamni prozor bez okvira sa senkom, logo i ikonica,
  zlatna dugmad, izbor foldera, prečica na radnoj površini po izboru, sopstvena traka napretka, ekran "Papirco je
  instaliran" sa "Pokreni Papirco"; ikonica Papirco-a i na samom `PapircoSetup.exe`). Ako C# kompajlera nema, pravi se
  jednostavniji IExpress paket. Program za uklanjanje je **kopija istog fajla** (`Uninstall.exe /uninstall` u folderu
  programa): zaseban nepotpisan `Uninstall.exe` je Smart App Control (uključen na ovom računaru) blokirao, pa Papirco ne bi
  mogao da se ukloni; kopija instalera dobija istu odluku kao instaler koji je već smeo da se pokrene. Uklanjanje pita da
  li da obriše i naučeno (podrazumevano ne), a folder programa briše posle izlaska. Tiho: `PapircoSetup.exe /quiet
  [/dir:folder]`, `Uninstall.exe /uninstall /quiet`. jlink i jpackage pokreće
  `cmd`, ne PowerShell skript: na ovom računaru zaštita Windows-a ne dozvoljava programu koga je pokrenuo PowerShell skript
  (`-File`) da upiše `ucrtbase.dll` (AccessDeniedException; isti jlink iz cmd-a, bash-a ili `powershell -Command` radi).
  Gde to ne smeta, ide i sve iz PowerShell-a: `installer\build-installer.ps1` (podrazumevano `-Stage all`). Licence
  komponenti idu u `app\licenses` pored programa. Instalira se za trenutnog korisnika bez administratorskih prava u
  `%LOCALAPPDATA%\Programs\Papirco`, sa prečicama u meniju Start i na radnoj površini i unosom u "Instalirane
  aplikacije" (deinstalacija pita da li da obriše i naučeno). Instalirana aplikacija čuva lokalne fajlove iz spiska
  iznad u `%LOCALAPPDATA%\Papirco` (`utils.AppPaths`) i tamo pri pokretanju kopira fabričke modele; pokrenuta iz
  projekta radi kao i do sada, u radnom direktorijumu. Fajl nije digitalno potpisan, pa Windows pri prvom pokretanju
  upozorava ("Više informacija" → "Ipak pokreni"); uz uključen Smart App Control nepotpisan program može i da bude
  blokiran - za prodaju je potreban sertifikat za potpisivanje koda.
  Provereno: instalacija kroz prozor u probni folder (svi ekrani, prečice, unos 3.0, pokrenut instalirani Papirco), tiha
  instalacija i tiho uklanjanje (folder, unos i prečice uklonjeni); prava instalacija 2.0 na ovom računaru je posle
  provere vraćena tačno kako je bila.

**Arhiva modela** (`agent.ModelArchive`) — naučeno stanje (intenti/entiteti/aliasi) čuva se kao verzija u `models/`,
popisana u `models/models.txt` (naziv verzije → `.bin` fajl → vreme). Prva verzija se zove
**"Zorka 1.0"** (`models/zorka-1.0.bin`). `.bin` fajlovi u `models/` su **fabričke** kopije (čiste - samo ugrađeni
korpus, bez aliasa i naučenih reči) i ne menjaju se tokom rada: sve što aktivna verzija nauči (povratna informacija,
`/nauci`, sopstveno učenje) čuva se u njenoj lokalnoj kopiji `models/local/<isti naziv>.bin` (nije u git-u), koja se
pri sledećem pokretanju učitava umesto fabričke. GUI ima **meni modela** (padajuća lista levo dole, pored dugmeta za slanje) koji prikazuje sve
verzije iz arhive; biranje druge stavke menja aktivan model za ostatak sesije. Pri pokretanju je aktivna
**najnovija** verzija iz arhive (trenutno "Zorka 2.0"), a CLI (`Main`) koristi istu kao GUI. Ako je projekat pokrenut sa starijim `ai-model.bin`
(iz vremena pre arhive), on se pri prvom pokretanju automatski premesti u `models/zorka-1.0.bin` — naučeno stanje
se ne gubi.

**"Zorka snapshot 1.1"** (`models/zorka-snapshot-1.1.bin`) — sačuvana prvobitna kopija "Zorka 1.0" iz trenutka
kreiranja 1.1 (bez ikakvih kasnijih dodataka); u meniju je samo za poređenje/vraćanje, bez funkcije spajanja.

**"Zorka 1.1"** (`models/zorka-1.1.bin`) — registrovana kao tačna kopija naučenog stanja "Zorka 1.0" u trenutku
kreiranja (nasleđuje sve dotad naučeno, pa se dalje samostalno dotrenirava nezavisno od "Zorka 1.0"). Aktivira se
u istom meniju modela. Dok je aktivna (ona ili bilo koja novija verzija), kartica **"Popuni formular"** dobija dodatnu sposobnost: prevlačenje (ili
klik pa izbor preko birača fajlova) **više VEĆ POPUNJENIH primeraka istog Word obrasca odjednom** ne učitava samo
jedan kao prazan šablon, nego ih **čita unazad** (`form.DocxFormReader`) i spaja u **jedan Excel** — zaglavlja su
nazivi polja obrasca, svaki red je jedan fajl. U "Zorka 1.0" i "Zorka snapshot 1.1" kartica se ponaša kao pre (učitava se samo prvi
prevučeni/izabrani fajl). Vidi "Čitanje unazad iz popunjenog Word obrasca" u odeljku 2.

**"Zorka 1.2"** (`models/zorka-1.2.bin`) — kopija stanja "Zorka 1.1" (nasleđuje sve njene
mogućnosti) uz **popunjavanje obrasca iz podataka ukucanih u prompt** (`agent.PromptFormData`), bez ijedne učitane baze:

    Popuni uplatnicu sa sledećim podacima: Milica Vučićević, Šarenik BB, Ivanjica; svrha uplate = Za karijer centar;
    primalac = Šumarski fakultet u Beogradu; iznos = 300; valuta = RSD; račun primaoca = 840-32896845-12; model = 97;
    poziv na broj = 19-02268-742121-74-04-940

- obrazac se bira po pominjanju u promptu ("uplatnicu"/"nalog za uplatu" → Nalog za uplatu, ugrađeni šablon se
  učita sam) ili se koristi već učitan šablon;
- uvodni deo bez naziva polja (ime, adresa, mesto) ide u prvo polje za osobu (uplatilac: ime u prvom redu, adresa i
  mesto u drugom); `polje = vrednost` popunjava odgovarajuća polja; slovne greške u nazivu polja se ispravljaju
  ("svhra uplate", "racn primaoca", "modle" → tačno polje), a pisma latinica/ćirilica su oba dozvoljena;
- ako je uz to učitana baza, koristi se SAMO da se vrednostima vrati pravopis (dijakritici) kad ista vrednost postoji
  u bazi - redovi baze se ne traže; ukucane reči bez dijakritika, kojih nema u bazi, ostaju kako su ukucane;
- posle popunjavanja asistent pita "Da li je ovo bilo uspešno odrađeno?" (uči iz odgovora). Stariji modeli (1.0,
  snapshot 1.1) se ponašaju kao pre; 1.1 nema ovo popunjavanje.

**"Zorka 1.3"** (`models/zorka-1.3.bin`) — kopija stanja "Zorka 1.2" uz dve dodatne mogućnosti,
obe dostupne samo u ovoj i budućim verzijama (proverava se preko `AppWindow.modelAtLeast`, koje čita "Zorka
&lt;glavna&gt;.&lt;sporedna&gt;" iz naziva aktivnog modela):

- **Popunjavanje iz ukucanih podataka radi i za obrazac koji aplikacija NIKAD ranije nije videla** — ne samo za
  8 ugrađenih (Nalog za uplatu, Priznanica i 6 Word obrazaca). Kad se učita `.docx`/`.pdf` bez unapred pripremljene
  mape naziva polja, svako prazno polje otkriveno u tekstu (tekst neposredno ispred `___`, videti
  `model.FormTemplate.detectBlanks`) **samo postaje sopstveni naziv** — isti mehanizam koji za poznate obrasce ručno
  piše `form.PdfTemplateFields`/`form.DocxFormTemplates` ovde se dešava automatski, na licu mesta. Koje od otkrivenih
  polja predstavlja osobu (za uvodni deo bez naziva polja) se **pogađa po rečima u samoj labeli** ("ime", "prezime",
  "kandidat", "podnosilac"... vidi `agent.PromptFormData.guessIdentityField`) — NE uvek prvo polje u dokumentu, jer
  stvarni obrasci često prvo nabrajaju druge podatke (npr. naziv ustanove) pre imena osobe. Kad je već učitan BILO
  KOJI dokument (poznat ili nepoznat), slučajno poklapanje reči iz rečenice sa nazivom nekog DRUGOG poznatog obrasca
  se ignoriše - ne zamenjuje se ono što je korisnik već učitao. Rezultat: "Popuni \<bilo koji učitan obrazac\> sa
  sledećim podacima: ..." radi identično kao za Nalog za uplatu, bez obzira da li je aplikacija ikad videla taj
  tačan dokument.
  - **Provereno na stvarnom, spolja pribavljenom dokumentu** — pravi konkursni formular Ministarstva prosvete
    (mpn.gov.rs), koji aplikacija nikad ranije nije videla: sva 4 tipkana polja tačno popunjena, uključujući slučaj
    gde ime kandidata NIJE prvo polje u dokumentu (ispred njega ide naziv ustanove) - `guessIdentityField` ga ipak
    tačno prepozna po rečima "име"/"презиме"/"кандидат" u labeli.
- **Sopstveno učenje novih entiteta** — vrednost upisana u polje koje identifikuje osobu/mesto/ustanovu (uplatilac,
  ili polje pogođeno preko `guessIdentityField` kod nepoznatog obrasca) se odmah, bez potvrde, trajno uči kao entitet
  (`agent.AIModel.teachEntity`, isto što i `/nauci <ime>`) — bezbedno jer je vrednost direktno ukucana od korisnika za
  baš to polje, ne pogođena. Reč/fraza koja pri tom nastane (npr. nečije ime) ostaje trajno prepoznata u SVIM
  budućim upitima (pretragama, popunjavanju...), ne samo u tom jednom promptu, i preživljava snimanje/učitavanje
  modela. Nazivi polja i vrednosti drugih polja (npr. "Iznos", "Model", brojevi računa) se NE uče — samo vrednosti
  polja označenih kao identitet, i samo reči koje liče na sopstvenu imenicu (počinju velikim slovom, bez cifara).

**"Zorka 1.4"** (`models/zorka-1.4.bin`) — kopija stanja "Zorka 1.3", dotrenirana novim korpusom namere i
entiteta (naučeno stanje iz 1.3 se ne gubi):

- Klasifikator namere dobija **dve nove namere**, pored EXTRACT_INFORMATION/FILL_FORM: **MERGE_DOCUMENTS**
  ("Spoji ove dokumente u excel") i **AGGREGATE_QUERY** ("Prosek plata iz Beograda", "Koja je najveća uplata?").
  Stvarnu odluku i dalje donosi `PromptRouter`/regex (`isMergeFormsRequest`, `AIModel.hasAggregateWord`) — ovo je
  drugi, probabilistički signal nad istim obrascima, i omogućava da se oba slučaja treniraju preko dijaloga
  "Da li je ovo bilo uspešno odrađeno?" (ranije spajanje uopšte nije prolazilo kroz taj dijalog).
- Dijalog za ispravku pogrešne namere ("Ne" → "Pogrešno popunjeno") sada, pošto postoje 4 namere umesto 2, **nudi
  izbor preostale 3** (umesto da automatski pretpostavi "suprotno od FILL_FORM/EXTRACT_INFORMATION") — korisnik
  bira tačnu nameru, i baš ta se uči.
- **Ekstrakcija entiteta prepoznaje mesto napisano malim slovom** kad ga neposredno uvodi predlog koji u srpskom
  nedvosmisleno traži genitiv — "iz", "od", "kod" (isti skup koji `form.Filler` već koristi za deklinaciju) — npr.
  "izdvoj sve iz beograda u eksel" sada prepoznaje "beograda" kao entitet (ranije je veliko slovo bilo skoro jedini
  signal, pa je ovakva rečenica bila progledana). Novo obeležje modela je prethodna reč (`AIModel.tokenFeatures`,
  "prev="), sa sopstvenim ugrađenim korpusom (`agent.EntityCorpus`, trenira se nezavisno od `IntentCorpus` preko
  iste verzionisane šeme). **Poznat kompromis**: pošto "iz"/"od"/"kod" ponekad uvode i običnu imenicu koja NIJE
  mesto (npr. "vratio se iz prodavnice"), retka, potpuno nova reč u tom položaju može pokatkad biti pogrešno
  prepoznata kao entitet — jeftino u praksi, jer se svaki entitet dalje ionako proverava protiv učitanih podataka.

**"Zorka 1.5"** (`models/zorka-1.5.bin`) — kopija stanja "Zorka 1.4" (bez novog treninga; ovo
je kapija za novu UI mogućnost, ne izmena modela) koja otključava **Uređivač šablona** — vidi odeljak 9.

**"Zorka 1.6"** (`models/zorka-1.6.bin`) — kopija stanja "Zorka 1.5" (bez novog treninga) koja
otključava **kontrolisano učenje**: prikaz tumačenja upita ("Shvatio sam: ..."), regresioni test pre svake nove
lekcije i komande `/provera`, `/nauceno`, `/zaboravi` — vidi odeljak 7a.

**"Zorka 1.7"** (`models/zorka-1.7.bin`) — prvi **zaista novi model** (ne samo kapija): isti korpus,
ali bogatija obeležja (parovi reči, koreni reči, završeci reči), pa ima izmereno bolju tačnost; pita za povratnu
informaciju samo kad je nesiguran i čuva samostalno naučene reči u karantinu — vidi odeljak 7b.

**"Zorka 1.8"** (`models/zorka-1.8.bin`) — isti model kao 1.7 uz **sopstvene vektore reči**
(naučene samo iz teksta ovog projekta): kolona po značenju za agregate ("prosečna zarada" → Plata) i glasanje
rečenica sličnog značenja kad je klasifikator nesiguran — vidi odeljak 7d.

**"Zorka 1.9"** (`models/zorka-1.9.bin`) — 1.8 uz **analitička pitanja i kontekst podataka**:
brojanje, procenti, izračunate mere (izlaznost), grupisanje po opštinama/okruzima, sortiranje, pobede i rang liste,
pamćenje o kome je bilo reči i učenje novih imena iz razgovora ("lista_3 je …"); klasifikator namere je dotreniran
analitičkim pitanjima — vidi odeljak 7e.

**"Zorka 2.0"** (`models/zorka-2.0.bin`, **podrazumevana**) — 1.9 uz **značenje kolona bez paketa konteksta**: iz
vrednosti zaključuje ulogu kolone (mera, grupa, naziv reda, šifra, datum), iz naziva kolone i opšteg rečnika reči kojima
se o njoj priča ("zarađuje" → Plata, "najstariji" → najviše Godine, "Kol." → količina), pa analitička pitanja rade nad
zaposlenima, fakturama, studentima, magacinom… — vidi odeljak 7f. Izborna tabela i dalje koristi svoj paket.

## Funkcionalnosti

### 1. Razumevanje namere
Svaki upit se klasifikuje preko ručno treniranog Naive Bayes klasifikatora kao **EXTRACT_INFORMATION**
(pitanje/pretraga), **FILL_FORM** (davanje/dodavanje podataka ili popunjavanje obrasca), **MERGE_DOCUMENTS**
("Zorka 1.4" — spajanje više popunjenih obrazaca u Excel) ili **AGGREGATE_QUERY** ("Zorka 1.4" — prosek/zbir/
najveća/najmanja). Za poslednje dve, stvarnu odluku i dalje donosi pravilo/regex (`PromptRouter`,
`AIModel.hasAggregateWord`), ne klasifikator — on je drugi, probabilistički signal i osnova za učenje iz dijaloga
potvrde. Dijalog za potvrdu omogućava ispravku pogrešne klasifikacije u trenutku (sa 4 moguće namere, "Ne" →
"Pogrešno popunjeno" nudi izbor preostale 3, ne automatsko "suprotno"), a ispravka se uči preko dnevnika učenja i
regresionog testa (odeljak 7a).

Klasifikator se menjao kroz verzije: do Zorke 1.6 gleda pojedinačne reči; Zorka 1.7 dodaje parove susednih reči i
korene reči (odeljak 7b); Zorka 1.8, kad je Naive Bayes nesiguran (verovatnoća < 0,99), pušta da odluči većina od 5
rečenica korpusa najsličnijeg značenja (odeljak 7d).

**Ugrađeni korpus za trening** (`agent.IntentCorpus`, verzija 4, ~3.050 primera: 1.385 popunjavanje / 1.133
pitanja / 140 spajanje dokumenata / 390 agregatni upit): stotine načina da se traži popunjavanje
obrasca (glagoli, nazivi obrasca, "možeš li da…", "trebam…", "hajde…", sa imenima u padežu, sa uslovima i ukucanim
vrednostima), pitanja o podacima, izjave koje dodaju podatke, zahtevi za spajanje dokumenata i agregatna pitanja.
Generiše se deterministički iz kombinacija, pa je uvek isti. Klasifikator gleda reči bez dijakritika i pisma
("Napravi", "napravi", "НАПРАВИ" su isto). Kad se korpus promeni, poveća se `IntentCorpus.VERSION` i svaka
sačuvana verzija modela (vidi "Arhiva modela" gore) se pri sledećem pokretanju **jednom ponovo istrenira** — uz
ponovno učenje svih aktivnih lekcija iz dnevnika učenja (odeljak 7a), pa se naučeno ne gubi; naučeni entiteti i
aliasi se ne diraju. Entiteti imaju sopstveni, odvojeno verzionisan korpus (`agent.EntityCorpus`,
vidi "Zorka 1.4" gore) sa istim mehanizmom ponovnog treniranja.

**Usmerivač promptova** (`agent.PromptRouter`): uz učitan šablon i dokument, odluku šta prompt znači ne donosi
sam klasifikator (koji može da pogreši) nego pravila, a prikazana namera se uskladi sa tom odlukom. Redosled:

1. počinje glagolom izmene ("Dodaj…", "Unesi…", "Upiši…", "Izmeni…") → **izmena tabele**;
2. sadrži glagol koji znači "napravi/popuni" (popuni, ispuni, napravi, kreiraj, izradi, generiši, pripremi, izdaj,
   štampaj, sastavi… uključujući oblike "popunite", "napraviš", i **slova pogrešno ukucana za jedno mesto**:
   "popuny", "narpavi") → **popuni šablon**, čak i ako je rečenica pitanje ("Možeš li da napraviš…?");
3. pominje sam obrazac (nalog, uplatnica, obrazac, formular, šablon, naziv ili nadimak šablona) → **popuni
   šablon**, osim ako počinje upitnom rečju bez učtivosti ("Koliki je iznos uplatnice za Luku?" je pitanje);
4. sadrži ukucane vrednosti polja ("iznos 5000, svrha članarina") → **popuni šablon**;
5. izjava sa novim podacima ("Marko Markovic je iz Beograda") → **izmena tabele**;
6. pitanje (upitnik, upitna reč — Ko/Koliko/Kada/Kad/Gde/Da li/Ima li/Je li/Postoji li…, "Zanima me…", agregat
   najveća/prosečna/zbir) → **odgovor u četu**;
7. gola osoba ili uslov koji nađe redove ("Luka Jovanović", "za Luku Jovanovića", "svi iz Beograda") → **popuni šablon**.

Reči koje su vrednosti u bazi (npr. prezime Popović ili Štampar) se ne mešaju sa glagolima, a ni obične reči koje
samo liče na glagol ("popust", "sastanak", "izrazi", "izdanje", "spreman"). Ako korisnik u dijalogu
ispravi nameru, njegova ispravka ima prednost nad odlukom usmerivača.

**Pitanja i naredbe ne menjaju podatke.** Upit sa upitnikom ili upitnom rečju na početku ("Ko…", "Koliko…",
"Da li…", "Prikaži…") i naredba za pravljenje obrasca ("Popuni…", "Ispuni…", "Napravi…", "Kreiraj…", "Izradi…",
"Pripremi…") se nikad ne tumače kao izjava sa novim podacima, pa ne mogu da dodaju red ili kolonu niti da naprave
`… - dopuna.xlsx` (čak ni kad sadrže "=", npr. "Napravi uplatnicu za korisnika sa ID = 1"). Podaci se menjaju
samo izjavama ("Marko Markovic je iz Beograda", "Dodaj Petra Petrovića…").

**Trening nad bazama podataka** (`src/main/resources/training/intent-data.tsv`, uključeno od korpus verzije 3,
4.151 primera — 2.353 pitanja / 1.798 popunjavanje): pored
ručnog korpusa, uključeni su primeri generisani iz baza `Desktop\Data\01–08` — pitanja o kolonama ("telefon direktora
za OŠ …"), redovima, grupama i agregatima (EXTRACT_INFORMATION) i zahtevi za popunjavanje svih 10 obrazaca sa
nadimcima obrasca, osobama, grupama i ukucanim vrednostima (FILL_FORM). Ukupno (ručni korpus + ovaj fajl, korpus
verzija 4): **7.199 primera**. Klasifikator ignoriše reči koje nikad nije video
(imena ustanova). Na primerima koji nisu korišćeni za trening: FILL 100%, EXTRACT ~96%. Delimični nazivi kolona
("budžet", "telefon direktora", "naziv prve aktivnosti") rešava `agent.HeaderResolver` (sinonimi, redni brojevi, reči iz
vrednosti kolone); Excel listovi sa opisom kolona/napomenama i latinična kopija ćiriličnog lista se ne pretražuju.
Provera nad bazama 01–08: izvlačenje 2.697/2.700, popunjavanje obrazaca 727/727 (jedan red, "za sve iz X", više osoba,
ukucane vrednosti, baza + ukucano).

### 2. Pretraga / izvlačenje informacija
- **Vrednosni filteri** — bilo koja pomenuta vrednost ćelije, kombinovano sa AND (npr. "ljudi iz Beograda koji su zaposleni").
- **Više vrednosti u istoj koloni = ILI** — "iz Beograda i Novog Sada", "Luka Jovanović i Milan Stojanović": ako delovi
  upita (razdvojeni sa "i", "te", "ili" ili zarezom) traže iste kolone sa različitim vrednostima, uslovi se ne mogu
  ispuniti istovremeno pa znače ILI. "Ime Marko i grad Beograd" ostaje I.
- **Pretraga preko `Kolona = Vrednost` i "Kolona Vrednost"** — "korisnik sa ID = 1", "id=7", "ID 5", "id: 5",
  "poziv na broj 731262-13": ako kolona postoji i neki red ima TAČNO tu vrednost, to je pretraga tog reda (radi i za
  vrednosti od jednog znaka, koje se inače ne prepoznaju). Više vrednosti iste kolone znači ILI: "ID = 4 i ID = 5"
  vraća oba reda. Radi i za pitanja ("Koliki je iznos za korisnika sa ID = 1?" → `5000`).
- **Brojni opsezi** — "veća plata od X", "manje od X", "između X i Y", fleksibilan red reči, komparativni pridevi;
  sa dijakriticima ili bez njih i na ćirilici ("više od", "vise od", "више од", "između", "izmedju", "између").
  "Veće/više od", "preko", "iznad", "manje od", "ispod" su **stroge** granice (X se ne računa), "između" je zatvoren
  interval. Broj iz izraza opsega nije ujedno i vrednost ćelije: "veće od 10000" ne traži i red sa TAČNO 10000.
- **Reči višečlane ćelije stoje jedna uz drugu** — "Novi Sad" se prepoznaje samo kad su "novi" i "sad" susedne
  (u bilo kom redosledu, sa padežima: "u Novom Sadu", "Jovanović Luka"); "napravi novi nalog … sad" ne traži grad.
- **Duža vrednost obuhvata kraću** — "sve uplate za Univerzitet u Beogradu" ne dodaje i grad Beograd kao uslov, jer
  je "Beogradu" već deo naziva primaoca.
- **Agregati** — MAX ("najveća/najveći/maksimalna"), MIN ("najmanja/minimalna"), AVERAGE ("prosečna/prosek") i
  SUM ("zbir/suma/sabir"). Bez eksplicitno pomenute kolone bira se "prava" brojna kolona (iznos, plata…), a ne
  kolone-identifikatori (ID, poštanski broj, šifra, model, poziv na broj…) — "najveća uplata" vraća najveći
  iznos, ne najveći ID.
- **Negacija po klauzuli** — "nije"/"nisu" invertuje samo klauzulu u kojoj stoji (klauzule razdvajaju zarez,
  "a", "ali"): "Ko je iz Beograda **a nije** zaposlen?" = Grad je Beograd I Zaposlen je Ne.
- **Boolean kolone** — pomenuta Da/Ne kolona se tretira kao implicitan filter.
- **Pametan izbor kolona** — prikazuju se samo kolone relevantne za upit; `Ime`/`Prezime` se UVEK prikazuju za
  konkretnu osobu, čak i kad su iskorišćene kao filter. Reč zaglavlja koja stoji samo unutar tražene vrednosti
  ("stari **grad**") ne računa se kao pominjanje kolone.
- **Ista vrednost u više kolona** — kad se fraza poklopi u dve kolone (škola "Stari grad" u opštini "Stari grad"),
  kolona se bira po reči tik ispred vrednosti ("u **opštini** Stari grad" → opština, "**škole** Stari grad" → naziv
  škole), ili po tome koja kolona vrednost ponavlja bar 3× češće ("u Starom gradu"). Bez jasnog signala ostaje
  presek filtera.
- **Jače poklapanje pobeđuje** — celija čije se SVE reči pojavljuju u upitu (uz padežne oblike) pobeđuje ćeliju
  poklopljenu samo tolerancijom prefiksa, a među jakima pobeđuje ona sa više reči ("Vožd Karađorđe" pre
  "Karađorđe"; "Petra Stefanovića" pre imena "Stefan").
- **Tolerancija na srpsku gramatiku** — ćirilica↔latinica, deklinacija imenica/prideva (akuzativ, genitiv,
  lokativ, instrumental, nepostojano "a": Petar→Petra), pa "Beogradu"/"Beograda"/"Beograd" sve poklapaju isto
  mesto. **Dijakritici nisu obavezni** — "Cukarica" i "Čukarica" su isto, kao i "vozd karadjordje" i "Vožd Karađorđe".
- **Ekstrakcija entiteta** — prepoznaje imena/mesta iz slobodnog teksta (npr. "sve o Novak Djokovic"), uključujući
  ime na početku rečenice ("Marko Markovic je iz Beograda" — model inače uči da je prva reč glagol), i (od "Zorka
  1.4") mesto malim slovom odmah posle "iz"/"od"/"kod" ("izdvoj sve iz beograda u eksel" — vidi "Zorka 1.4" gore).
- Ako ništa strukturirano ne poklopi upit, pada na pretragu teksta/reda sa najvećim preklapanjem reči.
- **Brojevi u bilo kom formatu** — `5000`, `5,000.00`, `5.000,00`, `1.234.567`, `12 500` (`utils.NumberParser`); Excel
  ćelije se čitaju nezavisno od jezika Windows-a (ista tabela daje iste vrednosti na srpskom i engleskom sistemu).
- **"Nisam siguran da mogu to da uradim."** — odgovor kad prompt ne traži ništa što asistent ume: ne pominje nijednu
  vrednost, kolonu ni reč iz učitanog dokumenta niti ime/mesto ("napiši mi pesmu", "Koliko je sati?"), a bez učitanog
  dokumenta kad nije ni pitanje, ni obrazac, ni izmena tabele (`PromptRouter.looksActionable`). Posle takvog odgovora
  se ne pita "Da li je ovo bilo uspešno odrađeno?".

**Spajanje (JOIN) više tabela** (`agent.TableJoiner`) — kad se preko dugmeta "+" prikači drugi/treći dokument (do
3, vidi odeljak 8), tabele koje dele **dovoljno istih punih imena** (ista osoba upisana u više fajlova) se
automatski spajaju u jednu: "izdvoj sve o Luki Lukiću" tada vrati njegove podatke iz **svih** prikačenih fajlova
odjednom (npr. grad iz jednog fajla i telefon iz drugog, u jednom odgovoru), radi i za popunjavanje obrasca —
polje šablona može doći iz **bilo kog** od spojenih fajlova. Ime se prepoznaje bez obzira da li je tabela
zapisuje kao jednu kolonu ("Ime i prezime") ili dve ("Ime"/"Prezime"), tolerantno na pismo/velika slova. Red bez
para u drugoj tabeli (nepoznato ime, ili ime kog nema nigde drugde) ostaje kao svoj red — polja iz tabele u kojoj
ga nema jednostavno ostaju **prazna**, ništa se ne gubi (FULL OUTER JOIN). Dve tabele se spajaju samo ako dele
**bar 2** ista puna imena KOJA POKRIVAJU BAR 30% manje tabele — obično poklapanje nekoliko čestih imena između
dva inače nepovezana fajla (npr. dve odvojene baze od po nekoliko stotina ljudi) tu granicu ne prelazi, pa
ostaju odvojene.

### 3. Izvoz rezultata pretrage
Odredište rezultata kaže sam prompt, bez dijaloga: **"... u excel"** (`eksel`, `xlsx`, "u jedan excel fajl") pravi nov
Excel na Desktopu, **"... u word"** (`docx`, "u Word dokument") pravi Word sa naslovom i tabelom, a **"... u četu"** ili bez
ikakvog odredišta rezultat ostaje u četu (`PromptRouter.resultDestination`; deo prompta o odredištu se izbacuje pre
pretrage). Izvezeni fajl sadrži samo kolone stvarno relevantne za taj upit. Ime firme koje sadrži "Excel" ("radi u
firmi Excel") ne aktivira izvoz, jer mora da stoji iza predloga ("u", "kao", "na"...) ili glagola izvoza.

### 4. Popunjavanje obrazaca (Word i PDF)
Učitava `.docx` ili `.pdf` šablon (ili ugrađeni Excel budžet), poklapa labelu svakog praznog polja sa odgovarajućom kolonom podataka
(deklinaciono/pismo-tolerantno) i popunjava ga — za **jednu** osobu ili za **sve** osobe koje odgovaraju upitu
odjednom ("za Luku i Milana", "za sve iz Beograda"), svaka u svom fajlu.

- **Šta se tačno popunjava (uslovi)** — pored imena osobe, obrazac se može tražiti i uslovom: "za sve uplate veće od
  10000" / "manje od 2500" / "između 3000 i 8000", "za sve koji su uplatili članarinu", "za sve uplate sa svrhom
  Uplata školarine", "za sve uplate za Univerzitet u Beogradu", "za korisnika sa ID = 5" / "ID 5", "za poziv na
  broj 731262-13", "za najveću / najmanju uplatu", "za sve uplate Luke Jovanovića" (svaka uplata jedan fajl). Više
  osoba u jednom promptu: "za A i B", "za A, B i C".
- **"Za sve"** — bez ikakvog uslova ("napravi uplatnice za sve", "za sve uplate") znači SVAKI red baze; ako u
  rečenici ostane bilo šta što liči na uslov ("za sve iz Atlantide") ne pravi se ništa. Više od 20 fajlova odjednom
  traži potvrdu (`Biće napravljeno N popunjenih fajlova. Nastaviti?`).
- **Vrednosti ukucane u prompt** (`agent.FieldOverrides`) — za šablone koji navode nazive polja (Nalog za uplatu)
  vrednosti se mogu ukucati direktno i imaju prednost nad bazom: "napravi uplatnicu: uplatilac Marko Marković,
  primalac Škola programiranja, iznos 12500 dinara, račun 160-1234567890123-12, svrha školarina, model 97, poziv na
  broj 55-123". Dozvoljeni su i oblici "iznos = 800", "iznos: 3.500,50", "iznos je 1000", "sa iznosom 12500",
  "svrha uplate: pomoć", razdvajači zarez / tačka-zarez, cirilica, i naziv polja u padežu ("svrhom", "iznosom").
  **Bez naziva polja** se prepoznaju iznos uz valutu ("3500 dinara", "7.200,00 rsd", "100 eur" → i polje valuta) i
  broj računa oblika `160-1234567890123-12`. Iznos se formatira `12.500,00`, a slova prve reči postaju velika.
  - **Baza + ukucano** — "napravi uplatnicu za Luku Jovanovića, iznos 7000" uzima red Luke Jovanovića iz baze, a
    iznos zamenjuje ukucanim; bez ijednog reda u bazi pravi se jedan obrazac samo od ukucanih vrednosti (polja bez
    vrednosti ostaju prazna, fajl se zove po prvoj ukucanoj vrednosti).
  - **Vrednost kao pretraga, a ne kao unos** — iza "za"/"na ime" polja uplatilac, primalac, poziv na broj i račun su
    pretraga baze ("za uplatioca Luku Jovanovića", "za poziv na broj 731262-13"); bez "za" isti tekst je ukucana
    vrednost ("uplatilac Zoran Zorić"). Kad rečenica ima "sve", vrednost koja postoji u bazi je uslov ("za sve uplate
    sa svrhom Članarina"), a ne ukucan unos.
- **Polje bez odgovarajuće kolone se preskače** — ostaje prazno, ne dobija "najbližu" vrednost. Nema pogađanja
  prve kolone, a tabela sinonima ("grad"~"mesto"~"odakle"~"iz") važi samo za labele koje ne govore ništa
  drugo ("koji je iz" → Grad, ali "Mesto i datum prijema" se preskače). Aplikacija u četu navodi šta je
  preskočeno: `Preskočena polja (nema odgovarajuće kolone u bazi ni ukucane vrednosti): potpis uplatioca`, a pre
  snimanja ispisuje vrednosti koje će se upisati u polja (prvih nekoliko obrazaca).
- **Ime i prezime u svim oblicima baze:**
  - razdvojene kolone `Ime`, `Prezime` → polje "Ime i prezime" dobija `Luka Jovanović`, "Prezime i ime" dobija
    `Jovanović Luka`;
  - jedna spojena kolona (`Puno ime`, `Ime i prezime`, ćirilični `Презиме и Име`) → polja "Ime" i "Prezime" se
    razdvajaju; redosled odlučuje to koja je reč poznato ime (zaglavlje često laže), a tek onda redosled u zaglavlju;
  - naslov koji imenuje osobu ("Радник месеца", "Student", "Polaznik") dobija puno ime;
  - polje o srodniku ("Ime oca", "Prezime majke") se popunjava SAMO kolonom koja isto govori o srodniku, nikad
    imenom same osobe;
  - ako baza nema kolonu imena, polje se preskače (ne pada na sinonime).
- **PDF (AcroForm)** — čita prava formularska polja (`getFieldTree()`), popunjava ih i snima. Rade i
  Adobe LiveCycle (XFA) formulari (XFA sloj se uklanja da upisane vrednosti budu vidljive) i "zaključani"
  (enkriptovani) PDF-ovi (zaštita se skida pre snimanja). PDF bez formularskih polja pada na detekciju
  praznina po tekstu (`___`), isto kao `.docx`.
- **Dijakritici u PDF-u** — ugrađeni font polja često nema č, ć, đ (WinAnsi). Tada se u polje ugradi
  **Liberation Sans** (uključen u `src/main/resources/fonts/`, SIL OFL; izgled kao Arial, pokriva latinicu i
  ćirilicu) i vrednost se upisuje sa dijakriticima; veličina i boja teksta ostaju. Font se ugrađuje u celosti
  (ne kao podskup) — podskup se upisuje tek pri snimanju, a izgled polja se gradi pre toga. Tek ako ni to ne
  uspe, vrednost se upisuje bez dijakritika.
- **Imena generisanih fajlova** — uvek `<na šta se odnosi> - <šta je urađeno>`, bez vremenske oznake i bez "_"
  (podvlake i crtice iz naziva šablona postaju razmaci), a postojeći fajl se nikad ne pregazi (dobija " (2)", " (3)"…):
  - popunjeni obrasci (PDF i Word) idu u folder `<naziv šablona> - popunjeno` na Desktopu (npr. `Nalog Za Uplatu -
    popunjeno`), jedan fajl po osobi: `Luka Jovanović - Nalog Za Uplatu - popunjeno.pdf`;
  - izvod pretrage (Excel/Word): `<osoba ili grad iz upita> - izvod.xlsx` (npr. `Пожаревац - izvod.xlsx`); bez
    prepoznatog predmeta ime uzima naziv učitanog dokumenta;
  - spojeni obrasci: `<naziv obrasca> - spojeno.xlsx`; izmena Excela preko četa: `<naziv fajla> - dopuna.xlsx`;
    izvezen razgovor: `Papirco - razgovor.txt` (ili `<naziv dokumenta> - razgovor.txt` kad je prikačen samo jedan).
- **Koji šablon se popunjava** — uz učitan šablon o tome odlučuje usmerivač (vidi odeljak 1): prompt se odnosi na
  šablon ako sadrži glagol "napravi/popuni", pominje obrazac (naziv sa razmacima ili donjim crtama — "nalog za
  uplatu", "Nalog_Za_Uplatu" — u padežu, velikim slovima i bez dijakritika; opšte reči nalog/uplatnica/obrazac/
  formular/šablon; ili neki njegov **nadimak** — vidi odeljak 5), sadrži ukucane vrednosti polja, ili je gola osoba/
  uslov koji nađe redove ("Luka Jovanović", "Uplatnica za Luku"). Pitanja i izjave sa novim podacima ne popunjavaju
  šablon. Primeri koji svi popunjavaju nalog: "trebam nalog za uplatu za Luku Jovanovića", "Ajde napravi ono za
  Milana Nikolića", "Nalog Luke Jovanovića", "Uplatnica: Luka Jovanović", "da li možeš da napraviš uplatnicu za …",
  "Штампај налог за уплату за Луку Јовановића", "molim te, ako možeš, popuni nalog za …".

### 4a. Čitanje unazad iz popunjenog Word obrasca ("Zorka 1.1")
`form.DocxFormReader` radi suprotno od `Filler`/`DocxFormTemplates`-punjenja: iz VEĆ POPUNJENOG `.docx` primerka
jednog od 6 poznatih Word obrazaca (tabela iznad, oni sa `DocxFormTemplates` definicijom) izvlači nazad tačno one
vrednosti koje su upisane, poredeći ga sa ugrađenim praznim originalom na istoj strukturnoj poziciji (tabela/red/
kolona ili paragraf-sidro) — mnoge vrste polja samo DODAJU tekst ili delimično zamene deo paragrafa, pa se granica
između nepromenjenog teksta šablona i upisane vrednosti ne može odrediti bez originala za poređenje.

- **`DocxFormReader.detectTemplate(doc)`** — prepoznaje KOJI je od 6 poznatih obrazaca dati fajl (popunjen ili
  prazan, drugačije nazvan) tako što proveri koliki procenat sidara/polja tog obrasca postoji u dokumentu; vraća
  najbolje poklapanje ako je ≥ 70%. Ispravno prepoznaje svih 6 obrazaca kad im se da njihov sopstveni prazan original.
- **Čitanje po vrsti polja** — svaka od 11 vrsta (`CELL`, `CELL_APPEND`, `CELL_REGEX`, `CELL_YESNO`, `APPEND`,
  `AFTER_HEADING`, `REGEX`, `UNDERSCORE_ABOVE`, `UNDERSCORE_LINES`, `CHECK`, `REPLACE_PARAGRAPH`) ima svoju obrnutu
  logiku (diff prefiksa, diff regex-a naspram crta za popunjavanje, poređenje numeracije liste za kućice…).
  Paragraf/ćelija na koju se sidro odnosi se u popunjenom dokumentu traži i po **istoj apsolutnoj poziciji** kao u
  originalu kad sidro samo po tekstu više ne uspe da se nađe (npr. sidro "У _" za polje "mesto" namerno obuhvata deo
  prazne linije, pa posle popunjavanja više ne postoji doslovno u tekstu) — pozicija je pouzdana jer popunjavanje
  ne dodaje/uklanja paragrafe, samo menja tekst unutar njih.
- **Više praznina u istom paragrafu** (npr. "дана ___20__ године" — dan/mesec i godina u istom paragrafu, bez
  razdvajača) razrešava se poravnanjem statičkih delova teksta počev **od kraja paragrafa unazad**, da se izbegne
  da upisana vrednost slučajno sadrži isti kratak statički razdvajač (npr. dan="20").
- **Kućica (CHECK)** može da se pročita samo kao označena/neoznačena ("Da"/ništa) — tačan tekst koji ju je markirao
  (npr. "X" u bazi) se ne može povratiti, samo činjenica da je označena.
- **Provera tačnosti** — round-trip test: isti (već 100%-tačno dokazan) tok punjenja stvarnim redovima baze u svih
  6 obrazaca, pa čitanje popunjenog rezultata nazad i poređenje sa tačno onim što je upisano — **9806/9806** polja
  tačno (40 redova × 6 obrazaca, uz normalizaciju pisma za poređenje i posebno pravilo za kućice).
- **Spajanje promptom** — u modelu "Zorka 1.1" isto radi i tekstom u četu: "Spoji ove dokumente u eksel",
  "objedini obrasce u jedan excel", "prebaci sve ove fajlove u xlsx", "napravi excel od ovih obrazaca"
  (`PromptRouter.isMergeFormsRequest` — glagol spajanja, ili glagol pretvaranja + popunjeni obrasci/"ove dokumente",
  + reč Excel, tolerantno na ćirilicu, padeže i grešku u "excel/eksel/ekscel/exel"; ne aktivira se ni na jedan od
  7.199 primera korpusa namere, što proverava `PromptRouterTest`). Spaja SVE prikačene `.docx` fajlove. Kad prikačeni
  fajlovi nisu prepoznati popunjeni obrasci (npr. obična Excel baza), ista rečenica je izvoz pretrage
  ("izvezi sve iz Beograda iz ovog fajla u excel", "izvuci podatke iz dokumenta u excel"), ne spajanje. Od "Zorka 1.1" (i u svim novijim) broj prikačenih dokumenata (dugme "+") **nije ograničen** (u
  starijim modelima ostaje 3); u "Zorka 1.0" prompt samo javlja da treba izabrati "Zorka 1.1". Sopstvene fraze se uče
  komandom `/nauci <fraza> = spoji u excel` (npr. `/nauci saberi mi to = spoji u excel`) — čuvaju se kao alias u
  aktivnom modelu, pa posle toga svaki prompt koji sadrži tu frazu spaja obrasce.
- **Spajanje više popunjenih primeraka u Excel** — dok je aktivan model "Zorka 1.1" ili noviji (vidi "Pokretanje" gore),
  kartica "Popuni formular" prevlačenjem ili izborom **više fajlova istog obrasca odjednom** umesto učitavanja
  jednog praznog šablona pokreće `AppWindow.loadFilledFormsAndExport`: svaki fajl se prepozna (`detectTemplate`),
  pročita nazad (`DocxFormReader.read`) i spoji u jedan `.xlsx` (`Filler.exportExcel`) — zaglavlja su nazivi polja
  obrasca, svaki red jedan fajl. Fajl koji nije prepoznat, ili je drugačiji obrazac od ostalih, se preskače uz
  poruku u četu, ne prekida ceo posao.

### 5. Gotovi šabloni (desni panel)
Panel "ČESTI ŠABLONI" sadrži šablone ugrađene u aplikaciju (`src/main/resources/templates/`); klik na red učitava
šablon u karticu "Popuni formular". Šabloni **ne ulaze u istoriju fajlova**. Panel se skroluje, a tačka i oznaka
tipa pokazuju vrstu fajla (crveno PDF, plavo Word, zeleno Excel). Novi šablon se dodaje tako što se fajl stavi u
`templates/` i doda jedan red `addTemplateEntry(...)` u `buildTemplatesPanel()`.

Ugrađeno je 10 šablona (zvanični obrasci) i **svih 10 se popunjava**; svaki ima bazu podataka (`Desktop\Data\01…08`, list
"Polje u obrascu" u svakoj bazi kaže koja kolona ide u koje polje):

| Šablon | Tip | Kako se popunjava |
|---|---|---|
| Nalog za uplatu | PDF | 12 polja formulara mapirana u labele; vrednosti iz baze i ukucane (vidi dole) |
| Priznanica – republička taksa i troškovi posebne usluge | PDF | 15 polja (`TextField1[0..14]`) mapirano u labele (DKP, broj, datum, ime i prezime, konzularna usluga, tarifni broj/iznos za odeljke A i B, član 10 i 11, ukupno, potpis službenog lica); iznosi u formatu novca, "ukupno" sa valutom |
| Zahtev – informacije od javnog značaja | DOCX | organ vlasti, 7 kućica (☒ za izabrane opcije), opis tražene informacije po redovima, podaci tražioca ispod crta, mesto/datum |
| Zahtev – informacije o lokaciji | DOCX | datum, podaci podnosioca, parcela/opština/namena u tabelama, Da/Ne za ostale podatke |
| Prijava na javni konkurs 2025 | DOCX | 11 polja tabele + datum |
| Predlog programa | DOCX | 161 polje: tabele, tekstualni odeljci ispod naslova, tabele troškova (aktivnosti, organizacioni, ostali, ukupno) i vremenski plan (X) |
| Prijava – učeničke zadruge 2024 | DOCX | 14 polja tabele + datum |
| Predlog projekta – učeničke zadruge 2024 | DOCX | 30 polja: podaci zadruge, projekat, dugi tekstovi ispod naslova, oprema, iznosi |
| Javni poziv – učeničke zadruge 2024 (budžet) | XLSX | 30 ćelija: podnosilac, naziv programa, 5 stavki troškova × 5 kolona, zbirovi; brojevi se upisuju kao brojevi |
| Diploma – radnik meseca | DOCX | prazna polja `___` |

Položaj svakog polja u Word/Excel obrascima definiše `form.DocxFormTemplates` (vrste: ćelija tabele, dodavanje na kraj
paragrafa, prvi prazan red ispod naslova, zamena crta `____` u paragrafu, crta iznad natpisa, više redova crta, kućica,
Da/Ne, zamena celog paragrafa), a upisuje ih `form.DocxFormFiller` (čuva font ćelije, kućice su znaci liste pa se
za izabrane pravi kopija numeracije sa ☒, ćirilični obrazac dobija ćirilične vrednosti). Excel obrazac upisuje
`Filler.fillXlsxBytes`. Provera: za svaki red svake baze (ukupno 2.900+ redova, 77.000+ polja) popunjen fajl se ponovo
otvori i proveri se da je svaka vrednost upisana tačno na svoje mesto — 100%.

Napomene: polje čija je kolona u redu prazna ostaje prazno (ne popunjava se "sličnom" kolonom); ako se ista osoba
javlja u dve kolone (npr. uplatilac i blagajnik) a nijedan red ne zadovoljava obe, traži se u bilo kojoj (ILI).

**Nalog za uplatu** (`Nalog_Za_Uplatu.pdf`, Obrazac br. 1) — PDF sa besmislenim imenima polja (`Z3[0]`…)
mapiran je u čitljive labele (`form.PdfTemplateFields`): uplatilac, svrha uplate, primalac, šifra plaćanja, valuta,
iznos, račun primaoca, model, poziv na broj, mesto i datum prijema, potpis uplatioca, datum plaćanja. Polja se
**sastavljaju iz više kolona** preko šablona vrednosti (`{Kolona}` = vrednost kolone, `\n` = novi red, redovi bez
podataka se izostavljaju):

| Polje | Sastav |
|---|---|
| uplatilac | `{Ime uplatioca} {Prezime uplatioca}` + novi red `{Adresa uplatioca}` |
| primalac | `{Naziv primaoca}` + novi red `{Adresa primaoca}, {Poštanski broj} {Mesto primaoca}` |
| mesto i datum prijema | `{Mesto uplate}, {Datum uplate}` |
| iznos | `{Iznos\|novac}` — srpski format novca: `5000` → `5.000,00` (prepoznaje i `5,000.00`, `1234,5`, `150000 RSD`) |

**Nadimci šablona** — `PdfTemplateFields.aliasesFor(...)` navodi druge nazive kojima korisnik zove šablon. Za
Nalog za uplatu to su "uplatnica", "uplatni nalog" i "nalog za plaćanje", pa "uplatnica za Vuka Stefanovića"
radi i bez glagola i bez punog naziva. Korisnik može da doda i sopstveni nadimak bez menjanja koda:
`/nauci račun = nalog za uplatu`.

Novi šabloni se dodaju u `PdfTemplateFields` (mapa labela → polje, plus opcioni šabloni vrednosti i nadimci) i u
`buildTemplatesPanel()` u `AppWindow`.

### 6. Uređivanje Excel podataka
- **Popunjavanje prazne ćelije** postojeće osobe (prepoznate po imenu i/ili drugim poznatim vrednostima, i u
  padežu — "Luki Jovanoviću je plata 5000") — nikad se ne pregazuje već upisana vrednost.
- **Dodavanje novog reda** za osobu koja još ne postoji u tabeli, poravnato sa postojećim zaglavljima.
  Ime i prezime se upisuju u **nominativu** iako su ukucani u padežu ("Dodaj Petra Petrovića iz Niša" →
  `Petar | Petrović | Niš`). Prepoznaju se završeci prezimena (-ića/-iću/-ićem, -skog/-skom), a imena iz
  ugrađene liste od ~150 čestih imena plus imena već prisutna u koloni `Ime`; nejasan slučaj razrešava oblik
  prezimena ("Aleksandru Simić" → Aleksandra, "Aleksandru Simiću" → Aleksandar). Ime ukucano bez dijakritika
  ostaje bez njih. Nepoznato ime ostaje onako kako je ukucano (`utils.NameNormalizer`).
- **Tabela sa jednom kolonom za ime** (`Puno ime`, `Ime i prezime`, `Prezime i ime`) — ime i prezime se upisuju
  zajedno, u redosledu koji već koriste postojeći redovi te kolone.
- **Dodavanje potpuno nove kolone** preko eksplicitne sintakse `Kolona = Vrednost` u izjavi (npr.
  `"Marko Markovic, Firma = Microsoft"`) — omogućava i unos vrednosti koje se još ne nalaze nigde u tabeli.
  Ime nove kolone može imati najviše 3 reči; ako je tekst ispred "=" duži i ne završava se nazivom postojeće
  kolone, dodela se ignoriše (cela rečenica ne može postati naziv kolone). Ako se tekst ispred "=" završava
  postojećom kolonom, koristi se ta kolona ("… sa ID = 5" → `ID`).
- Radi bez obzira da li je rečenica klasifikovana kao EXTRACT_INFORMATION ili FILL_FORM.
- **Kontinuitet sesije** — prva izmena pravi `<naziv fajla> - dopuna.xlsx`; svaka sledeća
  izmena u istoj sesiji ažurira TAJ isti fajl umesto da pravi nov svaki put. Učitavanje drugog fajla resetuje
  ovaj kontinuitet.

### 7. Učenje / personalizacija
Sve posebne komande (ne obični prompt) počinju sa `/`, isto kao slash-komande u čet aplikacijama:
- `/nauci <reč>` — nauči model da je "reč" entitet koji je promašio.
- `/nauci <nadimak> = <vrednost>` — dodaj alias/nadimak (npr. da "prestonica" znači "Beograd", ili da "račun"
  znači "nalog za uplatu", pa se učitani šablon prepoznaje i pod tim nazivom). Ako alias već postoji sa drugom
  vrednošću, aplikacija upozorava pre pregazivanja. Alias utiče samo na poklapanje reči u upitu — ne pravi
  naredbu (zato "napravi uplatnicu = popuni" nije potrebno: "Napravi…" je već naredba za popunjavanje).
- Stanje modela (intenti, entiteti, aliasi) se čuva na disk i ostaje između pokretanja.

### 7a. Dnevnik učenja i regresioni test ("Zorka 1.6")
- **Strukturirano tumačenje upita** (`agent.ParsedQuery`): pretraga je podeljena na dva koraka — *tumačenje*
  (`TableQuery.planTable`: uslovi kolona = vrednost, negacija, brojni opseg, agregat, kolone za prikaz, pre čitanja ijednog
  reda) i *izvršavanje* (`TableQuery.executePlan`). Tumačenje cele rečenice (npr. `prosek kolone „Plata“ · uslovi: Grad = Beograd ·
  rezultat: u Excel`) se upisuje u dnevnik učenja i u `logs/`; u četu je od odeljka 7k samo konačan odgovor.
- **Dnevnik učenja** (`learning-log.tsv`, lokalno, otvara se u Excelu; `agent.LearningLog`): svaki odgovor na "Da li je
  ovo bilo uspešno odrađeno?" je jedan red — vreme, model, upit, prikazana namera, Da/Ne, ispravna namera, razlog,
  tumačenje i status (`AKTIVNO` = lekcija, `BELESKA` = samo zabeleženo, `ODBIJENO` = odbio regresioni test,
  `ZABORAVLJENO`). Pri prvom pokretanju se stari `feedback.tsv` jednom uveze.
- **Model = korpus + dnevnik**: model namere se pravi iz ugrađenog korpusa, pa aktivnih lekcija redom
  (`agent.Learner.rebuildIntent`); model pamti otisak lekcija od kojih je napravljen i pravi se iznova kad se dnevnik
  promeni. Zato nova verzija korpusa više **ne briše** naučeno, a svaka lekcija se može poništiti.
- **Lekcija koja se zaista primi**: sa ~7000 primera u korpusu jedan primer retko promeni odluku Naive Bayes-a, pa se
  lekcija ponavlja (najviše 20 puta) dok model ne odgovori tom namerom na baš taj upit. Ako ni tada ne uspe, asistent to
  kaže umesto "Naučeno".
- **Regresioni test** (`Learner.tryLearn`): nova lekcija se prvo isproba na kopiji modela i prihvata samo ako model posle
  nje nije lošiji na regresionom skupu = **zlatni skup** (`resources/training/golden-intent.tsv`, 50 upita koje model
  nije video u treningu) + ranije potvrđene lekcije. Odbijena lekcija se beleži kao `ODBIJENO`, uz primere koje bi
  pokvarila.
- **Komande**: `/provera` (tačnost na zlatnom skupu i na lekcijama, sa greškama), `/nauceno` (lista lekcija),
  `/zaboravi <deo upita>` (briše lekciju i pravi model iznova). Na starijim modelima se odgovori i dalje beleže i uče,
  ali bez regresionog testa i bez ovih komandi.
- Mera tačnosti je namera kakvu korisnik vidi (`AIModel.predictIntent`: klasifikator + pravilo agregatne reči). Model
  treniran samo korpusom: **44/50 (88%)** na zlatnom skupu — JUnit test ne dozvoljava pad ispod toga.

### 7b. Kontekst reči, pitanje samo kad je nesiguran, karantin ("Zorka 1.7")
- **Obeležja** (`AIModel.featureSet`, čuva se uz model — stariji modeli rade kao i pre): za nameru, pored pojedinačnih
  reči, i **parovi susednih reči** ("u_excel", "vise_od", "na_ime") i **koreni reči** (prvih 5 slova:
  "napravi/napravim/napraviti"); za entitete i **završetak reči** (2 i 3 slova) — u srpskom završetak nosi padež
  ("-u" mesto u lokativu, "-ića" prezime u genitivu), pa se prepoznaje i mesto/ime koje model nikad nije video, i
  malim slovom ("ko radi u zrenjaninu").
- **Izmereno** (svako obeležje posebno, isti korpus; namera na zlatnom skupu, entiteti na zlatnom skupu entiteta
  `resources/training/golden-entity.tsv`, 40 rečenica sa drugim imenima i mestima nego u korpusu):

  | Obeležja | Namera (zlatni skup) | Entiteti F1 |
  |---|---|---|
  | samo reči (Zorka 1.0–1.6) | 44/50 | 95,2% |
  | + parovi reči + koreni | **47/50** | 95,2% |
  | + završeci reči | 44/50 | **99,1%** |
  | + sledeća reč | 44/50 | 96,3% (lošije — nije uključeno) |
  | + oblik reči (cifre, dužina) | 44/50 | 96,2% (uz završetke ne dodaje ništa — nije uključeno) |
  | **Zorka 1.7** (parovi + koreni + završeci) | **47/50** | **99,1%** |

  Petostruka unakrsna provera nad korpusom za nameru: 91,9% → 92,4% (korpus je generisan iz šablona, pa je ovo
  manje osetljiva mera od zlatnog skupa). Korpus entiteta je proširen (v2, 82 rečenice) jer sa 30 rečenica bogatija
  obeležja nisu imala iz čega da uče; to je podiglo i starije modele (F1 90,6% → 95,2%). Zlatni skupovi su mali (50
  upita, 55 entiteta), pa su razlike od 1–2 primera orijentacione.
- **Pitanje samo kad je nesiguran** (`Learner.needsConfirmation`): "Da li je ovo bilo uspešno odrađeno?" se prikazuje
  kad je verovatnoća najverovatnije namere ispod 0,99, kad je prikazanu nameru odredilo pravilo suprotno klasifikatoru,
  ili kad upit nema nijednu poznatu reč. Inače se prikazuje samo dugme **"Nije dobro?"** (isti tok ispravke). Prag je
  izmeren: model pita posle ~9% odgovora na korpusu i ~26% na novim formulacijama, a to obuhvata ~62% odnosno ~80%
  grešaka (Naive Bayes je preterano samouveren, pa je prag visok).
- **Karantin** (`AIModel.observeEntity`): reč koju asistent sam pokupi iz popunjenog polja ("Zorka 1.3") postaje
  trajni entitet tek posle 3 viđenja, ili odmah ako postoji u učitanim podacima; `/nauci` i dalje uči odmah. `/nauceno`
  prikazuje i reči na čekanju.

### 7c. Brzina i struktura koda (Faza 3)
- **Brzina pretrage**: merenje (JFR profajler) na tabeli od 2000 redova i 10 kolona pokazalo je da skoro svo vreme
  odlazi na poređenje svake ćelije sa upitom — pri svakom poređenju se iznova normalizovala ista ćelija i iznova
  kompajlirao isti regularni izraz. Sada (`agent.TextCache`, `ValueMatcher`):
  - normalizovan oblik ćelije, njene reči, padežni oblici reči i kompajlirani izrazi računaju se **jednom** i pamte;
  - pre regularnog izraza ide brza provera "da li se vrednost uopšte pojavljuje u upitu" (ogromna većina ćelija ne);
  - vrednost koja se u tabeli ponavlja (grad, ime, Da/Ne) poredi se sa upitom jednom po pretrazi, ne hiljadama puta.

  | 20 upita × (pretraga + izvoz + "da li upit pominje podatke" + izmena tabele), 2000 redova | Vreme |
  |---|---|
  | pre | 11,4 s (~570 ms po upitu) |
  | posle | ~1,0–1,2 s (~50–60 ms po upitu) — **~10× brže** |

  Rezultati su **identični** pre i posle (upoređeno na istih 20 upita nad 2000 redova i na 36 upita sa obe vrste
  obeležja), jer se pamte samo čiste funkcije teksta.
- **Podela `AIModel`** (2890 → 718 redova): `AIModel` sada čuva samo ono što se uči i snima (Naive Bayes brojači, aliasi,
  naučene reči) i daje javni ulaz; ostalo je u klasama bez stanja: `ValueMatcher` (poređenje reči/vrednosti uz padeže
  i pisma), `TableQuery` (tumačenje i izvršavanje upita nad tabelom), `TableEditor` (izmena Excel tabele iz rečenice),
  `FormFieldMatcher` (polja obrasca → kolone baze). One nisu deo snimljenog modela (`transient`, prave se pri učitavanju),
  pa su **postojeći `.bin` modeli i lokalne kopije i dalje upotrebljivi** bez ikakve konverzije (provereno: učitavanje,
  kopija i snimi-učitaj daju iste rezultate).
- **Podela `AppWindow`** (3287 → 2929 redova): učenje iz povratne informacije i komande `/provera`, `/nauceno`, `/zaboravi`
  su u `ui.LearningController` (sa prozorom komunicira samo preko malog `Host` interfejsa), a meni komandi u
  `ui.SlashCommandMenu`. Ostatak prozora (obrada prompta, fajlovi, šabloni) je i dalje u `AppWindow`.

### 7d. Sopstveni vektori reči ("Zorka 1.8")
- **Šta je to**: svaka reč je tačka u prostoru od 48 dimenzija, a reči sličnog značenja su blizu: "zarada" ~ "plata"
  (0,84), "razlog" ~ "svrha" (0,85), "đaka" ~ "učenika" (0,87), "mejl" ~ "imejl"/"elektronska". Oblik koji nije bio u
  treningu ("zaradama", "prebivalištu") dobija vektor iz svojih delova (n-grama slova).
- **Sopstveni, bez tuđih podataka i licence**: metoda je objavljena i ovde je sopstvenom implementacijom u Javi
  (`agent.VectorTrainer`): skip-gram sa negativnim uzorkovanjem (Mikolov i dr., 2013) i delovi reči (Bojanowski i dr.,
  2017) — u radu se citiraju kao metode, kao i svaki algoritam. Tekst za trening je **samo iz ovog projekta**: ugrađeni
  korpus upita i domenski tekst `resources/training/domain-text.txt` (~180 rečenica o platama, adresama, kontaktima,
  poslovima, uplatama i školama, napisanih za projekat; reči istog značenja stoje u istim kontekstima, a različiti pojmovi
  namerno ne dele iste okvire rečenica). Nema preuzimanja, nema spoljnog skupa podataka.
- **Ponovljivo**: trening je determinističan (fiksno seme) — `java agent.VectorTrainer src/main/resources/vectors/papirco-vectors.bin`
  pravi bajt-identičan fajl (≈1,6 MB, 1161 reč, ~6 s); JUnit test to proverava.
- **Podešavanje bez gledanja u test**: parametri (udeo cele reči 0,3, domenski tekst ×10, 12 epoha, centriranje
  vektora po Mu i Viswanath, 2018) i prag sličnosti 0,50 izabrani su na **razvojnom** skupu parova srodnih/nesrodnih reči
  (AUC 0,88 → 0,985); izbor kolone razvijan je na razvojnom skupu `dev-columns.tsv`, a konačne mere su na skupovima
  napisanim **posle** toga.
- **Gde se koristi i izmereno** (Zorka 1.7 → 1.8):

  | Upotreba | Test skup | Zorka 1.7 | Zorka 1.8 |
  |---|---|---|---|
  | Brojna kolona za agregat/opseg ("prosečna zarada" → Plata, "najveća svota" → Iznos) | `golden-aggregates.tsv`, 17 upita | 10/17 | **12/17** |
  | Namera: kad je Naive Bayes nesiguran (< 0,99), glasa 5 rečenica najsličnijeg značenja | zlatni skup namere, 50 upita | 47/50 | **48/50** |
  | Namera, petostruka unakrsna provera nad korpusom | korpus | 91,2% | **92,4%** |
  | "Da li upit pominje podatke" (da ne kaže "Nisam siguran" za "kolika je zarada Ane") | — | — | uključeno |

- **Izmeren i NEuključen**: biranje kolone za prikaz po značenju. Na test skupu `golden-columns.tsv` (42 upita, napisan
  posle razvoja) davalo je 18/42 → 20/42 tačnih, ali i **16 umesto 10 pogrešno izabranih kolona** — pogrešna kolona sakriva
  prave podatke (bez izbora se prikazuju sve kolone), pa se za prikaz kolone i dalje koriste samo reči, padeži i sinonimi.
  Razlog: vektori su učeni nad ~67.000 reči uskog domena, pa i opšte reči ("radnika", "novca") budu blizu nekom nazivu
  kolone. Više domenskog teksta bi ovo popravilo.
- **Usput ispravljena greška** (važi za sve modele): kolona "Broj računa" se tretirala kao iznos, pa je "najmanja uplata"
  računata nad brojem računa; sada je to oznaka kao ID ili JMBG ("Iznos računa" ostaje iznos).
- **Nije urađeno iz prvobitnog plana faze 4**: sekvencijalni označivač entiteta (CRF) — prepoznavanje imena i mesta je već
  F1 99,1% na zlatnom skupu, pa nema merljivog prostora za poboljšanje; svođenje na osnovni oblik reči (rečnik) — zahteva
  spoljni rečnik (srLex), a padeže već pokrivaju pravila i delovi reči u vektorima.

### 7e. Analitička pitanja i kontekst podataka ("Zorka 1.9")
Pretraga redova (odeljak 2) odgovara na "prikaži / ko / koliki je prosek", ali ne i na pitanja koja traže **računanje
preko redova i kolona**. Trening su bila korisnikova pitanja nad rezultatima izbora (RIK, 8.393 biračka mesta,
kolone `upisani_biraci`, `glasali_biraci`, `lista_1` … `lista_30`, nazivi ćirilicom); Zorka 1.8 je na njih tačno
odgovarala na 1 od 12. Zorka 1.9 dodaje (`agent.Analytics`):

| Pitanje | Šta radi |
|---|---|
| "Na koliko mesta je lista_1 dobila između 100 i 300 glasova?" | **brojanje** redova (ili grupa) sa uslovom |
| "Na koliko mesta je lista Aleksandar Vučić pobedila?" | **pobede**: kolona je najveća među srodnim kolonama (`lista_1`…`lista_30`) |
| "Koliki procenat glasova je osvojio Aleksandar Vučić?" | **udeo** kolone u zbiru srodnih kolona |
| "Na kojoj opštini je izašao najmanji procenat glasača?" | **izračunata mera** (izlaznost = `glasali_biraci / upisani_biraci`), po grupi kao količnik zbirova |
| "U kom okrugu/opštini je dobio najveći broj glasova?" | **grupisanje** (više grupa odjednom preko "/") i **kontekst razgovora** ("dobio" = lista iz prethodnog pitanja) |
| "Sortiraj rang listu po broju glasova/po opštinama/za svako biračko mesto" | **rang lista** srodnih kolona, ukupno i po grupi/redu |
| "Ko je pobedio u svakom okrugu?", "Ko je drugi po broju glasova?" | **pobednik** i n-to mesto |
| "Kolika je razlika između lista_1 i lista_3?" | **razlika** (glasovi i procentni poeni) |
| "Kolika je izlaznost u Beogradu u odnosu na celu Srbiju?" | uslov po grupi ("u Beogradu", "u Vojvodini") i **poređenje sa celom tabelom** |
| "Na koliko mesta niko nije glasao?", "Koja biračka mesta imaju izlaznost manju od 20%?" | nula i brojni uslov nad merom, i kod prikaza |

- **Kontekst** (`agent.DataContext`): značenje kolona nije upisano u kod. **Paket konteksta**
  `resources/context/izbori.tsv` (napisan za projekat) kaže šta je red ("biračko mesto" → `bm_naziv`), po čemu se grupiše
  (opština, okrug), koje se mere računaju ("izlaznost", "odziv", "procenat glasača" → količnik) i kako se zove kolona
  ("Aleksandar Vučić" → `lista_1`, potvrdio korisnik). Paket se uključuje **samo** kad tabela ima njegove kolone.
  Reči se porede po korenu (padeži: "opštini/opštinama", "okrugu/okruzima"), pa jedan red pokriva sve oblike.
- **Učenje iz razgovora**: ime koje agent ne zna ("Koliki procenat je osvojio Dragan Đilas?") → "Ne znam koja kolona je
  „Dragan Đilas”. Ako je to npr. lista_2, napiši: „lista_2 je Dragan Đilas” i zapamtiću." Izjava `lista_3 je <ime>`
  ili nova mera `aktivnost je glasali_biraci / upisani_biraci` upisuje se u `kontekst.tsv` (lokalno) i važi odmah.
- **Kontekst razgovora**: pitanje bez subjekta ("U kom okrugu je dobio najviše glasova?") odnosi se na listu iz
  prethodnog pitanja — ali ne kad pitanje pominje novo, nepoznato ime, ni kad baš pita "ko/koja lista".
- **Podaci kakvi jesu**: odgovor je na pismu pitanja (latinično pitanje nad ćiriličnim podacima → latinica); red sa više
  glasalih nego upisanih (300%, bez naziva — greška u izvornim podacima) se ne uzima za "najveću izlaznost" nego se
  navodi ("Izostavljeno 1 … verovatno greška u podacima"); red bez opštine nije "opština bez imena". U čet ide do 15 redova,
  ceo spisak sa "… u excel".
- **Obične tabele** (bez paketa konteksta) ostaju kakve su bile, osim brojanja ("Koliko zaposlenih ima platu veću od
  100000?" → broj), proseka/zbira po grupi ("Prosek plata po gradovima") i sortiranja. Provereno nad 314 upita iz
  postojećih skupova na tabelama zaposlenih i uplata: različito je samo ta 3 odgovora (namerno).
- **Namera**: Zorka 1.8 je 4 od 62 analitička pitanja svrstavala u "popuni obrazac" (u prozoru bi to moglo da doda red u
  tabelu). Zorka 1.9 je dotrenirana sa 96 analitičkih primera (32 pitanja, sa i bez uvodnih reči;
  `IntentCorpus.analyticsExamples`, samo za modele sa analitikom, različiti od test pitanja) i analitičko pitanje se u
  prozoru uvek vodi kao pitanje: 0/62 "popuni obrazac",
  a zlatni skup namere ostaje 48/50.
- **Izmereno** (`resources/training/*-analytics.tsv`, nad RIK.xlsx; poredi se tumačenje i odgovor):

  | Skup | Šta je | Prvo pokretanje | Posle ispravki |
  |---|---|---|---|
  | `analytics-questions.tsv` | 12 korisnikovih pitanja (trening) | — (Zorka 1.8: 1/12) | **12/12** |
  | `heldout-analytics.tsv` | 30 novih pitanja, napisana pre podešavanja | **24/30** | 30/30 |
  | `heldout2-analytics.tsv` | 20 novih pitanja, napisana posle podešavanja na prvom skupu | **11/20** | 20/20 |

  Pošten broj za pitanja koja agent nije video je **prvo pokretanje** (24/30 i 11/20): posle ispravki ti skupovi više nisu
  neviđeni. Promašaji drugog skupa su bili opšte mogućnosti koje su zatim dodate (razlika, n-to mesto, "niko nije", uslov
  pri prikazu, poređenje sa celinom, region iz više okruga) i jedan pad programa (prikaz po redovima kod procenta), ne
  posebni slučajevi za ta pitanja. U drugom skupu je jedno očekivanje bilo pogrešno ("niko nije glasao" — 53, ne 10;
  provereno brojanjem) i ispravljeno je uz napomenu u fajlu.

### 7f. Značenje kolona bez paketa konteksta ("Zorka 2.0")
Zorka 1.9 razume izborne rezultate zato što je za njih napisan paket konteksta; nad drugim tabelama je umela samo
brojanje, sortiranje i prosek/zbir po grupi. Zorka 2.0 sama pravi pojmove za **svaku** tabelu koja nema paket
(`agent.ColumnSense`):

- **Uloga kolone iz vrednosti**: brojna kolona je **mera**; tekst sa ponovljenim vrednostima je **grupa** (Sektor, Grad,
  Kupac, Status); tekst skoro bez ponavljanja je **naziv reda** (Ime + Prezime se prikazuju zajedno, Adresa, Naziv
  artikla); broj dokumenta ili šifra (`Broj fakture`, `Šifra`, `Broj računa` sa 9 cifara) se ne sabira i ne prosečuje;
  datumi se preskaču.
- **Reči iz naziva kolone**, uz razvijene skraćenice ("Kol." → količina, "Jed. cena" → jedinična cena, "Naziv art." →
  artikal, "Kat." → kategorija), pa "Kolika je prosečna cena artikla?" ne bira kolonu "Kol." zbog reči "Kolika".
- **Opšti rečnik** `resources/context/znacenja.tsv` (napisan ručno za projekat, bez preuzetih izvora; 45 pravila):
  sinonimi ("zarađuje/primanja" → plata, "promet/prihod/potrošio" → iznos, "komada/prodato/na stanju" → količina,
  "bodova" → ESPB), pridevi koji znače najviše/najmanje ("najstariji", "najmlađi", "najskuplji", "najjeftiniji",
  "najbolji/najlošiji prosek", "najnoviji" za godište, "najjači" za snagu), nazivi reda za brojanje ("zaposlenih",
  "faktura", "artikala", "studenata", "uplata") i šta je "najveći red" ("najveća faktura" = najveći iznos, "najveća kuća"
  = kvadratura). Pravilo važi za kolonu samo kad ostale reči naziva samo dopunjuju ključ ("Cena po komadu", "Snaga (KS)"),
  ne i kad menjaju značenje ("Godina studija" nije starost, "Status" nije "staž", "Proizvod" nije "proizvođač").
- **Vrednost po osobi/komadu se po grupama prosečuje**, a iznos sabira: "U kom gradu su najveće plate?" → prosek plate
  po gradu (Beograd), "Koji kupac je potrošio najviše?" → zbir iznosa po kupcu. Jednina ("U kom gradu je najveća
  plata?") pita gde je pojedinačna najveća plata i ostaje običnoj pretrazi, kao i do sada.
- **Opšte dopune**: "nije plaćeno" → vrednost "Neplaćeno"; redni broj ispred mere ("na prvoj godini" → Godina studija =
  1); "Koliko <reč koju ne zna> košta više od 300000?" broji redove; "Ukupan" je "ukupno"; reč iz naziva kolone
  ("minimalne zalihe") nije "najmanja"; vrednost iz upita ne sme biti mnogo duža od reči u tabeli ("marketingu" nije
  "Marko").
- Tabela **sa** paketom konteksta (izbori) ne dobija izvedene pojmove — izborna pitanja daju iste odgovore kao u 1.9.

Izmereno nad šest izmišljenih tabela (`AutoTables` u testovima; zaposleni, fakture, studenti, magacin sa skraćenim
nazivima kolona, nekretnine, automobili; pitanja u `resources/training/auto-*.tsv`):

| Skup | Šta je | Zorka 1.9 | Zorka 2.0 prvo pokretanje | Posle ispravki |
|---|---|---|---|---|
| `auto-questions.tsv` | 40 pitanja nad 4 tabele (podešavanje) | 21/40 | — | **40/40** |
| `auto-heldout.tsv` | 30 pitanja, napisana pre podešavanja | 16/30 | **26/30** | 29/30 |
| `auto-heldout2.tsv` | 20 pitanja nad **dve nove vrste tabela** (nekretnine, automobili) za koje rečnik nije pisan | 10/20 | **14/20** | 19/20 |

Pošten broj za nepoznata pitanja je prvo pokretanje (26/30 i 14/20). Ispravke posle prvog skupa su opšte ("marketingu"
≠ "Marko", redni brojevi); posle drugog su delom **novi rečnik** (godište, kvadratura, kilometraža, snaga — tih vrsta
tabela pre nije bilo) i opšte pravilo za "koliko <nepoznata reč>" uz brojni uslov. Preostali promašaji su stvarna
ograničenja: poređenje dve kolone u istom redu ("artikli ispod minimalne zalihe") i "vrednost" kad se ta mera zove
Cena. "Koliko duguje Beta Trade?" se ne računa (rečnik ne zna da je dug = neplaćene fakture), nego obična pretraga
prikaže fakture tog kupca sa statusom.

Bez pogoršanja: 314 upita iz postojećih skupova nad tabelama zaposlenih i uplata — 25 odgovora je drugačije, i svi su
isti ili bolji (broj umesto spiska redova, "najveća primanja" → Plata umesto pogrešnog reda, naslov "zaposleni/uplata"
umesto "red"); izborna pitanja 62/62; zlatni skup namere 48/50; analitička pitanja se u prozoru nikad ne vode kao
"popuni obrazac". Provereno i u pravom prozoru (Excel zaposlenih i faktura, izvoz u Excel).

### 7g. Priprema za komercijalnu upotrebu — Faza 2 (tehničko sređivanje)
- **Sopstveni format modela** (`agent.ModelFile`). Model je ranije čuvan Java serijalizacijom — učitavanje takvog fajla
  može da napravi bilo koji objekat iz programa, pa podmetnut `.bin` može da izvrši kod. Sada fajl sadrži samo brojeve i
  tekst: `PAPIRCO-ZORKA` · verzija formata · dužina · sadržaj · SHA-256. Oštećen, skraćen ili tuđ fajl se odbija sa
  porukom; fajl iz novije verzije programa kaže da treba instalirati noviju verziju; veličina fajla, tekstova i broja
  stavki je ograničena; snimanje ide preko privremenog fajla (prekinuto snimanje ne ostavlja polovičan model); isti
  model uvek daje iste bajtove. Svih 12 modela u `models/` je prevedeno — **0 razlika** u nameri i prepoznatim imenima
  na 7.439 rečenica po modelu. Stari `.bin` (npr. korisnikov `ai-model.bin`) se i dalje učitava, ali samo kroz filter
  koji dozvoljava klase od kojih je model zaista sastavljen; sve ostalo se odbija pre nego što se napravi.
- **Greške i dnevnik** (`utils.AppLog`): korisnik vidi kratak razlog na srpskom i oznaku greške ("Greška pri učitavanju
  dokumenta: fajl nije ispravan Excel dokument (…). Detalji su u logs/papirco-0.log (oznaka E-1812-1)."), a sve detalje
  (stack trace, verzija Jave i sistema, veličina učitanih fajlova) beleži `logs/papirco-0.log` (najviše 3 fajla po
  1 MB, ništa se ne šalje nikuda). Programske greške se ne prikazuju sirovo ("neočekivana greška u programu"); svaka
  neuhvaćena greška na bilo kojoj niti završi kao poruka u četu.
- **Veliki Excel fajlovi** — izmereno pre i posle:

  | Redova (fajl) | Ranije (ceo fajl u memoriji) | Sada (čitanje u toku) | Analitička pitanja | Obična pretraga |
  |---|---|---|---|---|
  | 100.000 (4 MB) | treba > 512 MB memorije | 3,6 s, radi i sa 256 MB | 0,1–0,4 s | ~1,4 s |
  | 300.000 (12,5 MB) | ne radi (POI odbija fajl) | 6,8 s, 512 MB | 0,3–1,8 s | ~6 s |
  | 1.000.000 (42 MB) | ne radi | 20 s, 1,5 GB | 1–6 s | ~16 s |

  `.xlsx` od 1 MB naviše se čita u toku (POI SAX čitač, bez novih biblioteka) — provereno da daje **istu tabelu** kao
  stari put na RIK.xlsx (8.393 reda), tabelama zaposlenih i faktura i fajlu od 100.000 redova. Manji fajlovi ostaju na
  starom putu (on formulu prikazuje kao tekst formule, čitanje u toku kao izračunatu vrednost). Fajl veći od 100 MB se
  odbija sa porukom, a preko 300.000 redova prozor upozori da odgovori mogu da traju do 15 s.
- **Automatski testovi na GitHub-u** (`.github/workflows/tests.yml`): `mvn test` na Windows-u i Linux-u pri svakom push-u
  i pull request-u; izveštaj testova ostaje 14 dana. Provereno lokalno pravim Maven-om 3.9.9: 78/78.
- **Druga podela `AppWindow`** (2950 → 2505 redova): istorija fajlova je u `ui.HistoryController`, panel "Česti šabloni"
  (sopstveni šabloni, uvoz/izvoz `.papirco-template`) u `ui.TemplatesPanel`; obe sa prozorom komuniciraju preko malog
  `Host` interfejsa, kao `LearningController`. Ponašanje je isto (provereno u pravom prozoru: istorija se obnavlja sa
  diska, paneli i dugmad su na mestu).

### 7h. Novi modeli na Qwen-u — Faza 1 (osnova)
Tri nova modela u meniju modela, posle klasičnih: **Hugo mini** (Qwen3 1.7B ili 0.6B, 4 GB RAM), **Zorka 3.0**
(Qwen3 4B, 8 GB RAM) i **Zorka MEGA** (Qwen3 8B ili 14B, 16 GB RAM). Sve je besplatno i za komercijalnu upotrebu:
Qwen3 (Apache 2.0) radi lokalno preko llama.cpp servera (MIT), bez interneta.

- **Kako radi:** motor je Zorka 2.0 (sa svim naučenim). Pitanje koje Zorka 2.0 ne razume (gde bi rekla "Nisam
  siguran…") dobija Qwen, ali on **ne računa** — vraća samo komandu nad tabelom (`llm.TableCommand`: operacija prosek /
  zbir / najveći / najmanji / broj / spisak, kolona, uslovi, grupisanje, redosled, limit). Komandu izvršava Papirco
  (`llm.CommandExecutor`), pa su brojevi uvek tačni bez obzira na veličinu modela. Nazivi kolona su JSON šemom
  zaključani na zaglavlja tabele (llama.cpp tada ne može da izmisli kolonu); neispravan odgovor se ponavlja jednom sa
  razlogom, a "nepoznato" ili drugi neuspeh daje "Nisam siguran da mogu to da uradim.". Odgovor počinje sa
  "Shvatio sam (Hugo mini): …", a komanda ide u dnevnik (od odeljka 7k samo u dnevnik).
- **Instalacija modela** (nisu u git-u, `/llm/` je u `.gitignore`): od Faze 5 (odeljak 7n) izbor modela koji nije na
  računaru nudi preuzimanje iz same aplikacije. Ručno: u folder `llm/` (u instaliranoj aplikaciji
  `%LOCALAPPDATA%\Papirco\llm`) raspakuj Windows arhivu llama.cpp servera (`llama-server.exe` sa `.dll` fajlovima, sa
  GitHub stranice ggml-org/llama.cpp → Releases), a Qwen3 model u GGUF formatu (npr. Q4_K_M) sačuvaj kao
  `llm/models/hugo-mini.gguf`, `zorka-3.0.gguf` ili `zorka-mega.gguf`. Server se pokreće pri izboru (samo na 127.0.0.1, slobodan port,
  dnevnik u `logs/llama-server.log`) i gasi pri izboru klasičnog modela ili zatvaranju aplikacije.
- **Razvoj bez preuzimanja:** `PAPIRCO_LLM_URL=http://127.0.0.1:8080` (ili `-Dpapirco.llm.url=...`) koristi već
  pokrenut OpenAI-kompatibilan server umesto da ga pokreće.
- **Provereno:** 13 novih testova (`llm.CommandExecutorTest`, `llm.LlmAssistantTest` — sa lažnim llama.cpp serverom
  istog HTTP oblika: šema kolona, isključeno "razmišljanje", ponovni pokušaj, padežni oblik vrednosti "Novom Sadu" →
  "Novi Sad"), ukupno 91/91; u pravom prozoru: meni sa novim modelima, poruka za neinstaliran model, pitanje na koje
  Zorka 2.0 kaže "Nisam siguran" ("kakav je raspored zaposlenih") dobija tačan odgovor preko Qwen puta, povratak na
  Zorku 2.0 gasi server. Pravi Qwen model je isproban u Fazi 2 (odeljak 7i).

### 7i. Novi modeli na Qwen-u — Faza 2 (Hugo mini, izmereno sa pravim Qwen3 1.7B)
**Hugo mini** = Zorka 2.0 + Qwen3-1.7B (`Qwen3-1.7B-Q8_0.gguf` sa zvanične Qwen stranice na Hugging Face, Apache 2.0)
preko llama.cpp b12069 (Vulkan izdanje, MIT). Na RTX 3060 Ti odgovor stiže za **~0,8 s**; samo na procesoru (Ryzen 5
3500X, 6 jezgara) ~14 s — zato se preporučuje Vulkan izdanje: koristi grafičku karticu kad je ima, inače procesor.

**Merenje** (`agent.QwenEval`, novi skup `training/qwen-free-questions.tsv`: 60 slobodno napisanih pitanja — bez
kvačica, sleng, "bg", greške u kucanju, 3 pitanja van tabele — nad šest test tabela; tačan odgovor se računa iz tačne
komande; pravilo: novi model ne sme biti lošiji od Zorke 2.0 ni na jednom postojećem skupu):

| Skup | Zorka 2.0 | Hugo mini prvi, pa Zorka | **Zorka prva, pa Hugo mini** (podrazumevano) |
|---|---|---|---|
| `qwen-free-questions.tsv` (60) | 45/60 | 44/60 | **47/60** |
| `auto-questions.tsv` (40) | 40/40 | 34/40 | **40/40** |
| `auto-heldout.tsv` (30) | 29/30 | 19/30 | **29/30** |
| `auto-heldout2.tsv` (20) | 19/20 | 15/20 | **19/20** |

Prvo merenje (Hugo mini prvi, bez ispravki): 38/60, 30/40, 16/30 — model od 1,7 milijardi parametara nije dovoljno
pouzdan da odlučuje pre Zorke. Zato je **podrazumevano Zorka prva**: Qwen dobija pitanje kad Zorka 2.0 kaže "Nisam
siguran" ili "Ništa nije pronađeno", i kad korisnik na odgovor Zorke klikne **Ne → "Netačan odgovor - pitaj Hugo mini"**
(tako se popravlja i slučaj kad Zorka sigurno odgovori pogrešno: "kolko u proseku zaradjuju ljudi iz bg-a" → Zorka:
prosek Bonusa; Hugo mini: prosek plate u Beogradu 134.857,14 — provereno u pravom prozoru sa pravim modelom).
`-Dpapirco.llm.strategy=qwen-first` pušta Qwen prvi (samo tabele bez paketa konteksta) — za veće modele (Zorka 3.0,
MEGA), kad merenje pokaže da su bolji od Zorke.

- **Komanda se proverava protiv podataka** (`LlmAssistant.groundingProblem`): vrednost iz uslova mora da postoji u
  koloni (uz padeže), brojevi se porede samo u brojčanoj koloni, prosek/zbir traže brojčanu kolonu. Inače drugi pokušaj
  dobija razlog i spisak postojećih vrednosti ("„bg” ne postoji u koloni „Grad” (postojeće: Beograd, Novi Sad, Niš…)").
  Kolone sa najviše 15 različitih vrednosti se u opisu tabele navode cele.
- **Ispravke čestih grešaka malog modela** (izmerene, `LlmAssistant.repair` / `addMentionedValue`): "prosek po
  gradovima" → model nabroji sve gradove kao uslove (ne odgovara nijednom redu) → postaje grupisanje po toj koloni;
  "!=" bez reči odricanja u pitanju ("od Tehnomarketa") → "="; zaboravljen uslov ("kolko ima garsonjera" → kolona Tip
  bez uslova) → dodaje se vrednost iz pitanja kad se poklapa sa tačno jednom vrednošću kolone.
- **Uči iz potvrda bez treniranja** (`llm.QwenExamples`, fajl `llm-primeri.tsv`): posle odgovora Qwen-a asistent pita
  "Da li je odgovor tačan?". "Da" čuva pitanje i (ispravljenu) komandu; sledeći put, nad tabelom sa bar pola istih
  kolona, do 4 najsličnija potvrđena pitanja idu modelu kao primeri. "Ne" briše primer i prikazuje odgovor Zorke 2.0.
- **Poznata ograničenja Hugo mini:** meša najveći/najmanji kod slenga ("najmatoriji" → najmanje godine) i ponekad bira
  pogrešnu kolonu (Min. zaliha umesto Kol.); tumačenje je u dnevniku (`logs/`), a pogrešan odgovor se ispravlja sa
  "Ne". Veći modeli (Zorka 3.0 = Qwen3 4B, MEGA = 8B) su sledeći korak.
- **Ispravljena greška otkrivena pravim modelom:** server je pokretan u folderu `llm/` sa relativnom putanjom modela, pa
  ga nije nalazio — sada se predaju apsolutne putanje.
- 6 novih testova (`llm.QwenPhase2Test`), ukupno 97/97.

### 7j. Qwen koristi Zorkine funkcije
Qwen više ne radi pored Zorke, nego **kroz nju**: kad Zorka odustane ("Nisam siguran", "Ništa nije pronađeno",
popunjavanje bez rezultata) ili korisnik klikne "Netačan odgovor - pitaj Hugo mini", Qwen **prepiše zahtev** jasnim
srpskim, sa nazivima kolona i vrednostima iz tabele (i poljima učitanog obrasca), i izabere akciju (`pitanje`, `izvoz`,
`popuni_obrazac`, `dopuna_tabele`, `nepoznato`) — `LlmAssistant.rewrite`. Prepis se obrađuje kao običan prompt, pa Zorka
koristi **sve** svoje funkcije: analitiku, kontekst izbora, obrasce, izvoz u Excel/Word, dopunu tabele, naučena imena.
Prepis ide u dnevnik (`logs/`), a u četu je samo Zorkin konačan odgovor (odeljak 7k). Tek ako Zorka ni
prepis ne razume, Qwen daje komandu nad tabelom (odeljak 7i). "nepoznato" ("napravi mi kafu") → "Nisam siguran da mogu to
da uradim.". Kad korisnik potvrdi ("Da") Zorkin odgovor na prepis, prepis se čuva kao primer za Qwen (`llm-primeri.tsv`),
a "Ne" ga briše.

Izmereno sa pravim Qwen3 1.7B (`agent.QwenEval`, Z = Zorka sama, ZK = Zorka pa Qwen komanda, **ZPK = Zorka pa Qwen
prepis za Zorku pa komanda** — podrazumevano, PZK = Qwen prepis za svaki zahtev pre Zorke):

| Skup | Z | ZK | **ZPK** | PZK |
|---|---|---|---|---|
| `qwen-free-questions.tsv` | 45/60 | 47/60 | **48/60** | 47/60 |
| `auto-questions.tsv` | 40/40 | 40/40 | **40/40** | 39/40 |
| `auto-heldout.tsv` | 29/30 | 29/30 | **29/30** | 25/30 |
| `auto-heldout2.tsv` | 19/20 | 19/20 | **19/20** | 18/20 |

Prosečno ~0,3 s po pitanju (RTX 3060 Ti). Kad Qwen koristi Zorkine funkcije, i "Qwen prvi" je mnogo bolji nego sa
sopstvenim komandama (25/30 naspram 19/30), ali i dalje lošiji od Zorke na postojećim skupovima — zato ostaje ZPK.
Primer: "ko je najmatoriji u firmi" — Zorka odustane, Hugo mini prepiše u "Ko je najstariji u firmi?", Zorka odgovori
tačno (Dušan Krstić, 62); ranije je Hugo mini sopstvenom komandom dao najmlađeg. Provereno u pravom prozoru sa pravim
modelom: taj primer, "bg" preko dugmeta "Netačan odgovor - pitaj Hugo mini" (134857,14) i "napravi mi kafu" → "Nisam
siguran…". Uputstvo modelu ne sadrži gotove primere pitanja iz drugih tabela — mali model ih je prepisivao ("ima li neki
auto na gas" → "Ko ima najveću platu?"); primeri se prave iz kolona učitane tabele.
Nije provereno u prozoru: `popuni_obrazac` i `dopuna_tabele` preko prepisa (rade kroz isti processPrompt, ali bez merenja).

### 7k. Samo konačan odgovor u četu
Ranije je četu prethodila linija "Namera: AGGREGATE_QUERY   Entiteti: [...]", odgovor je bio spisak pronađenih redova,
a ispod "Shvatio sam: …". Sada asistent piše **samo konačan odgovor** (`ui.AnswerText` pravi ga od rezultata modela):

| Zahtev | Odgovor u četu |
|---|---|
| "Koliko radnika ima u Novom Sadu?" | Pronađeno: 10 zaposlenih (Grad = Novi Sad) |
| "kolko nas ima u nisu" (pretraga redova) | Pronađeno: 5 osoba |
| "Ko ima najveću platu?" | Najveća vrednost (Plata): Kristina Gajić - 179.000 |
| "Koliko ukupno zarađuju u logistici?" | Ukupno Plata (Sektor = Logistika): 911.000 |
| "Prosečna plata po sektorima" | Prosek Plata po Sektor: 1. Finansije - 150.500, 2. Marketing - 130.000 … (svaka grupa u svom redu) |
| "rasporedi radnike po sektorima" | Sektor: Prodaja (10), Logistika (9), Finansije (8), Marketing (3) |
| "izdvoj sve iz beograda u excel" | Pronađeno: 7 redova; Sačuvano u Excel: … |
| popunjavanje obrasca iz baze | Pronađeno: 3 osobe; Popunjeno, sačuvano u: … (prazna polja: …) |
| zahtev van podataka | Nisam siguran da mogu to da uradim. |

Brojevi u odgovoru dobijaju tačku za hiljade (godine i kratki brojevi ne); ceo spisak i dalje ide u Excel/Word ("… u
excel"). Namera, entiteti, tumačenje upita, prepis koji je dao Qwen i vrednosti upisane u obrazac idu u dnevnik
(`logs/`, dnevnik učenja). Isti stil imaju i odgovori Qwen komande ("Pronađeno: 2 reda", "Najveća vrednost (Godine):
Dušan, Krstić - 62"). Provereno na svih 150 pitanja iz test skupova i 12 izbornih pitanja (RIK.xlsx), i u pravom
prozoru sa pravim Qwen modelom; merenje (odeljak 7j) je isto: 48/60, 40/40, 29/30, 19/20. 4 nova testa
(`ui.AnswerTextTest`), ukupno 102/102.

### 7l. Zorka 3.0 — Faza 3 (Qwen3 4B, dokumenti)
**Zorka 3.0** = Zorka 2.0 + Qwen3-4B (`Qwen3-4B-Q4_K_M.gguf`, zvanična Qwen stranica na Hugging Face, Apache 2.0, 2,5 GB,
`llm/models/zorka-3.0.gguf`). Pored svega što radi Hugo mini (odeljci 7i–7j), Zorka 3.0 radi sa **tekstom Word/PDF
dokumenata** (`llm.DocumentAssistant`), uz proveru protiv dokumenta da ništa ne izmisli:

- **Sažetak** ("sažmi ovaj ugovor", "šta piše u ovom dokumentu", "o čemu se radi"): 3–5 rečenica — strane, iznosi,
  datumi, rokovi. Svaki broj iz sažetka mora postojati u dokumentu; inače drugi pokušaj sa razlogom, a rečenice sa brojem
  kog i dalje nema se izbacuju. Dugačak dokument se sažima po delovima, pa se delovi spoje.
- **Pitanje o tekstu** ("koliko košta dodatna izmena"): model vraća odgovor **i doslovnu rečenicu iz dokumenta** na kojoj
  se zasniva; Papirco proverava da ta rečenica zaista postoji u dokumentu (bez obzira na kvačice i interpunkciju) i da su
  svi brojevi iz odgovora u njoj. Ako ne — "Nisam siguran da mogu to da uradim.". U četu je samo odgovor ("5.000
  dinara"), citat ide u dnevnik. Dugačak dokument: modelu idu samo pasusi najsličniji pitanju.
- Kod dokumenta bez tabela odgovara samo Zorka 3.0 (Zorkina pretraga teksta tu vraća pogrešne redove); tabele i
  obrasci rade kao kod Hugo mini (Zorka prva, pa prepis za Zorku, pa komanda). Hugo mini nema rad sa dokumentima.

**Merenje** (`agent.DocEval`; 5 dokumenata u `training/qwen-docs/`: ugovor o zakupu, zapisnik, pravilnik, ponuda, ugovor
o delu; Z = Zorkina pretraga teksta, Q = Zorka 3.0, ZQ = Zorka pa 3.0, QZ = 3.0 pa Zorka):

| Skup | Z | **Q** | ZQ | QZ |
|---|---|---|---|---|
| `qwen-doc-questions.tsv` (51, od toga 8 bez odgovora u tekstu) | 29/51 | **49/51**, 0 pogrešnih | 33/51 | 46/51 |
| `qwen-doc-heldout.tsv` (16, **novi dokument, pokrenut jednom, ništa podešavano**) | 9/16 | **15/16**, 1 pogrešan | 11/16 | 15/16 |
| sažeci (5) | — | **5/5** sa svim činjenicama, **5/5** bez izmišljenih brojeva | — | — |

Uputstvo za pitanja je podešeno na prvom skupu (sinonimi "kirija = zakupnina", uslovi u odgovoru, "bolovanje nije
plaćeno odsustvo"), zato je pošten broj drugi skup. Jedini pogrešan odgovor: "koliko para dobija dizajner" → 40.000
(prva rata) umesto 96.000 (cela naknada) — citat je stvaran, pa ga provera ne hvata. ~0,8–0,9 s po pitanju, ~3 s po
sažetku (RTX 3060 Ti).

Tabele (`agent.QwenEval`, kao 7j): Zorka 3.0 u podrazumevanom redu (Zorka prva) **51/60** na slobodnim pitanjima (Hugo
mini 48/60, Zorka 2.0 45/60), bez gubitka (40/40, 29/30, 19/20); "Qwen prvi" je i sa 4B lošiji na postojećim skupovima
(35/40, 25/30, 17/20), pa i za Zorku 3.0 ostaje Zorka prva.

Provereno u pravom prozoru sa pravim modelom i pravim .docx ugovorom: sažetak, tri pitanja (5.000 dinara; do 20.
oktobra 2025; naručilac plaća porez), PIB izvođača (nema ga u ugovoru) → "Nisam siguran…", zatim Excel tabela u istoj
sesiji ("kolko nas ima u nisu" → 5 osoba, "ko je najmatoriji u firmi" → Dušan Krstić, 62). Novi testovi:
`llm.DocumentAssistantTest` (4), ukupno 106/106.

### 7m. Zorka MEGA — Faza 4 (Qwen3 8B: složeni zahtevi, poređenje fajlova, pisanje)
**Zorka MEGA** = sve što ima Zorka 3.0 + Qwen3-8B (`Qwen3-8B-Q4_K_M.gguf`, zvanična Qwen stranica na Hugging Face, Apache
2.0, 5,0 GB, `llm/models/zorka-mega.gguf`) i tri nove mogućnosti (`llm.MegaAssistant`). U sve tri model **razume i piše**,
a **računa Papirco**:

- **Složen zahtev** ("koja je najveća faktura i koliko faktura nije plaćeno", "izdvoj … pa izvezi u excel"): model ga
  razbije na korake jasnim srpskim (najviše 4), a svaki korak Zorka obradi kao poseban zahtev — sa svim svojim
  funkcijama i sa Qwen pomoćnikom kad odustane.
- **Poređenje fajlova** (uz dva ili više prikačenih fajlova: "uporedi ukupan promet za januar i februar", "uporedi promet
  po kategorijama"): model da jednu komandu nad tabelom (bez uslova za mesec/fajl), Papirco je izvrši nad svakim fajlom i
  ispiše vrednosti, razliku i promenu u procentima ("februar: 7.561.350 (+540.900, +7,70%)"), po grupi kad je traženo.
- **Pisanje** ("napiši kratak izveštaj o prometu po kategorijama", "sastavi dopis…", "napiši podsetnik…"): model izabere
  činjenice (do 4 komande nad tabelom, ili pasuse dokumenta), Papirco ih izračuna, model napiše tekst samo iz njih; svaki
  broj u tekstu mora postojati u činjenicama ili zahtevu (inače drugi pokušaj, pa se rečenice sa izmišljenim brojem
  izbacuju). Tekst ide u čet i kao Word na Desktop ("Sačuvano u Word: …"); podaci koji nedostaju (potpis, datum) ostaju
  kao [Ime i prezime].
- Zajednička ispravka za sve modele: kad vrednost iz uslova nije pomenuta u pitanju, a tačno jedna druga vrednost iste
  kolone jeste ("koliko faktura **nije plaćeno**" → model: Status = Plaćeno), uslov dobija tu vrednost
  (`LlmAssistant.correctMentionedValues`; Hugo mini i dalje 48/60, 40/40, 29/30, 19/20).

**Merenje** (`agent.MegaEval`; `[podešavanje]` = skupovi na kojima je uputstvo podešavano, **NOVO** =
`training/mega-heldout.tsv`, napisan posle podešavanja i pokrenut jednom):

| Skup | Zorka 2.0 | Zorka 3.0 (pre ispravki) | **Zorka MEGA** |
|---|---|---|---|
| složeni zahtevi, podešavanje (14) | 0/14 | 10/14 | **13/14** |
| složeni zahtevi, **NOVO** (6) | 2/6 | — | **5/6** |
| poređenje dva fajla, podešavanje (8) | — | 2/8 | **7/8** |
| poređenje dva fajla, **NOVO** (4) | — | — | **4/4** |
| pisanje, podešavanje (8) | — | 3/8 | **7/8** |
| pisanje, **NOVO** (4) | — | — | **4/4** |

Ostalo sa MEGA: tabele (`QwenEval`, Zorka prva) **50/60**, 40/40, 29/30, 19/20 — isto kao Zorka 3.0 (51/60); "Qwen prvi"
i sa 8B gubi (37/40, 26/30, 16/20), pa ostaje Zorka prva. Dokumenti (`DocEval`): 50/51 (1 pogrešan), **novi dokument
15/16 bez ijednog pogrešnog** (3.0: 1 pogrešan), sažeci 5/5 bez izmišljenih brojeva.

**Brzina i memorija** (Qwen3 8B): na RTX 3060 Ti (8 GB) model zauzima ~5,4 GB grafičke memorije, ~65 tokena/s — kratak
zahtev ~0,3–0,7 s, plan ~0,7 s, izveštaj ~4–13 s. **Bez grafičke kartice** (Ryzen 5 3500X, 6 jezgara): ~8 GB RAM i ~3,7
tokena/s — kratak zahtev 5–8 s, izveštaj nekoliko minuta. Zato posle pokretanja Papirco izmeri brzinu probnim zahtevom
(`LlmServer.measureSpeed`), i kad je ispod 8 tokena/s napiše da model radi bez grafičke kartice i predloži Zorku 3.0 ili
Hugo mini. Qwen3-14B (~9 GB) ne staje u 8 GB grafičke memorije, pa MEGA koristi 8B.

Provereno u pravom prozoru sa pravim modelom: prikačeni `januar.xlsx` + `februar.xlsx` → "uporedi ukupan promet" (tačno
7.020.450 → 7.561.350, +7,70%), "uporedi promet po kategorijama" (4 kategorije, tačne vrednosti), "koja je najveća
faktura i koliko faktura nije plaćeno" (dva odgovora), izveštaj o prometu po kategorijama (u četu i kao Word), "napravi mi
kafu" → "Nisam siguran…"; zatim Word ugovor: podsetnik dizajneru (rok 20. oktobra 2025, kao Word) i sažetak. Greška
nađena tom proverom: "napiši **podsetnik**" nije bio prepoznat kao pisanje (išao je na popunjavanje obrasca) — spisak
vrsta teksta je dopunjen. Novi testovi: `llm.MegaAssistantTest` (3), ukupno 109/109.

### 7n. Faza 5 — distribucija (preuzimanje modela iz aplikacije, preporuka, licence, instaler 3.0)
- **Preuzimanje iz aplikacije** (`llm.Downloader`, `llm.ModelCatalog`): izbor modela koji nije na računaru otvara pitanje
  sa tačnim veličinama ("Za Hugo mini treba preuzeti 1,9 GB: llama.cpp server 37,6 MB (MIT), Qwen3-1.7B 1,8 GB (Apache
  2.0)"). Preuzima se samo sa zvaničnih adresa (GitHub izdanje llama.cpp b12069, Vulkan; Hugging Face Qwen), uz traku
  napretka i dugme "Otkaži". Fajl se skida u `.part`; prekinuto ili otkazano preuzimanje se **nastavlja od istog mesta**
  (HTTP Range). Posle preuzimanja se proveravaju tačna veličina i **SHA-256** zakucani u kodu — neispravan fajl se briše i
  nikad se ne koristi; tek ispravan dobija pravo ime. Zakucane vrednosti su proverene: SHA-256 modela je isti kao
  X-Linked-ETag na Hugging Face i kao kod već preuzetih fajlova; za llama.cpp izračunat nad zvaničnom arhivom. Arhiva se
  raspakuje uz zaštitu od putanja van foldera (`../`). Zastoj mreže: 60 s bez ijednog bajta zatvara vezu (sa porukom), a
  ukupnog vremenskog ograničenja nema. Posle preuzimanja model se sam izabere i pokrene.
- **Preporuka za računar** (`llm.Hardware`): RAM i grafičke kartice (`llama-server --list-devices`, Vulkan: NVIDIA, AMD,
  Intel). ≥ 7 GB grafičke memorije → Zorka MEGA, ≥ 3,5 GB → Zorka 3.0, inače Hugo mini. Kad korisnik bira jači model od
  preporučenog, pre velikog preuzimanja dobija upozorenje ("Za ovaj računar preporučujem …"). Posle pokretanja se meri i
  stvarna brzina (odeljak 7m).
- **Licence** (`ui.LicensesWindow`, dugme "Licence" u Podešavanjima i komanda `/licence`): pregled svih komponenti
  (`licenses/THIRD-PARTY.txt`) i pun tekst licenci preuzet sa izvora — Apache 2.0 (Qwen3, `LICENSE` sa Hugging Face; ista
  licenca važi za POI, PDFBox, Commons…), MIT (llama.cpp, „Copyright (c) 2023-2026 The ggml authors”), SIL Open Font
  License 1.1 (font Liberation Sans 2.00.1, ugrađen u aplikaciju). Isporuka tih tekstova je jedina obaveza za besplatnu
  komercijalnu upotrebu; u instaliranoj aplikaciji su i u `app\licenses`.
- **Instaler 3.0** (~88 MB, bez modela — oni se preuzimaju pri prvom izboru): ostaje mali; IExpress ionako ne podnosi
  pakete od nekoliko GB. Dve greške nađene pravljenjem i pokretanjem: (1) skraćena Java nije imala modul `java.net.http`
  (Qwen klijent) — instalirana aplikacija se ne bi ni pokrenula ("Failed to launch JVM"); dodati su `java.net.http` i
  `jdk.management`; (2) zaštita Windows-a ne da programu pokrenutom iz PowerShell skripta da upiše `ucrtbase.dll`, pa
  jlink/jpackage pokreće `installer\build-installer.cmd` (vidi "Pokretanje").

**Provereno:** u pravom prozoru, u praznom folderu (bez `llm/`): izbor Hugo mini → tačan tekst pitanja → OK →
llama.cpp preuzet i proveren za ~10 s → model 1,8 GB brzinom ~4,5 MB/s. Prvi pokušaj je prekinut posle 2 min — **greška
nađena pravim preuzimanjem**: vremensko ograničenje Java HTTP zahteva važi i za čitanje tela, pa je prekidalo svako duže
preuzimanje; posle ispravke drugi pokušaj se **nastavio od 548 MB** (Hugging Face podržava Range), završio za 5 min,
SHA-256 se poklopio, model se sam pokrenuo, a "ko je najmatoriji u firmi" → Dušan Krstić, 62. Instaler 3.0 napravljen,
napravljena aplikacija se pokreće (prozor "AI asistent za dokumente"). Novi testovi: `llm.DownloaderTest` (10: provera,
pogrešan SHA-256, nastavak, otkazivanje, zastoj, sporo ali bez prekida, zaštita arhive, preporuka, katalog = preuzeti
modeli), `ui.LicensesWindowTest` (1); ukupno 119/119.

### 8. GUI (JavaFX)
- **Gornja traka** (fiksna dok se čet skroluje): logo, **Izvezi razgovor** (čet u `.txt`) i **Podešavanja**
  (modal).
- **Dve "drop" kartice:** "Izvuci informacije" (izvorni podaci) i "Popuni formular" (šablon). Boja se animirano
  menja prema tipu učitanog fajla — **zeleno** Excel, **plavo** Word, **crveno** PDF — uz kratku "pulse"
  potvrdu. Fajl se učitava prevlačenjem ili klikom na karticu.
- **Istorija fajlova** (levo): jedan red po jedinstvenom fajlu (po apsolutnoj putanji), najsvežiji prvi, klik
  ponovo učitava taj fajl u odgovarajuću karticu; ponovni pristup ne pravi duplikat. Red ima dugme **x** za
  ručno uklanjanje iz istorije (učitani dokument u memoriji ostaje netaknut). Istorija se čuva u
  `file-history.dat` (nije u git-u — sadrži apsolutne putanje sa tog računara) i učitava se pri pokretanju;
  redovi čiji fajl više ne postoji na disku se tiho preskaču.
- **Više dokumenata ("Izvuci informacije")** — kartica prima fajl(ove) prevlačenjem ili klikom (moze više odjednom);
  jedan prevučen fajl **zamenjuje** sve prikačeno, više prevučenih fajlova se **dodaje**. Dok je prikačeno bar 2 fajla,
  kartica piše "Učitano: Više fajlova - klik za prikaz", a klik otvara **modal** sa spiskom: "X" gore desno zatvara,
  "x" pored fajla ga uklanja iz upotrebe, "Dodaj fajlove" dodaje još, "Ukloni sve" prazni sve. Do 3 fajla u "Zorka 1.0" (bez
  ograničenja od "Zorka 1.1" nadalje).
- **Desni klik na fajl** (istorija fajlova ili sopstveni šablon): **Otvori** (u podrazumevanoj aplikaciji) |
  **Dodaj u "Izvuci informacije" pojedinačno** (zamenjuje prikačeno) / **zajedno** (dodaje uz prikačeno) | **Izbaci**
  (iz liste; fajl na disku ostaje).
- **Istorija fajlova** ima "Obriši sve" (traži potvrdu); **Česti šabloni** imaju "+ Dodaj šablon" (sopstveni šabloni,
  pamte se u `user-templates.dat`, mogu se ukloniti).
- **Komande u četu:** kucanjem `/` iznad prompta iskoči meni komandi koje počinju tako (strelice, Tab/Enter, klik):
  `/nauci ...`, `/ocisti` (briše razgovor sa ekrana) i (Zorka 1.6) `/provera`, `/nauceno`, `/zaboravi ...`.
- **Povratna informacija** — posle obrade prompta asistent pita "Da li je ovo bilo uspešno odrađeno?" (od Zorke 1.7
  samo kad je nesiguran; inače prikazuje samo dugme "Nije dobro?", vidi odeljak 7b). "Da" uči taj primer; "Ne" pita
  zašto ("Podaci nisu ispravno uneseni", "Pogrešno popunjeno", "Drugo" + slobodan tekst). "Pogrešno popunjeno" uči
  nameru koju korisnik izabere; svi odgovori se beleže u dnevnik učenja `learning-log.tsv` (lokalno, vidi odeljak 7a).
- **Samo konačan odgovor** (odeljak 7k) — u četu nema linija "Namera: … Entiteti: …" ni "Shvatio sam: …" ni spiska
  pronađenih redova; tumačenje upita ide u dnevnik učenja i u `logs/`.
- **Podešavanja:** slajder veličine teksta poruka asistenta (14–17 px; menja samo slova u porukama, ne veličinu polja);
  pamti se u `settings.dat`. Prazna polja učitanog šablona se ispisuju kao lista, jedno ispod drugog.
- **Kartica "Popuni formular"** — dok je aktivan model "Zorka 1.1" ili noviji (meni modela dole levo), prevlačenje ili izbor
  **više fajlova odjednom** (umesto jednog) na tu karticu ne učitava prvi kao prazan šablon nego spaja sve
  prepoznate popunjene primerke istog obrasca u jedan Excel — vidi "Čitanje unazad iz popunjenog Word obrasca" u
  odeljku 4a.
- **Čet** (u sredini) sa različitim bojama za korisnikove poruke i odgovore asistenta, animacijom ulaska poruka i
  avatarima.
- **Gotovi šabloni** (desno) — vidi odeljak 5.
- Senke, hover/klik animacije i tamna tema (`ui/app.css`); početna veličina prozora 1260×640.
- **Prozor ne zamrzava** — čitanje fajlova, pretraga i popunjavanje rade na jednoj pozadinskoj niti; dok ona radi,
  dugme za slanje piše "Radim…", a novi prompt (ostaje u polju), učitavanje fajla ili promena modela dobijaju poruku
  "Sačekaj - još radim na prethodnom zadatku.".

### 9. Uređivač šablona ("Zorka 1.5")
Dok je aktivan model "Zorka 1.5" ili noviji, panel "Česti šabloni" dobija dugme **"+ Novi šablon (uredi)"** —
korisnik može da napravi NOV sablon klikom, bez pisanja Java koda, za obrasce koji nemaju `___` praznine (tabele,
kućice, tekst koji se dodaje ispod naslova) — do sada jedini način da se takav obrazac doda bio je ručno pisanje
`form.DocxFormTemplates.Field` unosa.

- **Tok rada** (`ui.TemplateEditorWindow`) — otvori prazan `.docx` ili `.pdf`:
  - **Word** — `form.DocumentStructureScanner` ispiše dokument kao listu blokova (paragrafi i ćelije tabele, tim
    redom kojim se javljaju), i za svaki predloži koje vrste polja (`DocxFormTemplates.Kind`) su mu verovatne
    (crte unutar bloka → `REGEX`; prazan paragraf ispod → `AFTER_HEADING`; ćelija sa "Da"/"Ne" tekstom → `CELL_YESNO`,
    tolerantno na ćirilicu; stavka numerisane/obeležene liste → `CHECK`; `APPEND`/`REPLACE_PARAGRAPH` su uvek
    ponuđeni, kao opšti izbor). Korisnik klikne blok, potvrdi (ili promeni) vrstu, unese naziv polja i, opciono,
    `{KOLONA}` iz baze.
  - **PDF** — prava AcroForm polja se pročitaju direktno (`Filler.readPdfFormFields`); korisnik samo upiše
    prijateljski naziv za svako polje koje želi da koristi.
  - Unese se naziv šablona, nadimci (odvojeni zarezom) i glavno polje (za naziv izlaznog fajla/pretragu), i sačuva.
- **Čuvanje** (`form.TemplateArchive`, `form.CustomTemplateCodec`, `form.CustomTemplatePackage`) — polja se čuvaju
  kao običan tekst (`java.util.Properties`, NE Java serijalizacija — ostaje čitljivo i preko budućih verzija
  aplikacije), zajedno sa izvornim praznim dokumentom, u JEDAN `.papirco-template` zip fajl; registar
  (`custom-templates/templates.txt`) je istog oblika kao `models/models.txt`.
- **Odmah upotrebljivo** — novi šablon se pojavljuje u panelu (isti red-izgled kao ugrađeni/sopstveni šabloni),
  učitava se klikom, prepoznaje se po nadimku u četu, i **popunjava se identičnim motorom** kao ugrađeni šabloni
  (`DocxFormFiller`/`DocxFormReader` ne znaju niti im je bitno da li `Definition` dolazi iz Java koda ili iz
  Uređivača) — preko `form.RuntimeTemplateRegistry`, male mape u memoriji (samo za trenutnu sesiju) koju
  `Filler` i `AppWindow.loadFormFile` pitaju kad fajl nije poznat ugrađenim mapama.
- **Izvoz/uvoz** — dugme **↗** na sopstvenom šablonu ga kopira kao jedan `.papirco-template` fajl (podrazumevano na
  Desktop, isto imenovanje kao ostali izvozi), koji se može poslati drugoj osobi ili uvesti na drugu instalaciju
  preko **"Uvezi šablon..."**. Fajl nosi oznaku verzije formata — nekompatibilan (budući) format javlja jasnu
  grešku umesto da nešto pogrešno učita. Naziv izvornog dokumenta u uvezenom fajlu mora biti običan naziv fajla —
  putanja koja bi izašla van privremenog foldera ("../...") se odbija.

## Struktura projekta

| Paket | Sadržaj |
|---|---|
| `ui` | `AppWindow` (JavaFX prozor i obrada prompta), `LearningController` (povratna informacija, dnevnik učenja, /provera, /nauceno, /zaboravi), `HistoryController` (istorija učitanih fajlova), `TemplatesPanel` (panel "Česti šabloni", uvoz/izvoz šablona), `SlashCommandMenu` (meni komandi), `Launcher`, `TemplateEditorWindow` (Uređivač šablona, "Zorka 1.5") |
| `agent` | `AIModel` (naučeno stanje: klasifikator namere i entiteta, aliasi; javni ulaz), `ValueMatcher` (poređenje reči i vrednosti uz padeže i pisma), `TableQuery` (tumačenje i izvršavanje upita nad tabelom: filteri, opsezi, agregati), `TableEditor` (izmena Excel tabele iz rečenice), `FormFieldMatcher` (polja obrasca → kolone baze), `TextCache` (keš normalizovanih ćelija i izraza), `WordVectors` i `VectorTrainer` (sopstveni vektori reči i njihov trening, "Zorka 1.8"), `Analytics` (analitička pitanja: brojanje, procenti, grupe, sortiranje, pobede, rang liste, "Zorka 1.9"), `DataContext` (paketi konteksta i kontekst naučen u razgovoru), `ColumnSense` (značenje kolona bilo koje tabele iz naziva i vrednosti, "Zorka 2.0"), `SemanticIntent` (namera po rečenicama sličnog značenja), `AIInfoExtractor` (rešavanje polja obrazaca, šabloni vrednosti, format novca, red(ovi) iz baze + ukucane vrednosti), `PromptRouter` (šta prompt znači uz učitan šablon), `FieldOverrides` (vrednosti polja ukucane u prompt), `TableJoiner` (spajanje tabela više dokumenata po identitetu osobe), `HeaderResolver` (delimično/sinonimsko poklapanje naziva kolone), `ModelArchive` (arhiva verzija modela — "Zorka 1.0"...), `ParsedQuery` (strukturirano tumačenje upita), `LearningLog` (dnevnik učenja), `Learner` (ponovno pravljenje modela iz dnevnika, zlatni skupovi namere i entiteta, regresioni test, prag za pitanje "Da li je uspešno?"), `IntentCorpus` (ugrađeni korpus za trening namere), `EntityCorpus` (ugrađeni korpus za trening entiteta, "Zorka 1.4"), `IntentClassifier`, `EntityExtractor`, `Tokenizer` |
| `form` | `Filler` (popunjavanje `.docx`/`.pdf`/budžet `.xlsx`, izvoz Excela, izlazni folderi), `PdfTemplateFields` (mapa polja, šabloni vrednosti, nazivi polja i nadimci za ugrađene PDF šablone), `DocxFormTemplates` (položaj polja u Word/Excel obrascima), `DocxFormFiller` (upis u Word obrasce), `DocxFormReader` (obrnuto — čitanje vrednosti nazad iz već popunjenog Word obrasca, "Zorka 1.1"), `DocumentStructureScanner` (spisak blokova praznog dokumenta sa predlogom vrste polja, za Uređivač šablona), `TemplateArchive`/`CustomTemplateCodec`/`CustomTemplatePackage` (registar, (de)serijalizacija i `.papirco-template` pakovanje sopstvenih šablona), `RuntimeTemplateRegistry` (sopstveni šablon prepoznat u tekućoj sesiji) |
| `parser`, `service` | Čitanje Excel/Word/PDF u `DocumentData` (tabele + tekst); veliki `.xlsx` (od 1 MB) se čita u toku, red po red |
| `model` | `Document`, `DocumentData`, `TableData`, `TextData`, `FormTemplate` (polja, šabloni vrednosti, nazivi polja) |
| `llm` | Novi modeli na Qwen-u (odeljak 7h): `LlmTier` (Hugo mini, Zorka 3.0, Zorka MEGA), `LlmServer` (pokretanje/gašenje llama.cpp servera), `LlmClient` (HTTP, JSON šema), `LlmAssistant` (opis tabele i primeri za model), `TableCommand` (komanda i šema), `CommandExecutor` (tačno računanje), `Json` |
| `utils` | `AppPaths` (gde se čuvaju lokalni fajlovi: projekat ili `%LOCALAPPDATA%\Papirco`), `AppLog` (dnevnik grešaka u `logs/`, razumljive poruke sa oznakom greške), `grammarUtils` (ćirilica↔latinica, dijakritici, padeži), `NameNormalizer` (ime/prezime u nominativ), `docUtils` |
| `resources` | `vectors/` (sopstveni vektori reči), `training/` (korpus, domenski tekst, razvojni i zlatni skupovi), `templates/` (ugrađeni PDF šabloni), `fonts/` (Liberation Sans), `ui/` (CSS, logo, ikonice) |

## Provera tačnosti

Tokom razvoja model je proveren nad stvarnim podacima (pokretanjem `AppWindow` i simuliranjem korisnika:
učitavanje fajlova, klik na šablon, unos prompta, potvrda dijaloga). Taj test-harness nije deo repozitorijuma; u
repozitorijumu su JUnit testovi (`src/test/java`, pokretanje `mvn test`) za čitanje brojeva, opsege i agregate (i na
srpskom/nemačkom jeziku sistema), prepoznavanje spajanja i glagola popunjavanja, prompt koji asistent ne ume da
izvrši, Excel obrazac budžeta i bezbedan uvoz šablona, tumačenje upita (`ParsedQuery`), dnevnik učenja
(uvoz starog `feedback.tsv`, zaboravljanje), regresioni test i prag tačnosti na zlatnom skupu, obeležja Zorke 1.7 i
karantin, keš i brza provera poređenja, sopstveni vektori reči, analitička pitanja i kontekst podataka, značenje kolona bez paketa konteksta, format modela, čitanje velikog Excel-a i poruke o greškama, novi modeli na Qwen-u, konačan odgovor u četu, dokumenti, Zorka MEGA, distribucija (119 testova).

- **Nalog za uplatu** (`trening_uplatnica.xlsx`, 100 redova): 9 načina pisanja prompta × 100 redova (nominativ,
  padež, bez dijakritika, `Nalog_Za_Uplatu`, prezime pa ime, VELIKA SLOVA…) — namera, prepoznavanje šablona,
  pronalaženje reda i sva polja 100%. Za svih 100 redova napravljen je stvarni PDF, ponovo učitan i upoređen:
  1100/1100 polja tačno. Upiti sa 2 i 3 osobe: 66/66.
- **Trening "šta god korisnik napiše"** (~4.300 generisanih promptova, isti usmerivač i ekstraktor kao u
  aplikaciji, čist model koji se pokreće od ugrađenog korpusa): 3.200 kombinacija glagol × obrazac × ime (46 glagola
  i fraza, 13 naziva obrasca, 8 oblika imena — padež, ASCII, VELIKA SLOVA, prezime-ime, "na ime", "za uplatioca",
  učtivi/nestrpljivi repovi, uključujući pogrešno ukucane glagole) → usmerivač i pronađeni red **100%**; 700
  promptova bez glagola ("uplatnica za Luku", "Luka Jovanović", "za Luku…?") 100%; upiti za više osoba 99/99;
  uslovi (svrha, primalac, iznos veći/manji/između, najveća/najmanja, "sve uplate jedne osobe", "za sve") 100%; ID
  u 4 oblika (133) i poziv na broj (14) 100%; nepostojeće (nula redova) 4/4; ukucane vrednosti (sva polja,
  implicitni iznos/valuta/račun, cirilica, baza + ukucano) 100%; negativni primeri — 28 pitanja i 8 izmena tabele
  ne popunjavaju obrazac (36/36). NB klasifikator sam (bez usmerivača) tačno predviđa nameru u 99,97% kombinacija
  glagol × obrazac × ime.
- **Held-out provera** (rečenice napisane odvojeno od generatora, nisu korišćene pri podešavanju): 30 načina da se
  zatraži nalog ("Trebam nalog…", "Nalog Luke Jovanovića", "Uplatnica: Luka Jovanović", "Popuniti nalog…", cirilica,
  engleska reč, "Izbaci uplatnicu — Luka Jovanović — sad"…) 29/30 (jedini promašaj je nerazrešiva skraćenica "lk
  jovanovic"), 11 novih pitanja 11/11 (uključujući "Ima li…", "Postoji li…", "kad je…"), izmene 2/2, ukucane
  vrednosti + baza 5/5.
- **Ostale baze:** škole (173 škole → opština, 17 opština → spisak) 100%; `test.xlsx` (plata/grad/zaposlen za sve
  osobe, agregati, "ko živi u <grad>") 100%; `tabela_popunjena caki.xlsx` (ćirilična zaglavlja, upiti u
  nominativu i genitivu) 100%.
- Posebni testovi: negacija po klauzuli (11/11), imena u padežu pri dodavanju reda (20/20), razdvojene/spojene
  kolone imena (35/35 za popunjavanje, 15/15 za pitanja, 7/7 za dodavanje), preskakanje polja bez kolone,
  pretraga preko `Kolona = Vrednost` i naredbe koje nisu izjave (12/12).
- Greške nađene u pravoj sesiji korisnika (izvezeni čet) su reprodukovane i ispravljene: naredba "Napravi
  uplatnicu za korisnika sa ID = 1" je pravila kolonu, red i `dopuna` fajl umesto da popuni učitani šablon.
- **Spajanje tabela** (`TableJoiner`): sintetičke dve tabele koje dele većinu imena — 4/4 provere spajanja (red
  spojen iz obe tabele, red bez para u jednoj ostaje sa praznim poljima iz nje, `AIInfoExtractor` upit i
  popunjavanje obrasca preko `+` u pravom `AppWindow` nalaze podatke iz OBE odjednom). Negativan test: dve
  velike, nepovezane baze (svaka ~300–400 osoba) koje slučajno dele i po 40+ istih imena (isti imenik čestih
  imena/prezimena) se **ne** spajaju — svih 8 parova baza 02–08 ostaje odvojeno.
- **Čitanje unazad** (`DocxFormReader`, "Zorka 1.1"): round-trip test nad svih 6 poznatih Word obrazaca — isti
  (već dokazano tačan) tok punjenja stvarnim redovima baze, pa čitanje popunjenog fajla nazad preko
  `DocxFormReader.read` i poređenje sa tačno upisanim vrednostima — **9806/9806** polja tačno (40 redova ×
  6 obrazaca), plus `detectTemplate` tačno prepoznaje svih 6 obrazaca nad sopstvenim praznim originalom. Provereno
  i kroz pravi `AppWindow`: prebacivanje na "Zorka 1.1" preko menija modela, pa prevlačenje 2 popunjena primerka
  istog obrasca na karticu "Popuni formular" — tačan spojen `.xlsx` sa 2 reda; van "Zorka 1.1" isti fajlovi
  ispravno padaju nazad na staro ponašanje (učitava se samo prvi kao prazan šablon).
- **MERGE_DOCUMENTS/AGGREGATE_QUERY i ekstrakcija entiteta sa "prev=" ("Zorka 1.4")**: klasifikator tačno uči obe
  nove namere (6/6 na ručno biranim primerima), dijalog za ispravku nudi tačno preostale 3 namere i stvarno trenira
  izabranu, a agregatni upit bez eksplicitnog odredišta i dalje tačno računa (ne dodaje red u bazu). Prepoznavanje
  mesta malim slovom posle "iz" potvrđeno na stvarnom prijavljenom slučaju ("izdvoj sve iz beograda u eksel").
- **Uređivač šablona ("Zorka 1.5")**: provereno test-harness-ima (ne samo ručno) za svih 5 celina — čuvanje/učitavanje
  sa diska (11/11, uključujući ćirilicu i prazna polja), prepoznavanje vrste polja na sintetičkom dokumentu sa
  svim vrstama blokova (11/11), ceo tok Uređivača za Word (9/9) i PDF (4/4) šablon, i pun krug kroz pravi `AppWindow`
  — sablon napravljen u Uređivaču, sačuvan, učitan klikom na svoj red u panelu, popunjen pravim čet-promptom, i
  IZLAZNI `.docx` fajl na Desktopu proveren da ima tačnu vrednost u tačnoj ćeliji tabele i tačnom paragrafu (7/7);
  izvoz/uvoz na proizvoljnu putanju (van `custom-templates/`), kao fajl "poslat od nekog drugog" (5/5).

## Poznata ograničenja

- Negacija se ne završava na "i": u "Ko nije zaposlen i živi u Beogradu" negacija važi za ceo upit. Razlog je što
  isto "i" povezuje i više negiranih vrednosti ("nisu iz Beograda i Niša"), pa se ta dva slučaja ne mogu razlikovati.
- Nepoznato ime (van liste i kolone `Ime`) u padežu pri dodavanju reda ostaje u padežu ("Zvonka Zvonković").
  Prezimena bez prepoznatljivog završetka ostaju kako su ukucana, osim kad je ime prepoznato kao padežni oblik
  muškog imena (tada se odbacuje završno "-a": "Bombardera" → "Bombarder").
- Grad ili druga vrednost koja ne postoji nigde u tabeli ne može se prepoznati iz rečenice — koristi se
  `Kolona = Vrednost`.
- Ako se ista vrednost javlja u dve kolone sa sličnom učestalošću (dve kolone grada), a upit ne kaže koja, ostaje
  presek — npr. "uplate iz Novog Sada" traži i mesto primaoca i mesto uplate.
- Trodelna imena ("Ana Marija Ilić") se razdvajaju na ime i prezime samo ako su obe prve reči poznata imena.
- Potpis u PDF nalogu se ne popunjava (baza nema odgovarajuću kolonu) — polje ostaje prazno.
- Spajanje tabela (`TableJoiner`) prepoznaje identitet samo preko **imena i prezimena osobe** (ne preko npr.
  naziva ustanove/ID-ja) i samo kad tabela ima kolonu(e) imena. Prag (bar 2 ista imena, bar 30% manje tabele)
  je heuristika — dve stvarno povezane, ali velike tabele sa malim stvarnim preklapanjem se možda neće spojiti;
  dve tabele o istim osobama ali sa dosledno drugačije zapisanim imenima (nadimci, inicijali) se neće prepoznati.
- Dok je šablon učitan, rečenica sa glagolom "popuni/napravi/ispuni…" uvek popunjava taj šablon. Za izmenu Excel
  tabele koristi izjavu ("Dodaj …", "Marko Markovic ima platu 55000") — te reči nisu naredbe za obrasce.
- Ukucane vrednosti polja rade samo za šablone koji navode nazive polja (`PdfTemplateFields.fieldAliasesFor` — sada
  Nalog za uplatu); za `.docx` šablone i dalje popunjava baza. Vrednost se završava na prvom zarezu (osim decimalnog
  "3.500,50"), pa adresa sa zarezom u vrednosti mora da se ukuca bez njega ili posle tačka-zareza.
- Nema uslova po datumu ("uplate od 12. maja", "iz maja") — datum se zadaje preko `Kolona = Vrednost`
  ("Datum uplate = 2026-05-12"). Skraćenice imena ("lk jovanovic") se ne prepoznaju.
- Ugrađeni nadimci šablona (npr. "uplatnica") su u kodu (`PdfTemplateFields.aliasesFor`) i isti su na svakom
  računaru; sopstveni nadimci se uče preko `/nauci` i čuvaju se u lokalnoj kopiji aktivne verzije modela
  (`models/local/<verzija>.bin`), pa važe samo na tom računaru.
- `DocxFormReader` radi samo za jedan od 6 poznatih Word obrazaca (iste definicije kao punjenje) — nepoznat `.docx`
  se ne prepoznaje (`detectTemplate` vraća `null`). Kućica (`CHECK`) se čita samo kao označena/neoznačena, ne i
  tačan tekst koji ju je markirao (npr. "X" iz baze) — inherentno ograničenje, kućica ne pamti šta ju je zaokružilo.
  Spajanje više popunjenih primeraka u Excel ("Zorka 1.1") zahteva da svi budu **isti** obrazac — mešoviti izbor
  fajlova se preskače po jedan (uz poruku), ne pokušava da se pomeša u jednu tabelu.
- **Ekstrakcija entiteta posle "iz"/"od"/"kod"** ("Zorka 1.4") ponekad pogrešno prepozna običnu imenicu koja NIJE
  mesto kao entitet (npr. "vratio se iz prodavnice") — poznat, prihvaćen kompromis čistog Naive Bayes-a nad
  nezavisnim obeležjima bez prave liste mesta; u praksi jeftino jer se entitet dalje ionako proverava protiv
  učitanih podataka.
- **Lekcije iz dnevnika učenja važe za sve verzije** (Zorka 1.0–1.8) — dnevnik je jedan, a model koji se učita pravi se
  iz korpusa + svih aktivnih lekcija, bez obzira u kojoj verziji je lekcija nastala.
- **Karantin** ("Zorka 1.7") broji svaku reč velikim slovom iz polja za osobu, pa i opštu reč ("Ulica", "Škola") — posle
  3 viđenja i ona postane entitet; karantin to usporava, ne sprečava (`/zaboravi` radi samo za lekcije namere, ne za
  reči — naučena reč se trenutno ne može ukloniti iz aplikacije).
- **Vektori reči** ("Zorka 1.8") su učeni nad ~67.000 reči uskog domena (plate, adrese, kontakti, poslovi, uplate,
  škole). Reči van tog domena nemaju pouzdano značenje, pa se biranje kolone za prikaz po značenju ne koristi (merenje u
  odeljku 7d); sinonim koji se nijednom ne javlja u domenskom tekstu ("nagrada" za "Bonus") se ne prepoznaje.
- **Analitika** ("Zorka 1.9") razume ono što je u paketu konteksta i u rečima pitanja; grad koji je u podacima podeljen
  na gradske opštine čiji nazivi ne sadrže ime grada ("u Nišu" → samo "Palilula (Niš)", ne i Medijana, Pantelej…) se ne
  sabira ceo. Paket konteksta postoji samo za izborne rezultate (format RIK); za druge tabele Zorka 2.0 sama zaključuje
  značenje kolona (odeljak 7f), ali izračunate mere (količnik dve kolone) postoje tek kad se napiše paket ili ih korisnik
  definiše u razgovoru. Imena lista (osim `lista_1` = Aleksandar Vučić) agent ne zna dok mu se ne kažu.
- **Značenje kolona** ("Zorka 2.0") dolazi iz naziva, vrednosti i opšteg rečnika (45 pravila za plate, cene, količine,
  iznose, ocene, godine, nekretnine i vozila). Kolona čiji naziv ne liči ni na šta iz rečnika razume se samo po rečima
  iz svog naziva; nema poređenja dve kolone u istom redu ("količina ispod minimalne zalihe") ni značenja vrednosti
  ("dug" = status "Neplaćeno").
- **Naučen kontekst** (`kontekst.tsv`) važi za svaku tabelu koja ima tu kolonu i trenutno se briše samo ručno iz fajla.
- `AppWindow` je i posle druge podele (Faza 2) velik (~2500 redova): obrada prompta, učitavanje fajlova i popunjavanje obrazaca su još u njemu.
- **Uređivač šablona** ("Zorka 1.5") nema pravi (piksel-tačan) prikaz dokumenta, samo strukturni spisak blokova
  (`DocumentStructureScanner`) — POI ne daje renderer stranice. Prepoznavanje PRIVUČENOG/izabranog fajla kao već
  postojećeg sopstvenog šablona je po NAZIVU fajla, isto ograničenje kao kod ugrađenih šablona (klik na sam red
  šablona u panelu tom problemu ne podleže, jer ne zavisi od naziva fajla).
