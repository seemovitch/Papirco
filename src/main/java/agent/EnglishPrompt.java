package agent;

//Papirco na engleskom: zahtev napisan na engleskom se pre obrade prevodi u srpski oblik koji Zorka razume.
//Prevode se SAMO reci pitanja i strukture ("how many" -> "koliko", "highest" -> "najveća", "by" -> "po", "fill the form
//for" -> "popuni obrazac za"), a reci iz podataka (nazivi kolona, vrednosti, imena: "salary", "Novi Sad", "Gama Market")
//ostaju kako su napisane - Zorka ih nalazi u tabeli (engleski nazivi kolona su u resources/context/znacenja.tsv).
//Radi bez jezickog modela, isto u svakom modelu.
//made by: @seemovitch

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EnglishPrompt {

    // izrazi (duzi pre kracih); "" = rec se izostavlja
    private static final Map<String, String> PHRASES = new LinkedHashMap<>();
    // reci po kojima se vidi da je zahtev na engleskom
    private static final Set<String> ENGLISH_MARKERS = Set.of("the", "is", "are", "what", "who", "which", "how", "many",
            "much", "does", "do", "did", "has", "have", "show", "list", "sort", "average", "total", "highest", "lowest",
            "most", "least", "find", "fill", "form", "of", "for", "with", "from", "by", "per", "all", "every", "there",
            "where", "and", "summarize", "summary", "compare", "write", "extract", "export", "count", "rank", "number",
            "biggest", "largest", "smallest", "cheapest", "oldest", "youngest", "newest", "best", "worst", "than",
            "times", "word", "appear", "appears", "document", "please", "me", "give", "tell", "a", "an", "in", "sum",
            "earns", "earn", "spent", "sold", "sells", "students", "employees", "people", "items", "cars", "invoices");
    private static final Set<String> SERBIAN_MARKERS = Set.of("je", "su", "koliko", "ko", "koji", "koja", "koje", "sta",
            "u", "iz", "za", "sa", "po", "i", "ili", "da", "li", "ima", "nema", "popuni", "izdvoj", "prikazi", "najveca",
            "najveci", "prosek", "ukupno", "od", "se", "kolika", "koliki", "mi", "molim", "sve", "svi");

    static {
        String[][] p = {
                // brojanje reci u dokumentu (agent.WordCounter)
                {"how many times does the word", "koliko puta se pojavljuje reč"},
                {"how many times does the phrase", "koliko puta se pojavljuje izraz"},
                {"how many times does the name", "koliko puta se pojavljuje ime"},
                {"how many times does", "koliko puta se pojavljuje"},
                {"how many times is the word", "koliko puta se pojavljuje reč"},
                {"how many times is", "koliko puta se pojavljuje"},
                {"how many times do", "koliko puta se pojavljuje"},
                {"how many times", "koliko puta se pojavljuje"},
                {"how often does the word", "koliko puta se pojavljuje reč"},
                {"how often does", "koliko puta se pojavljuje"},
                {"how often is", "koliko puta se pojavljuje"},
                {"number of occurrences of the word", "broj pojavljivanja reči"},
                {"number of occurrences of", "broj pojavljivanja reči"},
                {"count the occurrences of", "broj pojavljivanja reči"},
                {"count the word", "broj pojavljivanja reči"},
                {"appear", ""}, {"appears", ""}, {"occur", ""}, {"occurs", ""}, {"show up", ""}, {"mentioned", ""},
                {"in the document", "u dokumentu"}, {"in this document", "u dokumentu"}, {"in the text", "u tekstu"},
                {"in the file", "u dokumentu"}, {"in the contract", "u ugovoru"},
                // dokument (Zorka 3.0 / MEGA)
                {"summarize the document", "sažmi dokument"}, {"summarize this document", "sažmi dokument"},
                {"summarize", "sažmi"}, {"give me a summary of", "sažmi"}, {"summary of the document", "sažetak dokumenta"},
                {"summary of", "sažetak"}, {"what is this document about", "o čemu se radi u dokumentu"},
                {"what is the document about", "o čemu se radi u dokumentu"},
                {"compare", "uporedi"}, {"write a report", "napiši izveštaj"}, {"write a letter", "napiši dopis"},
                {"write an email", "napiši mejl"}, {"write a memo", "napiši dopis"}, {"write", "napiši"},
                // obrasci i izvoz
                {"fill out the form for", "popuni obrazac za"}, {"fill in the form for", "popuni obrazac za"},
                {"fill the form for", "popuni obrazac za"}, {"fill out the template for", "popuni obrazac za"},
                {"fill in the template for", "popuni obrazac za"}, {"fill the template for", "popuni obrazac za"},
                {"fill out", "popuni"}, {"fill in", "popuni"}, {"fill", "popuni"}, {"form for", "obrazac za"},
                {"template for", "obrazac za"},
                {"with the following data", "sa sledećim podacima"}, {"with the following", "sa sledećim podacima"},
                {"extract everything about", "izdvoj sve o"}, {"extract all data about", "izdvoj sve o"},
                {"extract all about", "izdvoj sve o"}, {"everything about", "sve o"}, {"all data about", "sve o"},
                {"all information about", "sve o"}, {"information about", "podaci o"}, {"data about", "podaci o"},
                {"extract", "izdvoj"}, {"export to excel", "izvezi u excel"}, {"export to word", "izvezi u word"},
                {"export", "izvezi"}, {"to excel", "u excel"}, {"into excel", "u excel"}, {"to word", "u word"},
                {"merge these documents into excel", "spoji ove dokumente u eksel"},
                {"merge the documents into excel", "spoji ove dokumente u eksel"},
                {"merge these forms into excel", "spoji ove dokumente u eksel"},
                {"merge these documents", "spoji ove dokumente u eksel"}, {"merge the forms", "spoji ove dokumente u eksel"},
                // pitanja
                {"how many", "koliko"}, {"how much", "koliko"}, {"number of", "broj"},
                {"what is the average", "koliki je prosek"}, {"what's the average", "koliki je prosek"},
                {"what is the total", "koliko je ukupno"}, {"what's the total", "koliko je ukupno"},
                {"what is the sum of", "koliko je ukupno"}, {"what is the", "koji je"}, {"what's the", "koji je"},
                {"which is the", "koji je"}, {"who is the", "ko je"}, {"who's the", "ko je"}, {"who are the", "ko su"},
                {"who", "ko"}, {"which", "koji"}, {"what", "koji"}, {"where", "gde"}, {"whose", "čiji"},
                {"average", "prosek"}, {"mean", "prosek"}, {"avg", "prosek"},
                {"in total", "ukupno"}, {"total of", "ukupno"}, {"the total", "ukupno"}, {"total", "ukupno"},
                {"sum of", "ukupno"}, {"sum", "ukupno"}, {"overall", "ukupno"},
                // pridevi u superlativu - cela fraza (inace "most expensive" -> "najviše expensive")
                {"the most expensive", "najskuplji"}, {"most expensive", "najskuplji"}, {"the priciest", "najskuplji"},
                {"priciest", "najskuplji"}, {"the cheapest", "najjeftiniji"}, {"cheapest", "najjeftiniji"},
                {"the least expensive", "najjeftiniji"}, {"least expensive", "najjeftiniji"},
                {"the oldest", "najstariji"}, {"oldest", "najstariji"}, {"the youngest", "najmlađi"}, {"youngest", "najmlađi"},
                {"the newest", "najnoviji"}, {"newest", "najnoviji"}, {"the latest", "najnoviji"},
                {"the best paid", "najplaćeniji"}, {"best paid", "najplaćeniji"}, {"best-paid", "najplaćeniji"},
                {"the highest paid", "najplaćeniji"}, {"highest paid", "najplaćeniji"}, {"highest-paid", "najplaćeniji"},
                {"the most powerful", "najjači"}, {"most powerful", "najjači"},
                // granica iz kolone ("Min. stock"): "below the minimum stock" nije "najmanja"
                {"below the minimum", "ispod minimalne"}, {"below minimum", "ispod minimalne"},
                {"under the minimum", "ispod minimalne"}, {"under minimum", "ispod minimalne"},
                {"above the maximum", "iznad maksimalne"}, {"above maximum", "iznad maksimalne"},
                {"over the maximum", "iznad maksimalne"}, {"over maximum", "iznad maksimalne"},
                // najvise / najmanje
                {"the highest", "najveća"}, {"highest", "najveća"}, {"the largest", "najveća"}, {"largest", "najveća"},
                {"the biggest", "najveća"}, {"biggest", "najveća"}, {"the greatest", "najveća"}, {"greatest", "najveća"},
                {"the maximum", "najveća"}, {"maximum", "najveća"}, {"max", "najveća"},
                {"the lowest", "najmanja"}, {"lowest", "najmanja"}, {"the smallest", "najmanja"}, {"smallest", "najmanja"},
                {"the minimum", "najmanja"}, {"minimum", "najmanja"}, {"min", "najmanja"},
                {"the most", "najviše"}, {"most", "najviše"}, {"the fewest", "najmanje"}, {"fewest", "najmanje"},
                {"the least", "najmanje"}, {"least", "najmanje"},
                {"the best", "najbolji"}, {"best", "najbolji"}, {"the worst", "najlošiji"}, {"worst", "najlošiji"},
                {"the top", "najbolji"},
                // poredjenje
                {"older than", "starije od"}, {"younger than", "mlađe od"}, {"newer than", "novije od"},
                {"earlier than", "pre"}, {"later than", "posle"}, {"greater than", "veće od"}, {"more than", "više od"}, {"higher than", "veće od"}, {"bigger than", "veće od"},
                {"larger than", "veće od"}, {"over", "više od"}, {"above", "više od"}, {"at least", "najmanje"},
                {"less than", "manje od"}, {"lower than", "manje od"}, {"smaller than", "manje od"}, {"fewer than", "manje od"},
                {"below", "ispod"}, {"under", "manje od"}, {"at most", "najviše"},
                {"equal to", "jednako"}, {"equals", "jednako"},
                // grupe, redosled
                {"grouped by", "po"}, {"broken down by", "po"}, {"for each", "po"}, {"for every", "po"}, {"per", "po"},
                {"by", "po"}, {"sort", "sortiraj"}, {"order", "sortiraj"}, {"rank", "rangiraj"},
                {"list", "prikaži"}, {"show me", "prikaži"}, {"show", "prikaži"}, {"display", "prikaži"},
                {"give me", "prikaži"}, {"tell me", ""}, {"find", "pronađi"}, {"search for", "pronađi"}, {"look up", "pronađi"},
                // negacija i glagoli
                {"didn't get", "nije dobilo"}, {"did not get", "nije dobilo"}, {"didn't receive", "nije dobilo"},
                {"did not receive", "nije dobilo"}, {"don't have", "nema"}, {"do not have", "nema"},
                {"doesn't have", "nema"}, {"does not have", "nema"}, {"has no", "nema"}, {"have no", "nema"},
                {"without", "bez"}, {"not", "nije"}, {"isn't", "nije"}, {"aren't", "nisu"},
                {"has", "ima"}, {"have", "ima"}, {"had", "imalo"}, {"there are", "ima"}, {"there is", "ima"},
                {"is", "je"}, {"are", "je"}, {"was", "je"}, {"were", "je"}, {"be", ""},
                {"does", ""}, {"do", ""}, {"did", ""}, {"the", ""}, {"a", ""}, {"an", ""}, {"of", ""}, {"there", ""},
                {"please", ""}, {"can you", ""}, {"could you", ""}, {"i want", ""}, {"i need", ""}, {"we", ""},
                // predlozi
                {"in", "u"}, {"from", "iz"}, {"with", "sa"}, {"and", "i"}, {"or", "ili"}, {"for", "za"}, {"about", "o"},
                {"all", "svi"}, {"every", "svi"}, {"to", ""}, {"on", "na"},
        };
        for (String[] e : p) {
            PHRASES.put(e[0], e[1]);
        }
    }

    // izrazi sortirani od najduzeg - "how many times" pre "how many"
    private static final List<String> ORDERED = PHRASES.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed()).toList();
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'’.\\-/]*|„[^”]*”|\"[^\"]*\"|\\S");

    private static final Set<String> AGGREGATES = Set.of("najveća", "najmanja", "prosek", "ukupno", "najviše", "najmanje");

    // engleska mnozina -> jednina: salaries -> salary, bonuses -> bonus, boxes -> box, prices -> price (ne: "ss", kratke reci)
    static String singular(String w) {
        String l = w.toLowerCase(Locale.ROOT);
        // skracenice velikim slovima ("ECTS", "KPIs" ne) ostaju
        if (w.length() <= 3 || !l.matches("[a-z]+") || w.equals(w.toUpperCase(Locale.ROOT)) || l.endsWith("ss") || l.endsWith("us") || l.endsWith("is") || !l.endsWith("s")) {
            return w;
        }
        if (l.endsWith("ies")) {
            return w.substring(0, w.length() - 3) + "y";
        }
        if (l.endsWith("uses") || l.endsWith("sses") || l.endsWith("xes") || l.endsWith("ches") || l.endsWith("shes")) {
            return w.substring(0, w.length() - 2);
        }
        return w.substring(0, w.length() - 1);
    }

    private EnglishPrompt() {
    }

    // Da li je zahtev napisan na engleskom (bar dve engleske reci i vise engleskih nego srpskih)
    public static boolean looksEnglish(String input) {
        if (input == null || input.isBlank() || input.startsWith("/")) {
            return false;
        }
        int en = 0;
        int sr = 0;
        for (String w : input.toLowerCase(Locale.ROOT).split("[^\\p{L}']+")) {
            if (w.isEmpty()) {
                continue;
            }
            if (w.matches(".*[čćšžđ].*") || w.matches(".*\\p{IsCyrillic}.*")) {
                sr += 2;
            }
            String plain = utils.grammarUtils.normalizeForMatch(w).toLowerCase(Locale.ROOT);
            if (ENGLISH_MARKERS.contains(w)) {
                en++;
            } else if (SERBIAN_MARKERS.contains(plain)) {
                sr++;
            }
        }
        return en >= 1 && en > sr && (en >= 2 || sr == 0);
    }

    // engleski naziv mesta -> srpski; menja se SAMO kad ucitani podaci imaju srpski naziv a nemaju engleski
    private static final String[][] PLACES = {{"Belgrade", "Beograd"}, {"Serbia", "Srbija"}, {"Montenegro", "Crna Gora"},
            {"Croatia", "Hrvatska"}, {"Bosnia", "Bosna"}, {"Hungary", "Mađarska"}, {"Germany", "Nemačka"},
            {"Austria", "Austrija"}, {"Vienna", "Beč"}, {"Slovenia", "Slovenija"}, {"North Macedonia", "Severna Makedonija"},
            {"Macedonia", "Makedonija"}, {"Romania", "Rumunija"}, {"Bulgaria", "Bugarska"}, {"Greece", "Grčka"},
            {"Italy", "Italija"}, {"Russia", "Rusija"}, {"Nish", "Niš"}};

    // Engleski zahtev -> srpski oblik za Zorku, uz nazive mesta onako kako stoje u ucitanim podacima ("Belgrade" -> "Beograd")
    public static String toSerbian(String input, model.DocumentData data) {
        String sr = toSerbian(input);
        if (data == null) {
            return sr;
        }
        StringBuilder all = new StringBuilder(data.getText() == null ? "" : data.getText());
        for (model.TableData t : data.getTables()) {
            for (List<String> row : t.getRows()) {
                all.append('\n').append(String.join("\n", row));
            }
        }
        String hay = "\n" + utils.grammarUtils.normalizeForMatch(all.toString()).toLowerCase(Locale.ROOT) + "\n";
        for (String[] p : PLACES) {
            Pattern en = Pattern.compile("(?i)\\b" + Pattern.quote(p[0]) + "\\b");
            if (!en.matcher(sr).find()) {
                continue;
            }
            String srName = utils.grammarUtils.normalizeForMatch(p[1]).toLowerCase(Locale.ROOT);
            String enName = p[0].toLowerCase(Locale.ROOT);
            if (hay.contains(srName) && !hay.contains(enName)) {
                sr = en.matcher(sr).replaceAll(Matcher.quoteReplacement(p[1]));
            }
        }
        return sr;
    }

    // Engleski zahtev -> srpski oblik za Zorku (reci iz podataka ostaju); tekst pod navodnicima se ne dira
    public static String toSerbian(String input) {
        // "older than 50" -> "više od 50 years" (kolona sa godinama se prepoznaje po "years")
        input = input.replaceAll("(?i)\\b(older|younger) than (\\d+)(?!\\s*(?:years|yrs|god))", "$1 than $2 years");
        List<String> tokens = new ArrayList<>();
        Matcher m = TOKEN.matcher(input.strip());
        while (m.find()) {
            tokens.add(m.group());
        }
        // "Skoda's", "employee's" -> bez prisvojnog nastavka
        for (int i = 0; i < tokens.size(); i++) {
            tokens.set(i, tokens.get(i).replaceFirst("(?i)['’]s$", ""));
        }
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < tokens.size()) {
            String tok = tokens.get(i);
            if (tok.startsWith("\"") || tok.startsWith("„")) {
                out.add("„" + tok.substring(1, tok.length() - 1) + "”");
                i++;
                continue;
            }
            boolean matched = false;
            for (String phrase : ORDERED) {
                String[] words = phrase.split(" ");
                if (i + words.length > tokens.size()) {
                    continue;
                }
                boolean ok = true;
                for (int k = 0; k < words.length; k++) {
                    if (!tokens.get(i + k).toLowerCase(Locale.ROOT).replace('’', '\'').equals(words[k])) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    String sr = PHRASES.get(phrase);
                    if (!sr.isEmpty()) {
                        out.add(sr);
                    }
                    i += words.length;
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                // "highest salaries" -> "najveća salary": iza najveci/najmanji/prosek/ukupno kolona je u jednini
                String prev = out.isEmpty() ? "" : out.get(out.size() - 1);
                out.add(AGGREGATES.contains(prev) ? singular(tok) : tok);
                i++;
            }
        }
        String s = String.join(" ", out).replaceAll(" ([?.!,:;])", "$1").replaceAll("\\s+", " ").trim();
        // prvo slovo veliko (kao kod korisnika)
        return s.isEmpty() ? input : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
