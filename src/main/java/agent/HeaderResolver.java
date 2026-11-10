package agent;

//Pronalazi kolone koje korisnik misli kad ne navede TACAN naziv zaglavlja: "budzet" za UKUPAN_BUDZET, "program" za
//NAZIV_PROGRAMA, "telefon direktora" za TEL_FAKS_OVLASCENOG_LICA, "naziv prve aktivnosti" za AKT_1_NAZIV. Svaka rec zaglavlja
//(donje crte su razmaci) poredi se sa recima upita (bez dijakritika i cirilice, padezni nastavci se tolerisu, poznati sinonimi,
//redni brojevi, i reci koje se cesto pojavljuju u vrednostima kolone - "ambasada" za kolonu sa nazivima ambasada); kolone se
//biraju pohlepno - ona koja pokriva najvise reci upita prva, pa se sledeca uzima samo ako pokriva jos neku neiskoriscenu rec.
//made by: @seemovitch

import utils.grammarUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntPredicate;

public final class HeaderResolver {

    private static final Set<String> STOP = Set.of("za", "od", "do", "iz", "na", "po", "sa", "u", "i", "ili", "je", "li", "da",
            "koji", "koja", "koje", "koliko", "kolika", "koliki", "mi", "me", "daj", "izvuci", "prikazi", "pokazi", "reci",
            "sve", "svi", "sva", "ko", "sta", "gde", "kad", "kada", "o", "podatke", "podaci", "informacije", "informaciju");

    // Grupe reci istog znacenja. "weak" grupe (uloge: direktor, skola) same ne biraju kolonu - samo dopunjuju neku drugu
    // prepoznatu rec ("adresa direktora" -> ADRESA_OVLASCENOG_LICA, ali "podaci o skoli" ne bira NAZIV_USTANOVE)
    private record Group(boolean weak, String... words) {}

    private static final List<Group> GROUPS = List.of(
            new Group(false, "telefon", "tel", "faks", "fax", "mobilni", "mobilnog", "mobitel", "kontakt"),
            new Group(false, "email", "mejl", "imejl", "mail", "emejl"),
            new Group(false, "iznos", "cena", "cijena", "vrednost", "suma", "svota"),
            new Group(false, "ukupno", "ukupan", "ukupna", "zbir", "total"),
            new Group(false, "usluga", "usluge", "svrha"),
            new Group(false, "sluzbenik", "sluzbeno", "blagajnik"),
            new Group(false, "opstina", "opstine", "mesto", "grad"),
            new Group(false, "budzet", "sredstva", "finansiranje"),
            new Group(false, "naziv", "ime", "name"),
            new Group(false, "akt", "aktivnost", "aktivnosti"),
            new Group(false, "org", "organizacioni", "organizacija", "organizacioni"),
            new Group(false, "ost", "ostali", "ostalo"),
            new Group(false, "kolicina", "komada"),
            new Group(true, "direktor", "direktorka", "ovlasceno", "ovlascenog", "ovlasceni", "lice", "lica"),
            new Group(true, "skola", "ustanova", "podnosilac", "podnosioca", "udruzenje"));

    // "prvi" -> 1, "druga" -> 2 ... (u zaglavljima su rednim brojevima: AKT_1_NAZIV, TROSAK_2_VRSTA)
    private static final String[][] ORDINALS = {{"prv", "1"}, {"drug", "2"}, {"trec", "3"}, {"cetvrt", "4"}, {"pet", "5"}, {"sest", "6"}};

    private static final Map<Object, Map<Integer, Set<String>>> VOCAB_CACHE = new WeakHashMap<>();

    private HeaderResolver() {
    }

    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String norm = grammarUtils.normalizeForMatch(text.replace('_', ' ')).toLowerCase(Locale.ROOT);
        for (String w : norm.split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty() && !STOP.contains(w)) {
                out.add(ordinal(w));
            }
        }
        return out;
    }

    private static String ordinal(String w) {
        if (w.length() >= 4) {
            for (String[] o : ORDINALS) {
                // "prvi", "prva", "prve", "prvog" - ali ne "prvenstvo" (najvise 2 slova iza korena; "peti", "peta")
                if (w.startsWith(o[0]) && w.length() <= o[0].length() + 3) {
                    return o[1];
                }
            }
        }
        return w;
    }

    // Isti koren, razlika samo u padeznom nastavku ("skole" ~ "skola", "budzeta" ~ "budzet", "projekat" ~ "projekta")
    static boolean sameWord(String q, String h) {
        if (q.equals(h)) {
            return true;
        }
        if (q.length() < 4 || h.length() < 4) {
            return false;
        }
        // nepostojano "a": projekat / projekta
        if (q.length() == h.length() && q.substring(0, q.length() - 2).equals(h.substring(0, h.length() - 2))
                && q.charAt(q.length() - 1) == h.charAt(h.length() - 2) && q.charAt(q.length() - 2) == h.charAt(h.length() - 1)) {
            return true;
        }
        int common = 0;
        while (common < q.length() && common < h.length() && q.charAt(common) == h.charAt(common)) {
            common++;
        }
        int shorter = Math.min(q.length(), h.length());
        int longer = Math.max(q.length(), h.length());
        return common >= 4 && common >= shorter - 1 && longer - common <= 2;
    }

    // Najmanja kosinusna slicnost vektora reci da bi rec upita oznacila kolonu (Zorka 1.8). Izabrana na razvojnom skupu
    // parova reci kao najniza vrednost bez ijednog laznog poklapanja nesrodnih reci - pogresna kolona je gora od nijedne
    // (tada se prikazuju sve kolone), pa je prag podesen na preciznost, ne na odziv.
    static final double SEMANTIC_THRESHOLD = 0.50;
    // Za koliko najslicnija kolona mora da bude ispred druge - inace je znacenje dvosmisleno i ne bira se nista
    static final double SEMANTIC_MARGIN = 0.05;

    // 0 = ne poklapa se, 1 = slabo (samo preko "weak" grupe), 2 = preko sinonima ili reci iz vrednosti kolone, 3 = ista rec
    private static int match(String q, String h, WordVectors vectors) {
        if (sameWord(q, h)) {
            return 3;
        }
        return groupMatch(q, h);
    }

    // Zorka 1.8: kad reci, padezi i sinonimske grupe ne nadju nijednu kolonu, kolona se bira po ZNACENJU - ona ciji je
    // naziv najslicniji nekoj reci upita ("zarada" -> Plata, "prebivaliste" -> Adresa), ako je slicnost bar
    // SEMANTIC_THRESHOLD i jasno ispred druge kolone. Samo kao rezerva: odgovor koji vec radi preko reci se ne menja.
    private static int semanticFallback(List<String> q, List<List<String>> hw, List<String> headers, IntPredicate allowed,
                                        List<List<String>> rows, WordVectors vectors) {
        int bestCol = -1;
        double best = -1;
        double second = -1;
        for (int c = 0; c < headers.size(); c++) {
            if (!allowed.test(c) || hw.get(c).isEmpty() || (rows != null && isEmpty(rows, c))) {
                continue;
            }
            double score = -1;
            for (String w : q) {
                // rec koja se vec poklapa sa nekim nazivom kolone ("uplate" u "Svrha uplate" i "Datum uplate") je bas ono
                // sto je reci ucinilo dvosmislenim - po znacenju se odlucuje samo o recima koje reci nisu smestile
                if (w.length() < 4 || w.chars().anyMatch(Character::isDigit) || matchesAnyHeader(w, hw)) {
                    continue;
                }
                for (String h : hw.get(c)) {
                    if (h.length() >= 3 && !h.chars().allMatch(Character::isDigit)) {
                        score = Math.max(score, vectors.similarity(w, h));
                    }
                }
            }
            if (score > best) {
                second = best;
                best = score;
                bestCol = c;
            } else if (score > second) {
                second = score;
            }
        }
        return best >= SEMANTIC_THRESHOLD && best - second >= SEMANTIC_MARGIN ? bestCol : -1;
    }

    private static boolean matchesAnyHeader(String w, List<List<String>> hw) {
        for (List<String> header : hw) {
            for (String h : header) {
                if (match(w, h, null) > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int groupMatch(String q, String h) {
        int best = 0;
        for (Group g : GROUPS) {
            boolean qIn = false;
            boolean hIn = false;
            for (String w : g.words()) {
                qIn |= sameWord(q, w);
                hIn |= sameWord(h, w);
            }
            if (qIn && hIn) {
                best = Math.max(best, g.weak() ? 1 : 2);
            }
        }
        return best;
    }

    // Reci koje se cesto pojavljuju u VREDNOSTIMA kolone (bar 8% popunjenih redova, najvise u 2 kolone): "ambasada",
    // "konzulat" za kolonu sa nazivima predstavnistava
    private static Map<Integer, Set<String>> vocabulary(List<List<String>> rows, int columns) {
        synchronized (VOCAB_CACHE) {
            Map<Integer, Set<String>> cached = VOCAB_CACHE.get(rows);
            if (cached != null) {
                return cached;
            }
        }
        Map<Integer, Map<String, Integer>> counts = new HashMap<>();
        Map<Integer, Integer> filled = new HashMap<>();
        for (List<String> row : rows) {
            for (int c = 0; c < columns && c < row.size(); c++) {
                String cell = row.get(c);
                if (cell == null || cell.isBlank() || cell.length() > 120) {
                    continue;
                }
                filled.merge(c, 1, Integer::sum);
                Set<String> seen = new HashSet<>();
                for (String w : words(cell)) {
                    if (w.length() >= 5 && !w.chars().allMatch(Character::isDigit) && seen.add(w)) {
                        counts.computeIfAbsent(c, k -> new HashMap<>()).merge(w, 1, Integer::sum);
                    }
                }
            }
        }
        Map<Integer, Set<String>> vocab = new HashMap<>();
        Map<String, Integer> columnsWithWord = new HashMap<>();
        for (var e : counts.entrySet()) {
            Set<String> frequent = new HashSet<>();
            for (var w : e.getValue().entrySet()) {
                if (w.getValue() >= Math.max(5, 0.08 * filled.get(e.getKey()))) {
                    frequent.add(w.getKey());
                    columnsWithWord.merge(w.getKey(), 1, Integer::sum);
                }
            }
            vocab.put(e.getKey(), frequent);
        }
        for (Set<String> set : vocab.values()) {
            set.removeIf(w -> columnsWithWord.get(w) > 2);
        }
        synchronized (VOCAB_CACHE) {
            VOCAB_CACHE.put(rows, vocab);
        }
        return vocab;
    }

    public static List<Integer> resolve(String query, List<String> headers, IntPredicate allowed) {
        return resolve(query, headers, null, allowed);
    }

    // Indeksi kolona koje upit pominje; prazna lista ako nijedna. allowed = koje kolone uopste dolaze u obzir.
    // Kolone bez ijednog podatka se preskacu (ako su rows zadati).
    public static List<Integer> resolve(String query, List<String> headers, List<List<String>> rows, IntPredicate allowed) {
        return resolve(query, headers, rows, allowed, null);
    }

    // Isto, uz vektore reci (Zorka 1.8) - null = samo reci, padezi i sinonimske grupe (kao ranije)
    public static List<Integer> resolve(String query, List<String> headers, List<List<String>> rows, IntPredicate allowed,
                                        WordVectors vectors) {
        List<String> q = words(query);
        List<List<String>> hw = new ArrayList<>();
        for (String h : headers) {
            hw.add(words(h));
        }
        Map<Integer, Set<String>> vocab = rows == null ? Map.of() : vocabulary(rows, headers.size());
        Set<Integer> consumed = new HashSet<>();
        List<Integer> chosen = new ArrayList<>();
        while (true) {
            int bestCol = -1;
            int bestScore = 0;
            double bestCoverage = 0;
            int bestWords = Integer.MAX_VALUE;
            boolean bestGeneric = false;
            boolean tie = false;
            for (int c = 0; c < headers.size(); c++) {
                if (chosen.contains(c) || !allowed.test(c) || (hw.get(c).isEmpty() && vocab.getOrDefault(c, Set.of()).isEmpty())
                        || (rows != null && isEmpty(rows, c))) {
                    continue;
                }
                Map<Integer, Integer> level = new HashMap<>();
                int matchedH = 0;
                boolean strong = false;
                for (String h : hw.get(c)) {
                    boolean hit = false;
                    for (int i = 0; i < q.size(); i++) {
                        int m = match(q.get(i), h, vectors);
                        if (m > 0) {
                            hit = true;
                            level.merge(i, m, Math::max);
                            if (m >= 2) {
                                strong = true;
                            }
                        }
                    }
                    if (hit) {
                        matchedH++;
                    }
                }
                // reci iz vrednosti kolone
                int vocabHits = 0;
                for (int i = 0; i < q.size(); i++) {
                    for (String v : vocab.getOrDefault(c, Set.of())) {
                        if (sameWord(q.get(i), v)) {
                            level.merge(i, 2, Math::max);
                            strong = true;
                            vocabHits++;
                            break;
                        }
                    }
                }
                if (!strong) {
                    continue;
                }
                int score = 0;
                int covered = 0;
                for (var e : level.entrySet()) {
                    if (!consumed.contains(e.getKey())) {
                        score += e.getValue() == 3 ? 3 : e.getValue() == 2 ? 2 : 1;
                        covered++;
                    }
                }
                score += 100 * covered;   // vise pokrivenih reci upita je vaznije od jacine pojedinacnog poklapanja
                double coverage = hw.get(c).isEmpty() ? 1 : matchedH / (double) hw.get(c).size();
                // pokrivena bar polovina reci zaglavlja, ili bar jedna rec koja retko stoji u zaglavljima
                boolean rare = vocabHits > 0 || hasRareWord(c, hw, q, vectors);
                if (covered == 0 || (coverage < 0.5 && !rare)) {
                    continue;
                }
                // "opsta" kolona: delimicno poklapanje reci koja stoji u mnogo zaglavlja ("uplate" u "Svrha uplate",
                // "Datum uplate"...) - to je verovatno tema pitanja, ne kolona; bira se samo ako je jedini najbolji kandidat
                boolean generic = coverage < 1 && !rare && covered == 1;
                // naziv X / ime X je osnovna kolona za X ("program" -> NAZIV_PROGRAMA, a ne CILJ_PROGRAMA)
                if (hw.get(c).contains("naziv") || hw.get(c).contains("ime") || hw.get(c).contains("name")) {
                    coverage += 0.01;
                }
                if (score > bestScore || (score == bestScore && (coverage > bestCoverage
                        || (coverage == bestCoverage && hw.get(c).size() < bestWords)))) {
                    bestCol = c;
                    bestScore = score;
                    bestCoverage = coverage;
                    bestWords = hw.get(c).size();
                    bestGeneric = generic;
                    tie = false;
                } else if (score == bestScore && coverage == bestCoverage && hw.get(c).size() == bestWords) {
                    tie = true;
                }
            }
            if (bestCol < 0 || (bestGeneric && tie)) {
                break;
            }
            chosen.add(bestCol);
            for (String h : hw.get(bestCol)) {
                for (int i = 0; i < q.size(); i++) {
                    if (match(q.get(i), h, vectors) > 0) {
                        consumed.add(i);
                    }
                }
            }
            for (int i = 0; i < q.size(); i++) {
                for (String v : vocab.getOrDefault(bestCol, Set.of())) {
                    if (sameWord(q.get(i), v)) {
                        consumed.add(i);
                    }
                }
            }
        }
        if (chosen.isEmpty() && vectors != null) {
            int semantic = semanticFallback(q, hw, headers, allowed, rows, vectors);
            if (semantic >= 0) {
                chosen.add(semantic);
            }
        }
        return chosen;
    }
    private static boolean isEmpty(List<List<String>> rows, int col) {
        for (List<String> row : rows) {
            if (col < row.size() && !row.get(col).isBlank()) {
                return false;
            }
        }
        return true;
    }

    // Rec zaglavlja koja se pojavljuje u najvise 2 zaglavlja i poklapa se sa recju upita ("budzet", "sluzbeno")
    private static boolean hasRareWord(int col, List<List<String>> hw, List<String> q, WordVectors vectors) {
        for (String h : hw.get(col)) {
            int df = 0;
            for (List<String> other : hw) {
                if (other.stream().anyMatch(o -> sameWord(o, h))) {
                    df++;
                }
            }
            if (df <= 2 && q.stream().anyMatch(w -> match(w, h, vectors) >= 2)) {
                return true;
            }
        }
        return false;
    }
}
