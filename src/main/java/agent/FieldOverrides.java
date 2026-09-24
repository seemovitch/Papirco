package agent;

//Vrednosti polja obrasca ukucane direktno u prompt ("iznos 5000, svrha clanarina, racun 160-123456789-12"), umesto (ili
//povrh) vrednosti iz baze. Radi samo za sablone koji navode nazive polja (FormTemplate.getFieldAliases).
//made by: @seemovitch

import model.FormTemplate;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class FieldOverrides {

    // Jedna ukucana vrednost: polje, vrednost (formatirana, npr. iznos 5.000,00), izvorni tekst vrednosti (kako je
    // ukucan) i deo recenice [start, end) koji je zauzela (za izbacivanje pri trazenju reda u bazi). "ambiguous" =
    // polje cija vrednost stoji iza "za"/"na ime" (npr. "za uplatioca Luku Jovanovica") - to je kljuc za pretragu baze.
    public record Pair(String label, String value, String raw, int start, int end, boolean ambiguous) {
    }

    // Tekst pre naziva polja zavrsava predlogom koji uvodi OSOBU/STAVKU iz baze: "za uplatioca ...", "na ime ..."
    private static final Pattern NA_IME_PREFIX = Pattern.compile("(?:^|[\\s,;:])(?:na|u)\\s+$");
    private static final Pattern LOOKUP_PREFIX = Pattern.compile("(?:^|[\\s,;:])(?:za|na ime|u ime|od|po|prema)\\s+$");

    private record LabelMatch(String label, int start, int end) {
    }

    // Veznici izmedju naziva polja i vrednosti: "iznos je 5000", "iznos od 5000", "iznos: 5000", "u iznosu od 5000"
    private static final Pattern CONNECTORS = Pattern.compile("^\\s*(?:[:=\\-\\u2013]+|(?:je|su|neka|bude|iznosi|glasi|na|sa|od|po|u)(?![\\p{L}\\p{N}]))\\s*");

    private static final Pattern TRAILING_CONJUNCTION = Pattern.compile("(?iu)\\s+(?:i|te|a|ali|pa)$");
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[\\s.!?\\u2026\"'\\u201c\\u201d\\u201e]+$");
    private static final Pattern LEADING_QUOTE = Pattern.compile("^[\"'\\u201c\\u201d\\u201e]+");
    private static final Pattern CURRENCY_TAIL = Pattern.compile("(?iu)\\s*(rsd|dinara|dinar|din\\.?|eur|evra|evro|eura|\\u20ac)$");
    private static final Pattern IMPLICIT_AMOUNT = Pattern.compile(
            "(?<![\\p{L}\\p{N}.,-])(\\d{1,3}(?:[. ]\\d{3})+(?:,\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)\\s*(dinara|dinar|din|rsd|eur|evra|evro|eura)(?![\\p{L}\\p{N}])");
    private static final Pattern IMPLICIT_ACCOUNT = Pattern.compile("(?<![\\p{N}-])\\d{3}-\\d{5,13}-\\d{2}(?![\\p{N}-])");

    private FieldOverrides() {
    }

    static boolean isAmountLabel(String label) {
        return label.equals("iznos") || label.startsWith("iznos") || label.equals("ukupno");
    }

    // Recenica ukucana cirilicom se za prepoznavanje polja prevodi na latinicu (duzine se menjaju, pa se ISTA latinicna
    // recenica mora koristiti i za remove()) - baza i sablon su ionako latinicni
    public static String toLatin(String input) {
        return input != null && grammarUtils.isCyrillic(input) ? grammarUtils.cyrToLat(input) : input;
    }

    public static boolean enabled(FormTemplate template) {
        return template != null && !template.getFieldAliases().isEmpty();
    }

    // Sve ukucane vrednosti polja u recenici, po redosledu pojavljivanja
    public static List<Pair> find(FormTemplate template, String input) {
        List<Pair> pairs = new ArrayList<>();
        if (!enabled(template) || input == null || input.isBlank()) {
            return pairs;
        }
        String folded = lengthFold(input);

        List<LabelMatch> matches = new ArrayList<>();
        for (String label : template.getFields()) {
            for (String alias : template.getFieldAliases().getOrDefault(label, List.of())) {
                Pattern p = aliasPattern(alias);
                if (p == null) {
                    continue;
                }
                Matcher m = p.matcher(folded);
                while (m.find()) {
                    matches.add(new LabelMatch(label, m.start(), m.end()));
                }
            }
        }
        // preklapanja ("poziv" unutar "poziv na broj"): ostaje raniji, a pri istom pocetku duzi
        matches.sort(Comparator.comparingInt(LabelMatch::start).thenComparing(m -> -(m.end() - m.start())));
        List<LabelMatch> kept = new ArrayList<>();
        int lastEnd = -1;
        for (LabelMatch m : matches) {
            if (m.start() >= lastEnd) {
                kept.add(m);
                lastEnd = m.end();
            }
        }

        boolean explicitCurrency = false;
        String currencyFound = null;
        for (int i = 0; i < kept.size(); i++) {
            LabelMatch m = kept.get(i);
            int valueStart = m.end();
            for (int k = 0; k < 3; k++) {
                Matcher cm = CONNECTORS.matcher(folded.substring(valueStart));
                if (!cm.find() || cm.end() == 0) {
                    break;
                }
                valueStart += cm.end();
            }
            int limit = i + 1 < kept.size() ? kept.get(i + 1).start() : folded.length();
            int valueEnd = limit;
            for (int p = valueStart; p < limit; p++) {
                char ch = folded.charAt(p);
                // zarez izmedju cifara je decimalni ("3.500,50"), ne razdvajac
                boolean decimalComma = ch == ',' && p > valueStart && p + 1 < limit
                        && Character.isDigit(folded.charAt(p - 1)) && Character.isDigit(folded.charAt(p + 1));
                if ((ch == ',' && !decimalComma) || ch == ';' || ch == '\n') {
                    valueEnd = p;
                    break;
                }
            }
            if (valueStart >= valueEnd) {
                continue;
            }
            String value = cleanValue(input.substring(valueStart, valueEnd));
            if (value.isEmpty()) {
                continue;
            }
            if (m.label().equals("valuta")) {
                explicitCurrency = true;
            }
            // polja sa iznosom ("iznos", "iznos, odeljak A", "ukupno") - valuta na kraju se skida, iznos se formatira
            boolean amountLabel = isAmountLabel(m.label());
            if (amountLabel) {
                Matcher cur = CURRENCY_TAIL.matcher(value);
                if (cur.find()) {
                    if (m.label().equals("iznos")) {
                        currencyFound = currencyCode(cur.group(1));
                    }
                    value = value.substring(0, cur.start()).trim();
                }
            }
            if (value.isEmpty()) {
                continue;
            }
            String raw = value;
            if (amountLabel) {
                value = AIInfoExtractor.formatAmount(value);
            }
            boolean lookup = template.getLookupLabels().contains(m.label())
                    && (LOOKUP_PREFIX.matcher(folded.substring(0, m.start())).find()
                    // "na ime Vesna Rakic": sama rec "ime" je naziv polja, a "na"/"u" stoji ispred nje
                    || (folded.substring(m.start(), m.end()).toLowerCase(java.util.Locale.ROOT).matches("ime\\s*")
                    && NA_IME_PREFIX.matcher(folded.substring(0, m.start())).find()));
            pairs.add(new Pair(m.label(), capitalize(value), raw, m.start(), valueEnd, lookup));
        }
        if (currencyFound != null && !explicitCurrency && template.getFields().contains("valuta")) {
            pairs.add(new Pair("valuta", currencyFound, currencyFound, -1, -1, false));
        }

        addImplicit(template, input, folded, pairs);
        pairs.sort(Comparator.comparingInt(Pair::start));
        return pairs;
    }

    // Iznos uz valutu bez reci "iznos" ("5000 dinara", "12.500,50 RSD") i broj racuna 3-13-2 bez reci "racun"
    private static void addImplicit(FormTemplate template, String input, String folded, List<Pair> pairs) {
        boolean hasAmount = pairs.stream().anyMatch(p -> p.label().equals("iznos"));
        boolean hasAccount = pairs.stream().anyMatch(p -> p.label().equals("račun primaoca"));

        if (template.getFields().contains("iznos") && !hasAmount) {
            Matcher m = IMPLICIT_AMOUNT.matcher(folded);
            if (m.find() && !overlaps(pairs, m.start(), m.end())) {
                String rawAmount = input.substring(m.start(1), m.end(1)).trim();
                pairs.add(new Pair("iznos", AIInfoExtractor.formatAmount(rawAmount), rawAmount, m.start(), m.end(), false));
                if (template.getFields().contains("valuta") && pairs.stream().noneMatch(p -> p.label().equals("valuta"))) {
                    String code = currencyCode(m.group(2));
                    pairs.add(new Pair("valuta", code, code, -1, -1, false));
                }
            }
        }
        if (template.getFields().contains("račun primaoca") && !hasAccount) {
            Matcher m = IMPLICIT_ACCOUNT.matcher(folded);
            if (m.find() && !overlaps(pairs, m.start(), m.end())) {
                String account = input.substring(m.start(), m.end());
                pairs.add(new Pair("račun primaoca", account, account, m.start(), m.end(), false));
            }
        }
    }

    private static boolean overlaps(List<Pair> pairs, int start, int end) {
        for (Pair p : pairs) {
            if (p.start() >= 0 && start < p.end() && end > p.start()) {
                return true;
            }
        }
        return false;
    }

    // Recenica bez delova koje su zauzele ukucane vrednosti (da njihove reci ne postanu uslovi za trazenje reda u bazi)
    public static String remove(String input, List<Pair> pairs) {
        if (pairs.isEmpty()) {
            return input;
        }
        List<Pair> spans = new ArrayList<>();
        for (Pair p : pairs) {
            if (p.start() >= 0) {
                spans.add(p);
            }
        }
        spans.sort(Comparator.comparingInt(Pair::start));
        StringBuilder sb = new StringBuilder();
        int pos = 0;
        for (Pair p : spans) {
            if (p.start() > pos) {
                sb.append(input, pos, p.start());
            }
            pos = Math.max(pos, p.end());
        }
        sb.append(input.substring(Math.min(pos, input.length())));
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    // Isto slova kao original ali bez dijakritika i malim slovima, UZ ISTU DUZINU (indeksi vaze i za original)
    static String lengthFold(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            switch (c) {
                case 'š' -> sb.append('s');
                case 'č', 'ć' -> sb.append('c');
                case 'ž' -> sb.append('z');
                case 'đ' -> sb.append('d');
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    // "svrha uplate" -> reci sa tolerancijom nastavka: svrh[a-z]{0,3} uplat[a-z]{0,3} (svrha/svrhu, uplate/uplatu)
    private static Pattern aliasPattern(String alias) {
        String[] words = grammarUtils.normalizeForMatch(alias).toLowerCase(Locale.ROOT).trim().split("\\s+");
        if (words.length == 0 || words[0].isEmpty() || String.join("", words).length() < 3) {
            return null;
        }
        StringBuilder sb = new StringBuilder("(?<![\\p{L}\\p{N}])");
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (i > 0) {
                sb.append("\\s+");
            }
            // Samo PRVA rec naziva menja nastavak ("svrha" -> "svrhom", "racun" -> "racunom"); ostale ostaju u istom
            // obliku ("svrhom uplate", "racunom primaoca") - inace bi "svrhom Uplata skolarine" (vrednost koja pocinje
            // recju "Uplata") bila pogresno prepoznata kao naziv polja "svrha uplate"
            boolean flexible = i == 0 && w.length() > 3;
            boolean vowelEnd = flexible && "aeiou".indexOf(w.charAt(w.length() - 1)) >= 0;
            String stem = vowelEnd ? w.substring(0, w.length() - 1) : w;
            sb.append(Pattern.quote(stem));
            sb.append(flexible ? "\\p{L}{0,3}" : "");
        }
        sb.append("(?![\\p{L}\\p{N}])");
        return Pattern.compile(sb.toString());
    }

    private static String cleanValue(String raw) {
        String v = raw.trim();
        v = LEADING_QUOTE.matcher(v).replaceFirst("");
        v = TRAILING_PUNCT.matcher(v).replaceFirst("");
        Matcher conj = TRAILING_CONJUNCTION.matcher(v);
        while (conj.find()) {
            v = v.substring(0, conj.start()).trim();
            conj = TRAILING_CONJUNCTION.matcher(v);
        }
        return v.trim();
    }

    private static String capitalize(String v) {
        if (v.isEmpty() || !Character.isLowerCase(v.charAt(0))) {
            return v;
        }
        return Character.toUpperCase(v.charAt(0)) + v.substring(1);
    }

    private static String currencyCode(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        return w.startsWith("eur") || w.startsWith("evr") || w.equals("€") ? "EUR" : "RSD";
    }
}
