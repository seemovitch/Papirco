package form;

//Poznati Word (.docx) obrasci: gde u dokumentu ide koje polje i iz koje kolone baze (za obrasce ministarstava i agencija
//koji nemaju "___" prazna polja nego prazne celije tabele, prazne redove ispod naslova, crte za popunjavanje ili kucice).
//Nazivi kolona odgovaraju bazama 02..08 (Desktop\Data) - pogledaj list "Polje u obrascu" u svakoj bazi.
//made by: @seemovitch

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class DocxFormTemplates {

    public enum Kind {
        CELL,               // tabela[table], red[row], celija[col] dobija vrednost
        CELL_APPEND,        // vrednost se DODAJE na kraj teksta te celije (celija ima samo naslov, npr. "Datum podnosenja")
        CELL_REGEX,         // u celiji se zamenjuje deo teksta koji odgovara izrazu (npr. crte "______")
        CELL_YESNO,         // u celiji "Da   Ne" istice se izabrana opcija
        APPEND,             // vrednost se dodaje na kraj paragrafa koji pocinje datim tekstom ("Naziv zadruge:")
        AFTER_HEADING,      // vrednost ide u prvi prazan paragraf ISPOD naslova (ili u nov paragraf ispod njega)
        REGEX,              // u paragrafu koji pocinje datim tekstom zamenjuje se deo koji odgovara izrazu
        UNDERSCORE_ABOVE,   // linija "______" IZNAD paragrafa koji pocinje datim tekstom (natpis ispod linije)
        UNDERSCORE_LINES,   // niz paragrafa sastavljenih od "____" posle naslova - tekst se raspodeljuje po redovima
        CHECK,              // kucica ispred paragrafa koji pocinje datim tekstom se cekira ako vrednost nije prazna
        REPLACE_PARAGRAPH   // ceo paragraf koji pocinje datim tekstom se zamenjuje vrednoscu
    }

    // label = naziv polja (za korisnika), spec = sastav vrednosti iz kolona baze ("{KOLONA}", "{KOLONA|novac}")
    public record Field(String label, Kind kind, String text, String pattern, int table, int row, int col, int count, String spec) {
    }

    public record Definition(List<Field> fields, String nameLabel) {
        public List<String> labels() {
            List<String> l = new ArrayList<>();
            for (Field f : fields) {
                l.add(f.label());
            }
            return l;
        }

        public Map<String, String> specs() {
            Map<String, String> m = new LinkedHashMap<>();
            for (Field f : fields) {
                m.put(f.label(), f.spec());
            }
            return m;
        }
    }

    private static final Map<String, Definition> BY_FILE = new LinkedHashMap<>();

    private DocxFormTemplates() {
    }

    public static boolean has(String fileName) {
        return fileName != null && BY_FILE.containsKey(fileName.toLowerCase(Locale.ROOT));
    }

    public static Definition forFile(String fileName) {
        return fileName == null ? null : BY_FILE.get(fileName.toLowerCase(Locale.ROOT));
    }

    // Nazivi (mala slova) SVIH poznatih obrazaca - koristi se za prepoznavanje kog obrasca je dati (mozda
    // popunjen, mozda drugacije nazvan) fajl primerak (vidi form.DocxFormReader.detectTemplate)
    public static java.util.Set<String> knownFileNames() {
        return BY_FILE.keySet();
    }

    public static List<String> labelsFor(String fileName) {
        Definition d = forFile(fileName);
        return d == null ? List.of() : d.labels();
    }

    public static Map<String, String> specsFor(String fileName) {
        Definition d = forFile(fileName);
        return d == null ? Map.of() : d.specs();
    }

    // Drugi nazivi kojima korisnik zove obrazac ("prijava", "zahtev za lokaciju"...) - bez dijakritika, mala slova
    private static final Map<String, List<String>> NICKNAMES = new LinkedHashMap<>();

    static {
        NICKNAMES.put("prijava-javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx",
                List.of("prijava", "prijava ucenicke zadruge", "prijava na javni poziv", "prijava za ucenicke zadruge", "obrazac 1"));
        NICKNAMES.put("prijava-na-javni-konkurs-2025.docx",
                List.of("prijava", "prijava na konkurs", "prijava na javni konkurs", "prijava za konkurs", "obrazac 1"));
        NICKNAMES.put("zahtev_za_informacije_o_lokaciji.docx",
                List.of("zahtev", "zahtev za lokaciju", "zahtev za informaciju o lokaciji", "informacija o lokaciji", "informacije o lokaciji", "lokacijski uslovi"));
        NICKNAMES.put("zahtev-informacije-od-javnog-znacaja.docx",
                List.of("zahtev", "zahtev za informacije", "zahtev za pristup informaciji", "informacije od javnog znacaja", "informacija od javnog znacaja"));
        NICKNAMES.put("predlog-projekta-javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx",
                List.of("predlog projekta", "predlog projekta ucenicke zadruge", "projekat ucenicke zadruge", "obrazac 2"));
        NICKNAMES.put("predlog-programa.docx", List.of("predlog programa", "program", "obrazac 2"));
        NICKNAMES.put("javni-poziv-ucenicke-zadruge-osnovne-skole-2024.xlsx",
                List.of("budzet", "budzet projekta", "obrazac budzeta", "obrazac 3"));
        NICKNAMES.put("diploma.docx", List.of("diploma", "diplomu", "priznanje", "radnik meseca"));
    }

    public static List<String> aliasesFor(String fileName) {
        return fileName == null ? List.of() : NICKNAMES.getOrDefault(fileName.toLowerCase(Locale.ROOT), List.of());
    }

    // Nazivi polja u recenici ("naziv ustanove ОШ Нова, pib 123456789"): labela bez zagrade
    public static Map<String, List<String>> fieldAliasesFor(String fileName) {
        Definition d = forFile(fileName);
        if (d == null) {
            return Map.of();
        }
        Map<String, List<String>> aliases = new LinkedHashMap<>();
        Map<String, Integer> uses = new LinkedHashMap<>();
        for (Field f : d.fields()) {
            String label = f.label().replaceAll("\\s*\\([^)]*\\)", "").replace("–", " ").replaceAll("\\s+", " ").trim();
            if (label.length() >= 3 && !label.contains(":") && !label.contains("/") && !label.contains(",")) {
                aliases.put(f.label(), List.of(label));
                uses.merge(label, 1, Integer::sum);
            }
        }
        // isti naziv za dva polja ("potrebne masine..." od Ministarstva / iz drugih izvora) - dvosmisleno, ne ukucava se
        aliases.values().removeIf(l -> uses.get(l.get(0)) > 1);
        return aliases;
    }

    // Polje po kojem se trazi red u bazi ("za naziv ustanove Nova"), a ne ukucana vrednost
    public static java.util.Set<String> lookupLabelsFor(String fileName) {
        Definition d = forFile(fileName);
        return d == null || d.nameLabel() == null ? java.util.Set.of() : java.util.Set.of(d.nameLabel());
    }

    // ---- fabrike polja
    private static Field cell(String label, int t, int r, int c, String spec) {
        return new Field(label, Kind.CELL, null, null, t, r, c, 0, spec);
    }

    private static Field cellAppend(String label, int t, int r, int c, String spec) {
        return new Field(label, Kind.CELL_APPEND, null, null, t, r, c, 0, spec);
    }

    private static Field cellRegex(String label, int t, int r, int c, String regex, String spec) {
        return new Field(label, Kind.CELL_REGEX, null, regex, t, r, c, 0, spec);
    }

    private static Field cellYesNo(String label, int t, int r, int c, String spec) {
        return new Field(label, Kind.CELL_YESNO, null, null, t, r, c, 0, spec);
    }

    private static Field append(String label, String paragraphStart, String spec) {
        return new Field(label, Kind.APPEND, paragraphStart, null, 0, 0, 0, 0, spec);
    }

    private static Field afterHeading(String label, String headingStart, String spec) {
        return new Field(label, Kind.AFTER_HEADING, headingStart, null, 0, 0, 0, 0, spec);
    }

    private static Field regex(String label, String paragraphStart, String regex, String spec) {
        return new Field(label, Kind.REGEX, paragraphStart, regex, 0, 0, 0, 0, spec);
    }

    private static Field above(String label, String labelParagraphStart, String spec) {
        return new Field(label, Kind.UNDERSCORE_ABOVE, labelParagraphStart, null, 0, 0, 0, 0, spec);
    }

    private static Field lines(String label, String headingStart, int count, String spec) {
        return new Field(label, Kind.UNDERSCORE_LINES, headingStart, null, 0, 0, 0, count, spec);
    }

    private static Field check(String label, String paragraphStart, String spec) {
        return new Field(label, Kind.CHECK, paragraphStart, null, 0, 0, 0, 0, spec);
    }

    private static Field replaceParagraph(String label, String paragraphStart, String spec) {
        return new Field(label, Kind.REPLACE_PARAGRAPH, paragraphStart, null, 0, 0, 0, 0, spec);
    }

    private static String col(String column) {
        return "{" + column + "}";
    }

    private static String money(String column) {
        return "{" + column + "|novac}";
    }

    static {
        // ===== 02: Obrazac br. 1 - Prijava na javni poziv (ucenicke zadruge, osnovne skole 2024) =====
        List<Field> prijavaZadruge = new ArrayList<>();
        String[][] rowsZadruge = {
                {"naziv ustanove (podnosioca predloga projekta)", "NAZIV_USTANOVE"},
                {"opština i mesto", "OPSTINA_I_MESTO"},
                {"školska uprava", "SKOLSKA_UPRAVA"},
                {"adresa podnosioca", "ADRESA_PODNOSIOCA"},
                {"tel/faks", "TEL_FAKS"},
                {"internet adresa / e-mail", "INTERNET_ADRESA_EMAIL"},
                {"matični broj", "MATICNI_BROJ"},
                {"PIB", "PIB"},
                {"naziv učeničke zadruge", "NAZIV_UCENICKE_ZADRUGE"},
                {"naziv predloga projekta", "NAZIV_PREDLOGA_PROJEKTA"},
                {"ovlašćeno lice, direktor škole", "OVLASCENO_LICE_DIREKTOR"},
                {"adresa ovlašćenog lica", "ADRESA_OVLASCENOG_LICA"},
                {"tel/faks ovlašćenog lica", "TEL_FAKS_OVLASCENOG_LICA"},
                {"e-mail ovlašćenog lica", "EMAIL_OVLASCENOG_LICA"}
        };
        for (int i = 0; i < rowsZadruge.length; i++) {
            prijavaZadruge.add(cell(rowsZadruge[i][0], 0, i + 1, 1, col(rowsZadruge[i][1])));
        }
        prijavaZadruge.add(regex("datum", "Датум:", "_{3,}", col("DATUM")));
        BY_FILE.put("prijava-javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx",
                new Definition(Collections.unmodifiableList(prijavaZadruge), "naziv ustanove (podnosioca predloga projekta)"));

        // ===== 05: Obrazac br. 1 - Prijava na javni konkurs 2025 =====
        List<Field> prijavaKonkurs = new ArrayList<>();
        String[][] rowsKonkurs = {
                {"naziv udruženja (podnosioca predloga programa)", "NAZIV_UDRUZENJA"},
                {"pravni status udruženja", "PRAVNI_STATUS"},
                {"naziv programa", "NAZIV_PROGRAMA"},
                {"prioritetna oblast", "PRIORITETNA_OBLAST"},
                {"PIB udruženja", "PIB"},
                {"matični broj udruženja", "MATICNI_BROJ"},
                {"banka i broj računa udruženja", "BANKA_I_BROJ_RACUNA"},
                {"zvanična adresa udruženja", "ZVANICNA_ADRESA"},
                {"telefon/faks", "TELEFON_FAKS"},
                {"e-mail i veb stranica", "EMAIL_WEB"},
                {"odgovorno lice udruženja (ime i prezime, funkcija, mejl, mobilni)", "ODGOVORNO_LICE"}
        };
        for (int i = 0; i < rowsKonkurs.length; i++) {
            prijavaKonkurs.add(cell(rowsKonkurs[i][0], 0, i, 1, col(rowsKonkurs[i][1])));
        }
        prijavaKonkurs.add(regex("datum", "Датум:", "_{3,}", col("DATUM")));
        BY_FILE.put("prijava-na-javni-konkurs-2025.docx",
                new Definition(Collections.unmodifiableList(prijavaKonkurs), "naziv udruženja (podnosioca predloga programa)"));

        // ===== 07: Zahtev za izdavanje informacije o lokaciji (APPU) =====
        List<Field> lokacija = new ArrayList<>();
        lokacija.add(cellRegex("datum", 1, 0, 0, "_{3,}", col("DATUM")));
        lokacija.add(cell("ime i prezime lica / naziv pravnog lica", 2, 0, 1, col("PODNOSILAC")));
        lokacija.add(cell("adresa prebivališta lica / poslovnog sedišta", 2, 1, 1, col("ADRESA_PREBIVALISTA_SEDISTA")));
        lokacija.add(cell("kontakt telefon i e-mail podnosioca zahteva", 2, 2, 1, col("KONTAKT_TELEFON_EMAIL")));
        lokacija.add(cell("ime i prezime ovlašćenog lica i kontakt", 2, 3, 1, col("OVLASCENO_LICE_KONTAKT")));
        lokacija.add(cell("broj katastarske parcele (ili parcela)", 3, 0, 1, col("BROJ_KATASTARSKE_PARCELE")));
        lokacija.add(cell("katastarska opština", 3, 1, 1, col("KATASTARSKA_OPSTINA")));
        lokacija.add(cell("gradska opština", 3, 2, 1, col("GRADSKA_OPSTINA")));
        lokacija.add(cell("vrsta, odnosno namena objekta (član 133. ZPI)", 3, 3, 1, col("VRSTA_NAMENA_OBJEKTA")));
        lokacija.add(cellYesNo("ostali podaci po potrebi (da / ne)", 3, 4, 1, col("OSTALI_PODACI")));
        BY_FILE.put("zahtev_za_informacije_o_lokaciji.docx",
                new Definition(Collections.unmodifiableList(lokacija), "ime i prezime lica / naziv pravnog lica"));

        // ===== 08: Zahtev za pristup informaciji od javnog znacaja (MGSI) =====
        List<Field> javniZnacaj = new ArrayList<>();
        javniZnacaj.add(replaceParagraph("organ vlasti", "МИНИСТАРСТВО ГРАЂЕВИНАРСТВА", "{ORGAN_VLASTI|velika}"));
        javniZnacaj.add(replaceParagraph("sedište organa", "Београд  Немањина", col("SEDISTE_ORGANA")));
        javniZnacaj.add(check("obaveštenje da li poseduje traženu informaciju", "обавештење да ли", col("CHK_OBAVESTENJE")));
        javniZnacaj.add(check("uvid u dokument", "увид у документ", col("CHK_UVID")));
        javniZnacaj.add(check("kopija dokumenta", "копију документа", col("CHK_KOPIJA")));
        javniZnacaj.add(check("dostavljanje kopije dokumenta", "достављање копије", col("CHK_DOSTAVLJANJE")));
        javniZnacaj.add(check("poštom", "поштом", col("CHK_POSTOM")));
        javniZnacaj.add(check("elektronskom poštom", "електронском поштом", col("CHK_ELEKTRONSKOM_POSTOM")));
        javniZnacaj.add(check("na drugi način", "на други начин", col("CHK_DRUGI_NACIN")));
        javniZnacaj.add(regex("drugi način – opis", "на други начин", "_{3,}", col("DRUGI_NACIN_OPIS")));
        javniZnacaj.add(lines("opis tražene informacije", "Овај захтев се односи", 4, col("OPIS_INFORMACIJE")));
        javniZnacaj.add(above("tražilac informacije – ime i prezime", "Име и презиме", col("TRAZILAC_IME_PREZIME")));
        javniZnacaj.add(regex("mesto", "У _", "_{3,}", col("MESTO")));
        javniZnacaj.add(above("adresa", "Адреса", col("TRAZILAC_ADRESA")));
        javniZnacaj.add(regex("dan i mesec", "дана", "_{3,}", col("DAN_I_MESEC")));
        javniZnacaj.add(regex("godina (poslednje dve cifre)", "дана", "(?<=20)_{2}", col("GODINA_DVE_CIFRE")));
        javniZnacaj.add(above("drugi podaci za kontakt", "Други подаци за контакт", col("DRUGI_PODACI_ZA_KONTAKT")));
        BY_FILE.put("zahtev-informacije-od-javnog-znacaja.docx",
                new Definition(Collections.unmodifiableList(javniZnacaj), "tražilac informacije – ime i prezime"));

        // ===== 03: Obrazac br. 2 - Predlog projekta (ucenicke zadruge 2024) =====
        List<Field> projekat = new ArrayList<>();
        projekat.add(cell("naziv podnosioca predloga projekta", 0, 0, 1, col("NAZIV_PODNOSIOCA")));
        projekat.add(cell("naziv predloga projekta", 0, 1, 1, col("NAZIV_PREDLOGA_PROJEKTA")));
        projekat.add(cell("ukupan budžet", 1, 0, 1, money("UKUPAN_BUDZET")));
        projekat.add(cell("budžet za nabavku mašina, opreme, sredstava i materijala", 1, 1, 1, money("BUDZET_ZA_NABAVKU")));
        projekat.add(cell("ostala sredstva i izvor (ukoliko postoje)", 1, 2, 1, col("OSTALA_SREDSTVA_I_IZVOR")));
        projekat.add(cellAppend("datum podnošenja", 2, 0, 0, col("DATUM_PODNOSENJA")));
        projekat.add(cell("oznaka projekta (popunjava Ministarstvo)", 3, 0, 1, col("OZNAKA_PROJEKTA")));
        projekat.add(append("naziv učeničke zadruge", "Назив ученичке задруге:", col("NAZIV_UCENICKE_ZADRUGE")));
        projekat.add(append("datum registracije zadruge u APR-u", "Датум регистрације ученичке задруге", col("DATUM_REGISTRACIJE_APR")));
        projekat.add(append("direktor učeničke zadruge", "Директор ученичке задруге:", col("DIREKTOR_ZADRUGE")));
        projekat.add(append("pedagoški rukovodilac zadruge", "Педагошки руководилац ученичке задруге:", col("PEDAGOSKI_RUKOVODILAC")));
        projekat.add(append("pretežna delatnost zadruge", "Претежна делатност ученичке задруге:", col("PRETEZNA_DELATNOST")));
        projekat.add(append("sekcije zadruge", "Секције ученичке задруге:", col("SEKCIJE")));
        projekat.add(append("ukupan broj zadrugara", "Укупан број задругара:", col("UKUPAN_BROJ_ZADRUGARA")));
        projekat.add(append("broj učenika zadrugara", "број ученика задругара:", col("BROJ_UCENIKA_ZADRUGARA")));
        projekat.add(append("broj nastavnika zadrugara", "број наставника задругара:", col("BROJ_NASTAVNIKA_ZADRUGARA")));
        projekat.add(append("broj roditelja zadrugara", "број родитеља задругара:", col("BROJ_RODITELJA_ZADRUGARA")));
        projekat.add(append("broj ostalih zadrugara", "број осталих задругара:", col("BROJ_OSTALIH_ZADRUGARA")));
        projekat.add(append("naziv projekta", "Назив пројекта:", col("NAZIV_PREDLOGA_PROJEKTA")));
        projekat.add(afterHeading("cilj", "Циљ:", col("CILJ")));
        projekat.add(afterHeading("očekivani ishodi projekta", "Очекивани исходи пројекта:", col("OCEKIVANI_ISHODI")));
        projekat.add(afterHeading("kompetencije koje projekat razvija", "Компетенције које пројекат развија:", col("KOMPETENCIJE")));
        projekat.add(append("obuhvat – broj učenika", "- број ученика", col("OBUHVAT_BROJ_UCENIKA")));
        projekat.add(append("obuhvat – broj zaposlenih u školi", "- број запослених у школи", col("OBUHVAT_BROJ_ZAPOSLENIH")));
        projekat.add(append("obuhvat – broj roditelja", "- број родитеља", col("OBUHVAT_BROJ_RODITELJA")));
        projekat.add(afterHeading("potrebne mašine, oprema i sredstva (od Ministarstva)", "Потребне машине, опрема и средства (за које", col("MASINE_OPREMA_OD_MINISTARSTVA")));
        projekat.add(afterHeading("potrebne mašine, oprema i sredstva (iz drugih izvora)", "Потребне машине, опрема и средства (који", col("MASINE_OPREMA_IZ_DRUGIH_IZVORA")));
        projekat.add(afterHeading("pregled aktivnosti sa vremenskom dinamikom", "Преглед активности које ће бити", col("PREGLED_AKTIVNOSTI")));
        projekat.add(afterHeading("način praćenja i vrednovanja ishoda", "Начин праћења и вредновања", col("NACIN_PRACENJA")));
        projekat.add(afterHeading("održivost projekta", "Одрживост пројекта:", col("ODRZIVOST")));
        BY_FILE.put("predlog-projekta-javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx",
                new Definition(Collections.unmodifiableList(projekat), "naziv podnosioca predloga projekta"));

        // ===== 04: Obrazac br. 2 - Predlog programa (konkurs 2025) =====
        List<Field> program = new ArrayList<>();
        program.add(cell("naziv podnosioca predloga programa", 0, 0, 1, col("NAZIV_PODNOSIOCA")));
        program.add(cell("naziv programa", 0, 1, 1, col("NAZIV_PROGRAMA")));
        program.add(cell("prioritetna oblast za koju konkurišete", 0, 2, 1, col("PRIORITETNA_OBLAST")));
        program.add(cell("ukupan budžet programa", 1, 0, 1, money("UKUPAN_BUDZET_PROGRAMA")));
        program.add(cell("iznos koji se traži od Ministarstva prosvete", 1, 1, 1, money("IZNOS_OD_MINISTARSTVA")));
        program.add(cell("drugi izvori finansiranja", 1, 2, 1, money("DRUGI_IZVORI_FINANSIRANJA")));
        program.add(cell("datum podnošenja", 2, 0, 1, col("DATUM_PODNOSENJA")));
        program.add(cell("oznaka programa (popunjava Ministarstvo)", 3, 0, 1, col("OZNAKA_PROGRAMA")));
        program.add(afterHeading("sažetak programa", "САЖЕТАК ПРОГРАМА", col("SAZETAK_PROGRAMA")));
        program.add(afterHeading("opis problema", "ОПИС ПРОБЛЕМА", col("OPIS_PROBLEMA")));
        program.add(afterHeading("cilj programa", "ЦИЉ ПРОГРАМА", col("CILJ_PROGRAMA")));
        program.add(cell("aktivnosti programa", 4, 0, 0, col("AKTIVNOSTI_PROGRAMA")));
        program.add(afterHeading("korisnici programa", "КОРИСНИЦИ ПРОГРАМА", col("KORISNICI_PROGRAMA")));
        program.add(afterHeading("rezultati programa", "РЕЗУЛТАТИ ПРОГРАМА", col("REZULTATI_PROGRAMA")));
        program.add(afterHeading("potrebni resursi", "ПОТРЕБНИ РЕСУРСИ", col("POTREBNI_RESURSI")));
        program.add(cellRegex("budžet projekta – naziv projekta", 5, 0, 1, "_{3,}", col("NAZIV_PROGRAMA")));
        // tabela budzeta: kolone 1..9 = kategorija, jedinica mere, cena, kolicina, ukupna suma, trazeni iznos (MP), ucesce
        // podnosioca, ucesce drugih donatora, ukupno; kolona 0 je redni broj
        String[] costCols = {"NAZIV", "JED_MERE", "CENA", "KOLICINA", "SUMA", "TRAZENO_MP", "UCESCE_PODNOSIOCA", "DRUGI_DONATORI", "TOTAL"};
        String[] costLabels = {"kategorija troška", "jedinica mere", "cena", "količina", "ukupna suma", "traženi iznos iz budžeta MP",
                "učešće podnosioca", "učešće drugih donatora i lokalne zajednice", "ukupno (7+8+9)"};
        for (int i = 1; i <= 6; i++) {
            for (int k = 0; k < costCols.length; k++) {
                String column = "AKT_" + i + "_" + costCols[k];
                program.add(cell("I aktivnost " + i + ": " + costLabels[k], 5, 4 + i, k + 1, k == 0 || k == 1 || k == 3 ? col(column) : money(column)));
            }
        }
        program.add(cell("I troškovi aktivnosti – subtotal", 5, 15, 9, money("AKT_SUBTOTAL")));
        for (int i = 1; i <= 3; i++) {
            for (int k = 0; k < costCols.length; k++) {
                String column = "ORG_" + i + "_" + costCols[k];
                program.add(cell("II organizacioni trošak " + i + ": " + costLabels[k], 6, i, k + 1, k == 0 || k == 1 || k == 3 ? col(column) : money(column)));
            }
        }
        program.add(cell("II organizacioni troškovi – subtotal", 6, 6, 9, money("ORG_SUBTOTAL")));
        for (int k = 0; k < costCols.length; k++) {
            String column = "OST_1_" + costCols[k];
            program.add(cell("III ostali trošak 1: " + costLabels[k], 6, 8, k + 1, k == 0 || k == 1 || k == 3 ? col(column) : money(column)));
        }
        program.add(cell("III ostali troškovi – subtotal", 6, 10, 9, money("OST_SUBTOTAL")));
        program.add(cell("TOTAL – traženi iznos iz budžeta MP", 6, 11, 6, money("TOTAL_TRAZENO_MP")));
        program.add(cell("TOTAL – učešće podnosioca", 6, 11, 7, money("TOTAL_UCESCE_PODNOSIOCA")));
        program.add(cell("TOTAL – učešće drugih donatora", 6, 11, 8, money("TOTAL_DRUGI_DONATORI")));
        program.add(cell("TOTAL – ukupno", 6, 11, 9, money("TOTAL_UKUPNO")));
        // vremenski okvir: kolone 1..3 = aktivnost, nosilac, partneri; 4..8 = AVG, SEP, OKT, NOV, DEC (X = odvija se)
        String[] timeCols = {"AKTIVNOST", "NOSILAC", "PARTNERI", "AVG", "SEP", "OKT", "NOV", "DEC"};
        String[] timeLabels = {"aktivnost", "nosilac", "partneri", "avgust 2025", "septembar 2025", "oktobar 2025", "novembar 2025", "decembar 2025"};
        for (int i = 1; i <= 6; i++) {
            for (int k = 0; k < timeCols.length; k++) {
                program.add(cell("vremenski okvir, red " + i + ": " + timeLabels[k], 7, 1 + i, k + 1, col("VREMENSKI_" + i + "_" + timeCols[k])));
            }
        }
        BY_FILE.put("predlog-programa.docx", new Definition(Collections.unmodifiableList(program), "naziv podnosioca predloga programa"));

        // ===== 01: Obrazac br. 3 - Budzet projekta (Excel) - list 0, cell(label, 0, red, kolona) sa nulom kao pocetkom =====
        // Brojevi se upisuju kao BROJEVI (ne kao tekst), da zbirovi i format celija ostanu ispravni.
        List<Field> budzet = new ArrayList<>();
        budzet.add(cell("podnosilac predloga", 0, 1, 2, col("PODNOSILAC_PREDLOGA")));
        budzet.add(cell("naziv programa", 0, 2, 2, col("NAZIV_PROGRAMA")));
        String[] parts = {"VRSTA", "JEDINICA_MERE", "BROJ_JEDINICA", "IZNOS_PO_JEDINICI", "UKUPNO"};
        String[] partNames = {"vrsta troška", "jedinica mere", "broj jedinica", "iznos po jedinici", "ukupan iznos"};
        for (int r = 1; r <= 5; r++) {
            for (int c = 0; c < parts.length; c++) {
                budzet.add(cell(r + ". " + partNames[c], 0, 9 + r, 1 + c, col("TROSAK_" + r + "_" + parts[c])));
            }
        }
        budzet.add(cell("mašine, oprema i sredstva - ukupno", 0, 9, 5, col("UKUPNO_MASINE_OPREMA_SREDSTVA")));
        budzet.add(cell("operativni troškovi - ukupno", 0, 15, 2, col("OPERATIVNI_TROSKOVI_UKUPNO")));
        budzet.add(cell("ukupan budžet", 0, 16, 5, col("UKUPAN_BUDZET")));
        BY_FILE.put("javni-poziv-ucenicke-zadruge-osnovne-skole-2024.xlsx", new Definition(Collections.unmodifiableList(budzet), "podnosilac predloga"));
    }
}
