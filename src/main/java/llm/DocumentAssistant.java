package llm;

//Zorka 3.0: sazetak dokumenta i odgovor na pitanje o tekstu Word/PDF dokumenta - sa proverom protiv dokumenta, da
//model ne bi izmislio nesto cega u tekstu nema:
//  - pitanje: model vraca odgovor I tacnu recenicu iz dokumenta na kojoj se zasniva (citat). Papirco proverava da citat
//    zaista postoji u dokumentu i da su svi brojevi iz odgovora u citatu; inace drugi pokusaj sa razlogom, pa null
//    ("Nisam siguran da mogu to da uradim.")
//  - sazetak: svaki broj iz sazetka mora da postoji u dokumentu; inace drugi pokusaj, a recenice sa brojem kog i dalje
//    nema u dokumentu se izbacuju
//Dugacak dokument: za pitanje se salju samo najslicniji pasusi; sazetak se pravi po delovima pa se delovi sazmu.
//made by: @seemovitch

import utils.grammarUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DocumentAssistant {

    public record TextAnswer(String answer, String quote) {
    }

    // najmanje teksta da bi dokument imao smisla sazimati / pitati
    public static final int MIN_TEXT = 200;

    private static final Pattern SUMMARY_REQUEST = Pattern.compile(
            "(sazm|sazet|rezime|rezimir|ukratko|o cemu se radi|o cemu je|o cemu govori|sta pise u|sta stoji u|glavne tacke|"
                    + "najvaznije iz|kratak pregled|prepricaj|sustina)");

    private final LlmServer server;
    private final LlmClient client;

    public DocumentAssistant(LlmServer server, LlmClient client) {
        this.server = server;
        this.client = client;
    }

    // "Šta piše u ovom ugovoru?", "sažmi dokument", "o čemu se radi" - zahtev za sazetak
    public static boolean isSummaryRequest(String request) {
        return request != null && SUMMARY_REQUEST.matcher(norm(request)).find();
    }

    // ---- pitanje o tekstu ----

    static Map<String, Object> answerSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("odgovor", Map.of("type", "string", "maxLength", 400));
        props.put("citat", Map.of("type", "string", "maxLength", 600));
        return object(props);
    }

    public TextAnswer ask(String text, String question, int contextTokens) throws IOException {
        String url = baseUrl();
        String context = relevantPassages(text, question, budgetChars(contextTokens));
        String system = "Ti si deo programa Papirco. Odgovaraš na pitanje o dokumentu SAMO na osnovu teksta dokumenta ispod.\n"
                + "- pitanje može koristiti druge reči nego dokument (kirija = zakupnina, plata = zarada, pauza = odmor u toku rada, "
                + "firma = društvo) - traži po značenju\n"
                + "- odgovor: kratak odgovor na " + utils.I18n.answerLanguage() + ", jedna rečenica, sa uslovima i izuzecima ako ih tekst navodi "
                + "(npr. \"Ne, osim uz pismenu saglasnost\"); kad rečenica govori o više stvari, uzmi broj koji se odnosi baš na "
                + "ono što je pitano\n"
                + "- citat: rečenica iz dokumenta na kojoj se odgovor zasniva, prepisana DOSLOVNO (isto kao u tekstu)\n"
                + "- citat mora odgovarati TAČNO na postavljeno pitanje; ako dokument govori o nečem sličnom ali ne o tome "
                + "(npr. pitanje o bolovanju, a tekst o plaćenom odsustvu), odgovor \"\" i citat \"\"\n"
                + "- ako odgovora nema u dokumentu: odgovor \"\" i citat \"\" - ne izmišljaj i ne pogađaj\n\n"
                + "DOKUMENT:\n" + context;
        String problem = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            String user = question.trim() + (problem == null ? "" : "\n\nPrethodni odgovor nije dobar: " + problem + ".") + " /no_think";
            Map<String, Object> json = Json.firstObject(client.chat(url, system, user, answerSchema(), 500));
            if (json == null) {
                problem = "nije ispravan JSON";
                continue;
            }
            String answer = clean(json.get("odgovor"));
            String quote = clean(json.get("citat"));
            if (answer.isEmpty()) {
                return null; // model kaze da odgovora nema u dokumentu
            }
            problem = quoteProblem(text, answer, quote);
            if (problem == null) {
                return new TextAnswer(answer, quote);
            }
        }
        return null;
    }

    // null = citat postoji u dokumentu i svi brojevi iz odgovora su u njemu
    static String quoteProblem(String text, String answer, String quote) {
        if (quote.isEmpty()) {
            return "nedostaje citat iz dokumenta";
        }
        if (!containsQuote(text, quote)) {
            return "citat „" + shorten(quote) + "” ne postoji doslovno u dokumentu";
        }
        Set<String> quoteNumbers = numbers(quote);
        for (String n : numbers(answer)) {
            if (!quoteNumbers.contains(n)) {
                return "broj " + n + " iz odgovora nije u citatu";
            }
        }
        return null;
    }

    // Citat se trazi bez obzira na kvacice, velika slova, interpunkciju i razmake; dovoljno je da se poklopi 90% reci
    // citata u istom redosledu (model ponekad izostavi zarez ili rec "i")
    static boolean containsQuote(String text, String quote) {
        String t = " " + words(text) + " ";
        String q = words(quote);
        if (q.isEmpty()) {
            return false;
        }
        if (t.contains(" " + q + " ")) {
            return true;
        }
        String[] qw = q.split(" ");
        if (qw.length < 4) {
            return false;
        }
        // najduzi deo citata (uzastopne reci) koji postoji u tekstu
        int best = 0;
        for (int i = 0; i < qw.length && qw.length - i > best; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = i; j < qw.length; j++) {
                sb.append(j == i ? "" : " ").append(qw[j]);
                if (t.contains(" " + sb + " ")) {
                    best = Math.max(best, j - i + 1);
                } else {
                    break;
                }
            }
        }
        return best >= Math.ceil(qw.length * 0.9);
    }

    // ---- sazetak ----

    static Map<String, Object> summarySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("sazetak", Map.of("type", "string", "maxLength", 1500));
        return object(props);
    }

    public String summarize(String text, int contextTokens) throws IOException {
        String url = baseUrl();
        int budget = budgetChars(contextTokens);
        List<String> parts = chunks(text, budget);
        if (parts.size() == 1) {
            return summarizeChecked(url, text, text, "Sažmi dokument");
        }
        // dugacak dokument: sazetak svakog dela, pa sazetak sazetaka (provera brojeva uvek protiv celog dokumenta)
        List<String> partial = new ArrayList<>();
        for (String part : parts) {
            String s = summarizeChecked(url, part, text, "Sažmi ovaj deo dokumenta");
            if (s != null && !s.isBlank()) {
                partial.add(s);
            }
        }
        return partial.isEmpty() ? null : summarizeChecked(url, String.join("\n", partial), text, "Spoji ove delove u jedan sažetak dokumenta");
    }

    private String summarizeChecked(String url, String part, String whole, String task) throws IOException {
        String system = "Ti si deo programa Papirco. " + task + " na " + utils.I18n.answerLanguage() + " jeziku, u 3 do 5 rečenica: o čemu se radi, ko su "
                + "strane ili učesnici, važni iznosi, datumi i rokovi. Koristi SAMO podatke iz teksta - ništa ne dodaj i ne "
                + "pogađaj; brojeve, iznose i datume prepiši tačno kako stoje u tekstu.\n\nTEKST:\n" + part;
        String problem = null;
        String summary = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            String user = "Napiši sažetak." + (problem == null ? "" : " Prethodni sažetak nije dobar: " + problem + ".") + " /no_think";
            Map<String, Object> json = Json.firstObject(client.chat(url, system, user, summarySchema(), 900));
            summary = json == null ? null : clean(json.get("sazetak"));
            if (summary == null || summary.isEmpty()) {
                problem = "sažetak je prazan";
                continue;
            }
            Set<String> missing = missingNumbers(whole, summary);
            if (missing.isEmpty()) {
                return summary;
            }
            problem = "brojevi " + String.join(", ", missing) + " ne postoje u tekstu";
        }
        return summary == null || summary.isEmpty() ? null : dropUnsupportedSentences(whole, summary);
    }

    static Set<String> missingNumbers(String text, String summary) {
        Set<String> inText = numbers(text);
        Set<String> missing = new LinkedHashSet<>();
        for (String n : numbers(summary)) {
            if (!inText.contains(n)) {
                missing.add(n);
            }
        }
        return missing;
    }

    // recenice sa brojem kog nema u dokumentu se izbacuju (ostatak sazetka ostaje)
    static String dropUnsupportedSentences(String text, String summary) {
        List<String> kept = new ArrayList<>();
        for (String sentence : summary.split("(?<=[.!?])\\s+")) {
            if (missingNumbers(text, sentence).isEmpty()) {
                kept.add(sentence.trim());
            }
        }
        String s = String.join(" ", kept).trim();
        return s.isEmpty() ? null : s;
    }

    // ---- pomocno ----

    private String baseUrl() throws IOException {
        String url = server.baseUrl();
        if (url == null) {
            throw new IOException("jezički model nije pokrenut");
        }
        return url;
    }

    // koliko znakova dokumenta staje u kontekst modela (srpski ~2,5 znaka po tokenu; ostatak je uputstvo i odgovor)
    static int budgetChars(int contextTokens) {
        return Math.max(2000, (int) ((contextTokens - 1600) * 2.5));
    }

    // Pasusi najslicniji pitanju (po korenima reci), u redosledu iz dokumenta, dok staju u budzet
    static String relevantPassages(String text, String question, int budget) {
        if (text.length() <= budget) {
            return text;
        }
        List<String> passages = chunks(text, Math.min(700, Math.max(200, budget / 3)));
        Set<String> q = stems(question);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < passages.size(); i++) {
            order.add(i);
        }
        List<Integer> scores = new ArrayList<>();
        for (String p : passages) {
            Set<String> s = stems(p);
            s.retainAll(q);
            scores.add(s.size());
        }
        order.sort(Comparator.comparing((Integer i) -> -scores.get(i)).thenComparing(i -> i));
        Set<Integer> chosen = new java.util.TreeSet<>();
        int used = 0;
        for (int i : order) {
            if (used + passages.get(i).length() > budget) {
                continue;
            }
            chosen.add(i);
            used += passages.get(i).length();
        }
        StringBuilder sb = new StringBuilder();
        for (int i : chosen) {
            sb.append(passages.get(i)).append("\n");
        }
        return sb.toString().trim();
    }

    // Deli tekst na delove do max znakova, po pasusima (predugacak pasus po recenicama)
    static List<String> chunks(String text, int max) {
        List<String> pieces = new ArrayList<>();
        for (String para : text.split("\\n\\s*")) {
            if (para.isBlank()) {
                continue;
            }
            if (para.length() <= max) {
                pieces.add(para.trim());
            } else {
                StringBuilder cur = new StringBuilder();
                for (String sentence : para.split("(?<=[.!?;])\\s+")) {
                    if (cur.length() + sentence.length() > max && cur.length() > 0) {
                        pieces.add(cur.toString().trim());
                        cur.setLength(0);
                    }
                    cur.append(sentence).append(' ');
                }
                if (cur.length() > 0) {
                    pieces.add(cur.toString().trim());
                }
            }
        }
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String p : pieces) {
            if (cur.length() + p.length() + 1 > max && cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            cur.append(cur.length() == 0 ? "" : "\n").append(p);
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out.isEmpty() ? List.of(text) : out;
    }

    private static final Pattern NUMBER = Pattern.compile("\\d[\\d.,]*\\d|\\d");

    // brojevi bez tacaka i zareza za hiljade ("1.200.000" = "1200000"; "15.06.2025." -> "15", "06", "2025")
    static Set<String> numbers(String s) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = NUMBER.matcher(s);
        while (m.find()) {
            String n = m.group();
            if (n.matches("\\d{1,3}([.,]\\d{3})+")) {
                out.add(n.replaceAll("[.,]", ""));
            } else if (n.matches("\\d+[.,]\\d{1,2}")) {
                out.add(n.replace('.', ','));
            } else {
                for (String part : n.split("[.,]")) {
                    if (!part.isEmpty()) {
                        out.add(part.replaceFirst("^0+(?=\\d)", ""));
                    }
                }
            }
        }
        Set<String> trimmed = new LinkedHashSet<>();
        for (String n : out) {
            trimmed.add(n.replaceFirst("^0+(?=\\d)", ""));
        }
        return trimmed;
    }

    private static Set<String> stems(String s) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : norm(s).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() >= 4) {
                out.add(w.length() > 5 ? w.substring(0, 5) : w);
            } else if (w.matches("\\d+")) {
                out.add(w);
            }
        }
        return out;
    }

    private static String words(String s) {
        return norm(s).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static String norm(String s) {
        return s == null ? "" : grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT);
    }

    private static String clean(Object o) {
        return o == null ? "" : o.toString().replaceAll("\\s+", " ").trim();
    }

    private static String shorten(String s) {
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }

    private static Map<String, Object> object(Map<String, Object> props) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("type", "object");
        o.put("properties", props);
        o.put("required", new ArrayList<>(props.keySet()));
        o.put("additionalProperties", false);
        return o;
    }
}
