package agent;

//"Koliko puta se rec Grand pojavljuje u dokumentu?" - tacan broj pojavljivanja reci ili izraza u ucitanom dokumentu
//(tekst Word/PDF dokumenta i celije tabela). Radi bez jezickog modela, isto u svakom modelu od Zorke 2.0.
//  - zahtev se prepoznaje po obliku ("koliko puta", "broj pojavljivanja", "koliko ima reci ...", "koliko puta pise ..."),
//    a trazena rec je ono sto ostane kad se uklone reci pitanja (ili je pod navodnicima: "Grand", „Grand", 'Grand')
//  - poredi se bez obzira na velika slova, kvacice i pismo (latinica/cirilica), uvek CELE reci ("Grand" nije u "Grandiozno")
//  - jedna rec: broje se i padezni oblici (Granda, Grandu) i navode posebno; vise reci: tacan izraz
//made by: @seemovitch

import model.DocumentData;
import model.TableData;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WordCounter {

    // trazeno i koliko puta: exact = tacno taj oblik, forms = drugi oblici iste reci (padezi) sa brojem
    public record Count(String term, int exact, Map<String, Integer> forms) {
        public int total() {
            return exact + forms.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    private static final Pattern QUOTED = Pattern.compile("[\"„“”'‘’«»]([^\"„“”'‘’«»]{1,80})[\"„“”'‘’«»]");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+(?:[-'][\\p{L}\\p{N}]+)*");

    // znak da je zahtev o broju pojavljivanja
    private static final Pattern REQUEST = Pattern.compile(
            "(koliko\\s+(se\\s+)?puta|koliko\\s+se\\s+\\S+\\s+puta|broj\\s+pojavljivanja|broj\\s+ponavljanja|"
                    + "koliko\\s+(ima|je|se)\\s+(reci|rijeci|izraza|pojavljivanja|ponavljanja)|"
                    + "koliko\\s+(reci|rijeci|izraza)\\s+\\S+\\s+(ima|se))");

    private static final Pattern OCCURRENCE = Pattern.compile(
            "\\b(pojavljuj\\p{L}*|pojavi\\p{L}*|javlja\\p{L}*|pominj\\p{L}*|spominj\\p{L}*|ponavlja\\p{L}*|pise|stoji|"
                    + "nalazi|nalaze|rec|reci|rijec|rijeci|izraz|izraza|ime|termin|pojam|fraza|frazu|pojavljivanja|ponavljanja)\\b");

    // reci pitanja koje nisu deo trazene reci
    private static final Set<String> QUESTION_WORDS = Set.of(
            "koliko", "puta", "put", "se", "li", "da", "mi", "molim", "te", "je", "su", "ukupno", "broj", "pojavljivanja",
            "ponavljanja", "rec", "reci", "rijec", "rijeci", "izraz", "izraza", "ime", "imena", "naziv", "naziva", "termin",
            "pojam", "fraza", "frazu", "pojavljuje", "pojavljuju", "pojavi", "pojavio", "pojavila", "javlja", "javljaju",
            "pominje", "pominju", "spominje", "spominju", "ponavlja", "ponavljaju", "nalazi", "nalaze", "pise", "stoji",
            "ima", "imaju", "nadji", "prebroj", "izbroj", "pronadji", "navedena", "navedeno", "ova", "ovaj", "ovo");

    // "u dokumentu", "u ovom tekstu", "u tabeli" na kraju - gde se trazi, a ne sta
    private static final Pattern WHERE = Pattern.compile(
            "\\s+(u|na|iz|kroz|po)(\\s+(ovom|ovoj|ovim|celom|celoj|citavom|celokupnom|ucitanom|ucitanoj|tom|toj))?"
                    + "(\\s+(dokument\\p{L}*|tekst\\p{L}*|fajl\\p{L}*|tabel\\p{L}*|ugovor\\p{L}*|zapisnik\\p{L}*|pdf\\p{L}*|"
                    + "word\\p{L}*|excel\\p{L}*|sadrzaj\\p{L}*|obrasc\\p{L}*|obraz\\p{L}*|listu|listi|spisk\\p{L}*))?\\s*[?.!]*\\s*$");

    private WordCounter() {
    }

    // Trazena rec ili izraz iz zahteva (u obliku kako je korisnik napisao); null - zahtev nije o broju pojavljivanja
    public static String term(String request) {
        if (request == null) {
            return null;
        }
        String n = norm(request);
        if (!REQUEST.matcher(n).find()) {
            return null;
        }
        // "koliko puta je Partizan pobedio" je pitanje o podacima u tabeli, ne o reci - mora da postoji glagol
        // pojavljivanja, "rec/izraz/ime", navodnici ili "broj pojavljivanja"
        if (!OCCURRENCE.matcher(n).find() && !QUOTED.matcher(request).find()) {
            return null;
        }
        Matcher q = QUOTED.matcher(request);
        if (q.find() && !q.group(1).isBlank()) {
            return q.group(1).trim();
        }
        // bez navodnika: ono sto ostane kad se uklone reci pitanja i "u dokumentu" na kraju
        List<String> original = new ArrayList<>();
        Matcher w = WORD.matcher(request);
        while (w.find()) {
            original.add(w.group());
        }
        String withoutWhere = WHERE.matcher(String.join(" ", original.stream().map(WordCounter::norm).toList())).replaceAll("");
        int keep = withoutWhere.isBlank() ? 0 : withoutWhere.split("\\s+").length;
        List<String> run = new ArrayList<>();
        for (int i = 0; i < keep && i < original.size(); i++) {
            String token = original.get(i);
            boolean question = QUESTION_WORDS.contains(norm(token));
            if (question) {
                if (!run.isEmpty()) {
                    break; // prvi neprekinut niz reci koje nisu deo pitanja
                }
                continue;
            }
            run.add(token);
        }
        return run.isEmpty() ? null : String.join(" ", run);
    }

    // Broj pojavljivanja u tekstu (i u celijama tabela kad includeTables - za PDF je tabela vec deo teksta)
    public static Count count(DocumentData data, String term, boolean includeTables) {
        List<String> words = new ArrayList<>();
        List<String> shown = new ArrayList<>();
        StringBuilder all = new StringBuilder(data.getText() == null ? "" : data.getText());
        if (includeTables && data.getTables() != null) {
            for (TableData t : data.getTables()) {
                if (t.getHeaders() != null) {
                    all.append('\n').append(String.join(" ", t.getHeaders()));
                }
                for (List<String> row : t.getRows()) {
                    all.append('\n').append(String.join(" ", row));
                }
            }
        }
        Matcher m = WORD.matcher(all);
        while (m.find()) {
            shown.add(m.group());
            words.add(norm(m.group()));
        }
        List<String> termWords = new ArrayList<>();
        Matcher tm = WORD.matcher(term);
        while (tm.find()) {
            termWords.add(norm(tm.group()));
        }
        int exact = 0;
        Map<String, Integer> forms = new LinkedHashMap<>();
        if (termWords.isEmpty()) {
            return new Count(term, 0, forms);
        }
        if (termWords.size() > 1) {
            // izraz: tacan niz reci
            for (int i = 0; i + termWords.size() <= words.size(); i++) {
                if (words.subList(i, i + termWords.size()).equals(termWords)) {
                    exact++;
                }
            }
            return new Count(term, exact, forms);
        }
        String t = termWords.get(0);
        // oblik se prikazuje latinicom, malim slovima (ili velikim pocetnim, kao trazena rec); "праксе", "Праксе" i
        // "prakse" su isti oblik
        boolean capital = Character.isUpperCase(term.strip().charAt(0));
        Map<String, String> display = new LinkedHashMap<>();
        Map<String, Integer> byNorm = new LinkedHashMap<>();
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            if (w.equals(t)) {
                exact++;
            } else if (sameWord(t, w) || hyphenForm(t, w)) {
                String lat = grammarUtils.cyrToLat(shown.get(i)).toLowerCase(Locale.ROOT);
                // skracenica ostaje velikim slovima: "PDV-a", ne "Pdv-a"
                String acronym = term.strip();
                String shownForm = acronym.length() > 1 && acronym.equals(acronym.toUpperCase(Locale.ROOT)) && hyphenForm(t, w)
                        ? acronym + lat.substring(acronym.length()) : capital ? capitalize(lat) : lat;
                display.putIfAbsent(w, shownForm);
                byNorm.merge(w, 1, Integer::sum);
            }
        }
        byNorm.forEach((w, n) -> forms.merge(display.get(w), n, Integer::sum));
        return new Count(term, exact, forms);
    }

    // Isti koren uz padezni nastavak: "grand" ~ "granda", "grandu", "grandom"; "beograd" ~ "beogradu"; "zakupac" ~
    // "zakupca" (nepostojano a); ne: "grandiozno" (predugacak nastavak), kratke reci (do 3 slova) samo tacno
    static boolean sameWord(String term, String word) {
        if (term.length() <= 3 || word.length() <= 3) {
            return false;
        }
        String stem = term.matches(".*[aeiou]$") ? term.substring(0, term.length() - 1) : term;
        if (word.startsWith(stem) && ENDINGS.contains(word.substring(stem.length()))) {
            return true;
        }
        // nepostojano a: "zakupac" -> "zakupc" + nastavak
        if (term.matches(".*a[^aeiou]$")) {
            String fleeting = term.substring(0, term.length() - 2) + term.charAt(term.length() - 1);
            return word.startsWith(fleeting) && ENDINGS.contains(word.substring(fleeting.length()));
        }
        return false;
    }

    // padezni nastavci imenica (i mnozine sa -ov-/-ev-); "Javafx", "models", "Grandiozno" nisu oblici iste reci
    private static final Set<String> ENDINGS = Set.of("a", "e", "i", "o", "u", "om", "em", "ama", "ima", "ju",
            "ov", "ova", "ove", "ovi", "ovo", "ovu", "ovima", "ev", "eva", "eve", "evi", "evo", "evu", "evima",
            // pridevi: "garantni" ~ "garantnog", "garantnom", "garantnih"
            "og", "oj", "ih", "im", "oga", "ome", "emu", "ega");

    // Skracenica sa padeznim nastavkom posle crtice: "PDV" ~ "PDV-a", "PDV-om"; "SMS" ~ "SMS-u"
    static boolean hyphenForm(String term, String word) {
        if (!word.startsWith(term + "-")) {
            return false;
        }
        String ending = word.substring(term.length() + 1);
        return ENDINGS.contains(ending);
    }

    // Recenica odgovora: "Reč „Grand” se u dokumentu pojavljuje 7 puta (tačno „Grand” 5, „Granda” 2)."
    public static String answer(Count c, String where) {
        boolean phrase = c.term().trim().contains(" ");
        String what = (phrase ? "Izraz „" : "Reč „") + c.term() + "”";
        String place = where == null ? "u dokumentu" : where;
        if (c.total() == 0) {
            return what + " se ne pojavljuje " + place + ".";
        }
        StringBuilder sb = new StringBuilder(what).append(" se ").append(place).append(" pojavljuje ").append(times(c.total()));
        if (!c.forms().isEmpty()) {
            List<String> parts = new ArrayList<>();
            if (c.exact() > 0) {
                parts.add("tačno „" + c.term() + "” " + c.exact());
            }
            c.forms().entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6)
                    .forEach(e -> parts.add("„" + e.getKey() + "” " + e.getValue()));
            sb.append(" (").append(String.join(", ", parts)).append(c.forms().size() > 6 ? ", …" : "").append(")");
        }
        return sb.append('.').toString();
    }

    // Vise prikacenih fajlova: ukupno + po fajlu ("... pojavljuje 7 puta: ugovor.docx 5, aneks.pdf 2.")
    public static String answerFiles(String term, Map<String, Count> perFile) {
        int total = perFile.values().stream().mapToInt(Count::total).sum();
        Count sum = new Count(term, total, Map.of());
        if (total == 0) {
            return answer(sum, "u prikačenim dokumentima");
        }
        String head = answer(sum, "u prikačenim dokumentima");
        List<String> parts = new ArrayList<>();
        perFile.forEach((f, c) -> parts.add(f + " " + c.total()));
        return head.substring(0, head.length() - 1) + ": " + String.join(", ", parts) + ".";
    }

    static String times(int n) {
        return n == 1 ? "jednom" : n + " puta";
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    static String norm(String s) {
        return grammarUtils.normalizeForMatch(s == null ? "" : s).toLowerCase(Locale.ROOT);
    }
}
