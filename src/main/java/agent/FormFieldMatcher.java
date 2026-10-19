package agent;

import model.DocumentData;
import model.TableData;
import utils.NameNormalizer;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Polja obrasca -> vrednosti iz baze: nalazi red(ove) na koje se zahtev odnosi i za svako polje obrasca ("ime i
// prezime uplatioca", "adresa") bira odgovarajucu kolonu (ime/prezime/puno ime, sinonimi, padezi). Izdvojeno iz
// AIModel (Faza 3).
final class FormFieldMatcher {

    private final AIModel model;
    private final ValueMatcher valueMatcher;
    private final TableQuery tableQuery;

    FormFieldMatcher(AIModel model, ValueMatcher valueMatcher, TableQuery tableQuery) {
        this.model = model;
        this.valueMatcher = valueMatcher;
        this.tableQuery = tableQuery;
    }

    // Vraca kolone/vrednosti SVAKOG reda koji zadovoljava upit (vrednosti, opseg, negacija - isti mehanizam
    // kao filterRows), kao listu mapa header->vrednost - jedna mapa po osobi/redu.
    public List<Map<String, String>> extractAllFields(DocumentData data, String request) {
        boolean rangeInValue = tableQuery.rangeIsPartOfValue(data, request);
        TableQuery.RangeCondition range = rangeInValue ? null : tableQuery.parseRange(request);
        boolean negated = tableQuery.isNegated(request);
        List<Map<String, String>> results = new ArrayList<>();

        for (TableData table : data.getTables()) {
            List<String> headers = table.getHeaders();
            List<List<String>> rows = table.getRows();

            String valueQuery = rangeInValue ? request : tableQuery.withoutRangePhrases(request);
            Map<Integer, String> filters = tableQuery.dropHeaderEchoFilters(tableQuery.dropSubsumedFilters(
                    tableQuery.resolveSameValueConflicts(tableQuery.buildValueFilters(valueQuery, rows), headers, rows, valueQuery)), headers);
            filters.putAll(tableQuery.explicitColumnFilters(valueQuery, headers, rows));
            List<Map<Integer, String>> groups = negated ? List.of(filters)
                    : tableQuery.orAcrossSameValueColumns(tableQuery.buildFilterGroups(valueQuery, headers, rows, filters), rows, negated);
            if (groups.size() > 1) {
                filters = tableQuery.unionOfGroups(groups);
            }
            Map<Integer, String> fixedFilters = tableQuery.buildBooleanFilter(request, headers, rows, filters, negated);
            List<TableQuery.ClauseCondition> clauses = negated ? tableQuery.buildClauseConditions(request, headers, rows) : null;
            if (clauses != null) {
                filters = new LinkedHashMap<>();
                fixedFilters = new LinkedHashMap<>();
                for (TableQuery.ClauseCondition cc : clauses) {
                    cc.filters().forEach(filters::putIfAbsent);
                    cc.fixed().forEach(fixedFilters::putIfAbsent);
                }
            }

            Set<Integer> usedCols = new HashSet<>(filters.keySet());
            usedCols.addAll(fixedFilters.keySet());

            int rangeCol = -1;
            if (range != null) {
                rangeCol = tableQuery.findExplicitOrNumericColumn(headers, rows, request, usedCols);
                if (rangeCol == -1) {
                    continue;
                }
            }

            // "za najvecu uplatu" / "najmanji iznos": obrazac za red(ove) sa ekstremnom vrednoscu brojne kolone
            TableQuery.Aggregate aggregate = tableQuery.parseAggregate(request);
            int aggregateCol = -1;
            if (aggregate == TableQuery.Aggregate.MAX || aggregate == TableQuery.Aggregate.MIN) {
                aggregateCol = tableQuery.findExplicitOrNumericColumn(headers, rows, request, usedCols);
                if (aggregateCol == -1) {
                    continue;
                }
            }

            // Bez ijednog prepoznatog uslova (nema pronadjenu vrednost, boolean header, niti opseg), upit
            // ne kaze nista o tome sta treba filtrirati - vraca SVAKI red bi bilo pogresno (npr. slucaj kad
            // se viserecna vrednost poput "Novi Sad" ne prepozna u deklinisanom obliku "Novog Sada")
            if (filters.isEmpty() && fixedFilters.isEmpty() && rangeCol == -1 && aggregateCol == -1) {
                continue;
            }

            List<List<String>> matched = new ArrayList<>();
            for (List<String> row : rows) {
                boolean valuesOk = clauses != null ? tableQuery.rowMatchesClauses(row, clauses)
                        : tableQuery.rowMatchesAnyGroup(row, groups, negated) && tableQuery.rowMatchesFilters(row, fixedFilters, false);
                if (valuesOk && tableQuery.rowMatchesRange(row, rangeCol, range)) {
                    matched.add(row);
                }
            }
            if (aggregateCol != -1) {
                matched = tableQuery.extremeRows(matched, aggregateCol, aggregate == TableQuery.Aggregate.MAX);
            }

            for (List<String> row : matched) {
                Map<String, String> fields = new LinkedHashMap<>();
                for (int c = 0; c < headers.size() && c < row.size(); c++) {
                    fields.put(headers.get(c), row.get(c));
                }
                results.add(fields);
            }
        }

        return results;
    }

    static final Set<String> QUESTION_WORDS = Set.of("ko", "koji", "koja", "koje", "koga", "kome", "kim", "koju",
            "kojoj", "kojih", "kojim", "koliko", "kolika", "koliki", "kolike", "sta", "gde", "kada", "kako", "zasto",
            "ciji", "cija", "cije", "da", "li", "dal", "odakle", "kuda", "pokazi", "prikazi", "nadji", "izlistaj");

    // Pitanje ili trazenje podataka: ima upitnik ILI pocinje upitnom recju ("Ko...", "Koliko...", "Da li...")
    // ili glagolom traženja ("Prikaži...", "Nadji...")
    boolean looksLikeQuestion(String request) {
        if (request == null) {
            return false;
        }
        if (request.contains("?")) {
            return true;
        }
        List<String> words = valueMatcher.wordList(request);
        return !words.isEmpty() && QUESTION_WORDS.contains(words.get(0));
    }

    // Svaki red (prve neprazne tabele) kao mapa header -> vrednost - za "sve uplate" bez ikakvog dodatnog uslova
    public List<Map<String, String>> extractEveryRow(DocumentData data) {
        List<Map<String, String>> all = new ArrayList<>();
        for (TableData table : data.getTables()) {
            List<String> headers = table.getHeaders();
            for (List<String> row : table.getRows()) {
                Map<String, String> fields = new LinkedHashMap<>();
                for (int c = 0; c < headers.size() && c < row.size(); c++) {
                    fields.put(headers.get(c), row.get(c));
                }
                all.add(fields);
            }
            if (!all.isEmpty()) {
                break;
            }
        }
        return all;
    }

    // Grupe reci koje predstavljaju isti pojam iako nemaju zajednicki koren (npr. "iz"/"odakle" i "grad") -
    // koriste se samo kao rezerva kada direktno (gramaticko) poklapanje ne nadje nista, da bi labela formulara
    // koja opisno pominje pojam (npr. "koji je iz ___") ipak mogla da se poveze sa odgovarajucim headerom
    private static final List<List<String>> FIELD_SYNONYMS = List.of(
            List.of("grad", "mesto", "odakle", "iz"),
            List.of("ime", "prezime", "radnik")
    );

    private enum NameKind { FIRST, LAST, FULL }

    private static final Set<String> IME_WORDS = Set.of("ime", "imena", "imenu", "imenom");

    private static final Set<String> PREZIME_WORDS = Set.of("prezime", "prezimena", "prezimenu", "prezimenom");

    private static final Set<String> ROLE_WORDS = Set.of("radnik", "radnica", "zaposleni", "zaposlena", "ucenik", "ucenica",
            "student", "studentkinja", "polaznik", "polaznica", "kandidat", "kandidatkinja", "klijent", "korisnik", "osoba");

    private static final Set<String> FAMILY_WORDS = Set.of("oca", "majke", "roditelja", "supruga", "supruge", "deteta",
            "brata", "sestre", "staratelja");

    private static final Set<String> RELATION_WORDS = Set.of("oca", "majke", "roditelja", "supruga", "supruge", "deteta",
            "brata", "sestre", "staratelja", "kontakt", "adresa", "adrese", "broj", "datum", "mesto");

    // "Ime" -> FIRST, "Prezime" -> LAST, labela koja pominje i ime i prezime ("Ime i prezime", "Prezime i ime",
    // "Ime i prezime podnosioca") -> FULL; sve ostalo (npr. "Ime oca", "Grad") nije polje imena osobe (null)
    private NameKind nameKindOf(String label) {
        List<String> words = new ArrayList<>();
        for (String w : valueMatcher.wordList(label)) {
            if (!LABEL_STOPWORDS.contains(w)) {
                words.add(w);
            }
        }
        boolean ime = words.stream().anyMatch(IME_WORDS::contains);
        boolean prezime = words.stream().anyMatch(PREZIME_WORDS::contains);
        if (ime && prezime) {
            return NameKind.FULL;
        }
        // Naslov polja koji imenuje OSOBU ("Radnik meseca", "Student", "Polaznik kursa") - ovde ide njeno ime i prezime,
        // osim kad labela govori o nekom njenom srodniku ("Ime oca")
        boolean role = words.stream().anyMatch(ROLE_WORDS::contains);
        if (role && !ime && !prezime && words.stream().noneMatch(RELATION_WORDS::contains)) {
            return NameKind.FULL;
        }
        boolean pure = !words.isEmpty() && words.stream().allMatch(w -> IME_WORDS.contains(w) || PREZIME_WORDS.contains(w));
        if (pure) {
            return ime ? NameKind.FIRST : NameKind.LAST;
        }
        return null;
    }

    // Kolona sa TACNO recju "ime"/"prezime" u headeru, ili kolona sa spojenim imenom ("Puno ime", "Ime i prezime")
    boolean isFullNameHeader(String header) {
        List<String> w = valueMatcher.wordList(header);
        return w.stream().anyMatch(IME_WORDS::contains)
                && (w.stream().anyMatch(PREZIME_WORDS::contains) || w.contains("puno") || w.contains("celo") || w.contains("kompletno"));
    }

    private boolean hasNameColumns(Map<String, String> knownValues) {
        for (String header : knownValues.keySet()) {
            List<String> w = valueMatcher.wordList(header);
            if (isFullNameHeader(header) || w.equals(List.of("ime")) || w.equals(List.of("prezime"))) {
                return true;
            }
        }
        return false;
    }

    // Polje imena u sablonu: spaja razdvojene kolone Ime + Prezime ("Ime i prezime" -> "Luka Jovanovic", "Prezime i
    // ime" -> "Jovanovic Luka"), ili razdvaja jednu spojenu kolonu ("Puno ime") na ime i prezime za polja "Ime" i
    // "Prezime". Vraca null ako polje nije polje imena, baza nema kolone za ime, ili trazeni deo ne postoji.
    private String matchNameField(String fieldLabel, Map<String, String> knownValues) {
        NameKind kind = nameKindOf(fieldLabel);
        if (kind == null) {
            return null;
        }
        String first = null;
        String last = null;
        String full = null;
        String fullHeader = null;
        for (Map.Entry<String, String> e : knownValues.entrySet()) {
            List<String> w = valueMatcher.wordList(e.getKey());
            if (w.equals(List.of("ime"))) {
                first = e.getValue();
            } else if (w.equals(List.of("prezime"))) {
                last = e.getValue();
            } else if (isFullNameHeader(e.getKey()) && full == null) {
                full = e.getValue();
                fullHeader = String.join(" ", w);
            }
        }
        if ((first == null || first.isBlank()) && (last == null || last.isBlank()) && full != null && !full.isBlank()) {
            String[] parts = splitFullName(full.trim(), fullHeader);
            first = parts[0];
            last = parts[1];
        }
        first = first == null || first.isBlank() ? null : first.trim();
        last = last == null || last.isBlank() ? null : last.trim();

        switch (kind) {
            case FIRST:
                return first;
            case LAST:
                return last;
            default:
                List<String> labelWords = valueMatcher.wordList(fieldLabel);
                int imeAt = indexOfAny(labelWords, IME_WORDS);
                int prezimeAt = indexOfAny(labelWords, PREZIME_WORDS);
                boolean surnameFirst = prezimeAt >= 0 && prezimeAt < imeAt;
                List<String> parts = new ArrayList<>();
                if (surnameFirst) {
                    if (last != null) parts.add(last);
                    if (first != null) parts.add(first);
                } else {
                    if (first != null) parts.add(first);
                    if (last != null) parts.add(last);
                }
                return parts.isEmpty() ? null : String.join(" ", parts);
        }
    }

    // Kanonicno puno ime ("Ime Prezime") za jedan red opisan kao mapa header->vrednost - radi bez obzira da li
    // tabela ima odvojene kolone Ime/Prezime ili jednu spojenu kolonu ("Ime i prezime", "Puno ime"...); null ako
    // red/tabela nema nijednu prepoznatljivu kolonu imena. Koristi se za spajanje (JOIN) tabela po identitetu
    // osobe kada je ista osoba upisana u vise razlicitih tabela (vidi TableJoiner).
    String fullNameOf(Map<String, String> knownValues) {
        return matchNameField("Ime i prezime", knownValues);
    }

    private int indexOfAny(List<String> words, Set<String> targets) {
        for (int i = 0; i < words.size(); i++) {
            if (targets.contains(words.get(i))) {
                return i;
            }
        }
        return -1;
    }

    // "Luka Jovanovic" -> {Luka, Jovanovic}; "Jovanovic Luka" -> {Luka, Jovanovic}. Redosled se odredjuje po tome
    // koja je rec poznato ime (header cesto laze: "Prezime i ime" sa vrednostima "Luka Jovanovic"), a tek ako ni
    // jedna nije poznata - po redosledu u headeru.
    private String[] splitFullName(String full, String header) {
        String[] tokens = full.split("\\s+");
        if (tokens.length < 2) {
            return new String[]{full, null};
        }
        boolean nameFirst;
        if (NameNormalizer.isKnownFirstName(tokens[0])) {
            nameFirst = true;
        } else if (NameNormalizer.isKnownFirstName(tokens[tokens.length - 1])) {
            nameFirst = false;
        } else {
            nameFirst = header == null || !header.startsWith("prezime");
        }
        if (nameFirst) {
            int firstCount = tokens.length > 2 && NameNormalizer.isKnownFirstName(tokens[1]) ? 2 : 1;
            return new String[]{String.join(" ", Arrays.copyOfRange(tokens, 0, firstCount)),
                    String.join(" ", Arrays.copyOfRange(tokens, firstCount, tokens.length))};
        }
        return new String[]{String.join(" ", Arrays.copyOfRange(tokens, 1, tokens.length)), tokens[0]};
    }

    private static final Set<String> LABEL_STOPWORDS = Set.of("i", "ili", "je", "su", "sam", "u", "na", "za", "od", "do",
            "sa", "se", "li", "koji", "koja", "koje", "ko", "ovde", "ovo", "to", "da", "kod");

    // Sinonimi smeju da povezu labelu sa headerom samo ako labela ne govori NISTA drugo osim tog pojma
    // ("koji je iz" ~ grad). Labela sa dodatnim znacenjem ("mesto i datum prijema") nema odgovarajuci header samo
    // zato sto sadrzi rec "mesto" - polje se tada preskace.
    private boolean labelOnlyAbout(String fieldLabel, List<String> group) {
        for (String word : valueMatcher.wordList(fieldLabel)) {
            if (LABEL_STOPWORDS.contains(word)) {
                continue;
            }
            if (group.stream().noneMatch(g -> valueMatcher.matchesSingleValue(word, g))) {
                return false;
            }
        }
        return true;
    }

    // Trazi vrednost za dato polje formulara (npr. "ради у фирми") medju vec poznatim vrednostima
    // (header -> vrednost jedne osobe), koristeci isto padeznо/pismo-tolerantno poklapanje kao i ostatak modela.
    // Ako to ne nadje nista, pokusava preko FIELD_SYNONYMS (npr. "който је из" ~ "град").
    public String matchField(String fieldLabel, Map<String, String> knownValues) {
        if (fieldLabel == null || fieldLabel.isBlank() || knownValues == null) {
            return null;
        }
        // "Ime oca", "Prezime majke": polje o srodniku osobe, a ne o njoj samoj - moze da se popuni SAMO kolonom koja
        // isto govori o tom srodniku ("Ime oca"), nikako imenom same osobe
        List<String> labelWords = valueMatcher.wordList(fieldLabel);
        boolean namesSomeone = labelWords.stream().anyMatch(w -> IME_WORDS.contains(w) || PREZIME_WORDS.contains(w));
        List<String> family = labelWords.stream().filter(FAMILY_WORDS::contains).toList();
        if (namesSomeone && !family.isEmpty()) {
            for (Map.Entry<String, String> entry : knownValues.entrySet()) {
                if (valueMatcher.wordList(entry.getKey()).stream().anyMatch(family::contains) && valueMatcher.queryMatchesValue(fieldLabel, entry.getKey())) {
                    return entry.getValue();
                }
            }
            return null;
        }

        String nameValue = matchNameField(fieldLabel, knownValues);
        if (nameValue != null) {
            return nameValue;
        }
        // Polje "Ime"/"Prezime"/"Ime i prezime" a baza ima kolone za ime/prezime, ali nema trazeni deo (npr. nema
        // prezimena): ne sme da padne na sinonime (ime~prezime) i dobije pogresnu vrednost - preskace se
        if (nameKindOf(fieldLabel) != null && hasNameColumns(knownValues)) {
            return null;
        }
        for (Map.Entry<String, String> entry : knownValues.entrySet()) {
            if (valueMatcher.queryMatchesValue(fieldLabel, entry.getKey())) {
                return entry.getValue();
            }
        }

        String normalizedLabel = grammarUtils.normalizeForMatch(fieldLabel);
        for (List<String> group : FIELD_SYNONYMS) {
            boolean labelInGroup = group.stream().anyMatch(word -> valueMatcher.matchesSingleValue(normalizedLabel, word));
            if (!labelInGroup || !labelOnlyAbout(fieldLabel, group)) {
                continue;
            }
            for (Map.Entry<String, String> entry : knownValues.entrySet()) {
                String normalizedHeader = grammarUtils.normalizeForMatch(entry.getKey());
                boolean headerInGroup = group.stream().anyMatch(word -> valueMatcher.matchesSingleValue(normalizedHeader, word));
                if (headerInGroup) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }
}

