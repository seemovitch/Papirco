package agent;

import model.DocumentData;
import model.TableData;
import utils.NumberParser;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Analiticka pitanja nad tabelom (Zorka 1.9) - ono sto obicna pretraga redova ne ume:
//   brojanje ("Na koliko mesta je lista_1 dobila izmedju 100 i 300 glasova?"),
//   pobede ("Na koliko mesta je lista pobedila?" - kolona je najveca medju srodnim kolonama lista_1..lista_30),
//   udeo u procentima ("Koliki procenat glasova je osvojio Aleksandar Vucic?"),
//   izracunate mere ("izlaznost" = glasali_biraci / upisani_biraci, vidi DataContext),
//   grupisanje ("U kom okrugu/opstini...", "po opstinama"), sortiranje i rang lista srodnih kolona.
//
// Tumacenje je u dva koraka kao i kod obicne pretrage: plan (sta je pitano: operacija, mera, grupisanje, uslovi) pa
// izvrsavanje nad redovima. Reci se prepoznaju po korenu (DataContext.sameWord), pa padezi i oblici ne smetaju; znacenje
// kolona dolazi iz konteksta (paket za tip tabele + ono sto je korisnik rekao u razgovoru). Pamti i o kome je bilo reci
// u prethodnom pitanju ("U kom okrugu je DOBIO najvise glasova?" posle pitanja o Vucicu).
final class Analytics {

    enum Op { COUNT, WINS, SHARE, TOP, SORT, TOTAL, WINNER, RANK, DIFF }

    // Mera po kojoj se racuna: kolona (col), kolicnik dve kolone u % (col / den), udeo kolone u zbiru srodnih kolona u %
    // (col + family), ili cela porodica srodnih kolona (rang lista: col = -1 + family)
    record Measure(int col, int den, List<Integer> family, String label, boolean average) {
        Measure(int col, int den, List<Integer> family, String label) {
            this(col, den, family, label, false);
        }

        boolean ratio() {
            return den >= 0;
        }

        boolean share() {
            return family != null && col >= 0;
        }

        boolean rank() {
            return family != null && col < 0;
        }

        boolean percent() {
            return ratio() || share();
        }
    }

    // Jedan deo odgovora (za "U kom okrugu/opstini" po jedan za okrug i za opstinu)
    record Section(String title, List<String> headers, List<List<String>> rows) {
    }

    // summary = recenice odgovora; sections = tabele (u cetu se prikazuje pocetak, u Excel/Word ide cela);
    // description = kako je pitanje protumaceno ("Shvatio sam: ...")
    record Result(List<String> summary, List<Section> sections, String description) {

        static final int CHAT_ROWS = 15;

        String chatText() {
            List<String> lines = new ArrayList<>(summary);
            for (Section s : sections) {
                if (s.rows().isEmpty()) {
                    continue;
                }
                if (sections.size() > 1 || s.rows().size() > 1) {
                    lines.add(s.title() + ":");
                }
                int shown = Math.min(CHAT_ROWS, s.rows().size());
                for (int r = 0; r < shown; r++) {
                    List<String> parts = new ArrayList<>();
                    for (int c = 0; c < s.headers().size(); c++) {
                        String v = c < s.rows().get(r).size() ? s.rows().get(r).get(c) : "";
                        if (!v.isBlank()) {
                            parts.add(s.headers().get(c) + ": " + v);
                        }
                    }
                    lines.add(String.join(", ", parts));
                }
                if (s.rows().size() > shown) {
                    lines.add("… i još " + (s.rows().size() - shown) + " (ceo spisak: dodaj „u excel” na kraj pitanja)");
                }
            }
            return String.join("; ", lines.stream().map(l -> l.replace(';', ',')).toList());
        }

        // Za izvoz: sve sekcije jedna ispod druge (svaka sa svojim naslovom i zaglavljem), a bez tabele - sam odgovor
        TableQuery.TableExtraction toExtraction() {
            List<Section> nonEmpty = sections.stream().filter(s -> !s.rows().isEmpty()).toList();
            if (nonEmpty.isEmpty()) {
                return new TableQuery.TableExtraction(List.of("Odgovor"),
                        summary.stream().map(List::of).toList(), null, this);
            }
            if (nonEmpty.size() == 1) {
                return new TableQuery.TableExtraction(nonEmpty.get(0).headers(), nonEmpty.get(0).rows(), null, this);
            }
            int width = nonEmpty.stream().mapToInt(s -> s.headers().size()).max().orElse(1);
            List<List<String>> rows = new ArrayList<>();
            for (Section s : nonEmpty) {
                rows.add(pad(List.of(s.title()), width));
                rows.add(pad(s.headers(), width));
                for (List<String> row : s.rows()) {
                    rows.add(pad(row, width));
                }
                rows.add(pad(List.of(), width));
            }
            List<String> headers = pad(List.of("Odgovor"), width);
            return new TableQuery.TableExtraction(headers, rows, null, this);
        }

        private static List<String> pad(List<String> values, int width) {
            List<String> out = new ArrayList<>(values);
            while (out.size() < width) {
                out.add("");
            }
            return out;
        }
    }

    private final AIModel model;
    private final TableQuery tableQuery;
    private DataContext context = new DataContext();

    // Kontekst razgovora: kolona o kojoj je poslednji put bilo reci (ime liste/kandidata), za pitanja bez subjekta
    private volatile String lastSubject;

    Analytics(AIModel model, TableQuery tableQuery) {
        this.model = model;
        this.tableQuery = tableQuery;
    }

    DataContext context() {
        return context;
    }

    void setContext(DataContext context) {
        this.context = context;
    }

    String lastSubject() {
        return lastSubject;
    }

    void forgetConversation() {
        lastSubject = null;
    }

    // ---- prepoznavanje reci ----------------------------------------------------------------------------------------

    private static final Pattern PERCENT = Pattern.compile("\\b(procen\\w*|udeo|udel\\w*|odsto)\\b");
    private static final Pattern WIN_WORD = Pattern.compile("\\b(pobedi\\w*|pobednik\\w*|pobedn\\w*|pobeda|pobede|vodi|vodil\\w*|prv\\w* mest\\w*|(?:bil[aoi]?|bio|je|su) prv[aoi])\\b");
    private static final Pattern WIN_PHRASE = Pattern.compile("\\b(imal\\w*|imao|dobil\\w*|dobio|osvoji\\w*) (najvis\\w*|najvec\\w* broj) glas\\w*");
    private static final Pattern WHO = Pattern.compile("\\b(ko|koja lista|koji kandidat|koja partija|koja stranka)\\b");
    private static final Pattern SORT = Pattern.compile("\\b(sortir\\w*|soritr\\w*|sortr\\w*|poredaj\\w*|poredj\\w*|rangir\\w*|rang|rangu|redosled\\w*|poredak|poretku|lestvic\\w*|top)\\b");
    // "niko nije glasao", "bez glasova", "nula glasova" - mera jednaka nuli
    private static final Pattern ZERO = Pattern.compile("\\b(niko nije|nijedan|nijednog|nijedna|bez ijednog|bez glasova|nula|0 glas\\w*)\\b");
    // "u odnosu na celu Srbiju", "u poredjenju sa prosekom" - uz vrednost za uslov i vrednost za celu tabelu
    private static final Pattern COMPARE = Pattern.compile("\\b(u odnosu na|u poredjenju|uporedi\\w*|naspram|prema celoj|prema celom)\\b");
    // "razlika izmedju lista_1 i lista_3", "za koliko je lista_3 imala vise"
    private static final Pattern DIFF = Pattern.compile("\\b(razlik\\w*|odstupanj\\w*|za koliko)\\b");
    // "Ko je DRUGI po broju glasova?"
    private static final Pattern ORDINAL = Pattern.compile("\\b(drug[aiou]\\w*|tre[c]\\w*|cetvrt\\w*|pet[aiou]\\w*|sest[aiou]\\w*)\\b");
    private static final Pattern ASC = Pattern.compile("\\b(rastuc\\w*|uzlazn\\w*|od najmanj\\w*|od najniz\\w*)\\b");
    private static final Pattern MAX = Pattern.compile("\\b(najvec\\w*|najvis\\w*|maksim\\w*|najbolj\\w*|najjac\\w*|najvisl\\w*)\\b");
    private static final Pattern MIN = Pattern.compile("\\b(najmanj\\w*|najniz\\w*|minim\\w*|najslabij\\w*|najgor\\w*|najlos\\w*)\\b");
    private static final Pattern AVERAGE = Pattern.compile("\\b(prose[c]\\w*|prosek\\w*|srednj\\w* vrednost\\w*)\\b");
    // "ukupno/ukupna" i "ukupan/ukupnog" ("ukupan promet")
    private static final Pattern TOTAL_EXPLICIT = Pattern.compile("\\b(ukup[an]\\w*|zbir\\w*|sum[aeu]|sabir\\w*)\\b");
    private static final Pattern TOTAL = Pattern.compile("\\b(ukup[an]\\w*|zbir\\w*|sum[aeu]|sabir\\w*|koliko|kolik[aio])\\b");
    private static final Pattern GOT_VERB = Pattern.compile("\\b(dobi\\w*|osvoji\\w*|imao|imal\\w*|osvaj\\w*|uzeo|uzel\\w*)\\b");
    private static final Pattern WHERE = Pattern.compile("\\b(gde|gdje)\\b");
    private static final Pattern RANK_LIST = Pattern.compile("\\brang list\\w*|\\btop list\\w*|\\bsve list\\w*|\\bsvih list\\w*|\\bsvaku list\\w*|\\blist\\w* po broju|\\bstrank\\w*|\\bpartij\\w*");

    // reci koje uvode grupu/red ("U KOM okrugu", "PO opstinama", "ZA SVAKO biracko mesto")
    private static final Set<String> GROUP_TRIGGERS = Set.of("kom", "kojoj", "kojem", "koji", "koja", "koje", "kojim",
            "kojima", "kojih", "kog", "kojeg", "po", "svaki", "svakoj", "svako", "svakom", "svaka", "svakog", "svaku",
            "sve", "svih", "svim", "gde", "medju",
            // glagoli ciji je objekat grupa: "Poredaj OPSTINE po...", "Uporedi okruge"
            "poredaj", "sortiraj", "rangiraj", "uporedi", "izlistaj", "nabroj", "prikazi", "pokazi");
    private static final Set<String> SKIPPABLE = Set.of("je", "su", "se", "to", "ima", "bio", "bila", "bilo", "od", "na", "u");
    // sta se broji kad tabela nema kontekst ("Koliko ZAPOSLENIH ima platu vecu od 100000")
    private static final List<String> GENERIC_COUNT_UNITS = List.of("redova", "reda", "osoba", "zaposlenih", "radnika",
            "kupaca", "clanova", "stavki", "unosa", "zapisa", "uplata", "racuna", "korisnika", "ucenika", "studenata", "puta");

    // ---- tumacenje -----------------------------------------------------------------------------------------------

    // Grupisanje: kolona grupe, ili ROWS (svaki red - npr. biracko mesto), ili OVERALL (cela tabela)
    static final int ROWS = -1;
    static final int OVERALL = -2;

    private record Plan(Op op, boolean descending, Measure measure, List<Integer> groupings, int countUnit,
                        Map<Integer, Set<String>> filters, TableQuery.RangeCondition range, String unknownName,
                        boolean needsSubject, int second, int ordinal, boolean compare) {
    }

    // Tekst upita razbijen na reci (u obliku za poredjenje) uz oznaku koja rec stoji odmah iza "/" ("okrugu/opstini")
    private static final class Words {
        final List<String> w = new ArrayList<>();
        final List<Boolean> afterSlash = new ArrayList<>();
        final boolean[] used;
        final String joined;
        // pozicije prideva iz konteksta ("NAJSKUPLJI proizvod") - uvode grupu kao "najveci"
        final Set<Integer> adjectives = new HashSet<>();

        // reci napisane velikim slovima ("IT", "HR") - skracenice od dva slova koje mogu biti vrednost kolone
        final Set<Integer> acronyms = new HashSet<>();

        Words(String query) {
            String cased = grammarUtils.normalizeForMatch(query == null ? "" : query);
            String norm = cased.toLowerCase(Locale.ROOT);
            Matcher m = Pattern.compile("[\\p{L}\\p{N}]+|/").matcher(norm);
            boolean slash = false;
            while (m.find()) {
                if (m.group().equals("/")) {
                    slash = true;
                } else {
                    if (cased.length() == norm.length() && m.group().length() >= 2
                            && cased.substring(m.start(), m.end()).chars().allMatch(Character::isUpperCase)) {
                        acronyms.add(w.size());
                    }
                    w.add(m.group());
                    afterSlash.add(slash);
                    slash = false;
                }
            }
            used = new boolean[w.size()];
            joined = String.join(" ", w);
        }

        boolean free(int from, int len) {
            for (int i = from; i < from + len; i++) {
                if (used[i]) {
                    return false;
                }
            }
            return true;
        }

        void use(int from, int len) {
            for (int i = from; i < from + len; i++) {
                used[i] = true;
            }
        }

        // sva pojavljivanja fraze medju slobodnim recima
        List<Integer> findAll(List<String> phrase) {
            List<Integer> hits = new ArrayList<>();
            outer:
            for (int i = 0; i + phrase.size() <= w.size(); i++) {
                for (int j = 0; j < phrase.size(); j++) {
                    if (used[i + j] || !DataContext.sameWord(phrase.get(j), w.get(i + j))) {
                        continue outer;
                    }
                }
                hits.add(i);
            }
            return hits;
        }

        // Rec koja uvodi grupu ispred pozicije i ("U KOM okrugu"), uz preskakanje lanca "a/b/c" i jedne pomocne reci
        boolean triggeredAt(int i) {
            int k = i;
            while (k > 0 && afterSlash.get(k)) {
                k--;
            }
            int back = k - 1;
            if (back >= 0 && SKIPPABLE.contains(w.get(back)) && back - 1 >= 0 && GROUP_TRIGGERS.contains(w.get(back - 1))) {
                return true;
            }
            // "najveca OPSTINA", "najmanji OKRUG" - grupa uz najvecu/najmanju vrednost
            return back >= 0 && (GROUP_TRIGGERS.contains(w.get(back)) || MAX.matcher(w.get(back)).matches()
                    || MIN.matcher(w.get(back)).matches() || adjectives.contains(back));
        }

        boolean countAt(int i) {
            int k = i;
            while (k > 0 && afterSlash.get(k)) {
                k--;
            }
            for (int back = k - 1; back >= Math.max(0, k - 2); back--) {
                if (w.get(back).equals("koliko") || (back == k - 1 && (w.get(back).equals("broj") || w.get(back).equals("broju")))) {
                    return true;
                }
            }
            return false;
        }
    }

    // Opis tabele potreban za tumacenje (racuna se jednom po skupu redova)
    private static final class TableInfo {
        final List<String> headers;
        final List<List<String>> rows;
        final boolean[] numeric;
        final Map<Integer, double[]> values = new HashMap<>();
        final Map<String, List<Integer>> families = new LinkedHashMap<>();
        final Map<Integer, Map<String, List<String>>> distinctive = new HashMap<>();

        TableInfo(TableData table) {
            headers = table.getHeaders();
            rows = table.getRows();
            numeric = new boolean[headers.size()];
            for (int c = 0; c < headers.size(); c++) {
                int filled = 0;
                int num = 0;
                for (List<String> row : rows) {
                    String v = c < row.size() ? row.get(c) : null;
                    if (v == null || v.isBlank()) {
                        continue;
                    }
                    filled++;
                    if (NumberParser.parse(v, false) != null) {
                        num++;
                    }
                }
                numeric[c] = filled > 0 && num >= filled * 0.95;
            }
            // srodne kolone: isti naziv + redni broj (lista_1 ... lista_30), bar tri brojne
            Pattern member = Pattern.compile("^(.*?)[\\s_-]*(\\d+)$");
            Map<String, List<Integer>> byPrefix = new LinkedHashMap<>();
            for (int c = 0; c < headers.size(); c++) {
                Matcher m = member.matcher(headers.get(c).trim());
                if (numeric[c] && m.matches() && !m.group(1).isBlank()) {
                    byPrefix.computeIfAbsent(DataContext.headerKey(m.group(1)), k -> new ArrayList<>()).add(c);
                }
            }
            byPrefix.forEach((k, v) -> {
                if (v.size() >= 3) {
                    families.put(k, v);
                }
            });
        }

        double[] column(int c) {
            return values.computeIfAbsent(c, col -> {
                double[] out = new double[rows.size()];
                for (int r = 0; r < rows.size(); r++) {
                    List<String> row = rows.get(r);
                    Double v = col < row.size() ? NumberParser.parse(row.get(col), false) : null;
                    out[r] = v == null ? Double.NaN : v;
                }
                return out;
            });
        }

        private List<DataContext.Concept> auto;

        synchronized List<DataContext.Concept> autoConcepts() {
            if (auto == null) {
                auto = ColumnSense.infer(headers, rows, numeric);
            }
            return auto;
        }

        List<Integer> familyOf(int c) {
            for (List<Integer> f : families.values()) {
                if (f.contains(c)) {
                    return f;
                }
            }
            return null;
        }

        int column(String header) {
            String key = DataContext.headerKey(header);
            for (int c = 0; c < headers.size(); c++) {
                if (DataContext.headerKey(headers.get(c)).equals(key)) {
                    return c;
                }
            }
            return -1;
        }

        // Reci po kojima se vrednost grupe raspoznaje u upitu: one koje nema vise od 5% vrednosti te kolone
        // ("Градска општина Барајево" -> [barajevo]; "општина"/"градска" su zajednicke mnogima)
        Map<String, List<String>> distinctiveWords(int col) {
            return distinctive.computeIfAbsent(col, c -> {
                Map<String, List<String>> wordsByValue = new LinkedHashMap<>();
                Map<String, Integer> df = new HashMap<>();
                for (List<String> row : rows) {
                    String v = c < row.size() ? row.get(c) : "";
                    if (v == null || v.isBlank() || wordsByValue.containsKey(v)) {
                        continue;
                    }
                    List<String> ws = DataContext.words(v);
                    wordsByValue.put(v, ws);
                    for (String w : new HashSet<>(ws)) {
                        df.merge(w, 1, Integer::sum);
                    }
                }
                // u kolonama sa malo vrednosti (33 okruga) i rec zajednicka za nekoliko njih ("Vojvodine") je dovoljno retka
                int limit = Math.max(1, (int) Math.floor(wordsByValue.size() * (wordsByValue.size() <= 50 ? 0.25 : 0.05)));
                Map<String, List<String>> out = new LinkedHashMap<>();
                wordsByValue.forEach((v, ws) -> {
                    // vrednost od jedne kratke reci ("IT", "HR") se prepoznaje cela
                    boolean shortValue = ws.size() == 1 && ws.get(0).length() == 2;
                    List<String> keep = ws.stream().filter(w -> (w.length() >= 3 || shortValue) && df.get(w) <= limit
                            && !w.chars().allMatch(Character::isDigit)).toList();
                    if (!keep.isEmpty()) {
                        out.put(v, keep);
                    }
                });
                return out;
            });
        }
    }

    private final Map<List<List<String>>, TableInfo> infoCache = new WeakHashMap<>();

    private synchronized TableInfo info(TableData table) {
        TableInfo info = infoCache.get(table.getRows());
        if (info == null || info.headers != table.getHeaders() && !info.headers.equals(table.getHeaders())) {
            info = new TableInfo(table);
            infoCache.put(table.getRows(), info);
        }
        return info;
    }

    // Odgovor na analiticko pitanje, ili null kad pitanje nije analiticko (tada radi obicna pretraga redova)
    Result run(DocumentData data, String query) {
        if (data == null || query == null || query.isBlank()) {
            return null;
        }
        for (TableData table : data.getTables()) {
            if (table.getHeaders() == null || table.getHeaders().isEmpty() || table.getRows().isEmpty()) {
                continue;
            }
            TableInfo info = info(table);
            List<DataContext.Concept> concepts = conceptsFor(info);
            Plan plan = plan(info, concepts, query);
            Result limited = plan == null ? limitRows(info, concepts, query) : null;
            if (limited != null) {
                return grammarUtils.isCyrillic(query) ? limited : latin(limited);
            }
            if (plan != null) {
                Result result = execute(info, concepts, plan);
                // odgovor na pismu pitanja: latinicno pitanje nad cirilicnim podacima dobija latinicu
                return result == null || grammarUtils.isCyrillic(query) ? result : latin(result);
            }
        }
        return null;
    }

    // Da li bi pitanje islo ovim putem (za odluku o nameri u prozoru)
    boolean isAnalytic(DocumentData data, String query) {
        if (data == null || query == null) {
            return false;
        }
        for (TableData table : data.getTables()) {
            if (table.getHeaders() != null && !table.getHeaders().isEmpty() && !table.getRows().isEmpty()) {
                TableInfo info = info(table);
                if (plan(info, conceptsFor(info), query) != null || limitRows(info, conceptsFor(info), query) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    // Pojmovi za tabelu: paket konteksta i nauceno; tabela bez paketa (Zorka 2.0) dobija i pojmove izvedene iz naziva i
    // vrednosti kolona - nauceno ide prvo, korisnik ima poslednju rec
    private List<DataContext.Concept> conceptsFor(TableInfo info) {
        List<DataContext.Concept> concepts = context.conceptsFor(info.headers);
        if (model == null || !model.autoContextEnabled() || !context.activePacks(info.headers).isEmpty()) {
            return concepts;
        }
        List<DataContext.Concept> all = new ArrayList<>(concepts);
        all.addAll(info.autoConcepts());
        return all;
    }

    private static boolean isAuto(DataContext.Concept c) {
        return c.source().startsWith(ColumnSense.SOURCE);
    }

    private Plan plan(TableInfo info, List<DataContext.Concept> concepts, String query) {
        Words q = new Words(query);
        if (q.w.isEmpty()) {
            return null;
        }
        // pravi kontekst = paket ili naucena cinjenica; samo izvedeni pojmovi (Zorka 2.0) ne daju analitici slobodu
        // paketa - tabela ostaje "obicna", ali analitika razume reci kojima se o njenim kolonama prica
        boolean hasContext = concepts.stream().anyMatch(c -> !isAuto(c));
        boolean auto = concepts.stream().anyMatch(Analytics::isAuto);

        // 0) Pridevi iz konteksta ("najstariji" = najvise Godine, "najjeftiniji" = najmanje Cena) - najduza fraza
        DataContext.Concept adjective = null;
        int adjLen = 0;
        int adjPos = -1;
        for (DataContext.Concept c : concepts) {
            if (c.kind() != DataContext.Kind.VISE && c.kind() != DataContext.Kind.MANJE) {
                continue;
            }
            for (List<String> phrase : c.phrases()) {
                List<Integer> hits = q.findAll(phrase);
                if (!hits.isEmpty() && phrase.size() > adjLen) {
                    adjective = c;
                    adjLen = phrase.size();
                    adjPos = hits.get(0);
                }
            }
        }
        if (adjective != null) {
            q.use(adjPos, adjLen);
            q.adjectives.add(adjPos + adjLen - 1);
        }

        // 1) Imena kolona iz konteksta ("Aleksandar Vucic" -> lista_1) i direktno pomenute brojne kolone ("lista_1")
        int subject = -1;
        for (DataContext.Concept c : concepts) {
            if (c.kind() != DataContext.Kind.NAZIV) {
                continue;
            }
            for (List<String> phrase : c.phrases()) {
                List<Integer> hits = q.findAll(phrase);
                if (!hits.isEmpty()) {
                    hits.forEach(h -> q.use(h, phrase.size()));
                    if (subject < 0) {
                        subject = info.column(c.target());
                    }
                }
            }
        }
        // 2) Red i grupe: "U KOM OKRUGU", "PO OPSTINAMA", "ZA SVAKO BIRACKO MESTO", "NA KOLIKO MESTA"
        List<int[]> groupHits = new ArrayList<>(); // {pozicija, kolona ili ROWS}
        int countUnit = Integer.MIN_VALUE;
        int countPos = Integer.MAX_VALUE; // "koliko INVOICES customer Alfa" - broji se rec najbliza reci "koliko"
        boolean namedUnit = false; // broji se red imenovan u kontekstu ("koliko FAKTURA") - njegova velicina je poznata
        for (DataContext.Concept c : concepts) {
            if (c.kind() != DataContext.Kind.RED && c.kind() != DataContext.Kind.GRUPA) {
                continue;
            }
            int target = c.kind() == DataContext.Kind.RED ? ROWS : info.column(c.target());
            for (List<String> phrase : c.phrases()) {
                for (int h : q.findAll(phrase)) {
                    if (!q.free(h, phrase.size())) {
                        continue;
                    }
                    q.use(h, phrase.size());
                    if (q.countAt(h)) {
                        if (h < countPos) {
                            countUnit = target;
                            countPos = h;
                            namedUnit = c.kind() == DataContext.Kind.RED;
                        }
                    } else if (q.triggeredAt(h)) {
                        groupHits.add(new int[]{h, target});
                    }
                }
            }
        }
        if (!hasContext) {
            genericGroups(info, q, groupHits);
        }
        if (countUnit == Integer.MIN_VALUE) {
            for (int i = 0; i < q.w.size(); i++) {
                if (!q.used[i] && GENERIC_COUNT_UNITS.contains(q.w.get(i)) && q.countAt(i)) {
                    countUnit = ROWS;
                    q.use(i, 1);
                }
            }
        }
        // Zorka 2.0: "Koliko NEKRETNINA kosta vise od 300000" - rec iza "koliko" koju kontekst ne zna, uz uslov nad brojem,
        // je naziv reda (bez uslova "koliko X" moze biti i pitanje o vrednosti, pa se tada ne pretpostavlja)
        if (countUnit == Integer.MIN_VALUE && auto && !hasContext && tableQuery.parseRange(query) != null) {
            for (int i = 0; i + 1 < q.w.size(); i++) {
                String next = q.w.get(i + 1);
                if (q.w.get(i).equals("koliko") && !q.used[i + 1] && next.length() >= 4 && next.chars().allMatch(Character::isLetter)
                        && !SKIPPABLE.contains(next) && !TOTAL.matcher(next).matches()) {
                    countUnit = ROWS;
                    q.use(i + 1, 1);
                    break;
                }
            }
        }
        groupHits.sort(Comparator.comparingInt(a -> a[0]));
        List<Integer> groupings = new ArrayList<>();
        for (int[] g : groupHits) {
            if (!groupings.contains(g[1])) {
                groupings.add(g[1]);
            }
        }

        // 3) Izracunate i imenovane mere iz konteksta ("izlaznost", "nevazecih listica") - najduza fraza pobedjuje
        Measure conceptMeasure = null;
        double bestLen = 0;
        int bestPos = -1;
        int bestSize = 0;
        DataContext.Concept best = null;
        for (DataContext.Concept c : concepts) {
            if (c.kind() != DataContext.Kind.MERA) {
                continue;
            }
            for (List<String> phrase : c.phrases()) {
                // "prosek" kao jedina rec fraze je slabiji dokaz (moze biti i operacija: "Prosecan broj ESPB bodova")
                double score = phrase.size() - (phrase.size() == 1 && AVERAGE.matcher(phrase.get(0)).matches() ? 0.5 : 0);
                for (int h : q.findAll(phrase)) {
                    if (score > bestLen) {
                        bestLen = score;
                        bestPos = h;
                        bestSize = phrase.size();
                        best = c;
                    }
                }
            }
        }
        if (best == null && adjective != null) {
            best = adjective;
        } else if (best != null) {
            q.use(bestPos, bestSize);
        }
        if (best != null) {
            int num = info.column(best.numerator());
            int den = best.isRatio() ? info.column(best.denominator()) : -1;
            String header = info.headers.get(num);
            conceptMeasure = new Measure(num, den, null, best.isRatio() ? best.label()
                    : DataContext.headerKey(best.label()).equals(DataContext.headerKey(header)) ? header : best.label() + " (" + header + ")");
        }

        // Kolona pomenuta punim nazivom ("lista_1") - posle pojmova, da "procenat nevazecih listica" ostane kolicnik,
        // a ne kolona nevazeci_listici
        List<Integer> mentioned = new ArrayList<>();
        if (subject >= 0) {
            mentioned.add(subject);
        }
        for (int direct = directColumn(info, q); direct >= 0; direct = directColumn(info, q)) {
            if (!mentioned.contains(direct)) {
                mentioned.add(direct);
            }
        }
        if (subject < 0 && !mentioned.isEmpty()) {
            subject = mentioned.get(0);
        }

        // Uslovi nad grupama ("u Barajevu") - pre trazenja nepoznatih imena, da mesto ne bi bilo shvaceno kao ime liste
        Map<Integer, Set<String>> filters = groupFilters(info, concepts, q, hasContext);

        // 4) Operacija
        String text = q.joined;
        boolean percent = PERCENT.matcher(text).find() || query.contains("%");
        boolean sort = SORT.matcher(text).find();
        // bez pravog konteksta "najveci/najmanji" se trazi samo medju recima koje nisu deo naziva kolone ("ispod
        // MINIMALNE ZALIHE" nije "najmanja zaliha")
        String superText = hasContext ? text : freeWords(q);
        boolean max = MAX.matcher(superText).find() || adjective != null && adjective.kind() == DataContext.Kind.VISE;
        boolean min = MIN.matcher(superText).find() || adjective != null && adjective.kind() == DataContext.Kind.MANJE;
        if (adjective != null && adjective.kind() == DataContext.Kind.MANJE && !MAX.matcher(text.replace(q.w.get(adjPos), "")).find()) {
            max = false; // "najlosiji" je MANJE iako "najbolji/najgori" pripadaju i obrascima
        }
        boolean wins = WIN_WORD.matcher(text).find() || (countUnit != Integer.MIN_VALUE && WIN_PHRASE.matcher(text).find());
        boolean total = TOTAL.matcher(text).find();
        boolean where = WHERE.matcher(text).find();
        boolean rankList = RANK_LIST.matcher(text).find();
        boolean asksWho = WHO.matcher(text).find();
        boolean diff = DIFF.matcher(text).find() && mentioned.size() >= 2;
        boolean compare = COMPARE.matcher(text).find();
        int ordinal = 0;
        Matcher ord = ORDINAL.matcher(text);
        if (asksWho && ord.find()) {
            String o = ord.group(1);
            ordinal = o.startsWith("drug") ? 2 : o.startsWith("tre") ? 3 : o.startsWith("cetvrt") ? 4 : o.startsWith("pet") ? 5 : 6;
        }
        TableQuery.RangeCondition range = tableQuery.parseRange(query);
        if (range == null && ZERO.matcher(text).find()) {
            range = new TableQuery.RangeCondition(0.0, 0.0, false, false);
        }
        // "na PRVOJ godini", "u TRECEM razredu": redni broj ispred mere iz konteksta = ta vrednost (Godina studija = 1)
        if (range == null && auto && conceptMeasure != null && bestPos > 0 && bestSize > 0) {
            int n = ordinalValue(q.w.get(bestPos - 1));
            if (n > 0) {
                range = new TableQuery.RangeCondition((double) n, (double) n, false, false);
            }
        }
        // "Koliko radnika NIJE DOBILO bonus", "bez bonusa": mera pomenuta uz negaciju = 0
        if (range == null && auto && conceptMeasure != null && bestPos > 0) {
            for (int k = bestPos - 1; k >= Math.max(0, bestPos - 3); k--) {
                if (!q.used[k] && NEGATION.contains(q.w.get(k))) {
                    range = new TableQuery.RangeCondition(0.0, 0.0, false, false);
                    break;
                }
            }
        }
        if (auto && !hasContext) {
            // "Koliko duguje Beta Trade": zbir neplacenih (kolona sa vrednoscu "Neplaćeno"), mera je velicina reda (iznos)
            if (DEBT.matcher(text).find()) {
                int[] unpaid = unpaidValue(info);
                DataContext.Concept size = concepts.stream().filter(c -> c.kind() == DataContext.Kind.VELICINA).findFirst().orElse(null);
                if (unpaid != null && size != null && info.column(size.target()) >= 0) {
                    String value = info.rows.get(unpaid[1]).get(unpaid[0]);
                    filters.put(unpaid[0], new LinkedHashSet<>(List.of(value)));
                    int col = info.column(size.target());
                    conceptMeasure = new Measure(col, -1, null, info.headers.get(col));
                    total = true;
                }
            }
            // "Ukupna VREDNOST svih nekretnina": bez kolone iznosa vrednost je cena
            if (conceptMeasure == null && subject < 0 && VALUE_WORD.matcher(text).find()) {
                int col = conceptColumn(info, concepts, DataContext.Kind.MERA, "cena", "price");
                if (col >= 0) {
                    conceptMeasure = new Measure(col, -1, null, info.headers.get(col));
                }
            }
            // "Kog artikla iz kategorije alat IMA najvise": kolicina
            if (conceptMeasure == null && subject < 0 && (max || min) && HAVE.matcher(text).find()) {
                int col = conceptColumn(info, concepts, DataContext.Kind.MERA, "kolicina", "quantity");
                if (col >= 0) {
                    conceptMeasure = new Measure(col, -1, null, info.headers.get(col));
                }
            }
        }
        // "Koliko zaposleni u finansijama zaradjuju UKUPNO": zbir mere, ne broj ljudi
        boolean sumNotCount = countUnit != Integer.MIN_VALUE && conceptMeasure != null && range == null
                && (TOTAL_EXPLICIT.matcher(text).find() || DEBT.matcher(text).find());
        if (sumNotCount) {
            countUnit = Integer.MIN_VALUE;
            total = true;
        }

        // Subjekt koji nije pomenut ("U kom okrugu je DOBIO najvise glasova?") - iz prethodnog pitanja. Ne kad pitanje
        // bas pita KO ("Koja lista je osvojila najvise glasova?") - tada je subjekat ono sto se trazi.
        // Ni kad pitanje pominje novo, nepoznato ime ("Koliki procenat je osvojio Dragan Djilas?") - to nije "on" iz
        // prethodnog pitanja, nego neko koga agent jos ne zna (pita koja je to kolona)
        boolean needsSubject = false;
        if (subject < 0 && conceptMeasure == null && !info.families.isEmpty() && !asksWho
                && (GOT_VERB.matcher(text).find() || wins) && !rankList) {
            int remembered = lastSubject == null || unknownName(info, q, query) != null ? -1 : info.column(lastSubject);
            if (remembered >= 0) {
                subject = remembered;
            } else {
                needsSubject = true;
            }
        }

        List<Integer> subjectFamily = subject >= 0 ? info.familyOf(subject) : null;
        boolean familyQuestion = !info.families.isEmpty() && subject < 0 && conceptMeasure == null;
        Op op;
        if (diff) {
            op = Op.DIFF;
        } else if (familyQuestion && asksWho && ordinal > 0) {
            op = Op.RANK;
        } else if (familyQuestion && asksWho && max && text.contains("glas")) {
            // "Koja lista je osvojila najvise glasova u Nisu?" = ko je pobedio
            op = Op.WINNER;
        } else if (sort || rankList && !wins) {
            op = rankList || (subject < 0 && conceptMeasure == null && !info.families.isEmpty() && text.contains("glas")) ? Op.RANK : Op.SORT;
        } else if (wins && (subjectFamily != null || needsSubject)) {
            op = Op.WINS;
        } else if (wins && asksWho && !info.families.isEmpty()) {
            op = Op.WINNER;
        } else if (countUnit != Integer.MIN_VALUE) {
            op = Op.COUNT;
        } else if (max || min) {
            op = Op.TOP;
        } else if (percent && subjectFamily != null && conceptMeasure == null) {
            op = Op.SHARE;
        } else if (total || percent || (conceptMeasure != null && conceptMeasure.ratio())) {
            op = Op.TOTAL;
        } else if (!groupings.isEmpty()) {
            op = Op.SORT;
        } else {
            return null;
        }

        // 5) Mera
        Measure measure;
        if (op == Op.RANK || op == Op.WINNER) {
            List<Integer> family = subjectFamily != null ? subjectFamily : info.families.values().iterator().next();
            measure = new Measure(-1, -1, family, DataContext.headerKey(info.headers.get(family.get(0))).replaceAll("\\s*\\d+$", ""));
        } else if (op == Op.DIFF) {
            measure = new Measure(mentioned.get(0), -1, subjectFamily, label(info, concepts, mentioned.get(0)));
        } else if (subject >= 0 && (conceptMeasure == null || !conceptMeasure.ratio() || subjectFamily != null)) {
            measure = op == Op.SHARE || (percent && subjectFamily != null)
                    ? new Measure(subject, -1, subjectFamily, label(info, concepts, subject))
                    : new Measure(subject, -1, null, label(info, concepts, subject));
            if (measure.share()) {
                op = op == Op.TOTAL ? Op.SHARE : op;
            }
        } else if (conceptMeasure != null) {
            measure = conceptMeasure;
        } else {
            // "najveca faktura", "koliko faktura je vece od 200000": velicina reda iz konteksta (iznos fakture)
            DataContext.Concept size = (op == Op.TOP && (hasContext || auto)) || (op == Op.COUNT && range != null && auto && namedUnit)
                    ? concepts.stream().filter(c -> c.kind() == DataContext.Kind.VELICINA).findFirst().orElse(null) : null;
            if (size != null || (op == Op.TOP && hasContext)) {
                measure = size == null ? null : new Measure(info.column(size.target()), -1, null, info.headers.get(info.column(size.target())));
            } else {
                int col = headerMeasure(info, q, groupings);
                measure = col < 0 ? null : new Measure(col, -1, null, info.headers.get(col));
            }
        }

        // "Prosek plata po gradovima" - prosek po grupi (za procente prosek je vec kolicnik zbirova)
        boolean average = AVERAGE.matcher(text).find();
        boolean explicitTotal = TOTAL_EXPLICIT.matcher(text).find();
        // "U kom gradu su najvece plate", "najskuplji proizvod": vrednost po osobi/komadu se po grupama prosecuje, ne sabira
        Measure m0 = measure;
        boolean perUnit = m0 != null && m0.col() >= 0 && !m0.percent() && concepts.stream().anyMatch(c -> c.kind() == DataContext.Kind.MERA
                && ColumnSense.SOURCE_AVERAGE.equals(c.source()) && info.column(c.target()) == m0.col());
        // Jednina ("U kom gradu je najveca PLATA") pita gde je pojedinacna najveca plata - to ume obicna pretraga; mnozina
        // ("su najvece plate") i pridev ("najskuplji proizvod") traze vrednost grupe
        boolean groupedPerUnit = !average && perUnit && !explicitTotal && (op == Op.TOP || op == Op.SORT)
                && groupings.stream().anyMatch(g -> g >= 0);
        if (groupedPerUnit && op == Op.TOP && !hasContext && !q.w.contains("su") && adjective == null) {
            return null;
        }
        if (groupedPerUnit) {
            average = true;
        }
        if (average && measure != null && !measure.percent() && !measure.rank() && op != Op.DIFF) {
            measure = new Measure(measure.col(), -1, null, "prosek: " + measure.label(), true);
            if (op == Op.SORT && !sort) {
                op = Op.TOTAL;
            }
        }

        // Ime (velikim slovom) koje nije ni kolona, ni vrednost grupe, ni poznat pojam
        String leftoverName = unknownName(info, q, query);
        String unknown = null;
        if (measure == null || needsSubject) {
            // "Ne znam koja kolona je X" ima smisla samo kad tabela ima srodne kolone (lista_1..lista_30) kojima ime pripada
            if (leftoverName != null && !info.families.isEmpty() && (op != Op.COUNT || needsSubject)) {
                unknown = leftoverName;
            } else if (needsSubject) {
                unknown = "";
            } else if (op != Op.COUNT) {
                return null;
            }
        }
        // "iz kog grada je Vladimir", "broj ucenika u skoli Kralj Petar": pitanje o jednoj osobi ili o necemu cega u
        // tabeli nema - to radi obicna pretraga (ne brojanje svih redova)
        if (unknown == null && leftoverName != null && (!hasContext || op == Op.COUNT)) {
            return null;
        }

        // Bez konteksta analitika preuzima samo ono sto obicna pretraga ne ume: brojanje, sortiranje, prosek/zbir po
        // grupama i procente. "najveca plata" i "u kom gradu je najveca plata" ostaju kao i do sada (zbir plata po
        // gradu nije "najveca plata").
        // Zorka 2.0 (izvedeni pojmovi): i "najveca/najmanja" vrednost (red ili grupa) i zbir/prosek cele kolone - mera je
        // tada prepoznata po znacenju ("ko najvise zaradjuje", "najjeftiniji artikal", "ukupan promet"); "Kolika je
        // plata u prodaji" bez "ukupno/prosek" ostaje obicna pretraga (zbir plata nije odgovor na to)
        if (!hasContext) {
            boolean claim = op == Op.COUNT
                    || (op == Op.SORT && sort && measure != null)
                    || (!groupings.isEmpty() && measure != null && (measure.average() || explicitTotal))
                    || (measure != null && measure.percent())
                    || (auto && measure != null && op == Op.TOP)
                    || (auto && measure != null && groupings.stream().anyMatch(g -> g >= 0))
                    || (auto && measure != null && op == Op.TOTAL && (explicitTotal || measure.average() || !perUnit && !filters.isEmpty()));
            if (!claim) {
                return null;
            }
        }
        if (op == Op.COUNT && measure == null && range != null) {
            return null;
        }

        if (subject >= 0 && info.familyOf(subject) != null) {
            lastSubject = info.headers.get(subject);
        }

        boolean descending = op == Op.TOP ? !(min && !max) : !ASC.matcher(text).find();
        if (op == Op.TOP && min && max) {
            descending = text.indexOf("najmanj") < 0 || text.indexOf("najvec") >= 0 && text.indexOf("najvec") < text.indexOf("najmanj");
        }
        if (groupings.isEmpty()) {
            if (op == Op.TOP || op == Op.SORT) {
                groupings.add(ROWS);
            } else {
                groupings.add(OVERALL);
            }
        } else if (op == Op.RANK && q.afterSlash.contains(true)) {
            groupings.add(0, OVERALL);
        }
        if (where && op == Op.TOP && groupings.equals(List.of(OVERALL))) {
            groupings = new ArrayList<>(List.of(ROWS));
        }

        return new Plan(op, descending, measure, groupings, countUnit == Integer.MIN_VALUE ? OVERALL : countUnit,
                filters, range, unknown, needsSubject, op == Op.DIFF ? mentioned.get(1) : -1, ordinal,
                compare && !filters.isEmpty());
    }

    // Brojna kolona pomenuta punim imenom ("lista_1", "nevazeci listici", "upisanih biraca"): sve reci naziva kolone u
    // upitu (padez je dozvoljen, broj mora biti isti); duzi naziv pobedjuje ("lista 10" pre "lista 1")
    private static int directColumn(TableInfo info, Words q) {
        int best = -1;
        int bestWords = 0;
        int bestPos = -1;
        for (int c = 0; c < info.headers.size(); c++) {
            if (!info.numeric[c]) {
                continue;
            }
            List<String> hw = ColumnSense.headerWords(info.headers.get(c));
            if (hw.isEmpty() || hw.size() <= bestWords || OPERATION_HEADER.containsAll(hw)) {
                continue;
            }
            List<Integer> hits = q.findAll(hw);
            if (!hits.isEmpty()) {
                best = c;
                bestWords = hw.size();
                bestPos = hits.get(0);
            }
        }
        if (best >= 0) {
            q.use(bestPos, bestWords);
        }
        return best;
    }

    private static final Pattern ORDINAL_WORD = Pattern.compile("(prv|drug|tre[c]|cetvrt|pet|sest|sedm|osm|devet|deset)(i|a|o|e|u|oj|om|og|ome|oga|em|eg|ih|im)?");
    private static final List<String> ORDINAL_STEMS = List.of("prv", "drug", "trec", "cetvrt", "pet", "sest", "sedm", "osm", "devet", "deset");

    private static String freeWords(Words q) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < q.w.size(); i++) {
            if (!q.used[i] || q.adjectives.contains(i)) {
                out.add(q.w.get(i));
            }
        }
        return String.join(" ", out);
    }

    // Redni broj recju ("prvoj" -> 1, "trecem" -> 3), inace 0
    private static final Set<String> NEGATION = Set.of("nije", "nisu", "nema", "nemaju", "bez", "nisam", "nismo");
    private static final Pattern DEBT = Pattern.compile("\\b(duguj\\w*|dug|duga|dugovanj\\w*|dugovao|dugovali|owe|owes|owed|owing)\\b");
    private static final Pattern VALUE_WORD = Pattern.compile("\\b(vrednost\\w*|value|values|worth)\\b");
    private static final Pattern HAVE = Pattern.compile("\\b(ima|imamo|imate|imaju|have|has)\\b");
    private static final Set<String> UNPAID = Set.of("neplaceno", "neplacena", "neplacen", "nije placeno", "nije placena",
            "otvoreno", "unpaid", "not paid", "open", "outstanding", "overdue");

    // {kolona, red} prve vrednosti "Neplaćeno"/"Unpaid" u tekstualnoj koloni, ili null
    private static int[] unpaidValue(TableInfo info) {
        for (int c = 0; c < info.headers.size(); c++) {
            if (info.numeric[c]) {
                continue;
            }
            for (int r = 0; r < info.rows.size(); r++) {
                List<String> row = info.rows.get(r);
                String v = c < row.size() && row.get(c) != null ? grammarUtils.normalizeForMatch(row.get(c)).toLowerCase(Locale.ROOT).strip() : "";
                if (UNPAID.contains(v)) {
                    return new int[]{c, r};
                }
            }
        }
        return null;
    }

    // Kolona pojma date vrste koji ima neku od ovih reci medju frazama ("cena", "price") - ili -1
    private static int conceptColumn(TableInfo info, List<DataContext.Concept> concepts, DataContext.Kind kind, String... words) {
        for (DataContext.Concept c : concepts) {
            if (c.kind() != kind || c.target() == null) {
                continue;
            }
            for (List<String> p : c.phrases()) {
                if (p.size() == 1 && List.of(words).contains(p.get(0))) {
                    int col = info.column(c.target());
                    if (col >= 0 && info.numeric[col]) {
                        return col;
                    }
                }
            }
        }
        return -1;
    }

    private static final Pattern BELOW = Pattern.compile("\\b(ispod|manje od|nize od|below|under|less than|lower than)\\b");
    private static final Pattern ABOVE = Pattern.compile("\\b(iznad|preko|vise od|vece od|above|over|more than|exceeds?)\\b");

    // "Koji artikli su ispod minimalne zalihe?": poredjenje dve kolone u istom redu - kolicina naspram kolone granice
    // ("Min. zaliha", "Max. stock"); null kad pitanje nije takvo ili tabela nema te kolone
    private Result limitRows(TableInfo info, List<DataContext.Concept> concepts, String query) {
        Words q = new Words(query);
        boolean below = BELOW.matcher(q.joined).find();
        boolean above = ABOVE.matcher(q.joined).find();
        if (below == above || tableQuery.parseRange(query) != null) {
            return null;
        }
        int limit = -1;
        for (int c = 0; c < info.headers.size() && limit < 0; c++) {
            if (!info.numeric[c]) {
                continue;
            }
            for (String hw : ColumnSense.headerWords(info.headers.get(c))) {
                if ((hw.startsWith("min") || hw.startsWith("max") || hw.startsWith("maks"))
                        && q.w.stream().anyMatch(w -> w.startsWith(hw.substring(0, 3)))) {
                    limit = c;
                    break;
                }
            }
        }
        if (limit < 0) {
            return null;
        }
        int qty = conceptColumn(info, concepts, DataContext.Kind.MERA, "kolicina", "quantity");
        if (qty < 0 || qty == limit) {
            qty = -1;
            for (int c = 0; c < info.headers.size() && qty < 0; c++) {
                String h = DataContext.headerKey(info.headers.get(c));
                if (c != limit && info.numeric[c] && (h.startsWith("kol") || h.startsWith("qty") || h.startsWith("quantit")
                        || h.startsWith("stanje") || h.startsWith("stock") || h.startsWith("zalih"))) {
                    qty = c;
                }
            }
        }
        if (qty < 0) {
            return null;
        }
        double[] have = info.column(qty);
        double[] bound = info.column(limit);
        List<Integer> hits = new ArrayList<>();
        for (int r = 0; r < info.rows.size(); r++) {
            if (!Double.isNaN(have[r]) && !Double.isNaN(bound[r]) && (below ? have[r] < bound[r] : have[r] > bound[r])) {
                hits.add(r);
            }
        }
        int labelCol = labelColumn(info, concepts);
        List<List<String>> rows = new ArrayList<>();
        for (int r : hits) {
            rows.add(List.of(rowLabel(info, labelCol, r), info.rows.get(r).get(qty), info.rows.get(r).get(limit)));
        }
        String header = info.headers.get(limit);
        String summary = (below ? "Ispod" : "Iznad") + " „" + header + "” (" + info.headers.get(qty) + (below ? " < " : " > ")
                + header + "): " + fmtInt(hits.size()) + " (od " + fmtInt(info.rows.size()) + ")";
        // pitanje je "KOJI artikli" - imena idu u odgovor, ne samo broj
        List<String> names = rows.stream().limit(15).map(r -> r.get(0) + " (" + r.get(1) + (below ? " < " : " > ") + r.get(2) + ")").toList();
        List<String> lines = new ArrayList<>(List.of(summary));
        if (!names.isEmpty()) {
            lines.add(String.join(", ", names) + (rows.size() > 15 ? ", … i još " + (rows.size() - 15) : ""));
        }
        return new Result(lines,List.of(new Section(unitTitle(concepts, info),
                List.of(labelCol >= 0 ? info.headers.get(labelCol) : "red", info.headers.get(qty), header), rows)),
                info.headers.get(qty) + (below ? " < " : " > ") + header);
    }

    private static final List<String> ORDINALS_EN = List.of("first", "second", "third", "fourth", "fifth", "sixth");

    static int ordinalValue(String word) {
        if (ORDINALS_EN.contains(word)) {
            return ORDINALS_EN.indexOf(word) + 1;
        }
        Matcher m = ORDINAL_WORD.matcher(word);
        return m.matches() ? ORDINAL_STEMS.indexOf(m.group(1)) + 1 : 0;
    }

    // Kolona koja se zove kao operacija ("Ukupno", "Prosek") nije pomenuta kad pitanje kaze "ukupno prodato komada"
    private static final Set<String> OPERATION_HEADER = Set.of("ukupno", "ukupan", "ukupna", "zbir", "suma", "total",
            "prosek", "prosecno", "prosecna", "prosecan");

    // Mera bez konteksta: brojna kolona ciji se naziv (bar jedna rec od 3+ slova) pojavljuje u upitu
    private static int headerMeasure(TableInfo info, Words q, List<Integer> groupings) {
        for (int c = 0; c < info.headers.size(); c++) {
            if (!info.numeric[c] || groupings.contains(c)) {
                continue;
            }
            for (String hw : ColumnSense.headerWords(info.headers.get(c))) {
                if (hw.length() >= 3 && !Character.isDigit(hw.charAt(0)) && !q.findAll(List.of(hw)).isEmpty()) {
                    return c;
                }
            }
        }
        return -1;
    }

    // Grupe bez konteksta: tekstualna kolona sa ponovljenim vrednostima ciji je naziv iza "po"/"u kom" ("po gradovima")
    private static void genericGroups(TableInfo info, Words q, List<int[]> groupHits) {
        for (int c = 0; c < info.headers.size(); c++) {
            if (info.numeric[c]) {
                continue;
            }
            Set<String> distinct = new HashSet<>();
            for (List<String> row : info.rows) {
                distinct.add(c < row.size() ? row.get(c) : "");
            }
            if (distinct.size() > Math.max(2, info.rows.size() / 2)) {
                continue;
            }
            for (String hw : ColumnSense.headerWords(info.headers.get(c))) {
                if (hw.length() < 3) {
                    continue;
                }
                for (int h : q.findAll(List.of(hw))) {
                    if (q.triggeredAt(h)) {
                        q.use(h, 1);
                        groupHits.add(new int[]{h, c});
                    }
                }
            }
        }
    }

    // Uslovi nad grupama ("u Barajevu", "u Nisavskom okrugu"): vrednost kolone grupe cije se sve karakteristicne reci
    // nalaze medju jos neiskoriscenim recima upita
    private static Map<Integer, Set<String>> groupFilters(TableInfo info, List<DataContext.Concept> concepts, Words q,
                                                         boolean hasContext) {
        Set<Integer> cols = new HashSet<>();
        for (DataContext.Concept c : concepts) {
            if (c.kind() == DataContext.Kind.GRUPA) {
                int col = info.column(c.target());
                if (col >= 0) {
                    cols.add(col);
                }
            }
        }
        if (!hasContext) {
            for (int c = 0; c < info.headers.size(); c++) {
                if (!info.numeric[c]) {
                    cols.add(c);
                }
            }
        }
        // "nije placeno" = vrednost "Neplaceno" kad je kolona ima ("Status: Placeno / Neplaceno")
        for (int i = 1; i < q.w.size(); i++) {
            String prev = q.w.get(i - 1);
            if (q.used[i] || !(prev.equals("nije") || prev.equals("nisu") || prev.equals("ne") || prev.equals("nema"))) {
                continue;
            }
            String negated = "ne" + q.w.get(i);
            boolean exists = false;
            for (int col : cols) {
                if (info.distinctiveWords(col).values().stream().anyMatch(ws -> ws.contains(negated))) {
                    exists = true;
                    break;
                }
            }
            if (exists) {
                q.w.set(i, negated);
                q.use(i - 1, 1);
            }
        }
        // Vrednost se prihvata kad se u upitu nadje bar polovina njenih karakteristicnih reci ("u Beogradu" ->
        // "Београдски регион/Град Београд"); u istoj koloni pobedjuju vrednosti sa najvise pronadjenih reci
        // ("Novi Pazar" je Нови Пазар, ne i Нови Сад)
        // Ista rec moze da odgovara vrednostima vise kolona ("Beogradu": okrug "Град Београд" i opstina "Нови Београд"):
        // rec pripada koloni cija je vrednost najpotpunije pokrivena upitom (2 od 3 reci pre 1 od 2)
        // closeness: koliko je rec upita bliska reci vrednosti ("Marketing" = Marketing 1.0, a "Marko" samo 5/9) - kod
        // iste pokrivenosti pobedjuje bliza vrednost
        record Candidate(int col, Set<String> values, Set<Integer> positions, double coverage, double closeness) {
        }
        // Reci koje imenuju vrstu grupe ("opstina", "grad", "okrug", "region") nisu deo imena - "Градска општина Барајево"
        // se prepoznaje po "Barajevo" i kad je u tabeli samo nekoliko opstina
        List<String> typeWords = new ArrayList<>(List.of("gradska", "opstina", "grad", "okrug", "upravni", "region", "regija"));
        for (DataContext.Concept c : concepts) {
            if (c.kind() == DataContext.Kind.GRUPA || c.kind() == DataContext.Kind.RED) {
                c.phrases().forEach(typeWords::addAll);
            }
        }
        List<Candidate> candidates = new ArrayList<>();
        for (int col : cols) {
            Map<String, List<String>> all = info.distinctiveWords(col);
            if (all.size() > 2000) {
                continue;
            }
            Map<String, List<String>> values = new LinkedHashMap<>();
            all.forEach((v, ws) -> {
                List<String> keep = ws.stream().filter(w -> typeWords.stream().noneMatch(t -> DataContext.sameWord(t, w))).toList();
                if (!keep.isEmpty()) {
                    values.put(v, keep);
                }
            });
            int bestCount = 0;
            double bestCoverage = 0;
            double bestCloseness = 0;
            Set<String> bestValues = new LinkedHashSet<>();
            Set<Integer> bestPositions = new HashSet<>();
            for (Map.Entry<String, List<String>> e : values.entrySet()) {
                // broji se koliko RECI VREDNOSTI je pronadjeno ("Beogradu" pokriva i "Beogradski" i "Beograd")
                Set<Integer> positions = new HashSet<>();
                int found = 0;
                double close = 0;
                for (String w : e.getValue()) {
                    for (int i = 0; i < q.w.size(); i++) {
                        String qw = q.w.get(i);
                        boolean match = w.length() == 2
                                ? qw.equals(w) && q.acronyms.contains(i) // "IT" samo napisano velikim slovima
                                : qw.length() >= 3 && DataContext.sameWord(w, qw) && qw.length() <= w.length() + 4; // "marketingu" nije padez od "Marko"
                        if (!q.used[i] && match) {
                            positions.add(i);
                            found++;
                            close += Math.min(w.length(), qw.length()) / (double) Math.max(w.length(), qw.length());
                            break;
                        }
                    }
                }
                if (found == 0 || found * 2 < e.getValue().size()) {
                    continue;
                }
                double coverage = found / (double) e.getValue().size();
                double closeness = close / found;
                if (found > bestCount || (found == bestCount && coverage > bestCoverage + 1e-9)) {
                    bestCount = found;
                    bestCoverage = coverage;
                    bestCloseness = 0;
                    bestValues.clear();
                    bestPositions.clear();
                }
                if (found == bestCount && Math.abs(coverage - bestCoverage) < 1e-9) {
                    bestValues.add(e.getKey());
                    bestPositions.addAll(positions);
                    bestCloseness = Math.max(bestCloseness, closeness);
                }
            }
            if (!bestValues.isEmpty()) {
                candidates.add(new Candidate(col, bestValues, bestPositions, bestCoverage, bestCloseness));
            }
        }
        candidates.sort((a, b) -> a.coverage() != b.coverage() ? Double.compare(b.coverage(), a.coverage())
                : Double.compare(b.closeness(), a.closeness()));
        Map<Integer, Set<String>> filters = new LinkedHashMap<>();
        Set<Integer> matchedWords = new HashSet<>();
        for (Candidate c : candidates) {
            if (c.positions().stream().noneMatch(matchedWords::contains)) {
                // "nije iz Niša", "osim IT", "van Beograda": uslov je da vrednost NIJE ta
                int first = c.positions().stream().min(Integer::compare).orElse(0);
                int neg = -1;
                for (int k = first - 1; k >= Math.max(0, first - 2); k--) {
                    if (!q.used[k] && FILTER_NEGATION.contains(q.w.get(k))) {
                        neg = k;
                        break;
                    }
                }
                if (neg >= 0) {
                    q.use(neg, 1);
                }
                filters.put(c.col(), neg >= 0 ? new Not(c.values()) : c.values());
                matchedWords.addAll(c.positions());
            }
        }
        matchedWords.forEach(i -> q.use(i, 1));
        return filters;
    }

    // Ime (velikim slovom) koje nije ni kolona, ni vrednost, ni poznat pojam - "Koliki procenat je osvojio Dragan Djilas?"
    private String unknownName(TableInfo info, Words q, String query) {
        List<String> names = new ArrayList<>();
        Matcher m = Pattern.compile("(?<![\\p{L}\\p{N}_])(\\p{Lu}[\\p{L}]+)").matcher(query);
        boolean first = true;
        while (m.find()) {
            String word = m.group(1);
            boolean sentenceStart = first && query.substring(0, m.start()).isBlank();
            first = false;
            if (sentenceStart) {
                continue;
            }
            List<String> folded = DataContext.words(word);
            if (folded.isEmpty()) {
                continue;
            }
            int idx = q.w.indexOf(folded.get(0));
            if (idx >= 0 && !q.used[idx]) {
                names.add(word);
            }
        }
        return names.isEmpty() ? null : String.join(" ", names);
    }

    private static String label(TableInfo info, List<DataContext.Concept> concepts, int col) {
        String header = info.headers.get(col);
        for (DataContext.Concept c : concepts) {
            if (c.kind() == DataContext.Kind.NAZIV && DataContext.headerKey(c.target()).equals(DataContext.headerKey(header))) {
                return header + " (" + c.label() + ")";
            }
        }
        return header;
    }

    // ---- izvrsavanje ---------------------------------------------------------------------------------------------

    private Result execute(TableInfo info, List<DataContext.Concept> concepts, Plan plan) {
        if (plan.unknownName() != null) {
            String example = info.families.isEmpty() ? "naziv_kolone"
                    : info.headers.get(info.families.values().iterator().next().get(1));
            String msg = plan.unknownName().isEmpty()
                    ? "Nisam siguran na koga se pitanje odnosi - napiši ime ili kolonu (npr. „" + example + "”)."
                    : "Ne znam koja kolona je „" + plan.unknownName() + "”. Ako je to npr. " + example + ", napiši: „"
                    + example + " je " + plan.unknownName() + "” i zapamtiću.";
            return new Result(List.of(msg), List.of(), "nepoznat pojam: " + (plan.unknownName().isEmpty() ? "subjekat pitanja" : plan.unknownName()));
        }

        List<Integer> rowIdx = new ArrayList<>();
        for (int r = 0; r < info.rows.size(); r++) {
            if (passesFilters(info.rows.get(r), plan.filters())) {
                rowIdx.add(r);
            }
        }
        String unitPlural = unitPlural(concepts, plan.countUnit() == OVERALL ? ROWS : plan.countUnit(), info);
        String filterText = describeFilters(info, plan.filters());

        List<String> summary = new ArrayList<>();
        List<Section> sections = new ArrayList<>();
        Measure m = plan.measure();
        // Brojni uslov ("sa izlaznoscu manjom od 20%") vazi i za prikaz redova, ne samo za brojanje
        List<Integer> rangeRows = rowIdx;
        if (plan.range() != null && m != null && !m.rank() && plan.op() != Op.COUNT) {
            rangeRows = new ArrayList<>();
            for (int r : rowIdx) {
                if (inRange(rowValue(info, m, r), plan.range())) {
                    rangeRows.add(r);
                }
            }
        }

        switch (plan.op()) {
            case COUNT -> {
                if (plan.countUnit() == OVERALL || plan.countUnit() == ROWS) {
                    List<Integer> hits = new ArrayList<>();
                    for (int r : rowIdx) {
                        if (plan.range() == null || inRange(rowValue(info, m, r), plan.range())) {
                            hits.add(r);
                        }
                    }
                    // "Broj zaposlenih po gradovima": broj po grupi, najveci prvi
                    List<Integer> groupCols = plan.groupings().stream().filter(g -> g >= 0).toList();
                    if (!groupCols.isEmpty()) {
                        int g = groupCols.get(0);
                        Map<String, Integer> perGroup = new LinkedHashMap<>();
                        for (int r : hits) {
                            String v = info.rows.get(r).size() > g ? info.rows.get(r).get(g).strip() : "";
                            if (!v.isEmpty()) {
                                perGroup.merge(v, 1, Integer::sum);
                            }
                        }
                        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(perGroup.entrySet());
                        sorted.sort((x, y) -> y.getValue() - x.getValue());
                        String header = info.headers.get(g);
                        summary.add("broj: " + unitPlural + filterText + " po: " + header);
                        List<List<String>> rows = new ArrayList<>();
                        for (Map.Entry<String, Integer> e : sorted) {
                            rows.add(List.of(e.getKey(), fmtInt(e.getValue())));
                        }
                        sections.add(new Section(header, List.of(header, "broj"), rows));
                        break;
                    }
                    summary.add("Broj " + unitPlural + filterText + (m != null && plan.range() != null ? " gde je " + m.label()
                            + " " + rangeText(plan.range(), m) : "") + ": " + fmtInt(hits.size()) + " (od " + fmtInt(rowIdx.size()) + ")");
                    sections.add(rowTable(info, concepts, hits, m, unitTitle(concepts, info), false));
                } else {
                    Map<String, double[]> groups = groupValues(info, m, rowIdx, plan.countUnit());
                    List<String> hits = new ArrayList<>();
                    groups.forEach((g, acc) -> {
                        double v = finish(m, acc);
                        if (plan.range() == null || inRange(v, plan.range())) {
                            hits.add(g);
                        }
                    });
                    summary.add("Broj " + unitPlural + filterText + (m != null && plan.range() != null ? " gde je " + m.label()
                            + " " + rangeText(plan.range(), m) : "") + ": " + fmtInt(hits.size()) + " (od " + fmtInt(groups.size()) + ")");
                    List<List<String>> rows = new ArrayList<>();
                    for (String g : hits) {
                        rows.add(m == null ? List.of(g) : List.of(g, fmtValue(finish(m, groups.get(g)), m)));
                    }
                    sections.add(new Section(info.headers.get(plan.countUnit()), m == null ? List.of(info.headers.get(plan.countUnit()))
                            : List.of(info.headers.get(plan.countUnit()), m.label()), rows));
                }
            }
            case WINS -> {
                List<Integer> family = info.familyOf(m.col());
                int unit = plan.countUnit() == OVERALL ? (plan.groupings().get(0) == OVERALL ? ROWS : plan.groupings().get(0)) : plan.countUnit();
                if (unit == ROWS) {
                    List<Integer> won = new ArrayList<>();
                    int withVotes = 0;
                    for (int r : rowIdx) {
                        int w = winner(info, family, r);
                        if (w >= 0) {
                            withVotes++;
                            if (w == m.col()) {
                                won.add(r);
                            }
                        }
                    }
                    summary.add(m.label() + " je imala najviše glasova (pobedila) na " + fmtInt(won.size()) + " od "
                            + fmtInt(withVotes) + " " + unitPlural + filterText + " (" + fmtPct(won.size() * 100.0 / Math.max(1, withVotes)) + ")");
                    sections.add(rowTable(info, concepts, won, new Measure(m.col(), -1, null, m.label()), unitTitle(concepts, info) + " gde je pobedila", false));
                } else {
                    Map<String, double[]> sums = familySums(info, family, rowIdx, unit);
                    List<List<String>> rows = new ArrayList<>();
                    sums.forEach((g, s) -> {
                        int w = argMax(s);
                        if (w >= 0 && family.get(w) == m.col()) {
                            rows.add(List.of(g, fmtInt(s[w])));
                        }
                    });
                    String plural = unitPlural(concepts, unit, info);
                    summary.add(m.label() + " je pobedila u " + fmtInt(rows.size()) + " od " + fmtInt(sums.size()) + " " + plural + filterText);
                    sections.add(new Section(info.headers.get(unit), List.of(info.headers.get(unit), m.label()), rows));
                }
            }
            case WINNER -> {
                for (int g : plan.groupings()) {
                    int unit = g == OVERALL ? OVERALL : g;
                    Map<String, double[]> sums = familySums(info, m.family(), rowIdx, unit);
                    List<List<String>> rows = new ArrayList<>();
                    sums.forEach((key, s) -> {
                        int w = argMax(s);
                        if (w >= 0) {
                            double sum = 0;
                            for (double v : s) {
                                sum += v;
                            }
                            rows.add(List.of(key, label(info, concepts, m.family().get(w)), fmtInt(s[w]), fmtPct(s[w] * 100 / sum)));
                        }
                    });
                    if (unit == OVERALL && !rows.isEmpty()) {
                        summary.add("Pobednik" + filterText + ": " + rows.get(0).get(1) + " sa " + fmtIntPretty(rows.get(0).get(2)) + " glasova (" + rows.get(0).get(3) + ")");
                    } else {
                        sections.add(new Section("Pobednik po: " + groupTitle(info, unit), List.of(groupTitle(info, unit), "pobednik", "glasova", "udeo"), rows));
                        summary.add("Pobednik za svaku vrednost kolone " + groupTitle(info, unit) + filterText + " (" + rows.size() + ")");
                    }
                }
            }
            case DIFF -> {
                // dve kolone: zbir svake, razlika, a za srodne kolone (liste) i udeo i razlika u procentnim poenima
                int a = m.col();
                int b = plan.second();
                List<Integer> family = info.familyOf(a) != null && info.familyOf(a).equals(info.familyOf(b)) ? info.familyOf(a) : null;
                for (int g : plan.groupings()) {
                    Map<String, double[]> sums = new LinkedHashMap<>();
                    for (int r : rowIdx) {
                        List<String> row = info.rows.get(r);
                        String key = g == OVERALL ? "ukupno" : g == ROWS ? rowLabel(info, labelColumn(info, concepts), r) : g < row.size() ? row.get(g) : "";
                        if (key == null || key.isBlank()) {
                            continue;
                        }
                        double[] s = sums.computeIfAbsent(key, k -> new double[3]);
                        double va = info.column(a)[r];
                        double vb = info.column(b)[r];
                        s[0] += Double.isNaN(va) ? 0 : va;
                        s[1] += Double.isNaN(vb) ? 0 : vb;
                        if (family != null) {
                            for (int c : family) {
                                double v = info.column(c)[r];
                                s[2] += Double.isNaN(v) ? 0 : v;
                            }
                        }
                    }
                    String la = label(info, concepts, a);
                    String lb = label(info, concepts, b);
                    List<List<String>> rows = new ArrayList<>();
                    sums.forEach((key, s) -> {
                        List<String> row = new ArrayList<>(List.of(key, fmtInt(s[0]), fmtInt(s[1]), fmtInt(s[0] - s[1])));
                        if (family != null) {
                            row.add(fmtPoints(s[2] > 0 ? (s[0] - s[1]) * 100 / s[2] : Double.NaN));
                        }
                        rows.add(row);
                    });
                    if (g == OVERALL && !rows.isEmpty()) {
                        double[] s = sums.values().iterator().next();
                        summary.add(la + ": " + fmtInt(s[0]) + (family != null ? " (" + fmtPct(s[0] * 100 / s[2]) + ")" : "") + ", " + lb + ": "
                                + fmtInt(s[1]) + (family != null ? " (" + fmtPct(s[1] * 100 / s[2]) + ")" : "") + filterText);
                        summary.add("Razlika: " + fmtInt(s[0] - s[1]) + (family != null ? " glasova, " + fmtPoints((s[0] - s[1]) * 100 / s[2]) : ""));
                    } else {
                        rows.sort((x, y) -> Double.compare(Math.abs(parse(y.get(3))), Math.abs(parse(x.get(3)))));
                        String title = g == ROWS ? unitTitle(concepts, info) : groupTitle(info, g);
                        List<String> headers = new ArrayList<>(List.of(title, la, lb, "razlika"));
                        if (family != null) {
                            headers.add("razlika (procentni poeni)");
                        }
                        sections.add(new Section("Razlika po: " + title, headers, rows));
                        summary.add("Razlika " + la + " i " + lb + " po: " + title + filterText);
                    }
                }
            }
            case SHARE -> {
                for (int g : plan.groupings()) {
                    if (g == OVERALL) {
                        double[] acc = accumulate(info, m, rowIdx);
                        summary.add(m.label() + filterText + ": " + fmtInt(acc[0]) + " od " + fmtInt(acc[1]) + " glasova = " + fmtPct(acc[0] * 100 / acc[1]));
                        if (plan.compare()) {
                            double[] all = accumulate(info, m, allRows(info));
                            summary.add("Cela tabela: " + fmtPct(all[0] * 100 / all[1]) + " (razlika " + fmtPoints(acc[0] * 100 / acc[1] - all[0] * 100 / all[1]) + ")");
                        }
                    } else {
                        sections.add(g == ROWS ? rowTable(info, concepts, sortedRows(info, m, rangeRows, plan.descending()), m, unitTitle(concepts, info), true)
                                : groupTable(info, m, rowIdx, g, plan.descending(), concepts, plan.range()));
                        summary.add(m.label() + " po: " + (g == ROWS ? unitTitle(concepts, info) : groupTitle(info, g)) + filterText);
                    }
                }
            }
            case TOTAL -> {
                for (int g : plan.groupings()) {
                    if (g == OVERALL) {
                        double[] acc = accumulate(info, m, rowIdx);
                        double[] all = plan.compare() ? accumulate(info, m, allRows(info)) : null;
                        if (m.percent()) {
                            summary.add(m.label() + filterText + ": " + fmtPct(acc[0] * 100 / acc[1]) + " (" + fmtInt(acc[0]) + " od " + fmtInt(acc[1]) + ")");
                            if (all != null) {
                                summary.add("Cela tabela: " + fmtPct(all[0] * 100 / all[1]) + " (" + fmtInt(all[0]) + " od " + fmtInt(all[1])
                                        + "), razlika " + fmtPoints(acc[0] * 100 / acc[1] - all[0] * 100 / all[1]));
                            }
                        } else {
                            summary.add(m.average() ? m.label() + filterText + ": " + fmtInt(finish(m, acc)) : (OPERATION_HEADER.containsAll(DataContext.words(m.label())) ? m.label() : "Ukupno " + m.label()) + filterText + ": " + fmtInt(acc[0]));
                            if (all != null) {
                                summary.add("Cela tabela: " + fmtInt(all[0]) + " (" + fmtPct(acc[0] * 100 / all[0]) + " od toga" + filterText + ")");
                            }
                        }
                    } else {
                        sections.add(g == ROWS ? rowTable(info, concepts, sortedRows(info, m, rangeRows, true), m, unitTitle(concepts, info), true)
                                : groupTable(info, m, rowIdx, g, true, concepts, plan.range()));
                        summary.add(m.label() + " po: " + (g == ROWS ? unitTitle(concepts, info) : groupTitle(info, g)) + filterText);
                    }
                }
            }
            case TOP, SORT -> {
                boolean top = plan.op() == Op.TOP;
                for (int g : plan.groupings()) {
                    Section s;
                    if (g == ROWS || g == OVERALL) {
                        // Kolicnik preko 100% (vise glasalih nego upisanih) je greska u podacima - ne sme da "pobedi",
                        // ali se ne krije: izostavljeni redovi se navode u odgovoru
                        List<Integer> valid = new ArrayList<>();
                        List<Integer> impossible = new ArrayList<>();
                        for (int r : rangeRows) {
                            (m.ratio() && rowValue(info, m, r) > 100.0 + 1e-9 ? impossible : valid).add(r);
                        }
                        s = rowTable(info, concepts, sortedRows(info, m, valid, plan.descending()), m, unitTitle(concepts, info), true);
                        if (!impossible.isEmpty()) {
                            int labelCol = labelColumn(info, concepts);
                            List<String> names = impossible.stream().limit(3).map(r -> rowLabel(info, labelCol, r)
                                    + " (" + fmtPct(rowValue(info, m, r)) + ")").toList();
                            summary.add("Izostavljeno " + impossible.size() + " gde je " + info.headers.get(m.col()) + " veće od "
                                    + info.headers.get(m.den()) + " (preko 100% - verovatno greška u podacima): " + String.join(", ", names));
                        }
                    } else {
                        s = groupTable(info, m, rowIdx, g, plan.descending(), concepts, plan.range());
                    }
                    if (top) {
                        List<List<String>> best = topRows(s, m, plan.descending());
                        s = new Section(s.title(), s.headers(), best);
                        if (!best.isEmpty()) {
                            summary.add((plan.descending() ? "Najveća vrednost" : "Najmanja vrednost") + " (" + m.label() + ")"
                                    + " - " + s.title() + filterText + ": " + best.get(0).get(0) + " - " + valueCell(s, best.get(0), m)
                                    + (best.size() > 1 ? " (ista vrednost još kod " + (best.size() - 1) + ", vidi spisak)" : ""));
                        }
                    } else {
                        summary.add("Sortirano po: " + m.label() + (plan.descending() ? " (od najveće)" : " (od najmanje)")
                                + " - " + s.title() + filterText + ", ukupno " + fmtInt(s.rows().size()));
                    }
                    sections.add(s);
                }
            }
            case RANK -> {
                for (int g : plan.groupings()) {
                    if (g == OVERALL) {
                        double[] s = familySums(info, m.family(), rowIdx, OVERALL).values().stream().findFirst().orElse(new double[m.family().size()]);
                        double sum = 0;
                        for (double v : s) {
                            sum += v;
                        }
                        List<Integer> order = rankOrder(s, plan.descending());
                        List<List<String>> rows = new ArrayList<>();
                        int place = 1;
                        for (int i : order) {
                            rows.add(List.of(String.valueOf(place++), label(info, concepts, m.family().get(i)), fmtInt(s[i]), fmtPct(s[i] * 100 / sum)));
                        }
                        sections.add(new Section("Rang lista - ukupno" + filterText, List.of("mesto", "lista", "glasova", "udeo"), rows));
                        if (plan.ordinal() > 0 && plan.ordinal() <= rows.size()) {
                            List<String> nth = rows.get(plan.ordinal() - 1);
                            summary.add(plan.ordinal() + ". po broju glasova" + filterText + ": " + nth.get(1) + " sa "
                                    + fmtIntPretty(nth.get(2)) + " glasova (" + nth.get(3) + ")");
                        } else {
                            summary.add("Rang lista po broju glasova" + filterText + ": " + rows.size() + " lista sa glasovima");
                        }
                    } else {
                        Map<String, double[]> sums = g == ROWS ? perRow(info, m.family(), rowIdx, concepts) : familySums(info, m.family(), rowIdx, g);
                        List<List<String>> rows = new ArrayList<>();
                        sums.forEach((key, s) -> {
                            List<String> row = new ArrayList<>();
                            row.add(key);
                            List<Integer> order = rankOrder(s, plan.descending());
                            for (int k = 0; k < 3; k++) {
                                row.add(k < order.size() ? info.headers.get(m.family().get(order.get(k))) + " (" + fmtInt(s[order.get(k)]) + ")" : "");
                            }
                            rows.add(row);
                        });
                        String title = g == ROWS ? unitTitle(concepts, info) : groupTitle(info, g);
                        sections.add(new Section("Rang lista - " + title, List.of(title, "1.", "2.", "3."), rows));
                        summary.add("Rang lista po: " + title + filterText + " (" + fmtInt(rows.size()) + ")");
                    }
                }
            }
            default -> {
                return null;
            }
        }
        return new Result(summary, sections, describe(info, plan, concepts));
    }

    // ---- racun ---------------------------------------------------------------------------------------------------

    // Uslov "kolona NIJE ova vrednost" ("nije iz Niša", "osim IT")
    private static final class Not extends LinkedHashSet<String> {
        Not(Collection<String> values) {
            super(values);
        }
    }

    private static final Set<String> FILTER_NEGATION = Set.of("nije", "nisu", "ne", "osim", "van", "izuzev", "not", "except");

    private static boolean passesFilters(List<String> row, Map<Integer, Set<String>> filters) {
        for (Map.Entry<Integer, Set<String>> f : filters.entrySet()) {
            String v = f.getKey() < row.size() ? row.get(f.getKey()) : "";
            if (f.getValue().contains(v) == f.getValue() instanceof Not) {
                return false;
            }
        }
        return true;
    }

    // Vrednost mere za jedan red (NaN ako nema): kolona, kolicnik u %, ili udeo kolone u zbiru srodnih kolona u %
    private static double rowValue(TableInfo info, Measure m, int r) {
        if (m == null) {
            return Double.NaN;
        }
        double[] acc = rowParts(info, m, r);
        if (!m.percent()) {
            return acc[0];
        }
        return acc[1] > 0 ? acc[0] * 100 / acc[1] : Double.NaN;
    }

    // {brojilac, imenilac} za jedan red
    private static double[] rowParts(TableInfo info, Measure m, int r) {
        double num = info.column(m.col())[r];
        if (m.ratio()) {
            return new double[]{num, info.column(m.den())[r]};
        }
        if (m.share()) {
            double den = 0;
            for (int c : m.family()) {
                double v = info.column(c)[r];
                den += Double.isNaN(v) ? 0 : v;
            }
            return new double[]{num, den};
        }
        return new double[]{num, Double.NaN};
    }

    // Zbir brojioca i imenioca preko redova (procenat grupe je kolicnik ZBIROVA, ne prosek procenata)
    private static double[] accumulate(TableInfo info, Measure m, List<Integer> rowIdx) {
        double[] acc = new double[2];
        for (int r : rowIdx) {
            double[] p = rowParts(info, m, r);
            if (!Double.isNaN(p[0]) && (!m.percent() || !Double.isNaN(p[1]))) {
                acc[0] += p[0];
                acc[1] += m.percent() ? p[1] : 1;
            }
        }
        return acc;
    }

    private static double finish(Measure m, double[] acc) {
        if (m == null) {
            return Double.NaN;
        }
        if (!m.percent()) {
            return m.average() ? (acc[1] > 0 ? acc[0] / acc[1] : Double.NaN) : acc[0];
        }
        return acc[1] > 0 ? acc[0] * 100 / acc[1] : Double.NaN;
    }

    private static Map<String, double[]> groupValues(TableInfo info, Measure m, List<Integer> rowIdx, int groupCol) {
        Map<String, double[]> groups = new LinkedHashMap<>();
        for (int r : rowIdx) {
            List<String> row = info.rows.get(r);
            String key = groupCol < row.size() ? row.get(groupCol) : "";
            // red bez vrednosti grupe (prazna opstina) nije grupa - ne sme da "pobedi" kao opstina bez imena
            if (key == null || key.isBlank()) {
                continue;
            }
            double[] acc = groups.computeIfAbsent(key, k -> new double[2]);
            if (m != null) {
                double[] p = rowParts(info, m, r);
                if (!Double.isNaN(p[0]) && (!m.percent() || !Double.isNaN(p[1]))) {
                    acc[0] += p[0];
                    acc[1] += m.percent() ? p[1] : 1;
                }
            }
        }
        return groups;
    }

    // Zbir svake srodne kolone po grupi (OVERALL = jedna grupa za celu tabelu)
    private static Map<String, double[]> familySums(TableInfo info, List<Integer> family, List<Integer> rowIdx, int groupCol) {
        Map<String, double[]> sums = new LinkedHashMap<>();
        for (int r : rowIdx) {
            List<String> row = info.rows.get(r);
            String key = groupCol == OVERALL ? "ukupno" : groupCol < row.size() ? row.get(groupCol) : "";
            if (key == null || key.isBlank()) {
                continue;
            }
            double[] s = sums.computeIfAbsent(key, k -> new double[family.size()]);
            for (int i = 0; i < family.size(); i++) {
                double v = info.column(family.get(i))[r];
                s[i] += Double.isNaN(v) ? 0 : v;
            }
        }
        return sums;
    }

    private static Map<String, double[]> perRow(TableInfo info, List<Integer> family, List<Integer> rowIdx, List<DataContext.Concept> concepts) {
        Map<String, double[]> out = new LinkedHashMap<>();
        int labelCol = labelColumn(info, concepts);
        for (int r : rowIdx) {
            double[] s = new double[family.size()];
            for (int i = 0; i < family.size(); i++) {
                double v = info.column(family.get(i))[r];
                s[i] = Double.isNaN(v) ? 0 : v;
            }
            String key = rowLabel(info, labelCol, r);
            while (out.containsKey(key)) {
                key = key + " ";
            }
            out.put(key, s);
        }
        return out;
    }

    // Indeks srodne kolone sa najvise glasova u redu (-1 ako niko nema glasova); nereseno - pobednik je prva
    private static int winner(TableInfo info, List<Integer> family, int r) {
        double best = 0;
        int idx = -1;
        for (int c : family) {
            double v = info.column(c)[r];
            if (!Double.isNaN(v) && v > best) {
                best = v;
                idx = c;
            }
        }
        return idx;
    }

    private static int argMax(double[] s) {
        int idx = -1;
        double best = 0;
        for (int i = 0; i < s.length; i++) {
            if (s[i] > best) {
                best = s[i];
                idx = i;
            }
        }
        return idx;
    }

    private static List<Integer> rankOrder(double[] s, boolean descending) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < s.length; i++) {
            if (s[i] > 0) {
                order.add(i);
            }
        }
        order.sort((a, b) -> descending ? Double.compare(s[b], s[a]) : Double.compare(s[a], s[b]));
        return order;
    }

    private static List<Integer> sortedRows(TableInfo info, Measure m, List<Integer> rowIdx, boolean descending) {
        List<Integer> out = new ArrayList<>();
        Map<Integer, Double> value = new HashMap<>();
        for (int r : rowIdx) {
            double v = rowValue(info, m, r);
            if (!Double.isNaN(v)) {
                out.add(r);
                value.put(r, v);
            }
        }
        out.sort((a, b) -> descending ? Double.compare(value.get(b), value.get(a)) : Double.compare(value.get(a), value.get(b)));
        return out;
    }

    private static boolean inRange(double v, TableQuery.RangeCondition range) {
        if (Double.isNaN(v)) {
            return false;
        }
        if (range.min() != null && (range.minExclusive() ? v <= range.min() : v < range.min())) {
            return false;
        }
        return range.max() == null || (range.maxExclusive() ? v < range.max() : v <= range.max());
    }

    // ---- tabele odgovora -----------------------------------------------------------------------------------------

    // Redovi: naziv reda, kolone grupa (opstina, okrug), pa mera (i njeni delovi kad je kolicnik)
    private static Section rowTable(TableInfo info, List<DataContext.Concept> concepts, List<Integer> rowIdx, Measure m,
                                    String title, boolean measureLast) {
        int labelCol = labelColumn(info, concepts);
        List<Integer> context = new ArrayList<>();
        for (DataContext.Concept c : concepts) {
            int col = c.kind() == DataContext.Kind.GRUPA ? info.column(c.target()) : -1;
            if (col >= 0 && col != labelCol && !context.contains(col)) {
                context.add(col);
            }
        }
        List<String> headers = new ArrayList<>();
        headers.add(labelCol >= 0 ? info.headers.get(labelCol) : "red");
        context.forEach(c -> headers.add(info.headers.get(c)));
        if (m != null) {
            if (m.percent()) {
                headers.add(info.headers.get(m.col()));
                headers.add(m.ratio() ? info.headers.get(m.den()) : "ukupno glasova");
            }
            headers.add(m.label());
        }
        List<List<String>> rows = new ArrayList<>();
        for (int r : rowIdx) {
            List<String> row = new ArrayList<>();
            row.add(rowLabel(info, labelCol, r));
            for (int c : context) {
                row.add(c < info.rows.get(r).size() ? info.rows.get(r).get(c) : "");
            }
            if (m != null) {
                double[] p = rowParts(info, m, r);
                if (m.percent()) {
                    row.add(fmtInt(p[0]));
                    row.add(fmtInt(p[1]));
                }
                row.add(fmtValue(rowValue(info, m, r), m));
            }
            rows.add(row);
        }
        return new Section(title, headers, rows);
    }

    private static Section groupTable(TableInfo info, Measure m, List<Integer> rowIdx, int groupCol, boolean descending,
                                      List<DataContext.Concept> concepts, TableQuery.RangeCondition range) {
        Map<String, double[]> groups = groupValues(info, m, rowIdx, groupCol);
        List<Map.Entry<String, double[]>> entries = new ArrayList<>(groups.entrySet());
        entries.removeIf(e -> Double.isNaN(finish(m, e.getValue())) || (range != null && !inRange(finish(m, e.getValue()), range)));
        entries.sort((a, b) -> descending ? Double.compare(finish(m, b.getValue()), finish(m, a.getValue()))
                : Double.compare(finish(m, a.getValue()), finish(m, b.getValue())));
        List<String> headers = new ArrayList<>();
        headers.add(groupTitle(info, groupCol));
        if (m.percent()) {
            headers.add(info.headers.get(m.col()));
            headers.add(m.ratio() ? info.headers.get(m.den()) : "ukupno glasova");
        }
        headers.add(m.label());
        List<List<String>> rows = new ArrayList<>();
        for (Map.Entry<String, double[]> e : entries) {
            List<String> row = new ArrayList<>();
            row.add(e.getKey());
            if (m.percent()) {
                row.add(fmtInt(e.getValue()[0]));
                row.add(fmtInt(e.getValue()[1]));
            }
            row.add(fmtValue(finish(m, e.getValue()), m));
            rows.add(row);
        }
        return new Section(groupTitle(info, groupCol), headers, rows);
    }

    // Prvi red sortirane tabele i svi sa istom vrednoscu (nereseno)
    private static List<List<String>> topRows(Section s, Measure m, boolean descending) {
        if (s.rows().isEmpty()) {
            return List.of();
        }
        int vc = s.headers().size() - 1;
        String first = s.rows().get(0).get(vc);
        List<List<String>> out = new ArrayList<>();
        for (List<String> row : s.rows()) {
            if (!row.get(vc).equals(first) || out.size() >= 10) {
                break;
            }
            out.add(row);
        }
        return out;
    }

    private static String valueCell(Section s, List<String> row, Measure m) {
        String v = row.get(s.headers().size() - 1);
        if (m.percent()) {
            int n = s.headers().size();
            return v + " (" + row.get(n - 3) + " od " + row.get(n - 2) + ")";
        }
        return v;
    }

    // Kolona sa nazivom reda: iz konteksta (RED), inace prva tekstualna kolona sa skoro svim razlicitim vrednostima
    // ime osobe; red koji nije osoba (faktura) ostaje imenovan svojim pojmom ("Broj fakture")
    private static final Set<String> NAME_HEADERS = Set.of("ime", "ime i prezime", "prezime i ime", "name", "full name",
            "first name");

    private static int labelColumn(TableInfo info, List<DataContext.Concept> concepts) {
        // kolona sa imenom ("Ime", "Naziv") je ime reda i kad pojam reda pokazuje na drugu jedinstvenu kolonu (Email)
        for (int c = 0; c < info.headers.size(); c++) {
            if (!info.numeric[c] && NAME_HEADERS.contains(DataContext.headerKey(info.headers.get(c)))) {
                return c;
            }
        }
        for (DataContext.Concept c : concepts) {
            if (c.kind() == DataContext.Kind.RED) {
                int col = info.column(c.target());
                if (col >= 0) {
                    return col;
                }
            }
        }
        for (int c = 0; c < info.headers.size(); c++) {
            if (!info.numeric[c]) {
                return c;
            }
        }
        return -1;
    }

    private static String rowLabel(TableInfo info, int labelCol, int r) {
        List<String> row = info.rows.get(r);
        String label = labelCol >= 0 && labelCol < row.size() ? row.get(labelCol) : "";
        // "Ime" + "Prezime" u susednim kolonama: osoba se prikazuje punim imenom
        if (labelCol >= 0 && labelCol + 1 < info.headers.size() && labelCol + 1 < row.size()
                && DataContext.headerKey(info.headers.get(labelCol)).equals("ime")
                && DataContext.headerKey(info.headers.get(labelCol + 1)).equals("prezime") && label != null && !label.isBlank()) {
            label = label + " " + row.get(labelCol + 1);
        }
        // "Marka" + "Model" (Škoda Octavia), "Name" + "Surname": red se prikazuje sa obe reci
        if (labelCol >= 0 && labelCol + 1 < info.headers.size() && labelCol + 1 < row.size() && label != null && !label.isBlank()
                && Set.of("model", "surname", "last name").contains(DataContext.headerKey(info.headers.get(labelCol + 1)))) {
            label = label + " " + row.get(labelCol + 1);
        }
        return label == null || label.isBlank() ? "(bez naziva, red " + (r + 2) + ")" : label;
    }

    private static String unitTitle(List<DataContext.Concept> concepts, TableInfo info) {
        for (DataContext.Concept c : concepts) {
            if (c.kind() == DataContext.Kind.RED) {
                return c.label();
            }
        }
        return "red";
    }

    private static String unitPlural(List<DataContext.Concept> concepts, int unit, TableInfo info) {
        for (DataContext.Concept c : concepts) {
            if ((unit == ROWS && c.kind() == DataContext.Kind.RED)
                    || (unit >= 0 && c.kind() == DataContext.Kind.GRUPA && info.column(c.target()) == unit)) {
                return c.plural();
            }
        }
        return unit >= 0 ? "vrednosti kolone " + info.headers.get(unit) : "redova";
    }

    private static String groupTitle(TableInfo info, int g) {
        return g >= 0 ? info.headers.get(g) : g == ROWS ? "red" : "ukupno";
    }

    private static String describeFilters(TableInfo info, Map<Integer, Set<String>> filters) {
        if (filters.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        filters.forEach((c, v) -> parts.add(info.headers.get(c) + (v instanceof Not ? " ≠ " : " = ") + String.join(" ili ", v)));
        return " (" + String.join(", ", parts) + ")";
    }

    private static String rangeText(TableQuery.RangeCondition r, Measure m) {
        String suffix = m != null && m.percent() ? "%" : "";
        if (r.min() != null && r.max() != null) {
            return "između " + num(r.min()) + suffix + " i " + num(r.max()) + suffix;
        }
        return r.min() != null ? "veće od " + num(r.min()) + suffix : "manje od " + num(r.max()) + suffix;
    }

    private String describe(TableInfo info, Plan p, List<DataContext.Concept> concepts) {
        List<String> parts = new ArrayList<>();
        parts.add(switch (p.op()) {
            case COUNT -> "brojanje: " + unitPlural(concepts, p.countUnit() == OVERALL ? ROWS : p.countUnit(), info);
            case WINS -> "gde je pobedila: " + p.measure().label();
            case WINNER -> "pobednik među kolonama " + p.measure().label() + "_*";
            case SHARE -> "udeo u glasovima: " + p.measure().label();
            case TOTAL -> (p.measure().percent() ? "" : "ukupno: ") + p.measure().label();
            case TOP -> (p.descending() ? "najveće: " : "najmanje: ") + p.measure().label();
            case SORT -> "sortiranje po: " + p.measure().label() + (p.descending() ? " (opadajuće)" : " (rastuće)");
            case RANK -> "rang lista kolona " + p.measure().label() + "_* po broju glasova"
                    + (p.ordinal() > 0 ? " · traži se " + p.ordinal() + ". mesto" : "");
            case DIFF -> "razlika: " + p.measure().label() + " − " + label(info, concepts, p.second());
        });
        if (p.range() != null && p.measure() != null && p.op() != Op.COUNT) {
            parts.add("uslov: " + p.measure().label() + " " + rangeText(p.range(), p.measure()));
        }
        if (p.compare()) {
            parts.add("poređenje sa celom tabelom");
        }
        if (p.measure() != null && p.measure().ratio()) {
            parts.add(p.measure().label() + " = " + info.headers.get(p.measure().col()) + " / " + info.headers.get(p.measure().den()) + " × 100");
        }
        if (p.op() == Op.COUNT && p.measure() != null && p.range() != null) {
            parts.add("uslov: " + p.measure().label() + " " + rangeText(p.range(), p.measure()));
        }
        List<String> g = new ArrayList<>();
        for (int x : p.groupings()) {
            if (x != OVERALL || p.groupings().size() > 1) {
                g.add(x == OVERALL ? "ukupno" : x == ROWS ? unitTitle(concepts, info) : info.headers.get(x));
            }
        }
        if (!g.isEmpty() && p.op() != Op.COUNT) {
            parts.add("po: " + String.join(", ", g));
        }
        if (!p.filters().isEmpty()) {
            parts.add("uslovi:" + describeFilters(info, p.filters()));
        }
        return String.join(" · ", parts);
    }

    // ---- formatiranje --------------------------------------------------------------------------------------------

    private static Result latin(Result r) {
        java.util.function.UnaryOperator<String> t = s -> s == null ? null : grammarUtils.cyrToLat(s);
        List<Section> sections = new ArrayList<>();
        for (Section s : r.sections()) {
            List<List<String>> rows = new ArrayList<>();
            for (List<String> row : s.rows()) {
                rows.add(row.stream().map(t).toList());
            }
            sections.add(new Section(t.apply(s.title()), s.headers().stream().map(t).toList(), rows));
        }
        return new Result(r.summary().stream().map(t).toList(), sections, t.apply(r.description()));
    }

    private static String fmtValue(double v, Measure m) {
        if (Double.isNaN(v)) {
            return "";
        }
        return m != null && m.percent() ? fmtPct(v) : fmtInt(v);
    }

    static String fmtInt(double v) {
        if (Double.isNaN(v)) {
            return "";
        }
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        return String.format(Locale.ROOT, "%.2f", v).replace('.', ',');
    }

    private static String fmtIntPretty(String plain) {
        try {
            return String.format(Locale.ROOT, "%,d", Long.parseLong(plain)).replace(',', '.');
        } catch (NumberFormatException e) {
            return plain;
        }
    }

    // razlika dva procenta: "+2,34 procentna poena"
    private static String fmtPoints(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return "";
        }
        return (v > 0 ? "+" : "") + String.format(Locale.ROOT, "%.2f", v).replace('.', ',') + " procentnih poena";
    }

    private static double parse(String v) {
        Double d = NumberParser.parse(v, false);
        return d == null ? 0 : d;
    }

    private static List<Integer> allRows(TableInfo info) {
        List<Integer> all = new ArrayList<>(info.rows.size());
        for (int r = 0; r < info.rows.size(); r++) {
            all.add(r);
        }
        return all;
    }

    static String fmtPct(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "" : String.format(Locale.ROOT, "%.2f", v).replace('.', ',') + "%";
    }

    private static String num(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v).replace('.', ',');
    }
}
