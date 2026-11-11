package ui;

//Konacna poruka u cetu: od sirovog rezultata modela (delovi odvojeni sa ";" - recenica odgovora, oznake grupa, redovi
//"Kolona: vrednost, Kolona: vrednost") pravi SAMO odgovor, bez spiska redova i entiteta:
//  pretraga redova            -> "Pronađeno: 1.312 osoba"  (jedan red -> njegove vrednosti)
//  prosek/zbir/najveci/broj   -> recenica odgovora, brojevi sa tackom za hiljade ("Prosek (Bonus): 23.500")
//  grupe ("po gradovima")     -> "Prosek Plata po Grad:" + "1. Beograd - 134.857,14" ...
//  vrednosti jedne kolone     -> "Grad: Novi Sad (10), Kragujevac (8), ..."
//Ceo spisak i dalje ide u Excel/Word ("... u excel"), a tumacenje upita u dnevnik ucenja.
//made by: @seemovitch

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AnswerText {

    static final String NOTHING = "Ništa nije pronađeno.";
    static final int MAX_GROUPS = 10;

    // "Kolona: vrednost, Kolona: vrednost" (bar dva para)
    private static final Pattern RECORD = Pattern.compile("^[^:,]{1,60}: [^,]*(, [^:,]{1,60}: .*)+$");
    private static final Pattern SINGLE_PAIR = Pattern.compile("^([^:,;]{1,60}): ([^:]*)$");
    private static final Pattern COUNT = Pattern.compile("^Broj (.+?): (\\d+)(?: \\(od \\d+\\))?$");
    private static final Pattern PERSON = Pattern.compile("(?i)(^|, )(ime|prezime|ime i prezime|zaposleni|osoba|kandidat|student|uplatilac): ");

    private AnswerText() {
    }

    // Vise unosa (cela recenica ili pojedinacni entiteti) -> jedna poruka
    static String summarize(Map<String, String> results) {
        Map<String, String> found = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : results.entrySet()) {
            if (e.getValue() != null && !e.getValue().isBlank()) {
                found.put(e.getKey(), e.getValue());
            }
        }
        if (found.isEmpty()) {
            return NOTHING;
        }
        if (found.size() == 1) {
            return summarize(found.values().iterator().next());
        }
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, String> e : found.entrySet()) {
            lines.add(e.getKey() + ": " + summarize(e.getValue()));
        }
        return String.join("\n", lines);
    }

    // Broj pronadjenih redova (za "Pronađeno: N ...; Popunjeno, sačuvano u: ...")
    static int rowCount(Map<String, String> results) {
        int n = 0;
        for (String v : results.values()) {
            if (v != null && !v.isBlank()) {
                n += Math.max(1, parts(v).records.size());
            }
        }
        return n;
    }

    static String summarize(String value) {
        if (value == null || value.isBlank()) {
            return NOTHING;
        }
        Parts p = parts(value);
        if (p.heads.isEmpty()) {
            return found(p.records);
        }
        String head = p.heads.get(0);
        // vrednosti jedne kolone ("Grad: Novi Sad, Kragujevac, Novi Sad, ...") -> koliko puta se koja javlja
        Matcher dump = SINGLE_PAIR.matcher(head);
        if (p.heads.size() == 1 && p.records.isEmpty() && dump.matches() && dump.group(2).split(", ").length >= 4) {
            return valueCounts(dump.group(1), dump.group(2));
        }
        if (head.startsWith("Rang lista") && !p.records.isEmpty()) {
            return ranking(cleanHead(head), p.records);
        }
        if (head.contains(" po: ") && !p.records.isEmpty()) {
            return grouped(head, p.records);
        }
        // napomena o izostavljenim redovima ide posle odgovora
        List<String> sentences = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (String h : p.heads) {
            (h.startsWith("Izostavljeno") ? notes : sentences).add(cleanHead(h));
        }
        sentences.addAll(notes);
        return String.join("\n", sentences);
    }

    // "mesto: 1, lista: lista_1 (Aleksandar Vučić), glasova: 1726654, ..." -> "1. lista_1 (Aleksandar Vučić), 1.726.654, ..."
    private static String ranking(String title, List<String> records) {
        records = records.stream().filter(r -> RECORD.matcher(r).matches()).toList();
        List<String> lines = new ArrayList<>();
        lines.add(title + ":");
        for (int i = 0; i < Math.min(MAX_GROUPS, records.size()); i++) {
            String[] pairs = records.get(i).split(", (?=[^:,]{1,60}: )");
            List<String> vals = new ArrayList<>();
            for (int k = 1; k < pairs.length; k++) {
                vals.add(values(pairs[k]));
            }
            lines.add(values(pairs[0]) + ". " + pretty(String.join(", ", vals)));
        }
        return String.join("\n", lines);
    }

    // ---- delovi ----

    private record Parts(List<String> heads, List<String> records) {
    }

    private static Parts parts(String value) {
        List<String> pieces = new ArrayList<>();
        for (String s : value.split(";\\s*")) {
            if (!s.isBlank()) {
                pieces.add(s.trim());
            }
        }
        // "Broj fakture: F-2024-004; Broj fakture: F-2024-005" - isti kljuc vise puta = redovi sa jednom kolonom
        Map<String, Integer> singleKeys = new LinkedHashMap<>();
        for (String s : pieces) {
            Matcher m = SINGLE_PAIR.matcher(s);
            if (m.matches()) {
                singleKeys.merge(m.group(1), 1, Integer::sum);
            }
        }
        List<String> heads = new ArrayList<>();
        List<String> records = new ArrayList<>();
        for (String s : pieces) {
            if (s.endsWith(":") || s.startsWith("…")) {
                continue; // oznaka sekcije ("zaposleni:", "Grad:") i "… i još N (ceo spisak ...)"
            }
            Matcher m = SINGLE_PAIR.matcher(s);
            if (RECORD.matcher(s).matches() || m.matches() && singleKeys.get(m.group(1)) >= 2) {
                records.add(s);
            } else {
                heads.add(s);
            }
        }
        return new Parts(heads, records);
    }

    private static String found(List<String> records) {
        if (records.isEmpty()) {
            return NOTHING;
        }
        if (records.size() == 1) {
            return "Pronađeno: " + values(records.get(0));
        }
        boolean persons = PERSON.matcher(records.get(0)).find();
        return "Pronađeno: " + fmtInt(records.size()) + " " + (persons ? persons(records.size()) : rows(records.size()));
    }

    // "Ime: Marko, Grad: Beograd" -> "Marko, Beograd"
    private static String values(String record) {
        List<String> out = new ArrayList<>();
        for (String pair : record.split(", (?=[^:,]{1,60}: )")) {
            int i = pair.indexOf(": ");
            out.add(i >= 0 ? pair.substring(i + 2).trim() : pair.trim());
        }
        return String.join(", ", out);
    }

    private static String grouped(String head, List<String> records) {
        String title = cleanHead(head).replace(" po: ", " po ").replaceAll("^(\\p{L}+): ", "$1 ");
        title = Character.toUpperCase(title.charAt(0)) + title.substring(1);
        List<String[]> groups = new ArrayList<>();
        for (String r : records) {
            String[] pairs = r.split(", (?=[^:,]{1,60}: )");
            String name = values(pairs[0]);
            String last = pairs[pairs.length - 1];
            String v = last.substring(last.lastIndexOf(": ") + 2).trim();
            groups.add(new String[]{name, pretty(v)});
        }
        if (groups.size() == 1) {
            // jedna grupa (uslov je vec izabrao samo nju): "Prosek Plata (Grad = Beograd): 134.857,14"
            return title.replaceFirst(" po [^(]+", " ").replaceAll("\\s+", " ").replace(" (", " (").trim() + ": " + groups.get(0)[1];
        }
        List<String> lines = new ArrayList<>();
        lines.add(title + ":");
        for (int i = 0; i < Math.min(MAX_GROUPS, groups.size()); i++) {
            lines.add((i + 1) + ". " + groups.get(i)[0] + " - " + groups.get(i)[1]);
        }
        if (groups.size() > MAX_GROUPS) {
            lines.add("… i još " + (groups.size() - MAX_GROUPS));
        }
        return String.join("\n", lines);
    }

    private static String valueCounts(String column, String list) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String v : list.split(", ")) {
            counts.merge(v.trim(), 1, Integer::sum);
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < Math.min(MAX_GROUPS, sorted.size()); i++) {
            parts.add(sorted.get(i).getKey() + " (" + sorted.get(i).getValue() + ")");
        }
        return column + ": " + String.join(", ", parts) + (sorted.size() > MAX_GROUPS ? ", …" : "");
    }

    private static String cleanHead(String head) {
        String h = head.replace(", vidi spisak", "").replace(" vidi spisak", "").replace("(ista vrednost još kod", "(isto još kod")
                .trim();
        Matcher c = COUNT.matcher(h);
        if (c.matches()) {
            // "Broj zaposlenih (Grad = Niš): 5 (od 30)" -> "Pronađeno: 5 zaposlenih (Grad = Niš)"
            h = "Pronađeno: " + c.group(2) + " " + c.group(1);
        }
        Matcher e = EXTREME.matcher(h);
        if (e.matches()) {
            // "Najveća vrednost (Plata) - zaposleni (Grad = Beograd): Kristina Gajić - 179000 (isto još kod 1)"
            //   -> "Najveća vrednost (Plata) (Grad = Beograd): Kristina Gajić - 179.000 (isto još kod 1)"
            String measure = e.group(2).replaceFirst("^prosek: ", "prosečna ");
            h = e.group(1) + " vrednost (" + measure + ")" + (e.group(3) == null ? "" : " (" + e.group(3) + ")") + ": " + e.group(4);
        }
        // "prosek: Plata: 117966,67" / "Prosek (Bonus): 23500" -> "Prosek Plata: 117.966,67" / "Prosek Bonus: 23.500"
        h = h.replaceFirst("^prosek: ([^:]+): ", "Prosek $1: ").replaceFirst("^Prosek \\(([^)]+(?:\\([^)]*\\))?)\\): ", "Prosek $1: ");
        // "Sortirano po: Plata (od najveće) - zaposleni, ukupno 30" -> "Sortirano po Plata (od najveće), ukupno 30"
        h = h.replaceFirst("^Sortirano po: ", "Sortirano po ").replaceFirst(" - [^,:]+, ukupno ", ", ukupno ");
        if (!h.isEmpty()) {
            h = Character.toUpperCase(h.charAt(0)) + h.substring(1);
        }
        // recenica iz teksta dokumenta ostaje kako pise - PIB, postanski broj i broj racuna nisu iznosi za "1.000"
        if (h.matches("(?s).*[.!?)]$") && h.split("\\s+").length >= 6 && !h.startsWith("Pronađeno")
                && !h.matches("^(Najveća|Najmanja|Prosek|Ukupno|Sortirano|Broj|Zbir)\\b.*")) {
            return h;
        }
        return pretty(h);
    }

    private static final Pattern EXTREME = Pattern.compile(
            "^(Najveća|Najmanja) vrednost \\((.+?)\\) - [^:(]+?(?: \\((.+?)\\))?: (.+)$");

    // Brojevi u recenici odgovora: 134857,14 -> 134.857,14; 23500 -> 23.500 (godine i kratki brojevi ostaju)
    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.,/\\-\\p{L}])(\\d{4,12})([.,]\\d{1,2})?(?![\\d/\\-\\p{L}]|[.,]\\d)");

    static String pretty(String s) {
        Matcher m = NUMBER.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String whole = m.group(1);
            String frac = m.group(2);
            boolean group = whole.length() >= 5 || frac != null;
            String out = group ? fmtInt(Long.parseLong(whole)) + (frac == null ? "" : "," + frac.substring(1)) : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(out));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String fmtInt(long n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', '.');
    }

    // 1 osoba, 2-4 osobe, 5+ osoba (11-14 osoba)
    static String persons(int n) {
        int last = n % 10;
        int lastTwo = n % 100;
        if (last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14)) {
            return "osobe";
        }
        return "osoba";
    }

    // 1 red, 2-4 reda, 5+ redova
    static String rows(int n) {
        int last = n % 10;
        int lastTwo = n % 100;
        if (last == 1 && lastTwo != 11) {
            return "red";
        }
        if (last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14)) {
            return "reda";
        }
        return "redova";
    }
}
