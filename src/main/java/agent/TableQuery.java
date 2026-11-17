package agent;

import model.DocumentData;
import model.TableData;
import utils.NumberParser;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Pretraga tabela: tumacenje upita (uslovi kolona = vrednost, negacija, brojni opseg, agregat, kolone za prikaz -
// vidi planTable) i izvrsavanje nad redovima (executePlan), plus rezervne pretrage (po nazivu kolone, po tekstu).
// Izdvojeno iz AIModel (Faza 3); AIModel ostaje javni ulaz (search, extract, extractForExport...).
final class TableQuery {

    private final AIModel model;
    private final ValueMatcher valueMatcher;
    private final Tokenizer tokenizer = new Tokenizer();

    TableQuery(AIModel model, ValueMatcher valueMatcher) {
        this.model = model;
        this.valueMatcher = valueMatcher;
    }

    private static final Pattern RANGE_BETWEEN = Pattern.compile("izmedju\\s+(\\d+(?:[.,]\\d+)?)\\s+i\\s+(\\d+(?:[.,]\\d+)?)", Pattern.CASE_INSENSITIVE);

    // "vise od"/"preko"/"iznad" pokrivaju fiksne fraze; "ve[ćc]\w* ... od" pokriva komparativ prideva
    // ("veca od", "vecom od", "veci od"...) koji se slaze po rodu/padezu sa imenicom uz koju stoji - red reci
    // moze biti i "platom vecom od" I "vecom platom od" (pridev pre ili posle imenice), a izmedju moze stajati
    // i vise od jedne reci (npr. slozena imenicka fraza "vecom mesecnom platom od") - zato do 3 opcione reci
    private static final Pattern RANGE_MORE_THAN = Pattern.compile("(?:vise od|preko|iznad|ve[ćc]\\w*\\s+(?:\\w+\\s+){0,3}od|(?:starij|skuplj|duz|visl)\\w*\\s+(?:\\w+\\s+){0,2}od"
            + "|novij\\w*\\s+(?:\\w+\\s+){0,2}od|\\bposle|\\bnakon|more than|over|above|older than|greater than|higher than"
            + "|newer than|later than|\\bafter|\\bsince)\\s+(\\d+(?:[.,]\\d+)?)", Pattern.CASE_INSENSITIVE);
    // "starije od 1990" / "older than 2010": uz GODINU starije je MANJI broj (uz godine starosti - "starije od 50" - veci)
    private static final Pattern OLDER = Pattern.compile("^(?:starij|older)", Pattern.CASE_INSENSITIVE);
    private static final Pattern YOUNGER = Pattern.compile("^(?:mladj|younger)", Pattern.CASE_INSENSITIVE);

    private static final Pattern RANGE_LESS_THAN = Pattern.compile("(?:manje od|ispod|manj\\w*\\s+(?:\\w+\\s+){0,3}od|(?:mladj|jeftinij|krac|niz)\\w*\\s+(?:\\w+\\s+){0,2}od"
            + "|less than|under|below|younger than|fewer than|lower than|\\bpre|\\bbefore|earlier than)\\s+(\\d+(?:[.,]\\d+)?)", Pattern.CASE_INSENSITIVE);

    private static final Pattern NEGATION = Pattern.compile("\\b(nije|nisu|osim|izuzev|van|except)\\b", Pattern.CASE_INSENSITIVE);

    // "najve[ćc]a/najveci/..." i "maksimalna/maksimum" za MAX; "najmanj[ai]/..." i "minimalna/minimum" za MIN;
    // "prose[cč]na/prosek/..." za AVERAGE - pokrivaju i cirilicno-normalizovanu latinicu i ASCII bez dijakritika
    static final Pattern MAX_PATTERN = Pattern.compile("najve[ćc]\\w*|maksimaln\\w*|maksimum\\w*", Pattern.CASE_INSENSITIVE);

    private static final Pattern MIN_PATTERN = Pattern.compile("najmanj\\w*|minimaln\\w*|minimum\\w*", Pattern.CASE_INSENSITIVE);

    private static final Pattern AVERAGE_PATTERN = Pattern.compile("prose[cč]n\\w*|prosek\\w*", Pattern.CASE_INSENSITIVE);

    private static final Pattern SUM_PATTERN = Pattern.compile("zbir\\w*|sabir\\w*|\\bsum[aeu]\\b", Pattern.CASE_INSENSITIVE);

    // "vece od X" / "manje od X" su STROGO (X se ne racuna), "izmedju X i Y" je zatvoren interval
    record RangeCondition(Double min, Double max, boolean minExclusive, boolean maxExclusive) {
    }

    enum Aggregate {
        MAX, MIN, AVERAGE, SUM
    }

    String findRelevantContent(DocumentData data, String query) {
        String rowMatch = filterRows(data, query);
        if (rowMatch != null) {
            return rowMatch;
        }

        String headerMatch = extractByHeader(data, query);
        if (headerMatch != null) {
            return headerMatch;
        }

        // dokument samo sa tekstom (ugovor, pravilnik): recenica koja odgovara na pitanje, ne red sa najvise istih reci
        if (data.getTables().isEmpty() && data.getText() != null && !data.getText().isBlank()) {
            String sentence = TextAnswer.best(data.getText(), query);
            if (sentence != null) {
                return sentence;
            }
        }

        List<String> queryTokens = tokenizer.tokenize(query.toLowerCase(Locale.ROOT));

        String best = null;
        long bestOverlap = 0;

        if (data.getText() != null) {
            for (String line : data.getText().split("\\r?\\n")) {
                long overlap = countOverlap(line, queryTokens);
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    best = line.trim();
                }
            }
        }

        for (TableData table : data.getTables()) {
            for (List<String> row : table.getRows()) {
                String rowText = String.join(" ", row);
                long overlap = countOverlap(rowText, queryTokens);
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    best = rowText.trim();
                }
            }
        }

        return best;
    }

    // Prepoznaje "izmedju X i Y" kao jedan uslov, ili "vise od X" i "manje od Y" kao DVA ODVOJENA uslova
    // koji se kombinuju u jedan opseg kad se oba pojave u istom upitu (npr. "vise od 100000 i manje od 300000")
    // Ove kljucne reci (opseg/negacija/agregat) su pisane latinicom bez dijakritika - upit se za prepoznavanje reci
    // svodi na isti oblik (cirilica -> latinica, pa bez dijakritika), da bi "više od", "vise od" i "више од", kao i
    // "između"/"izmedju"/"између", radili identicno
    private static String forKeywordMatch(String query) {
        return grammarUtils.normalizeForMatch(query);
    }

    private static boolean isYear(Double v) {
        return v != null && v >= 1800 && v <= 2100 && v == Math.floor(v);
    }

    RangeCondition parseRange(String rawQuery) {
        String query = forKeywordMatch(rawQuery);
        Matcher between = RANGE_BETWEEN.matcher(query);
        if (between.find()) {
            return new RangeCondition(parseNumber(between.group(1)), parseNumber(between.group(2)), false, false);
        }

        Double min = null;
        Double max = null;
        Matcher moreThan = RANGE_MORE_THAN.matcher(query);
        if (moreThan.find()) {
            Double v = parseNumber(moreThan.group(1));
            if (OLDER.matcher(moreThan.group()).find() && isYear(v)) {
                max = v;
            } else {
                min = v;
            }
        }
        Matcher lessThan = RANGE_LESS_THAN.matcher(query);
        if (lessThan.find()) {
            Double v = parseNumber(lessThan.group(1));
            if (YOUNGER.matcher(lessThan.group()).find() && isYear(v)) {
                min = v;
            } else {
                max = v;
            }
        }

        return (min != null || max != null) ? new RangeCondition(min, max, true, true) : null;
    }

    // Upit bez izraza opsega ("vece od 10000", "izmedju 3 i 5"): brojevi iz opsega nisu vrednosti celija za filtriranje
    // (inace bi "veca od 10000" trazila i red sa TACNO 10000, pa bi se uslovi medjusobno iskljucili)
    // Izraz opsega se trazi u normalizovanom obliku ("više od", "између"); upit bez izraza opsega se vraca nepromenjen,
    // a sa njim normalizovan (ostatak pretrage ionako poredi normalizovane reci)
    String withoutRangePhrases(String query) {
        String normalized = forKeywordMatch(query);
        String q = RANGE_BETWEEN.matcher(normalized).replaceAll(" ");
        q = RANGE_MORE_THAN.matcher(q).replaceAll(" ");
        q = RANGE_LESS_THAN.matcher(q).replaceAll(" ");
        return q.equals(normalized) ? query : q;
    }

    // "objekat visokogradnje visine preko 50 m" - "preko 50" je deo VREDNOSTI celije, a ne uslov opsega
    private static final Pattern RANGE_WORD_IN_VALUE = Pattern.compile("(?iu)\\b(?:vise|vece|manje|preko|ispod|iznad|izmedju)(?:\\s+od)?\\s+\\p{N}");

    boolean rangeIsPartOfValue(DocumentData data, String query) {
        if (parseRange(query) == null) {
            return false;
        }
        for (TableData table : data.getTables()) {
            for (String value : buildValueFilters(query, table.getRows()).values()) {
                if (RANGE_WORD_IN_VALUE.matcher(grammarUtils.normalizeForMatch(value)).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    // Negacija se trazi u upitu prevedenom na latinicu, ali SA dijakriticima: bez njih bi lokativ "u Nišu" postao "u nisu"
    // i upit bi se tumacio kao "ko NISU iz Niša". Za isti slucaj otkucan bez dijakritika ("u Nisu"), "nisu"/"nije" odmah
    // iza predloga nije glagol nego mesto, pa se ne racuna kao negacija.
    private static final Set<String> NEGATION_BLOCKING_PREPOSITIONS = Set.of("u", "iz", "od", "do", "za", "kod", "ka", "prema", "po", "na");

    boolean isNegated(String query) {
        String text = grammarUtils.cyrToLat(query == null ? "" : query);
        Matcher m = NEGATION.matcher(text);
        while (m.find()) {
            String before = text.substring(0, m.start()).trim();
            String prevWord = before.isEmpty() ? "" : before.substring(before.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT);
            if (!NEGATION_BLOCKING_PREPOSITIONS.contains(prevWord)) {
                return true;
            }
        }
        return false;
    }

    // Prepoznaje "najveca"/"maksimalna" (MAX), "najmanja"/"minimalna" (MIN) ili "prosecna"/"prosek" (AVERAGE).
    // Ako bi upit nekim slucajem pomenuo vise od jednog, prioritet je MAX pa MIN pa AVERAGE (retko se mesaju).
    Aggregate parseAggregate(String rawQuery) {
        String query = forKeywordMatch(rawQuery);
        if (MAX_PATTERN.matcher(query).find()) {
            return Aggregate.MAX;
        }
        if (MIN_PATTERN.matcher(query).find()) {
            return Aggregate.MIN;
        }
        if (AVERAGE_PATTERN.matcher(query).find()) {
            return Aggregate.AVERAGE;
        }
        if (SUM_PATTERN.matcher(query).find()) {
            return Aggregate.SUM;
        }
        return null;
    }

    // Zbir brojne kolone preko datih redova (prazne/neparsive celije se preskacu); null ako nema nijednog broja
    private Double sumOf(List<List<String>> rows, int col) {
        double sum = 0;
        boolean any = false;
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value != null) {
                sum += value;
                any = true;
            }
        }
        return any ? sum : null;
    }

    // Prosek brojne kolone preko datih redova (prazne/neparsive celije se preskacu)
    private Double averageOf(List<List<String>> rows, int col) {
        double sum = 0;
        int count = 0;
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value != null) {
                sum += value;
                count++;
            }
        }
        return count == 0 ? null : sum / count;
    }

    // Vraca SVE redove koji dele najvecu (ili najmanju) vrednost u datoj brojnoj koloni - ne samo prvi,
    // jer vise osoba moze da deli isti ekstrem (npr. istu najvecu platu)
    List<List<String>> extremeRows(List<List<String>> rows, int col, boolean max) {
        Double best = null;
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value == null) {
                continue;
            }
            if (best == null || (max && value > best) || (!max && value < best)) {
                best = value;
            }
        }
        if (best == null) {
            return List.of();
        }

        List<List<String>> extremes = new ArrayList<>();
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value != null && value.equals(best)) {
                extremes.add(row);
            }
        }
        return extremes;
    }

    // Formatira broj bez suvisnih decimala kad je ceo (npr. prosek 234000.0 -> "234000", 234000.5 ostaje)
    private String formatNumber(double value) {
        if (value == Math.floor(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.format(Locale.ROOT, "%.2f", value);
    }

    // Kolona je "boolean-like" ako sve njene popunjene vrednosti pripadaju skupu {Da, Ne}
    private boolean isBooleanColumn(List<List<String>> rows, int col) {
        boolean sawValue = false;
        for (List<String> row : rows) {
            if (col >= row.size() || row.get(col).isBlank()) {
                continue;
            }
            String v = row.get(col).trim();
            if (!v.equalsIgnoreCase("da") && !v.equalsIgnoreCase("ne")) {
                return false;
            }
            sawValue = true;
        }
        return sawValue;
    }

    int findColumnBySuffix(String text, List<String> headers) {
        List<String> words = valueMatcher.wordList(text);
        for (int k = Math.min(3, words.size()); k >= 1; k--) {
            String suffix = String.join(" ", words.subList(words.size() - k, words.size()));
            for (int c = 0; c < headers.size(); c++) {
                if (String.join(" ", valueMatcher.wordList(headers.get(c))).equals(suffix)) {
                    return c;
                }
            }
        }
        return -1;
    }

    private static final Pattern EXPLICIT_EQUALS = Pattern.compile("([\\p{L}\\p{N}_ ]+?)\\s*=\\s*([^,;=?]+)");

    // "Napravi uplatnicu za korisnika sa ID = 1": "Kolona = Vrednost" gde kolona POSTOJI i neki red ima tu vrednost
    // znaci pretragu tog reda (a ne upis) - vrednosti od jednog znaka inace nikad ne bi bile prepoznate kao filter
    Map<Integer, String> explicitColumnFilters(String query, List<String> headers, List<List<String>> rows) {
        Map<Integer, String> result = new LinkedHashMap<>();
        Matcher m = EXPLICIT_EQUALS.matcher(query);
        while (m.find()) {
            int col = findColumnBySuffix(m.group(1), headers);
            String value = m.group(2).trim();
            if (col == -1 || value.isEmpty()) {
                continue;
            }
            Double wanted = parseNumber(value);
            for (List<String> row : rows) {
                if (col >= row.size() || row.get(col).isBlank()) {
                    continue;
                }
                String cell = row.get(col).trim();
                Double cellNumber = wanted == null ? null : parseNumber(cell);
                boolean same = cell.equalsIgnoreCase(value)
                        || grammarUtils.normalizeForMatch(cell).equalsIgnoreCase(grammarUtils.normalizeForMatch(value))
                        || (wanted != null && cellNumber != null && wanted.doubleValue() == cellNumber.doubleValue());
                if (same) {
                    result.put(col, row.get(col));
                    break;
                }
            }
        }

        // Bez "=": "ID 5", "id: 5", "poziv na broj 731262-13" - naziv kolone, pa vrednost koja TACNO postoji u toj
        // koloni (ako vrednosti nema u koloni, reci se ne tumace kao uslov)
        String normalizedQuery = grammarUtils.normalizeForMatch(query).toLowerCase(Locale.ROOT);
        for (int c = 0; c < headers.size(); c++) {
            List<String> headerWords = valueMatcher.wordList(headers.get(c));
            if (headerWords.isEmpty() || result.containsKey(c)) {
                continue;
            }
            Pattern p = Pattern.compile("(?<![\\p{L}\\p{N}])" + String.join("\\s+", headerWords.stream().map(Pattern::quote).toList())
                    + "\\s*[:=]?\\s*([\\p{L}\\p{N}](?:[\\p{L}\\p{N}\\-/.]*[\\p{L}\\p{N}])?)");
            Matcher hm = p.matcher(normalizedQuery);
            while (hm.find()) {
                String cell = matchingCell(rows, c, hm.group(1));
                if (cell != null) {
                    result.put(c, cell);
                    break;
                }
            }
        }
        return result;
    }

    // Prva celija kolone koja je jednaka vrednosti (bez obzira na velika slova/dijakritike, ili numericki isto), ili null
    private String matchingCell(List<List<String>> rows, int col, String value) {
        Double wanted = parseNumber(value);
        for (List<String> row : rows) {
            if (col >= row.size() || row.get(col).isBlank()) {
                continue;
            }
            String cell = row.get(col).trim();
            Double cellNumber = wanted == null ? null : parseNumber(cell);
            if (grammarUtils.normalizeForMatch(cell).equalsIgnoreCase(grammarUtils.normalizeForMatch(value))
                    || (wanted != null && cellNumber != null && wanted.doubleValue() == cellNumber.doubleValue())) {
                return row.get(col);
            }
        }
        return null;
    }

    // "Ime"/"prezime" header (cirilica/latinica, oba pisma) - kolone koje treba UVEK prikazati u odgovoru
    // izvlacenja informacija, cak i kad su iskoriscene kao filter (vidi computeExtraction)
    private boolean isNameHeader(String header) {
        String normalized = grammarUtils.normalizeForMatch(header).trim();
        return normalized.equalsIgnoreCase("ime") || normalized.equalsIgnoreCase("prezime");
    }

    // Ako prompt sadrzi vrednost(i) celija (npr. "Beograd", ili "Beograd" i "Da" zajedno), brojni opseg
    // (npr. "vise od X"), agregat (najveca/najmanja/prosecna vrednost) i/ili negaciju ("nije"/"nisu"),
    // filtrira redove po SVIM pronadjenim uslovima odjednom (AND) i vraca trazene kolone. Kolona
    // eksplicitno pomenuta u prompt-u se UVEK prikazuje, cak i ako je istovremeno koriscena kao filter.
    private String filterRows(DocumentData data, String query) {
        TableExtraction extraction = computeExtraction(data, query);
        if (extraction == null) {
            return null;
        }
        if (extraction.analysis() != null) {
            return extraction.analysis().chatText();
        }

        if (extraction.aggregateLabel() != null) {
            return extraction.aggregateLabel() + " (" + extraction.headers().get(0) + "): " + extraction.rows().get(0).get(0);
        }

        List<String> matches = new ArrayList<>();
        for (List<String> row : extraction.rows()) {
            List<String> parts = new ArrayList<>();
            for (int c = 0; c < extraction.headers().size(); c++) {
                parts.add(extraction.headers().get(c) + ": " + row.get(c));
            }
            matches.add(String.join(", ", parts));
        }
        return matches.isEmpty() ? null : String.join("; ", matches);
    }

    // aggregateLabel je "Prosek"/"Zbir" kad je rezultat jedan izracunat broj (agregat preko svih redova), inace null
    // analysis: odgovor na analiticko pitanje (Zorka 1.9, vidi Analytics) - tada se u cetu prikazuje njegov tekst
    record TableExtraction(List<String> headers, List<List<String>> rows, String aggregateLabel, Analytics.Result analysis) {}

    // Plan upita nad JEDNOM tabelom: sve sto je razumljeno iz prompta (filteri, opseg, agregat, kolone za prikaz), pre
    // citanja ijednog reda. computeExtraction = planTable (tumacenje) pa executePlan (izvrsavanje) - tumacenje se tako
    // moze prikazati korisniku i upisati u dnevnik ucenja kao ParsedQuery (vidi toParsedQuery)
    private record TablePlan(int tableIndex, Map<Integer, String> filters, List<Map<Integer, String>> groups,
                             Map<Integer, String> fixedFilters, List<ClauseCondition> clauses, boolean negated,
                             RangeCondition range, int rangeCol, Aggregate aggregate, int aggregateCol,
                             List<Integer> outputCols) {}

    // Tumacenje PRVOG upita koji je prosao kroz computeExtraction posle clearLastInterpretation(): plan tabele koja je dala
    // rezultat, inace prazno; null dok nijedan upit nije prosao tuda. Prvi upit je uvek cela recenica - kasniji pozivi
    // za pojedinacne entitete (AIInfoExtractor pada na njih kad cela recenica ne nadje nista) ga ne prepisuju, pa
    // odgovor nadjen tim zaobilaznim putem nije predstavljen kao da je recenica tako protumacena. Ne cuva se uz model (AIModel ga samo prosledjuje).
    private volatile ParsedQuery lastInterpretation;

    public ParsedQuery lastInterpretation() {
        return lastInterpretation;
    }

    public void clearLastInterpretation() {
        lastInterpretation = null;
    }

    // Kako bi upit bio protumacen nad datim podacima (uslovi, opseg, agregat, kolone) - namera i odrediste ostaju prazni
    public ParsedQuery interpret(DocumentData data, String query) {
        lastInterpretation = null;
        computeExtraction(data, query);
        ParsedQuery parsed = lastInterpretation;
        return parsed == null ? ParsedQuery.EMPTY : parsed;
    }

    TableExtraction computeExtraction(DocumentData data, String query) {
        // Zorka 1.9: brojanje, procenti, grupe, sortiranje i rang liste (vidi Analytics); ostalo ide obicnom pretragom
        if (model.analyticsEnabled()) {
            Analytics.Result analysis = model.analytics().run(data, query);
            if (analysis != null) {
                if (lastInterpretation == null) {
                    lastInterpretation = ParsedQuery.analysis(analysis.description());
                }
                return analysis.toExtraction();
            }
        }
        boolean rangeInValue = rangeIsPartOfValue(data, query);
        RangeCondition range = rangeInValue ? null : parseRange(query);
        boolean negated = isNegated(query);
        Aggregate aggregate = parseAggregate(query);

        for (int t = 0; t < data.getTables().size(); t++) {
            TableData table = data.getTables().get(t);
            TablePlan plan = planTable(t, table, query, rangeInValue, range, negated, aggregate);
            if (plan == null) {
                continue;
            }
            TableExtraction result = executePlan(table, plan);
            if (result != null) {
                if (lastInterpretation == null) {
                    lastInterpretation = toParsedQuery(data, plan);
                }
                return result;
            }
        }
        if (lastInterpretation == null) {
            lastInterpretation = ParsedQuery.EMPTY;
        }
        return null;
    }

    // Tumacenje upita nad jednom tabelom; null ako tabela nema nista sto upit trazi (nema filtera, opsega ni agregata,
    // ili nema kolone za opseg/agregat)
    private TablePlan planTable(int tableIndex, TableData table, String query, boolean rangeInValue, RangeCondition range,
                                boolean negated, Aggregate aggregate) {
        List<String> headers = table.getHeaders();
        List<List<String>> rows = table.getRows();

        String valueQuery = rangeInValue ? query : withoutRangePhrases(query);
        Map<Integer, String> filters = dropHeaderEchoFilters(dropSubsumedFilters(
                resolveSameValueConflicts(buildValueFilters(valueQuery, rows), headers, rows, valueQuery)), headers);
        filters.putAll(explicitColumnFilters(valueQuery, headers, rows));
        List<Map<Integer, String>> groups = negated ? List.of(filters)
                : orAcrossSameValueColumns(buildFilterGroups(valueQuery, headers, rows, filters), rows, negated);
        if (groups.size() > 1) {
            filters = unionOfGroups(groups);
        }
        Map<Integer, String> fixedFilters = buildBooleanFilter(query, headers, rows, filters, negated);
        List<ClauseCondition> clauses = negated ? buildClauseConditions(query, headers, rows) : null;
        if (clauses != null) {
            filters = new LinkedHashMap<>();
            fixedFilters = new LinkedHashMap<>();
            for (ClauseCondition cc : clauses) {
                cc.filters().forEach(filters::putIfAbsent);
                cc.fixed().forEach(fixedFilters::putIfAbsent);
            }
        }

        Set<Integer> usedCols = new HashSet<>(filters.keySet());
        usedCols.addAll(fixedFilters.keySet());

        int rangeCol = -1;
        if (range != null) {
            rangeCol = findExplicitOrNumericColumn(headers, rows, query, usedCols);
            if (rangeCol == -1) {
                return null;
            }
            // Namerno se NE dodaje u usedCols: za razliku od fiksnog filtera (gde je vrednost ista za
            // svaki red, pa je suvisno ponavljati), brojna vrednost opsega se RAZLIKUJE po redu i zato
            // je korisno prikazati je - inace korisnik ne moze da proveri da li je rezultat stvarno u opsegu
        }

        int aggregateCol = -1;
        if (aggregate != null) {
            aggregateCol = findExplicitOrNumericColumn(headers, rows, query, usedCols);
            if (aggregateCol == -1) {
                return null;
            }
        }

        if (filters.isEmpty() && fixedFilters.isEmpty() && rangeCol == -1 && aggregate == null) {
            return null;
        }

        // Eksplicitno pomenuta kolona se uvek prikazuje - OSIM ako je pomenuta samo da bi pokrenula
        // implicitan boolean filter (fixedFilters), jer tu njena sopstvena vrednost nije ono sto se trazi
        // Rec headera koja stoji SAMO unutar trazene vrednosti ne racuna se kao pominjanje kolone ("stari grad"
        // ne trazi kolonu "grad")
        String headerQuery = withoutFilterValues(query, filters);
        List<Integer> outputCols = new ArrayList<>();
        for (int c = 0; c < headers.size(); c++) {
            if (!fixedFilters.containsKey(c) && valueMatcher.queryMatchesValue(headerQuery, headers.get(c))) {
                outputCols.add(c);
            }
        }
        // Nepotpun naziv kolone ("budzet", "telefon direktora") - pokusaj sa delimicnim poklapanjem i sinonimima
        if (outputCols.isEmpty() && aggregate == null) {
            final Map<Integer, String> filterCols = filters;
            final Map<Integer, String> fixedCols = fixedFilters;
            outputCols.addAll(HeaderResolver.resolve(headerQuery, headers, rows,
                    c -> !filterCols.containsKey(c) && !fixedCols.containsKey(c)));
        }

        // Ako su SVE eksplicitno pomenute kolone ujedno i kolone po kojima se filtrira (npr. upit samo
        // trazi "iz mesne zajednice Dorćol", bez pominjanja bilo cega drugog) ILI kolona po kojoj se
        // trazi ekstrem (npr. "ko ima najvecu platu" pominje samo "platu"), prikaz bi bio beskoristan -
        // ista vrednost ponovljena za svaki red, bez imena i ostalih podataka. U tom slucaju se dodaju
        // i sve ostale kolone, isto kao kad nijedna nije eksplicitno pomenuta.
        Set<Integer> nonInformativeCols = new HashSet<>(filters.keySet());
        if (aggregate == Aggregate.MAX || aggregate == Aggregate.MIN) {
            nonInformativeCols.add(aggregateCol);
        }
        if (range != null) {
            nonInformativeCols.add(rangeCol);
        }
        boolean onlyFilterColumnsMentioned = !outputCols.isEmpty() && nonInformativeCols.containsAll(outputCols);
        if (outputCols.isEmpty() || onlyFilterColumnsMentioned) {
            // Ime/prezime se UVEK prikazuju kad se pada u "prikazi sve" - i kad su iskoriscene kao filter
            // (npr. "sve informacije o Marku Markovicu" trazi TACNO tu osobu preko imena, pa izostavljanje
            // imena iz odgovora ne bi imalo smisla, za razliku od npr. grada koji ostaje isti za sve redove)
            for (int c = 0; c < headers.size(); c++) {
                if ((!usedCols.contains(c) || isNameHeader(headers.get(c))) && !outputCols.contains(c)) {
                    outputCols.add(c);
                }
            }
            Collections.sort(outputCols);
        }

        return new TablePlan(tableIndex, filters, groups, fixedFilters, clauses, negated, range, rangeCol,
                aggregate, aggregateCol, outputCols);
    }

    // Izvrsava plan nad redovima tabele; null ako nijedan red ne zadovoljava uslove
    private TableExtraction executePlan(TableData table, TablePlan plan) {
        List<String> headers = table.getHeaders();
        List<List<String>> rows = table.getRows();
        Aggregate aggregate = plan.aggregate();
        int aggregateCol = plan.aggregateCol();

        // Kandidat-redovi koji zadovoljavaju vrednosne filtere, boolean filtere i opseg (jos bez agregata)
        List<List<String>> candidateRows = new ArrayList<>();
        for (List<String> row : rows) {
            boolean valuesOk = plan.clauses() != null ? rowMatchesClauses(row, plan.clauses())
                    : rowMatchesAnyGroup(row, plan.groups(), plan.negated()) && rowMatchesFilters(row, plan.fixedFilters(), false);
            if (valuesOk && rowMatchesRange(row, plan.rangeCol(), plan.range())) {
                candidateRows.add(row);
            }
        }
        if (candidateRows.isEmpty()) {
            return null;
        }

        // Prosek nije vezan za jedan red - racuna se preko svih kandidata i vraca kao jedan broj
        if (aggregate == Aggregate.AVERAGE) {
            Double avg = averageOf(candidateRows, aggregateCol);
            return avg == null ? null
                    : new TableExtraction(List.of(headers.get(aggregateCol)), List.of(List.of(formatNumber(avg))), "Prosek", null);
        }

        if (aggregate == Aggregate.SUM) {
            Double total = sumOf(candidateRows, aggregateCol);
            return total == null ? null
                    : new TableExtraction(List.of(headers.get(aggregateCol)), List.of(List.of(formatNumber(total))), "Zbir", null);
        }

        // Najveca/najmanja vrednost - suzava kandidate na red(ove) sa tom ekstremnom vrednoscu
        if (aggregate == Aggregate.MAX || aggregate == Aggregate.MIN) {
            candidateRows = extremeRows(candidateRows, aggregateCol, aggregate == Aggregate.MAX);
            if (candidateRows.isEmpty()) {
                return null;
            }
        }

        List<String> outHeaders = new ArrayList<>();
        for (int c : plan.outputCols()) {
            outHeaders.add(headers.get(c));
        }

        List<List<String>> outRows = new ArrayList<>();
        for (List<String> row : candidateRows) {
            List<String> values = new ArrayList<>();
            for (int c : plan.outputCols()) {
                values.add(c < row.size() ? row.get(c) : "");
            }
            outRows.add(values);
        }

        return outRows.isEmpty() ? null : new TableExtraction(outHeaders, outRows, null, null);
    }

    // Plan -> tumacenje sa nazivima kolona umesto indeksa (za prikaz i dnevnik ucenja)
    private ParsedQuery toParsedQuery(DocumentData data, TablePlan plan) {
        List<String> headers = data.getTables().get(plan.tableIndex()).getHeaders();
        List<ParsedQuery.Condition> conditions = new ArrayList<>();
        if (plan.clauses() != null) {
            for (ClauseCondition cc : plan.clauses()) {
                cc.filters().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, cc.negated())));
                cc.fixed().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, false)));
            }
        } else {
            plan.filters().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, plan.negated())));
            plan.fixedFilters().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, false)));
        }
        RangeCondition r = plan.range();
        ParsedQuery.Range range = r == null || plan.rangeCol() < 0 ? null
                : new ParsedQuery.Range(header(headers, plan.rangeCol()), r.min(), r.max(), !r.minExclusive() && !r.maxExclusive());
        ParsedQuery.Aggregate aggregate = plan.aggregate() == null ? null : ParsedQuery.Aggregate.valueOf(plan.aggregate().name());
        String aggregateColumn = plan.aggregateCol() < 0 ? null : header(headers, plan.aggregateCol());
        List<String> columns = plan.outputCols().stream().map(c -> header(headers, c)).toList();
        return new ParsedQuery(null, aggregate, aggregateColumn, conditions, range, columns, null, null);
    }

    private static String header(List<String> headers, int col) {
        return col >= 0 && col < headers.size() ? headers.get(col) : "kolona " + (col + 1);
    }

    // Po jedna vrednost po koloni - visestruke pronadjene vrednosti se kombinuju sa AND.
    // Kada je upit negiran ("nije"/"nisu"), ove vrednosti se tumace kao NIJE JEDNAKO umesto JEDNAKO.
    // Ako u istoj koloni odgovara vise celija, bira se NAJJACE poklapanje (sve reci celije se pojavljuju kao
    // cele reci u upitu) pre prvog koje je poklopljeno samo preko tolerancije (padez/prefiks) - inace bi npr.
    // ime "Stefan" (prefiks od "Stefanovic") ili "Nikola" (od "Nikolic") pobedilo pravo ime iz upita.
    Map<Integer, String> buildValueFilters(String query, List<List<String>> rows) {
        Map<Integer, String> filters = new LinkedHashMap<>();
        Map<Integer, Integer> strengths = new HashMap<>();
        List<String> queryList = valueMatcher.withoutConjunctionDa(valueMatcher.wordList(query));
        Set<String> queryWords = new HashSet<>(queryList);
        // Iste vrednosti se u tabeli ponavljaju hiljadama puta (gradovi, imena, Da/Ne) - poklapanje svake RAZLICITE
        // vrednosti sa upitom se racuna jednom po pozivu (cista funkcija upita i vrednosti)
        Map<String, Integer> strongMemo = new HashMap<>();
        Map<String, Boolean> weakMemo = new HashMap<>();
        for (List<String> row : rows) {
            for (int c = 0; c < row.size(); c++) {
                String cell = row.get(c);
                if (cell == null || cell.trim().length() <= 1) {
                    continue;
                }
                int best = strengths.getOrDefault(c, 0);
                // Jako poklapanje (sve reci celije prisutne u upitu) uvek pobedjuje slabo (samo tolerancija za
                // padeze/prefiks); medju jakim se bira celija sa VISE reci ("Vozd Karadjordje" pre "Karadjordje"),
                // a pri istom broju reci ostaje prva pronadjena
                int strength = strongMemo.computeIfAbsent(cell, v -> valueMatcher.strongScore(queryWords, queryList, v));
                if (strength == 0) {
                    if (best > 0 || !weakMemo.computeIfAbsent(cell, v -> valueMatcher.queryMatchesValue(query, v) && valueMatcher.weakAdjacent(queryList, v))) {
                        continue;
                    }
                    strength = 1;
                }
                if (strength > best) {
                    strengths.put(c, strength);
                    filters.put(c, cell);
                }
            }
        }
        return filters;
    }

    // Filter cije su reci sadrzane u JEDNOM DUZEM filteru se izbacuje: "Univerzitet u Beogradu" (naziv primaoca) vec
    // znaci i "Beogradu", pa grad Beograd ne sme da postane dodatan uslov ("sve uplate za Univerzitet u Beogradu")
    Map<Integer, String> dropSubsumedFilters(Map<Integer, String> filters) {
        Map<Integer, String> result = new LinkedHashMap<>(filters);
        for (Map.Entry<Integer, String> longer : filters.entrySet()) {
            List<String> longWords = valueMatcher.wordList(longer.getValue());
            for (Map.Entry<Integer, String> shorter : filters.entrySet()) {
                if (longer.getKey().equals(shorter.getKey())) {
                    continue;
                }
                List<String> shortWords = valueMatcher.wordList(shorter.getValue());
                if (longWords.size() > shortWords.size() && valueMatcher.wordsContainedIn(shortWords, longWords)) {
                    result.remove(shorter.getKey());
                }
            }
        }
        return result;
    }

    // "Skolska uprava Cacak" kao filter je samo ime kolone + mesto koje je vec navedeno u drugom filteru ("OS Stefan Nemanja Cacak") -
    // upit tada trazi KOLONU, ne red sa tom vrednoscu
    Map<Integer, String> dropHeaderEchoFilters(Map<Integer, String> filters, List<String> headers) {
        Map<Integer, String> result = new LinkedHashMap<>(filters);
        for (Map.Entry<Integer, String> f : filters.entrySet()) {
            if (f.getKey() >= headers.size()) {
                continue;
            }
            Set<String> headerWords = valueMatcher.wordSet(headers.get(f.getKey()).replace('_', ' '));
            List<String> rest = new ArrayList<>();
            int echoed = 0;
            for (String w : valueMatcher.wordList(f.getValue())) {
                if (headerWords.contains(w)) {
                    echoed++;
                } else {
                    rest.add(w);
                }
            }
            if (echoed == 0 || rest.isEmpty()) {
                continue;
            }
            for (Map.Entry<Integer, String> other : filters.entrySet()) {
                if (!other.getKey().equals(f.getKey()) && valueMatcher.wordsContainedIn(rest, valueMatcher.wordList(other.getValue()))) {
                    result.remove(f.getKey());
                    break;
                }
            }
        }
        return result;
    }

    // Ista vrednost moze da se poklopi u VISE kolona (skola koja se zove "Stari grad" u opstini "Stari grad"): tada
    // se kolona bira po reci koja u upitu stoji tik ispred te vrednosti ("u opstini Stari grad" -> opstina, "skole
    // Stari grad" -> naziv skole). Ako nijedna od nekoliko prethodnih reci ne odgovara headeru tacno jedne od tih
    // kolona, ostaje stari nacin (svi filteri odjednom, tj. presek).
    private static final Set<String> PLACE_PREPOSITIONS = Set.of("u", "iz", "na", "kod", "oko", "pored", "blizu");

    Map<Integer, String> resolveSameValueConflicts(Map<Integer, String> filters, List<String> headers,
                                                             List<List<String>> rows, String query) {
        if (filters.size() < 2) {
            return filters;
        }
        Map<String, List<Integer>> byValue = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> e : filters.entrySet()) {
            byValue.computeIfAbsent(String.join(" ", valueMatcher.wordList(e.getValue())), k -> new ArrayList<>()).add(e.getKey());
        }
        List<String> queryWords = valueMatcher.wordList(query);
        Map<Integer, String> result = new LinkedHashMap<>(filters);
        for (List<Integer> cols : byValue.values()) {
            if (cols.size() < 2) {
                continue;
            }
            List<String> valueWords = valueMatcher.wordList(filters.get(cols.get(0)));
            int start = valueMatcher.indexOfPhrase(queryWords, valueWords);
            for (int i = start - 1; start > 0 && i >= 0 && i >= start - 3; i--) {
                // "u Starom gradu" / "iz Novog Sada" - rec pre vrednosti je predlog mesta, ne header: tada se
                // uzima kolona po kojoj se ISTA vrednost ponavlja bar 3 puta cesce (grupa, npr. opstina) od
                // druge (npr. naziv skole); ako nema jasne razlike, ostaje presek svih filtera
                if (PLACE_PREPOSITIONS.contains(queryWords.get(i))) {
                    Map<Integer, Integer> counts = new HashMap<>();
                    for (int c : cols) {
                        int n = 0;
                        for (List<String> row : rows) {
                            if (c < row.size() && filters.get(c).equalsIgnoreCase(row.get(c))) {
                                n++;
                            }
                        }
                        counts.put(c, n);
                    }
                    List<Integer> ranked = new ArrayList<>(cols);
                    ranked.sort((x, y) -> counts.get(y) - counts.get(x));
                    if (counts.get(ranked.get(0)) >= 3 * counts.get(ranked.get(1))) {
                        for (int c : cols) {
                            if (c != ranked.get(0)) {
                                result.remove(c);
                            }
                        }
                    }
                    break;
                }
                List<Integer> hits = new ArrayList<>();
                for (int c : cols) {
                    if (c < headers.size() && valueMatcher.wordMatchesHeader(queryWords.get(i), headers.get(c))) {
                        hits.add(c);
                    }
                }
                if (hits.size() == 1) {
                    for (int c : cols) {
                        if (c != hits.get(0)) {
                            result.remove(c);
                        }
                    }
                    break;
                }
                if (hits.size() > 1) {
                    break;
                }
            }
        }
        // Ista vrednost u vise kolona bez ikakvog nagovestaja koja je (grad i gradska opstina "Pozarevac"): ako redovi jedne
        // kolone OBUHVATAJU redove svih ostalih, upit znaci tu, sirsu kolonu - inace bi presek suzio rezultat
        for (List<Integer> cols : byValue.values()) {
            List<Integer> left = new ArrayList<>();
            for (int c : cols) {
                if (result.containsKey(c)) {
                    left.add(c);
                }
            }
            if (left.size() < 2) {
                continue;
            }
            Map<Integer, Set<Integer>> rowSets = new HashMap<>();
            for (int c : left) {
                Set<Integer> set = new HashSet<>();
                for (int r = 0; r < rows.size(); r++) {
                    if (c < rows.get(r).size() && filters.get(c).equalsIgnoreCase(rows.get(r).get(c))) {
                        set.add(r);
                    }
                }
                rowSets.put(c, set);
            }
            int widest = left.get(0);
            for (int c : left) {
                if (rowSets.get(c).size() > rowSets.get(widest).size()) {
                    widest = c;
                }
            }
            boolean covers = true;
            for (int c : left) {
                covers &= rowSets.get(widest).containsAll(rowSets.get(c));
            }
            if (covers) {
                for (int c : left) {
                    if (c != widest) {
                        result.remove(c);
                    }
                }
            }
        }
        return result;
    }

    // Upit bez reci trazenih vrednosti (npr. "koje skole su u opstini stari grad" -> "koje skole su u opstini"),
    // normalizovan i sa recima razdvojenim razmakom
    private String withoutFilterValues(String query, Map<Integer, String> filters) {
        List<String> words = valueMatcher.wordList(query);
        for (String value : filters.values()) {
            List<String> valueWords = valueMatcher.wordList(value);
            int idx = valueMatcher.indexOfPhrase(words, valueWords);
            if (idx >= 0) {
                words.subList(idx, idx + valueWords.size()).clear();
            }
        }
        return String.join(" ", words);
    }

    // Uslovi jedne klauzule upita: vrednosni filteri (invertuju se ako je klauzula negirana) i fiksni Da/Ne filteri
    record ClauseCondition(Map<Integer, String> filters, Map<Integer, String> fixed, boolean negated) {}

    // "Ko je iz Beograda a nije zaposlen?" - negacija vazi samo za KLAUZULU u kojoj stoji (klauzule razdvajaju
    // zarez, tacka-zarez, "a" i "ali"), a ne za ceo upit: Grad = Beograd, Zaposlen = Ne. Vraca null kad upit ima
    // samo jednu klauzulu ili sve/nijednu klauzulu negiranu - tada ostaje stari, globalni nacin (isti rezultat).
    List<ClauseCondition> buildClauseConditions(String query, List<String> headers, List<List<String>> rows) {
        List<String> clauses = new ArrayList<>();
        for (String part : query.split("(?iu)\\s*(?:[,;]|(?<![\\p{L}\\p{N}])(?:a|ali)(?![\\p{L}\\p{N}]))\\s*")) {
            if (!part.isBlank()) {
                clauses.add(part);
            }
        }
        if (clauses.size() < 2) {
            return null;
        }
        int negatedCount = 0;
        for (String clause : clauses) {
            if (isNegated(clause)) {
                negatedCount++;
            }
        }
        if (negatedCount == 0 || negatedCount == clauses.size()) {
            return null;
        }

        List<ClauseCondition> conditions = new ArrayList<>();
        for (String clause : clauses) {
            boolean negated = isNegated(clause);
            Map<Integer, String> filters = buildValueFilters(clause, rows);
            Map<Integer, String> fixed = buildBooleanFilter(clause, headers, rows, filters, negated);
            if (!filters.isEmpty() || !fixed.isEmpty()) {
                conditions.add(new ClauseCondition(filters, fixed, negated));
            }
        }
        return conditions.isEmpty() ? null : conditions;
    }

    boolean rowMatchesClauses(List<String> row, List<ClauseCondition> clauses) {
        for (ClauseCondition c : clauses) {
            if (!rowMatchesFilters(row, c.filters(), c.negated()) || !rowMatchesFilters(row, c.fixed(), false)) {
                return false;
            }
        }
        return true;
    }

    // Da/Ne kolona ciji je header pomenut (npr. "zaposlen") se tretira kao implicitan filter:
    // "nije zaposlen" -> Ne, "zaposlen" -> Da. Ova vrednost se NE invertuje ponovo (negacija je vec iskoriscena).
    Map<Integer, String> buildBooleanFilter(String query, List<String> headers, List<List<String>> rows,
                                                      Map<Integer, String> valueFilters, boolean negated) {
        Map<Integer, String> fixedFilters = new LinkedHashMap<>();
        for (int c = 0; c < headers.size(); c++) {
            if (!valueFilters.containsKey(c) && valueMatcher.queryMatchesValue(query, headers.get(c)) && isBooleanColumn(rows, c)) {
                fixedFilters.put(c, negated ? "Ne" : "Da");
                break;
            }
        }
        return fixedFilters;
    }

    // Deli upit na delove po "i", "te", "ili", zarezu i tacka-zarezu - ali "i" unutar naziva iz baze ("Vez i cipka",
    // "Kralj Petar I") nije razdvajac
    private static final Pattern QUERY_TOKEN = Pattern.compile("[\\p{L}\\p{N}]+|[,;]");

    private static final Pattern SEPARATOR_WORD = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])(?:i|te|ili)(?![\\p{L}\\p{N}])");

    private static final Map<List<List<String>>, List<List<String>>> separatorValueCache = new java.util.WeakHashMap<>();

    private List<List<String>> valuesWithSeparatorWords(List<List<String>> rows) {
        synchronized (separatorValueCache) {
            List<List<String>> cached = separatorValueCache.get(rows);
            if (cached != null) {
                return cached;
            }
        }
        Set<List<String>> found = new java.util.LinkedHashSet<>();
        for (List<String> row : rows) {
            for (String cell : row) {
                if (cell != null && cell.length() < 100 && SEPARATOR_WORD.matcher(grammarUtils.normalizeForMatch(cell)).find()) {
                    List<String> words = valueMatcher.wordList(cell);
                    if (words.size() > 2) {
                        found.add(words);
                    }
                }
            }
        }
        List<List<String>> result = new ArrayList<>(found);
        synchronized (separatorValueCache) {
            separatorValueCache.put(rows, result);
        }
        return result;
    }

    private List<String> splitAtSeparators(String query, List<List<String>> rows, boolean protectValues) {
        List<String> raw = new ArrayList<>();
        List<String> norm = new ArrayList<>();
        Matcher m = QUERY_TOKEN.matcher(query);
        while (m.find()) {
            raw.add(m.group());
            norm.add(grammarUtils.normalizeForMatch(m.group()).toLowerCase(Locale.ROOT));
        }
        boolean[] inValue = new boolean[raw.size()];
        for (List<String> value : protectValues ? valuesWithSeparatorWords(rows) : List.<List<String>>of()) {
            for (int i = 0; i + value.size() <= norm.size(); i++) {
                if (norm.subList(i, i + value.size()).equals(value)) {
                    for (int k = i; k < i + value.size(); k++) {
                        inValue[k] = true;
                    }
                }
            }
        }
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < raw.size(); i++) {
            String n = norm.get(i);
            boolean separator = n.equals(",") || n.equals(";") || (!inValue[i] && (n.equals("i") || n.equals("te") || n.equals("ili")));
            if (separator) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(raw.get(i)).append(' ');
            }
        }
        parts.add(current.toString());
        return parts;
    }

    // "Luka Jovanovic i Milan Stojanovic", "iz Beograda i Nisa": ako delovi upita (odvojeni sa "i", "te", "ili" ili
    // zarezom) traze ISTE kolone sa RAZLICITIM vrednostima, ti uslovi ne mogu vaziti istovremeno za isti red - znaci
    // ILI, pa se vraca po jedna grupa filtera za svaki deo. Inace (npr. "ime Marko i grad Beograd" = I) vraca se
    // samo zajednicki filter, kao i ranije.
    List<Map<Integer, String>> buildFilterGroups(String query, List<String> headers, List<List<String>> rows,
                                                         Map<Integer, String> combined) {
        List<Map<Integer, String>> protectedGroups = buildFilterGroups(query, headers, rows, combined, true);
        // "Novi Sad i Mladeno..." - "Novi Sad I" je i naziv katastarske opstine: ako tako podeljen upit nista ne nalazi,
        // pokusava se podela na svako "i"
        List<Map<Integer, String>> plainGroups = buildFilterGroups(query, headers, rows, combined, false);
        return groupsWithRows(rows, plainGroups) > groupsWithRows(rows, protectedGroups) ? plainGroups : protectedGroups;
    }

    // Koliko grupa uslova ima bar jedan red koji ih zadovoljava (bolja podela upita ima vise takvih grupa)
    private int groupsWithRows(List<List<String>> rows, List<Map<Integer, String>> groups) {
        if (groups.size() < 2) {
            return rowsMatchAny(rows, groups) ? 1 : 0;
        }
        int n = 0;
        for (Map<Integer, String> group : groups) {
            if (rowsMatchAny(rows, List.of(group))) {
                n++;
            }
        }
        return n;
    }

    private boolean rowsMatchAny(List<List<String>> rows, List<Map<Integer, String>> groups) {
        for (List<String> row : rows) {
            if (rowMatchesAnyGroup(row, groups, false)) {
                return true;
            }
        }
        return false;
    }

    List<Map<Integer, String>> buildFilterGroups(String query, List<String> headers, List<List<String>> rows,
                                                         Map<Integer, String> combined, boolean protectValues) {
        List<Map<Integer, String>> groups = new ArrayList<>();
        for (String part : splitAtSeparators(query, rows, protectValues)) {
            if (part.isBlank()) {
                continue;
            }
            // isto ciscenje kao za ceo upit: kraca vrednost koja je deo duze ("Omladinski centar" u nazivu) nije uslov
            Map<Integer, String> partFilters = dropHeaderEchoFilters(dropSubsumedFilters(
                    resolveSameValueConflicts(buildValueFilters(part, rows), headers, rows, part)), headers);
            partFilters.putAll(explicitColumnFilters(part, headers, rows));
            if (!partFilters.isEmpty()) {
                groups.add(partFilters);
            }
        }
        if (groups.size() < 2) {
            return List.of(combined);
        }
        for (int i = 0; i < groups.size(); i++) {
            for (int j = i + 1; j < groups.size(); j++) {
                boolean conflict = false;
                for (Map.Entry<Integer, String> e : groups.get(i).entrySet()) {
                    String other = groups.get(j).get(e.getKey());
                    if (other != null && !other.equalsIgnoreCase(e.getValue())) {
                        conflict = true;
                        break;
                    }
                }
                if (!conflict) {
                    return List.of(combined);
                }
            }
        }
        return groups;
    }

    // Ista vrednost u vise kolona (osoba je i uplatilac i blagajnik u razlicitim redovima): ako nijedan red ne zadovoljava
    // SVE te kolone odjednom, znaci da korisnik misli na bilo koju od njih (ILI) - svaka kolona postaje zasebna grupa.
    List<Map<Integer, String>> orAcrossSameValueColumns(List<Map<Integer, String>> groups, List<List<String>> rows,
                                                                boolean negated) {
        if (negated) {
            return groups;
        }
        List<Map<Integer, String>> result = new ArrayList<>();
        boolean changed = false;
        for (Map<Integer, String> filters : groups) {
            boolean anyRow = false;
            for (List<String> row : rows) {
                if (rowMatchesFilters(row, filters, false)) {
                    anyRow = true;
                    break;
                }
            }
            List<Integer> duplicated = null;
            if (!anyRow) {
                Map<String, List<Integer>> byValue = new LinkedHashMap<>();
                for (Map.Entry<Integer, String> e : filters.entrySet()) {
                    byValue.computeIfAbsent(String.join(" ", valueMatcher.wordList(e.getValue())), k -> new ArrayList<>()).add(e.getKey());
                }
                for (List<Integer> cols : byValue.values()) {
                    if (cols.size() > 1) {
                        duplicated = cols;
                        break;
                    }
                }
            }
            if (duplicated == null) {
                result.add(filters);
                continue;
            }
            changed = true;
            for (int keep : duplicated) {
                Map<Integer, String> g = new LinkedHashMap<>(filters);
                for (int c : duplicated) {
                    if (c != keep) {
                        g.remove(c);
                    }
                }
                result.add(g);
            }
        }
        return changed ? result : groups;
    }

    Map<Integer, String> unionOfGroups(List<Map<Integer, String>> groups) {
        Map<Integer, String> union = new LinkedHashMap<>();
        for (Map<Integer, String> g : groups) {
            for (Map.Entry<Integer, String> e : g.entrySet()) {
                union.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        return union;
    }

    boolean rowMatchesAnyGroup(List<String> row, List<Map<Integer, String>> groups, boolean negated) {
        for (Map<Integer, String> group : groups) {
            if (rowMatchesFilters(row, group, negated)) {
                return true;
            }
        }
        return false;
    }

    boolean rowMatchesFilters(List<String> row, Map<Integer, String> filters, boolean negated) {
        for (Map.Entry<Integer, String> filter : filters.entrySet()) {
            int col = filter.getKey();
            // isto ime sa drugim navodnicima/pismom ("Vredne ruke" / „Вредне руке”) je ista vrednost
            boolean equalsValue = col < row.size() && (filter.getValue().equalsIgnoreCase(row.get(col))
                    || valueMatcher.sameValue(filter.getValue(), row.get(col)));
            if (negated ? equalsValue : !equalsValue) {
                return false;
            }
        }
        return true;
    }

    boolean rowMatchesRange(List<String> row, int rangeCol, RangeCondition range) {
        if (range == null) {
            return true;
        }
        if (rangeCol >= row.size()) {
            return false;
        }
        Double value = parseNumber(row.get(rangeCol));
        if (value == null) {
            return false;
        }
        if (range.min() != null && (range.minExclusive() ? value <= range.min() : value < range.min())) {
            return false;
        }
        return range.max() == null || (range.maxExclusive() ? value < range.max() : value <= range.max());
    }

    // Trazi kolonu eksplicitno pomenutu u prompt-u (osim vec iskoriscenih kolona), a ako je nema,
    // prvu preostalu kolonu ciji su svi popunjeni podaci brojevi
    int findExplicitOrNumericColumn(List<String> headers, List<List<String>> rows, String query, Set<Integer> excludeCols) {
        // Eksplicitno pomenuta kolona se uzima SAMO ako je i brojna - inace bi npr. "Ime" (pomenuto u istom
        // upitu radi ispisa, ne radi filtriranja) pogresno bilo izabrano kao kolona za brojni opseg
        for (int c = 0; c < headers.size(); c++) {
            if (!excludeCols.contains(c) && valueMatcher.queryMatchesValue(query, headers.get(c)) && isNumericColumn(rows, c)) {
                return c;
            }
        }

        // Nepotpun naziv ("budzet", "ukupno") - delimicno poklapanje i sinonimi, samo medju brojnim kolonama
        List<Integer> resolved = HeaderResolver.resolve(query, headers, rows, c -> !excludeCols.contains(c) && isNumericColumn(rows, c), model.semanticVectors());
        if (!resolved.isEmpty()) {
            return resolved.get(0);
        }

        // Bez eksplicitnog pominjanja prvo se traze "pravi" brojni podaci (iznos, plata...), a tek ako ih nema i
        // kolone-identifikatori (ID, postanski broj, sifra, model, poziv na broj...) - inace bi "najveca uplata"
        // vratila red sa najvecim ID-jem umesto najveceg iznosa
        for (int pass = 0; pass < 2; pass++) {
            for (int c = 0; c < headers.size(); c++) {
                if (!excludeCols.contains(c) && isNumericColumn(rows, c) && (pass == 1 || !isIdentifierHeader(headers.get(c)))) {
                    return c;
                }
            }
        }

        return -1;
    }

    private static final Set<String> IDENTIFIER_HEADER_WORDS = Set.of("id", "rbr", "redni", "sifra", "kod", "model",
            "poziv", "postanski", "telefon", "tel", "jmbg", "pib", "zip", "indeks",
            "code", "sku", "phone", "postal", "no");

    // Header kolone koja nosi oznaku/sifru (ne kolicinu): "ID", "Postanski broj", "Sifra placanja", "Model"...
    private boolean isIdentifierHeader(String header) {
        List<String> words = valueMatcher.wordList(header);
        for (String w : words) {
            if (IDENTIFIER_HEADER_WORDS.contains(w)) {
                return true;
            }
        }
        // "Broj racuna", "Tekuci racun", "Ziro racun" su oznake (broj racuna nije kolicina novca) - ali "Iznos racuna" nije
        return (words.contains("racun") || words.contains("racuna")) && words.stream().noneMatch(AMOUNT_HEADER_WORDS::contains);
    }

    private static final Set<String> AMOUNT_HEADER_WORDS = Set.of("iznos", "suma", "svota", "vrednost", "ukupno", "ukupan",
            "cena", "saldo", "stanje");

    // Kolona je "brojna" ako su SVI njeni popunjeni podaci parsivi kao broj (prazne celije se ne racunaju)
    boolean isNumericColumn(List<List<String>> rows, int col) {
        int total = 0;
        int numeric = 0;
        for (List<String> row : rows) {
            if (col < row.size() && !row.get(col).isBlank()) {
                total++;
                if (parseNumber(row.get(col)) != null) {
                    numeric++;
                }
            }
        }
        return total > 0 && numeric == total;
    }

    // "234,000" i "5,000.00" (Excel/engleski) kao i "5.000,00" i "1.234.567" (srpski) su brojevi - vidi utils.NumberParser.
    // Jedna tacka sa 3 cifre ("1.234") ostaje decimalni broj, jer ga Excel tako ispisuje za vrednost 1.234.
    private Double parseNumber(String value) {
        return NumberParser.parse(value, false);
    }

    // Ako prompt sadrzi ime kolone (headera), vraca samo vrednosti iz te kolone umesto celih redova
    private String extractByHeader(DocumentData data, String query) {
        for (TableData table : data.getTables()) {
            List<String> headers = table.getHeaders();
            for (int col = 0; col < headers.size(); col++) {
                String header = headers.get(col);
                if (!valueMatcher.queryMatchesValue(query, header)) {
                    continue;
                }

                List<String> values = new ArrayList<>();
                for (List<String> row : table.getRows()) {
                    if (col < row.size()) {
                        values.add(row.get(col));
                    }
                }
                return header + ": " + String.join(", ", values);
            }
        }

        return null;
    }

    private long countOverlap(String text, List<String> queryTokens) {
        return tokenizer.tokenize(text.toLowerCase(Locale.ROOT)).stream()
                .filter(queryTokens::contains)
                .count();
    }
}

