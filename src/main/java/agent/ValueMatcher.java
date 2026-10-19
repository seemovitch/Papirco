package agent;

import utils.grammarUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

// Poredjenje reci iz upita sa vrednostima i nazivima kolona, uz srpsku gramatiku: cirilica/latinica, dijakritici,
// padezi ("Beogradu" ~ "Beograd", "Petra" ~ "Petar"), viserecne vrednosti ("u Novom Sadu") i rucno naucene zamene
// (/nauci nadimak = vrednost). Bez stanja osim kesa (vidi TextCache) - izdvojeno iz AIModel (Faza 3).
final class ValueMatcher {

    // Rucno naucene zamene (nadimak -> vrednost): vlasnik je AIModel (cuvaju se uz model), ovde se samo citaju
    private final Supplier<Map<String, String>> aliases;

    ValueMatcher(Supplier<Map<String, String>> aliases) {
        this.aliases = aliases;
    }

    private static final Set<String> MODAL_BEFORE_DA = Set.of("li", "hocu", "zelim", "zelis", "zelimo", "bih", "mozes", "mozete", "molim", "trebam", "treba", "trebaju", "moram", "mora");

    // "mozes li DA napravis", "hocu DA": veznik "da", a ne vrednost Da (kolona Da/Ne)
    List<String> withoutConjunctionDa(List<String> words) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            if (words.get(i).equals("da") && ((i > 0 && MODAL_BEFORE_DA.contains(words.get(i - 1))) || (i + 1 < words.size() && words.get(i + 1).equals("li")))) {
                continue;
            }
            out.add(words.get(i));
        }
        return out;
    }

    // Reci teksta (bez dijakritika, malim slovima, bez interpunkcije/donjih crta) - za proveru "cele reci"
    Set<String> wordSet(String text) {
        Set<String> words = new HashSet<>();
        for (String w : grammarUtils.normalizeForMatch(text).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) {
                words.add(w);
            }
        }
        return words;
    }

    // "Jako" poklapanje: svaka rec celije se u upitu pojavljuje ili doslovno ili u nekom svom PRAVOM padeznom obliku
    // (npr. "Luka" -> "Luku", "Petar" -> "Petra", "Nikolic" -> "Nikolica") - a ne samo kao prefiks neke druge reci
    // 0 = celija se ne poklapa "jako"; inace 100 + veca vrednost sto celija ima vise reci (pa vise slova)
    int strongScore(Set<String> queryWords, List<String> queryList, String cell) {
        if (!allWordsPresent(queryWords, cell) || !wordsAdjacent(queryList, cell)) {
            return 0;
        }
        // datum/broj sa vise delova ("05.07.2025." nije "07.05.2025."): delovi moraju doci istim redosledom
        if (cell.matches("[\\p{N}\\s.,/:\\-]+") && cellWords(cell).size() > 1 && indexOfPhrase(queryList, cellWords(cell)) < 0) {
            return 0;
        }
        // iste reci istim redosledom kao u upitu ("Vredne ruke" nije "Ruke vredne") - blagi prioritet
        int orderBonus = cellWords(cell).size() > 1 && indexOfPhrase(queryList, cellWords(cell)) >= 0 ? 1 : 0;
        return 100 + 50 * cellWordSet(cell).size() + Math.min(cell.length(), 49) + orderBonus;
    }

    // Reci viserecne celije ("Novi Sad") moraju stajati JEDNA UZ DRUGU u upitu (u bilo kom redosledu - "Jovanovic Luka"),
    // inace "napravi novi nalog ... sad" pogresno trazi grad Novi Sad
    private boolean wordsAdjacent(List<String> queryList, String cell) {
        List<String> cellWords = new ArrayList<>(new java.util.LinkedHashSet<>(cellWords(cell)));
        if (cellWords.size() < 2) {
            return true;
        }
        List<List<Integer>> positions = new ArrayList<>();
        for (String w : cellWords) {
            Set<String> forms = caseForms(w);
            List<Integer> at = new ArrayList<>();
            for (int i = 0; i < queryList.size() && at.size() < 6; i++) {
                String q = queryList.get(i);
                if (q.equals(w) || forms.contains(q)) {
                    at.add(i);
                }
            }
            if (at.isEmpty()) {
                return false;
            }
            positions.add(at);
        }
        return minSpan(positions, 0, Integer.MAX_VALUE, Integer.MIN_VALUE) <= cellWords.size();
    }

    // Isto za "slabo" poklapanje (tolerancija prefiksa: "Beogradskom" ~ "Beograd"): reci viserecne celije opet moraju
    // stajati jedna uz drugu
    boolean weakAdjacent(List<String> queryList, String cell) {
        List<String> cellWords = new ArrayList<>(new java.util.LinkedHashSet<>(cellWords(cell)));
        if (cellWords.size() < 2) {
            return true;
        }
        List<List<Integer>> positions = new ArrayList<>();
        for (String w : cellWords) {
            String stem = w.length() > 4 ? w.substring(0, w.length() - 2) : w;
            Set<String> forms = caseForms(w);
            List<Integer> at = new ArrayList<>();
            for (int i = 0; i < queryList.size() && at.size() < 6; i++) {
                String q = queryList.get(i);
                if (q.equals(w) || forms.contains(q) || q.startsWith(stem)) {
                    at.add(i);
                }
            }
            if (at.isEmpty()) {
                return false;
            }
            positions.add(at);
        }
        return minSpan(positions, 0, Integer.MAX_VALUE, Integer.MIN_VALUE) <= cellWords.size();
    }

    // Najmanji raspon [najmanji indeks, najveci indeks] koji sadrzi po jednu poziciju svake reci (pretraga sa vracanjem)
    // Dve razlicite reci celije ne mogu da se poklope sa ISTOM reci upita ("Mihajlo Mihajlovic" nije "Mihajlovic")
    private int minSpan(List<List<Integer>> positions, int idx, int lo, int hi) {
        return minSpan(positions, idx, lo, hi, new HashSet<>());
    }

    private int minSpan(List<List<Integer>> positions, int idx, int lo, int hi, Set<Integer> used) {
        if (idx == positions.size()) {
            return hi - lo + 1;
        }
        int best = Integer.MAX_VALUE;
        for (int p : positions.get(idx)) {
            if (!used.add(p)) {
                continue;
            }
            best = Math.min(best, minSpan(positions, idx + 1, Math.min(lo, p), Math.max(hi, p), used));
            used.remove(p);
        }
        return best;
    }

    boolean wordsContainedIn(List<String> small, List<String> big) {
        for (String w : small) {
            Set<String> forms = caseForms(w);
            boolean found = false;
            for (String b : big) {
                if (b.equals(w) || forms.contains(b)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return !small.isEmpty();
    }

    private boolean allWordsPresent(Set<String> queryWords, String cell) {
        Set<String> cellWords = cellWordSet(cell);
        if (cellWords.isEmpty()) {
            return false;
        }
        for (String w : cellWords) {
            boolean present = queryWords.contains(w);
            for (String form : caseForms(w)) {
                if (present) {
                    break;
                }
                present = queryWords.contains(form);
            }
            if (!present) {
                return false;
            }
        }
        return true;
    }

    // Verovatni padezni oblici jedne (vec normalizovane, bez dijakritika) reci - imena, prezimena i mesta.
    // Samo za procenu JACINE poklapanja u buildValueFilters, ne za samo poklapanje.
    private Set<String> caseForms(String w) {
        return cache().caseForms(w, this::computeCaseForms);
    }

    private Set<String> computeCaseForms(String w) {
        Set<String> forms = new HashSet<>();
        if (w.length() < 3) {
            return forms;
        }
        String stem = w.substring(0, w.length() - 1);
        char last = w.charAt(w.length() - 1);
        if (last == 'a') {
            for (String e : new String[]{"u", "i", "e", "om", "o"}) {
                forms.add(stem + e);
            }
        } else if (last == 'o') {
            for (String e : new String[]{"u", "a", "om"}) {
                forms.add(stem + e);
            }
        } else if (last == 'i') {
            for (String e : new String[]{"og", "om", "oga", "omu"}) {
                forms.add(stem + e);
            }
        } else if ("eu".indexOf(last) < 0) {
            for (String e : new String[]{"a", "u", "om", "e", "em", "ov"}) {
                forms.add(w + e);
            }
            // nepostojano "a" (Petar -> Petra, Obrenovac -> Obrenovca)
            if (w.length() > 3 && (w.endsWith("ar") || w.endsWith("ac"))) {
                String dropped = w.substring(0, w.length() - 2) + last;
                for (String e : new String[]{"a", "u", "om", "e", "em"}) {
                    forms.add(dropped + e);
                    // Sabac -> Sapca/Sapcu (ozvucenje se gubi ispred "c")
                    int before = dropped.length() - 2;
                    int voiced = w.endsWith("ac") && before >= 0 ? "bdgz".indexOf(dropped.charAt(before)) : -1;
                    if (voiced >= 0) {
                        forms.add(dropped.substring(0, before) + "ptks".charAt(voiced) + dropped.substring(before + 1) + e);
                    }
                }
            }
        }
        return forms;
    }

    // Kes normalizovanih celija, njihovih reci, padeznih oblika i regularnih izraza (vidi TextCache)
    private final TextCache textCache = new TextCache();

    private TextCache cache() {
        return textCache;
    }

    // Reci celije iz kesa (samo za citanje) - za vruce petlje koje porede svaku celiju sa upitom
    private List<String> cellWords(String cell) {
        return cache().words(cell, this::wordList);
    }

    private Set<String> cellWordSet(String cell) {
        return cache().wordSet(cell, this::wordSet);
    }

    // Uredjena lista reci (normalizovano, malim slovima) - isto kao wordSet, ali sa zadrzanim redosledom
    List<String> wordList(String text) {
        List<String> words = new ArrayList<>();
        for (String w : grammarUtils.normalizeForMatch(text).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) {
                words.add(w);
            }
        }
        return words;
    }

    // Pozicija prve reci niza reci vrednosti u upitu (rec upita sme biti i padezni oblik), ili -1
    int indexOfPhrase(List<String> queryWords, List<String> valueWords) {
        if (valueWords.isEmpty()) {
            return -1;
        }
        for (int i = 0; i + valueWords.size() <= queryWords.size(); i++) {
            boolean all = true;
            for (int j = 0; j < valueWords.size() && all; j++) {
                String q = queryWords.get(i + j);
                String v = valueWords.get(j);
                all = q.equals(v) || caseForms(v).contains(q) || (v.length() >= 3 && q.startsWith(v));
            }
            if (all) {
                return i;
            }
        }
        return -1;
    }

    // Rec upita "opstini"/"skole" odgovara jednoj od reci headera "opština"/"naziv škole" (isti pocetak od bar 4 slova)
    boolean wordMatchesHeader(String queryWord, String header) {
        for (String hw : wordList(header)) {
            if (queryWord.equals(hw)) {
                return true;
            }
            int common = 0;
            while (common < queryWord.length() && common < hw.length() && queryWord.charAt(common) == hw.charAt(common)) {
                common++;
            }
            if (common >= 4 && common >= Math.min(queryWord.length(), hw.length()) - 2) {
                return true;
            }
        }
        return false;
    }

    private static String valueKey(String s) {
        return grammarUtils.normalizeForMatch(s == null ? "" : s).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static boolean sameValue(String a, String b) {
        if (a == null || b == null || a.length() < 3 || Math.abs(a.length() - b.length()) > 3) {
            return false;
        }
        return valueKey(a).equals(valueKey(b));
    }

    // Poklapa vrednost sa celim upitom preko regex-a sa granicom reci (\b), umesto sirovog "contains":
    // - poklapanje mora poceti na granici reci, sto radi i za viserecne vrednosti (npr. "Novi Sad")
    // - za duze/specificnije vrednosti (4+ karaktera) dozvoljava prefiksno poklapanje (npr. "Beogradu" ~ "Beograd")
    // - za kratke vrednosti (npr. "Da"/"Ne") zahteva citavu rec, da se ne bi slucajno poklopile unutar duze reci (npr. "Dagestana")
    // - dodatno proverava akuzativ ("-a" -> "-u", npr. "Zorka"/"Zorku"), lokativ/dativ ("-a" -> "-i", npr. "Jagodina"/"Jagodini")
    //   i genitiv ("-a" -> "-e", npr. "Jagodina"/"Jagodine") zenskog roda jednine, jer ti nastavci MENJAJU
    //   poslednje slovo umesto da ga samo dodaju
    // - dodatno proverava i "nepostojano a" kod reci na "-ac" (npr. "Obrenovac" -> "Obrenovc-" + u/a/em/i...),
    //   gde padezna promena BRISE to "a" umesto da samo dodaje nastavak na kraj
    // - upit i vrednost se prvo normalizuju (grammarUtils.normalizeForMatch: cirilica->latinica pa skidanje
    //   dijakritika), da bi npr. upit na cirilici ili upit BEZ dijakritika ("opstina", "Cukarica" - cesto se
    //   tako kuca) i dalje poklopio podatke koji dijakritike imaju ("opština", "Čukarica")
    // - za viserecne vrednosti (npr. "mesna zajednica"), ako cela fraza ne poklopi upit, proverava se i
    //   SVAKA REC POJEDINACNO (sa istim padeznim tolerancijama) - jer se u recenici obe reci mogu odvojeno
    //   deklinirati (npr. "mesne zajednice"), pa fraza kao celina vise nije doslovan prefiks originala
    // - dodatno proverava rucno naucene aliase (nauci <nadimak> = <vrednost>): ako je 'value' kanonski oblik
    //   nekog aliasa, upit se proverava i na sam alias (sa istim padeznim tolerancijama, ne samo doslovno)
    boolean queryMatchesValue(String query, String value) {
        if (value == null || value.isBlank() || query == null) {
            return false;
        }
        String normalizedQuery = cache().normalized(query);
        // "MATICNI_BROJ" (naziv kolone sa donjim crtama) znaci "maticni broj"
        String trimmedValue = cache().normalized(value.replace('_', ' ').trim());

        if (matchesSingleValue(normalizedQuery, trimmedValue)) {
            return true;
        }

        for (Map.Entry<String, String> alias : aliases.get().entrySet()) {
            if (alias.getKey() == null || alias.getKey().isBlank() || alias.getValue() == null) {
                continue;
            }
            String canonical = grammarUtils.normalizeForMatch(alias.getValue().replace('_', ' ').trim());
            if (canonical.equalsIgnoreCase(trimmedValue)
                    && matchesSingleValue(normalizedQuery, grammarUtils.normalizeForMatch(alias.getKey().trim()))) {
                return true;
            }
        }

        if (trimmedValue.contains(" ")) {
            String[] words = trimmedValue.split("\\s+");
            boolean allWordsMatch = words.length > 0;
            for (String word : words) {
                if (word.length() <= 1 || !matchesSingleValue(normalizedQuery, word)) {
                    allWordsMatch = false;
                    break;
                }
            }
            if (allWordsMatch) {
                return true;
            }
        }

        return false;
    }

    boolean matchesSingleValue(String normalizedQuery, String trimmedValue) {
        if (matchesExactForm(normalizedQuery, trimmedValue)) {
            return true;
        }
        if (trimmedValue.endsWith("a") && trimmedValue.length() > 1) {
            String stem = trimmedValue.substring(0, trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, stem + "u") || matchesExactForm(normalizedQuery, stem + "i")
                    || matchesExactForm(normalizedQuery, stem + "e") || matchesExactForm(normalizedQuery, stem + "om")) {
                return true;
            }
        }
        if (trimmedValue.endsWith("i") && trimmedValue.length() > 1) {
            // pridevski nastavak muskog roda jednine (npr. "Novi" -> "Novog" u genitivu, "Novom" u
            // lokativu/dativu/instrumentalu), bitno za viserecna imena kao "Novi Sad" gde se prva rec
            // deklinira kao pridev, ne kao imenica (npr. "iz Novog Sada", "u Novom Sadu")
            String stem = trimmedValue.substring(0, trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, stem + "og") || matchesExactForm(normalizedQuery, stem + "om")) {
                return true;
            }
        }
        if (trimmedValue.endsWith("o") && trimmedValue.length() > 1) {
            // srednji rod jednine (npr. "Barajevo" -> "Barajevu" u lokativu/dativu, "Barajeva" u genitivu,
            // "Barajevom" u instrumentalu) - bez ovoga mesta poput "Barajevo"/"Pancevo" ne bi poklopila upit
            // sa predlogom ("u Barajevu", "iz Barajeva")
            String stem = trimmedValue.substring(0, trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, stem + "u") || matchesExactForm(normalizedQuery, stem + "a")
                    || matchesExactForm(normalizedQuery, stem + "om")) {
                return true;
            }
        }
        if (trimmedValue.length() > 3 && trimmedValue.regionMatches(true, trimmedValue.length() - 2, "ac", 0, 2)) {
            String vowelDroppedStem = trimmedValue.substring(0, trimmedValue.length() - 2) + trimmedValue.charAt(trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, vowelDroppedStem)) {
                return true;
            }
            // ozvucenje se gubi ispred "c" (Sabac -> u Sapcu, Vrbac -> Vrpca)
            int before = vowelDroppedStem.length() - 2;
            int voiced = before >= 0 ? "bdgz".indexOf(vowelDroppedStem.charAt(before)) : -1;
            if (voiced >= 0 && matchesExactForm(normalizedQuery,
                    vowelDroppedStem.substring(0, before) + "ptks".charAt(voiced) + vowelDroppedStem.substring(before + 1))) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesExactForm(String query, String form) {
        // Svaki izraz ispod zahteva da se 'form' pojavi u upitu (bez obzira na velika/mala slova) - ako se ne pojavljuje,
        // regularni izraz ne moze da uspe, pa se preskace (ogromna vecina celija tabele nije pomenuta u upitu)
        if (!cache().folded(query).contains(TextCache.fold(form))) {
            return false;
        }
        String quoted = Pattern.quote(form);
        // Prag je 3 (ne 4) da bi kratka mesta poput "Sad" (u "Novi Sad") mogla da se prefiksno poklope sa
        // svojim deklinisanim oblikom ("Sada") - "Da"/"Ne" (2 karaktera) ostaju ispod praga i dalje trazi tacnu rec
        // troslovna vrednost ("kom", "Sad") sme da ima najvise 2 slova nastavka - inace "kom" pogadja "kompetencija"
        String pattern = form.length() > 3 ? "\\b" + quoted : form.length() == 3 ? "\\b" + quoted + "\\p{L}{0,2}\\b" : "\\b" + quoted + "\\b";
        // "Da li ...?" je fiksna upitna konstrukcija ("Is it true that...") - to "Da" ne referise na
        // vrednost celije "Da" (npr. Zaposlen=Da), pa ga tu ne racunamo kao poklapanje
        if (form.equalsIgnoreCase("da")) {
            // "da" posle "mozes li", "hocu", "zelim"... je veznik ("mozes li da napravis"), ne vrednost Da
            pattern = "(?<!\\bli\\s)(?<!\\b(?:hocu|zelim|zelis|zelimo|bih|mozes|mozete|molim|trebam|treba|trebaju|moram|mora)\\s)" + pattern + "(?!\\s+li\\b)";
        }
        // UNICODE_CHARACTER_CLASS - inace \b posmatra samo ASCII slova, pa bi granica reci pogresno pukla
        // na diakritickim slovima koja prezive normalizaciju na latinicu (đ, ć, č, š, ž)
        return cache().pattern(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS).matcher(query).find();
    }
}

