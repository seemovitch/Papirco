package utils;

//Jezik aplikacije (Podesavanja -> Jezik): srpski (podrazumevano) ili engleski.
//Program je napisan na srpskom; za engleski se tekst prevodi pri prikazu, iz resources/i18n/en.tsv:
//  - ceo tekst poznat u recniku -> njegov prevod
//  - inace se u tekstu menjaju poznati delovi (najduzi prvo, samo cele reci), a ostalo (imena, brojevi, nazivi
//    kolona, putanje) ostaje - poruke sastavljene od vise delova ("Dokument učitan: " + ime fajla) se tako prevode same
//  - redovi "re:" su regularni izrazi za poruke ciji red reci mora da se promeni
//Na engleskom se brojevi u porukama pisu englezki: 1.312.000,50 -> 1,312,000.50.
//made by: @seemovitch

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class I18n {

    public enum Lang {
        SR("sr", "Srpski"), EN("en", "English");

        public final String code;
        public final String label;

        Lang(String code, String label) {
            this.code = code;
            this.label = label;
        }

        public static Lang of(String codeOrLabel) {
            for (Lang l : values()) {
                if (l.code.equalsIgnoreCase(codeOrLabel) || l.label.equalsIgnoreCase(codeOrLabel)) {
                    return l;
                }
            }
            return SR;
        }
    }

    private record Rule(Pattern pattern, String replacement) {
    }

    private static volatile Lang lang = Lang.SR;
    private static final Map<String, String> EXACT = new HashMap<>();
    // delovi po prvom znaku, najduzi prvo
    private static final Map<Character, List<String[]>> FRAGMENTS = new HashMap<>();
    private static final List<Rule> RULES = new ArrayList<>();
    // "post:" redovi - ciscenje engleskog teksta posle zamene delova ("average Average grade" -> "average grade")
    private static final List<Rule> POST = new ArrayList<>();
    private static final List<Consumer<Lang>> LISTENERS = new CopyOnWriteArrayList<>();

    private static final Pattern SR_THOUSANDS = Pattern.compile("(?<![\\d.,/\\-])(\\d{1,3}(?:\\.\\d{3})+)(,\\d+)?(?![\\d.,]*\\d)");
    private static final Pattern SR_DECIMAL = Pattern.compile("(?<![\\d.,/\\-])(\\d+),(\\d{1,2})(?![\\d,.]*\\d)");

    static {
        load("/i18n/en.tsv");
    }

    private I18n() {
    }

    public static Lang language() {
        return lang;
    }

    public static boolean english() {
        return lang == Lang.EN;
    }

    // Za uputstva jezickom modelu: "na srpskom" / "na engleskom (in English)" - odgovor modela je na jeziku aplikacije
    public static String answerLanguage() {
        return english() ? "engleskom (in English)" : "srpskom";
    }

    public static void setLanguage(Lang l) {
        Lang next = l == null ? Lang.SR : l;
        if (next != lang) {
            lang = next;
            LISTENERS.forEach(c -> c.accept(next));
        }
    }

    public static void onChange(Consumer<Lang> listener) {
        LISTENERS.add(listener);
    }

    // Tekst za prikaz na izabranom jeziku (srpski - nepromenjen)
    public static String t(String sr) {
        if (lang == Lang.SR || sr == null || sr.isEmpty()) {
            return sr;
        }
        return toEnglish(sr);
    }

    // Poruka u cetu: prevod + engleski zapis brojeva
    public static String message(String sr) {
        if (lang == Lang.SR || sr == null) {
            return sr;
        }
        return numbers(toEnglish(sr));
    }

    public static String toEnglish(String sr) {
        String exact = EXACT.get(sr);
        if (exact != null) {
            return exact;
        }
        // poruka od vise redova: svaki red posebno (red moze biti ceo poznat tekst)
        if (sr.indexOf('\n') >= 0) {
            String[] lines = sr.split("\n", -1);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.length; i++) {
                sb.append(i > 0 ? "\n" : "").append(line(lines[i]));
            }
            return sb.toString();
        }
        return line(sr);
    }

    private static String line(String s) {
        String exact = EXACT.get(s);
        if (exact != null) {
            return exact;
        }
        String trimmed = s.strip();
        if (!trimmed.equals(s) && EXACT.containsKey(trimmed)) {
            int start = s.indexOf(trimmed);
            return s.substring(0, start) + EXACT.get(trimmed) + s.substring(start + trimmed.length());
        }
        // putanje fajlova, mejlovi i adrese se ne prevode ("...\Potvrda o zaposlenju - popunjeno" ostaje kako je)
        List<String> kept = new ArrayList<>();
        Matcher keep = KEEP.matcher(s);
        StringBuilder masked = new StringBuilder();
        while (keep.find()) {
            kept.add(keep.group());
            keep.appendReplacement(masked, Matcher.quoteReplacement("\u0001" + (kept.size() - 1) + "\u0002"));
        }
        keep.appendTail(masked);
        s = masked.toString();
        for (Rule r : RULES) {
            Matcher m = r.pattern.matcher(s);
            if (m.find()) {
                s = m.replaceAll(r.replacement);
            }
        }
        s = fragments(s);
        for (Rule r : POST) {
            s = r.pattern.matcher(s).replaceAll(r.replacement);
        }
        for (int i = 0; i < kept.size(); i++) {
            s = s.replace("\u0001" + i + "\u0002", kept.get(i));
        }
        return s;
    }

    // putanja (C:\... do kraja reda ili do " ("), mejl, web adresa
    private static final Pattern KEEP = Pattern.compile(
            "[A-Za-z]:\\\\[^\\n]*?(?=\\s\\(|$)|\\\\\\\\[^\\n]*?(?=\\s\\(|$)|[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+|https?://\\S+"
            // naziv fajla bez razmaka ("zaposleni_demo.xlsx") - ime fajla se ne prevodi
            + "|[\\p{L}\\p{N}_.+-]+\\.(?i:xlsx|xls|docx|doc|pdf|csv|txt|papirco-template)\\b");

    // Zamena poznatih delova, najduzi prvo; deo koji pocinje/zavrsava slovom mora biti cela rec
    static String fragments(String s) {
        StringBuilder out = new StringBuilder(s.length() + 16);
        int i = 0;
        while (i < s.length()) {
            List<String[]> candidates = FRAGMENTS.get(s.charAt(i));
            String[] hit = null;
            if (candidates != null && (i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)) || !Character.isLetterOrDigit(s.charAt(i)))) {
                for (String[] c : candidates) {
                    String key = c[0];
                    if (s.startsWith(key, i)) {
                        int end = i + key.length();
                        boolean endOk = end >= s.length() || !Character.isLetterOrDigit(s.charAt(end))
                                || !Character.isLetterOrDigit(key.charAt(key.length() - 1));
                        if (endOk) {
                            hit = c;
                            break;
                        }
                    }
                }
            }
            if (hit != null) {
                out.append(hit[1]);
                i += hit[0].length();
            } else {
                out.append(s.charAt(i));
                i++;
            }
        }
        return out.toString();
    }

    // 1.312.000,50 -> 1,312,000.50; 9,86 -> 9.86 (datumi 26.03.2012 i sifre F-2024-003 se ne diraju)
    public static String numbers(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = SR_THOUSANDS.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String n = m.group(1).replace('.', ',') + (m.group(2) == null ? "" : "." + m.group(2).substring(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(n));
        }
        m.appendTail(sb);
        Matcher d = SR_DECIMAL.matcher(sb.toString());
        StringBuilder sb2 = new StringBuilder();
        while (d.find()) {
            d.appendReplacement(sb2, d.group(1) + "." + d.group(2));
        }
        d.appendTail(sb2);
        return sb2.toString();
    }

    private static void load(String resource) {
        try (InputStream in = I18n.class.getResourceAsStream(resource)) {
            if (in == null) {
                return;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String row;
            while ((row = r.readLine()) != null) {
                if (row.isBlank() || row.startsWith("#")) {
                    continue;
                }
                int tab = row.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                String sr = unescape(row.substring(0, tab));
                String en = unescape(row.substring(tab + 1));
                if (sr.startsWith("re:")) {
                    RULES.add(new Rule(Pattern.compile(sr.substring(3)), en));
                    continue;
                }
                if (sr.startsWith("post:")) {
                    POST.add(new Rule(Pattern.compile(sr.substring(5)), en));
                    continue;
                }
                // "~rec" = jedna rec koja se menja i usred teksta ("~zaposlenih" u "Pronađeno: 10 zaposlenih")
                boolean anywhere = sr.startsWith("~");
                if (anywhere) {
                    sr = sr.substring(1);
                }
                EXACT.putIfAbsent(sr, en);
                // jedna rec ("Da", "Potvrda", "Podaci") samo kao ceo tekst - inace bi "Da li ..." postalo "Yes li ...",
                // a "Potvrda o zaposlenju" (naziv fajla) "Confirmation o zaposlenju"
                boolean singleWord = sr.matches("\\p{L}+");
                if (!sr.isBlank() && sr.strip().length() >= 2 && (!singleWord || anywhere)) {
                    FRAGMENTS.computeIfAbsent(sr.charAt(0), k -> new ArrayList<>()).add(new String[]{sr, en});
                }
            }
        } catch (Exception e) {
            // bez recnika: tekst ostaje srpski
        }
        FRAGMENTS.values().forEach(l -> l.sort(Comparator.comparingInt((String[] a) -> a[0].length()).reversed()));
    }

    // u fajlu: \n = novi red, \t = tab, \s = razmak (za razmak na pocetku/kraju dela)
    private static String unescape(String s) {
        return s.replace("\\n", "\n").replace("\\t", "\t").replace("\\s", " ");
    }
}
