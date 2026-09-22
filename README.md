# Papirco — AI asistent za dokumente

Diplomski projekat: desktop aplikacija koja čita Excel/Word/PDF dokumente i odgovara na prirodne (srpske)
upite, popunjava Word i PDF obrasce i uređuje Excel podatke — sve preko ručno napisanog Naive Bayes modela i
regex/deklinacione gramatike, **bez** eksternog LLM-a ili API poziva.

## Pokretanje

Zahteva Java 21 i Maven. Biblioteke: Apache POI 5.3.0 (Excel/Word), Apache PDFBox 2.0.24 + Tabula 1.0.5 (PDF),
JavaFX 21.0.8 (GUI).

- **GUI (JavaFX):** pokreni `ui.Launcher` (posebna start-klasa koja zaobilazi "JavaFX runtime components are
  missing" grešku kad se pokreće direktno iz IDE-a bez modularnog classpath-a).
- **CLI:** pokreni `Main` za interaktivni rad u konzoli (`/file <putanja>`, `/form <putanja>`, `/nauci ...`, `/exit`, prompt).

Stanje modela (naučeni intenti/entiteti/aliasi) se čuva u `ai-model.bin` (u radnom direktorijumu) i učitava pri
sledećem pokretanju. Svaki poslati prompt dodatno trenira klasifikator namere, pa se `ai-model.bin` menja tokom rada.

## Funkcionalnosti

### 1. Razumevanje namere
Svaki upit se klasifikuje kao **EXTRACT_INFORMATION** (pitanje/pretraga) ili **FILL_FORM** (davanje/dodavanje
podataka ili popunjavanje obrasca), preko ručno treniranog Naive Bayes klasifikatora. Dijalog za potvrdu
omogućava ispravku pogrešne klasifikacije u trenutku, a ispravka odmah dodatno trenira model.

**Pitanja i naredbe ne menjaju podatke.** Upit sa upitnikom ili upitnom rečju na početku ("Ko…", "Koliko…",
"Da li…", "Prikaži…") i naredba za pravljenje obrasca ("Popuni…", "Ispuni…", "Napravi…", "Kreiraj…", "Izradi…",
"Pripremi…") se nikad ne tumače kao izjava sa novim podacima, pa ne mogu da dodaju red ili kolonu niti da naprave
`… - dopuna - …xlsx` (čak ni kad sadrže "=", npr. "Napravi uplatnicu za korisnika sa ID = 1"). Podaci se menjaju
samo izjavama ("Marko Markovic je iz Beograda", "Dodaj Petra Petrovića…").

### 2. Pretraga / izvlačenje informacija
- **Vrednosni filteri** — bilo koja pomenuta vrednost ćelije, kombinovano sa AND (npr. "ljudi iz Beograda koji su zaposleni").
- **Više vrednosti u istoj koloni = ILI** — "iz Beograda i Novog Sada", "Luka Jovanović i Milan Stojanović": ako delovi
  upita (razdvojeni sa "i", "te", "ili" ili zarezom) traže iste kolone sa različitim vrednostima, uslovi se ne mogu
  ispuniti istovremeno pa znače ILI. "Ime Marko i grad Beograd" ostaje I.
- **Pretraga preko `Kolona = Vrednost`** — "korisnik sa ID = 1", "id=7": ako kolona postoji i neki red ima tu
  vrednost, to je pretraga tog reda (radi i za vrednosti od jednog znaka, koje se inače ne prepoznaju). Više
  vrednosti iste kolone znači ILI: "ID = 4 i ID = 5" vraća oba reda. Radi i za pitanja ("Koliki je iznos za
  korisnika sa ID = 1?" → `5000`).
- **Brojni opsezi** — "veća plata od X", "manje od X", "između X i Y", fleksibilan red reči, komparativni pridevi.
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
  ime na početku rečenice ("Marko Markovic je iz Beograda" — model inače uči da je prva reč glagol).
- Ako ništa strukturirano ne poklopi upit, pada na pretragu teksta/reda sa najvećim preklapanjem reči.

### 3. Izvoz rezultata pretrage
Na EXTRACT_INFORMATION upit, korisnik bira da rezultat vidi **u četu** ili kao **nov Excel fajl** — izvezeni
fajl sadrži samo kolone stvarno relevantne za taj upit.

### 4. Popunjavanje obrazaca (Word i PDF)
Učitava `.docx` ili `.pdf` šablon, poklapa labelu svakog praznog polja sa odgovarajućom kolonom podataka
(deklinaciono/pismo-tolerantno) i popunjava ga — za **jednu** osobu ili za **sve** osobe koje odgovaraju upitu
odjednom ("za Luku i Milana", "za sve iz Beograda"), svaka u svom fajlu.

- **Polje bez odgovarajuće kolone se preskače** — ostaje prazno, ne dobija "najbližu" vrednost. Nema pogađanja
  prve kolone, a tabela sinonima ("grad"~"mesto"~"odakle"~"iz") važi samo za labele koje ne govore ništa
  drugo ("koji je iz" → Grad, ali "Mesto i datum prijema" se preskače). Aplikacija u četu navodi šta je
  preskočeno: `Preskočena polja (nema odgovarajuće kolone u bazi): potpis uplatioca`.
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
- **Izlazni folderi** — popunjeni PDF-ovi idu na Desktop u `<naziv šablona> - popunjeno` (npr.
  `Nalog_Za_Uplatu - popunjeno`), jedan fajl po osobi (`… - Luka Jovanović.pdf`, uz " (2)" kod istog imena).
  Popunjeni `.docx` idu u `AI-Obrazac-<timestamp>`.
- **Koji šablon se popunjava** — upit se odnosi na učitani šablon ako (a) pominje njegov naziv, sa razmacima
  ili donjim crtama ("nalog za uplatu", "Nalog_Za_Uplatu"), u padežu, velikim slovima i bez dijakritika,
  (b) pominje neki njegov **nadimak** ("uplatnica", "uplatni nalog" za Nalog za uplatu — vidi odeljak 5), ili
  (v) počinje naredbom za popunjavanje ("Popuni za Luku Jovanovića", "Napravi uplatnicu za …"). Naredba uz
  učitan šablon važi za taj šablon bez obzira na to koju je nameru model predvideo. Upit koji ne poklopi ništa
  od ovoga ide na pretragu ili izmenu tabele, kao i ranije.

### 5. Gotovi šabloni (desni panel)
Panel "ČESTI ŠABLONI" sadrži šablone ugrađene u aplikaciju (`src/main/resources/templates/`); klik na red učitava
šablon u karticu "Popuni formular". Šabloni **ne ulaze u istoriju fajlova**.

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
- **Kontinuitet sesije** — prva izmena pravi `<naziv fajla> - dopuna - <timestamp>.xlsx`; svaka sledeća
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

### 8. GUI (JavaFX)
- **Gornja traka** (fiksna dok se čet skroluje): logo, **Izvezi razgovor** (čet u `.txt`) i **Podešavanja**
  (modal).
- **Dve "drop" kartice:** "Izvuci informacije" (izvorni podaci) i "Popuni formular" (šablon). Boja se animirano
  menja prema tipu učitanog fajla — **zeleno** Excel, **plavo** Word, **crveno** PDF — uz kratku "pulse"
  potvrdu. Fajl se učitava prevlačenjem ili klikom na karticu.
- **Istorija fajlova** (levo): jedan red po jedinstvenom fajlu (po apsolutnoj putanji), najsvežiji prvi, klik
  ponovo učitava taj fajl u odgovarajuću karticu; ponovni pristup ne pravi duplikat.
- **Čet** (u sredini) sa različitim bojama za korisnikove poruke i odgovore asistenta, animacijom ulaska poruka i
  avatarima.
- **Gotovi šabloni** (desno) — vidi odeljak 5.
- Senke, hover/klik animacije i tamna tema (`ui/app.css`); početna veličina prozora 1260×640.

## Struktura projekta

| Paket | Sadržaj |
|---|---|
| `ui` | `AppWindow` (ceo JavaFX prozor), `Launcher` |
| `agent` | `AIModel` (klasifikator namere, entiteti, filtriranje, agregati, popunjavanje polja), `AIInfoExtractor` (rešavanje polja obrazaca, šabloni vrednosti, format novca), `IntentClassifier`, `EntityExtractor`, `Tokenizer` |
| `form` | `Filler` (popunjavanje `.docx`/`.pdf`, izvoz Excela, izlazni folderi), `PdfTemplateFields` (mapa polja i šabloni vrednosti za ugrađene PDF šablone) |
| `parser`, `service` | Čitanje Excel/Word/PDF u `DocumentData` (tabele + tekst) |
| `model` | `Document`, `DocumentData`, `TableData`, `TextData`, `FormTemplate` |
| `utils` | `grammarUtils` (ćirilica↔latinica, dijakritici, padeži), `NameNormalizer` (ime/prezime u nominativ), `docUtils` |
| `resources` | `templates/` (ugrađeni PDF šabloni), `fonts/` (Liberation Sans), `ui/` (CSS, logo, ikonice) |

## Provera tačnosti

Tokom razvoja model je proveren nad stvarnim podacima (pokretanjem `AppWindow` i simuliranjem korisnika:
učitavanje fajlova, klik na šablon, unos prompta, potvrda dijaloga). Test-harness nije deo repozitorijuma.

- **Nalog za uplatu** (`trening_uplatnica.xlsx`, 100 redova): 9 načina pisanja prompta × 100 redova (nominativ,
  padež, bez dijakritika, `Nalog_Za_Uplatu`, prezime pa ime, VELIKA SLOVA…) — namera, prepoznavanje šablona,
  pronalaženje reda i sva polja 100%. Za svih 100 redova napravljen je stvarni PDF, ponovo učitan i upoređen:
  1100/1100 polja tačno. Upiti sa 2 i 3 osobe: 66/66.
- **Ostale baze:** škole (173 škole → opština, 17 opština → spisak) 100%; `test.xlsx` (plata/grad/zaposlen za sve
  osobe, agregati, "ko živi u <grad>") 100%; `tabela_popunjena caki.xlsx` (ćirilična zaglavlja, upiti u
  nominativu i genitivu) 100%.
- Posebni testovi: negacija po klauzuli (11/11), imena u padežu pri dodavanju reda (20/20), razdvojene/spojene
  kolone imena (35/35 za popunjavanje, 15/15 za pitanja, 7/7 za dodavanje), preskakanje polja bez kolone,
  pretraga preko `Kolona = Vrednost` i naredbe koje nisu izjave (12/12).
- Greške nađene u pravoj sesiji korisnika (izvezeni čet) su reprodukovane i ispravljene: naredba "Napravi
  uplatnicu za korisnika sa ID = 1" je pravila kolonu, red i `dopuna` fajl umesto da popuni učitani šablon.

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
- Dok je šablon učitan, rečenica koja počinje sa "Popuni…/Napravi…/Ispuni…" uvek popunjava taj šablon. Za izmenu
  Excel tabele koristi izjavu ("Dodaj …", "Marko Markovic ima platu 55000") — te reči nisu naredbe za obrasce.
- Ugrađeni nadimci šablona (npr. "uplatnica") su u kodu (`PdfTemplateFields.aliasesFor`) i isti su na svakom
  računaru; sopstveni nadimci se uče preko `/nauci` i čuvaju se u `ai-model.bin`, pa važe samo tamo gde se taj
  fajl koristi.
