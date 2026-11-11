package agent;

//Odgovor iz teksta dokumenta (ugovor, pravilnik, zapisnik) bez jezickog modela: recenica koja najbolje odgovara pitanju.
//  - redovi prelomljeni u PDF-u se spajaju u recenice; naslovi clanova ("Član 6. Garantni rok") nisu odgovor, ali njihove
//    reci pripadaju recenicama tog clana
//  - reci se porede po korenu ("izvršioca" ~ "Izvršilac", "kaznu" ~ "kazna"), redje reci vrede vise (cesta "ugovor" malo)
//  - pitanje o iznosu ("koliki", "kolika", "cena") daje prednost recenici sa iznosom (dinari, %, 1.800.000), pitanje o
//    roku ("rok", "kada", "koliko dugo") recenici sa trajanjem (dana, meseci, godine)
//made by: @seemovitch

import utils.grammarUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TextAnswer {

    private static final Pattern HEADING = Pattern.compile("^(član|clan|члан|article)\\s+\\d+\\.?\\s*.*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PAGE_LINE = Pattern.compile("(?i).*(—|-)\\s*strana\\s+\\d+\\s*$|^\\s*strana\\s+\\d+.*$|^\\s*\\d+\\s*$");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern AMOUNT = Pattern.compile("(?i)\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?|\\d+(?:,\\d+)?\\s*%|\\b\\d[\\d.,]*\\s*(dinar|din|rsd|eur|evr)");
    private static final Pattern DURATION = Pattern.compile("(?i)\\b\\d+\\s*(\\([^)]*\\)\\s*)?(dan|meseci|mesec|godin|čas|cas|sat|nedelj|radnih)");
    private static final Set<String> STOP = Set.of("ko", "koji", "koja", "koje", "kog", "kom", "koga", "kome", "koliko", "koliki",
            "kolika", "kolike", "koliku", "sta", "gde", "kada", "kad", "kako", "zasto", "da", "li", "je", "su", "se", "u", "i",
            "na", "za", "od", "do", "sa", "iz", "po", "o", "a", "ili", "to", "taj", "ta", "ovaj", "ova", "ovo", "ovom", "ugovor",
            "ugovora", "ugovoru", "ugovorom", "dokument", "dokumentu", "dokumenta", "tekst", "tekstu", "pise", "navodi",
            "navedeno", "iznosi", "iznos", "mi", "reci", "molim", "the", "what", "who", "is", "of", "in", "how", "much", "many");
    private static final Set<String> MONEY_HINT = Set.of("koliki", "kolika", "koliko", "koliku", "iznos", "iznosi", "cena",
            "cenu", "kosta", "kostaju", "kazna", "kaznu", "avans", "naknada", "plata", "procenat", "vrednost", "placa");
    private static final Set<String> TIME_HINT = Set.of("rok", "roku", "roka", "kada", "kad", "trajanje", "traje", "dugo", "period");
    private static final Set<String> ABBREVIATIONS = Set.of("br", "d.o.o", "doo", "a.d", "tj", "npr", "st", "čl", "cl", "itd",
            "sl", "dr", "g", "god", "tel", "ul", "bb", "o.d", "j.p");

    private record Sentence(String text, Set<String> stems, Set<String> headingStems, boolean firstInArticle) {
    }

    private TextAnswer() {
    }

    // Recenica koja odgovara na pitanje, ili null kad nijedna nema dovoljno zajednickih reci sa pitanjem
    public static String best(String text, String question) {
        if (text == null || text.isBlank() || question == null) {
            return null;
        }
        List<Sentence> sentences = sentences(text);
        if (sentences.isEmpty()) {
            return null;
        }
        List<String> qWords = new ArrayList<>();
        for (String w : words(question)) {
            if (!STOP.contains(w)) {
                qWords.add(w);
            }
        }
        if (qWords.isEmpty()) {
            return null;
        }
        // retkost korena: u koliko recenica se javlja
        Map<String, Integer> df = new HashMap<>();
        for (Sentence s : sentences) {
            Set<String> all = new HashSet<>(s.stems());
            all.addAll(s.headingStems());
            all.forEach(st -> df.merge(st, 1, Integer::sum));
        }
        Set<String> qAll = new HashSet<>(words(question));
        boolean timeQ = qAll.stream().anyMatch(TIME_HINT::contains);
        boolean moneyQ = !timeQ && qAll.stream().anyMatch(MONEY_HINT::contains);
        Sentence best = null;
        double bestScore = 0;
        int n = sentences.size();
        for (Sentence s : sentences) {
            double score = 0;
            int matched = 0;
            for (String w : qWords) {
                String st = stem(w);
                double idf = Math.log(1.0 + (double) n / df.getOrDefault(st, n));
                if (s.stems().contains(st)) {
                    score += idf;
                    matched++;
                } else if (s.headingStems().contains(st)) {
                    score += idf * 0.6;
                    matched++;
                }
            }
            if (matched == 0) {
                continue;
            }
            if (moneyQ && AMOUNT.matcher(s.text()).find()) {
                score += 0.8;
            }
            if (timeQ && DURATION.matcher(s.text()).find()) {
                score += 0.8;
            }
            // pitanje je bas naslov clana ("Koliki je garantni rok?" - "Član 6. Garantni rok"): prva recenica clana je pravilo
            if (s.firstInArticle() && qWords.stream().allMatch(w -> s.headingStems().contains(stem(w)))) {
                score += 1.0;
            }
            // izmedju jednakih: kraca recenica (odgovor, ne ceo pasus)
            score -= s.text().length() / 4000.0;
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best == null ? null : best.text();
    }

    // Tekst -> recenice (spojeni prelomljeni redovi), svaka sa korenima svojih reci i reci naslova clana
    private static List<Sentence> sentences(String text) {
        List<Sentence> out = new ArrayList<>();
        Set<String> heading = Set.of();
        StringBuilder para = new StringBuilder();
        List<String[]> paragraphs = new ArrayList<>(); // [tekst, naslov]
        List<Set<String>> paraHeadings = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.strip();
            if (line.isEmpty() || PAGE_LINE.matcher(line).matches()) {
                continue;
            }
            if (HEADING.matcher(line).matches()) {
                if (para.length() > 0) {
                    paragraphs.add(new String[]{para.toString()});
                    paraHeadings.add(heading);
                    para.setLength(0);
                }
                heading = stems(line);
                continue;
            }
            if (para.length() > 0) {
                // rastavljena rec na kraju reda ("ugo-" + "vora") se spaja
                if (para.charAt(para.length() - 1) == '-' && Character.isLowerCase(line.charAt(0))) {
                    para.setLength(para.length() - 1);
                } else {
                    para.append(' ');
                }
            }
            para.append(line);
        }
        if (para.length() > 0) {
            paragraphs.add(new String[]{para.toString()});
            paraHeadings.add(heading);
        }
        for (int p = 0; p < paragraphs.size(); p++) {
            boolean first = !paraHeadings.get(p).isEmpty();
            for (String s : split(paragraphs.get(p)[0])) {
                Set<String> st = stems(s);
                if (!st.isEmpty()) {
                    out.add(new Sentence(s, st, paraHeadings.get(p), first));
                    first = false;
                }
            }
        }
        return out;
    }

    // Deli na recenice posle . ! ? kad sledi veliko slovo ili broj - ne posle skracenica ("br. 14", "d.o.o., ")
    static List<String> split(String para) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < para.length(); i++) {
            char c = para.charAt(i);
            if ((c == '.' || c == '!' || c == '?') && i + 2 < para.length() && para.charAt(i + 1) == ' ') {
                char next = para.charAt(i + 2);
                if (!Character.isUpperCase(next) && !Character.isDigit(next)) {
                    continue;
                }
                String before = para.substring(start, i);
                String lastWord = before.replaceAll("^.*[\\s(]", "").toLowerCase(Locale.ROOT);
                if (c == '.' && (ABBREVIATIONS.contains(lastWord) || lastWord.matches("\\d{1,2}") && Character.isDigit(next))) {
                    continue;
                }
                out.add(para.substring(start, i + 1).strip());
                start = i + 2;
            }
        }
        if (start < para.length()) {
            out.add(para.substring(start).strip());
        }
        out.removeIf(s -> s.length() < 3);
        return out;
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = WORD.matcher(grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT));
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    private static Set<String> stems(String s) {
        Set<String> out = new HashSet<>();
        for (String w : words(s)) {
            if (!STOP.contains(w)) {
                out.add(stem(w));
            }
        }
        return out;
    }

    // Grubi koren srpske reci: do 5 slova ("izvrsioca", "izvrsilac" -> "izvrs"), kraca rec bez poslednjeg slova
    // ("kazna"/"kaznu" -> "kazn", "cena"/"cenu" -> "cen"); brojevi i reci do 3 slova cele
    static String stem(String w) {
        if (w.length() <= 3 || w.chars().allMatch(Character::isDigit)) {
            return w;
        }
        return w.length() <= 5 ? w.substring(0, w.length() - 1) : w.substring(0, 5);
    }
}
