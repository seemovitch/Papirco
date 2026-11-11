package agent;

//Pitanja o datumima u tabeli, bez jezickog modela:
//  "Ko je najduže zaposlen?" / "Ko je poslednji zaposlen?"           -> najraniji / najkasniji datum u koloni
//  "Koliko je ljudi zaposleno 2024. godine?" / "... posle 2020?"       -> broj redova po godini iz datuma
//  "Ko je zaposlen 2025?"                                              -> spisak
//Kolona sa datumom se bira po recima pitanja ("zaposlen", "primljen" -> "Datum zaposlenja"; "rodjen" -> "Datum rodjenja")
//ili kad pitanje kaze "datum". Vrednosti iz tabele pomenute u pitanju ("IT", "u Beogradu") su uslov.
//made by: @seemovitch

import model.DocumentData;
import model.TableData;
import utils.grammarUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DateQuery {

    private static final Pattern DATE = Pattern.compile("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})\\.?|(\\d{4})-(\\d{2})-(\\d{2}).*");
    private static final Pattern YEAR = Pattern.compile("\\b(19\\d{2}|20\\d{2})\\b");
    private static final Pattern EARLIEST = Pattern.compile("\\b(najduze|najranije|najdavnije|prvi|prva|prvo|"
            + "longest|earliest|first)\\b");
    private static final Pattern LATEST = Pattern.compile("\\b(poslednji|poslednja|poslednje|zadnji|zadnja|najnoviji|najnovija|"
            + "najskorije|najkasnije|najskoriji|latest|last|most recently|newest)\\b");
    private static final Pattern AFTER = Pattern.compile("\\b(posle|nakon|od|after|since)\\s+(19\\d{2}|20\\d{2})\\b");
    private static final Pattern BEFORE = Pattern.compile("\\b(pre|before|do)\\s+(19\\d{2}|20\\d{2})\\b");
    private static final Pattern COUNT = Pattern.compile("\\b(koliko|kolko|broj|how many|number)\\b");
    // reci pitanja koje oznacavaju istu kolonu kao naziv kolone ("primljen" ~ "Datum zaposlenja")
    // (vrednost je koren od 5 slova, kao koren naziva kolone - "Datum zaposlenja" -> "zapos")
    private static final Map<String, String> SYNONYMS = Map.of("primlj", "zapos", "hired", "zapos", "joined", "zapos",
            "employ", "zapos", "born", "rodje", "rodj", "rodje", "signed", "potpi");

    private record Hit(int row, LocalDate date) {
    }

    private DateQuery() {
    }

    // Odgovor ili null (pitanje nije o datumu, ili tabela nema takvu kolonu)
    public static String answer(DocumentData data, String question) {
        if (data == null || data.getTables().isEmpty() || question == null) {
            return null;
        }
        String q = " " + grammarUtils.normalizeForMatch(question).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
        boolean earliest = EARLIEST.matcher(q).find();
        boolean latest = LATEST.matcher(q).find();
        Matcher after = AFTER.matcher(q);
        Matcher before = BEFORE.matcher(q);
        Integer afterYear = after.find() ? Integer.parseInt(after.group(2)) : null;
        Integer beforeYear = before.find() ? Integer.parseInt(before.group(2)) : null;
        Matcher y = YEAR.matcher(q);
        Integer year = afterYear == null && beforeYear == null && y.find() ? Integer.parseInt(y.group(1)) : null;
        if (!earliest && !latest && year == null && afterYear == null && beforeYear == null) {
            return null;
        }
        TableData t = data.getTables().get(0);
        int dateCol = dateColumn(t, q);
        if (dateCol < 0) {
            return null;
        }
        Map<Integer, String> filters = filters(t, q, dateCol);
        List<Hit> hits = new ArrayList<>();
        for (int r = 0; r < t.getRows().size(); r++) {
            List<String> row = t.getRows().get(r);
            if (!passes(row, filters)) {
                continue;
            }
            LocalDate d = parse(cell(row, dateCol));
            if (d != null) {
                hits.add(new Hit(r, d));
            }
        }
        if (hits.isEmpty()) {
            return null;
        }
        String header = t.getHeaders().get(dateCol);
        String where = filters.isEmpty() ? "" : " (" + String.join(", ", filters.entrySet().stream()
                .map(e -> t.getHeaders().get(e.getKey()) + " = " + e.getValue()).toList()) + ")";
        if (year != null || afterYear != null || beforeYear != null) {
            List<Hit> inRange = hits.stream().filter(h -> (year == null || h.date().getYear() == year)
                    && (afterYear == null || h.date().getYear() > afterYear || h.date().getYear() == afterYear && q.contains(" od "))
                    && (beforeYear == null || h.date().getYear() < beforeYear)).toList();
            String range = year != null ? String.valueOf(year) : afterYear != null ? (q.contains(" od ") ? "od " : "posle ") + afterYear
                    : "pre " + beforeYear;
            String head = "Pronađeno: " + inRange.size() + " " + unit(t, inRange.size()) + " (" + header + ": " + range + ")" + where;
            if (COUNT.matcher(q).find() || inRange.size() > 10) {
                return head;
            }
            List<String> names = inRange.stream().limit(10).map(h -> label(t, h.row()) + " - " + cell(t.getRows().get(h.row()), dateCol)).toList();
            return head + (names.isEmpty() ? "" : "\n" + String.join("\n", names));
        }
        Hit best = hits.get(0);
        for (Hit h : hits) {
            if (latest ? h.date().isAfter(best.date()) : h.date().isBefore(best.date())) {
                best = h;
            }
        }
        final LocalDate bestDate = best.date();
        long same = hits.stream().filter(h -> h.date().equals(bestDate)).count() - 1;
        return (latest ? "Najkasnije" : "Najranije") + " (" + header + ")" + where + ": " + label(t, best.row()) + " - "
                + cell(t.getRows().get(best.row()), dateCol) + (same > 0 ? " (isto još kod " + same + ")" : "");
    }

    // Kolona sa datumima ciji naziv deli koren sa recima pitanja; ako pitanje kaze samo "datum" - jedina kolona sa datumom
    private static int dateColumn(TableData t, String q) {
        Set<String> qStems = new HashSet<>();
        for (String w : q.trim().split(" ")) {
            if (w.length() >= 4) {
                String s = stem(w);
                qStems.add(SYNONYMS.getOrDefault(s, s));
                SYNONYMS.forEach((k, v) -> {
                    if (w.startsWith(k)) {
                        qStems.add(v);
                    }
                });
            }
        }
        List<Integer> dateCols = new ArrayList<>();
        for (int c = 0; c < t.getHeaders().size(); c++) {
            final int col = c;
            long dates = t.getRows().stream().filter(r -> parse(cell(r, col)) != null).count();
            if (!t.getRows().isEmpty() && dates >= t.getRows().size() * 0.8) {
                dateCols.add(c);
            }
        }
        for (int c : dateCols) {
            for (String w : grammarUtils.normalizeForMatch(t.getHeaders().get(c)).toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
                if (w.length() >= 4 && !w.equals("datum") && qStems.contains(stem(w))) {
                    return c;
                }
            }
        }
        if (dateCols.size() == 1 && (q.contains(" datum") || q.contains(" date"))) {
            return dateCols.get(0);
        }
        return -1;
    }

    // Vrednosti kolona sa malo razlicitih vrednosti (sektor, grad) pomenute u pitanju - "IT", "u Beogradu"
    private static Map<Integer, String> filters(TableData t, String q, int dateCol) {
        Map<Integer, String> out = new HashMap<>();
        for (int c = 0; c < t.getHeaders().size(); c++) {
            if (c == dateCol) {
                continue;
            }
            Set<String> distinct = new HashSet<>();
            for (List<String> r : t.getRows()) {
                distinct.add(cell(r, c));
            }
            if (distinct.size() > 60 || distinct.size() > t.getRows().size() / 2) {
                continue;
            }
            String bestValue = null;
            for (String v : distinct) {
                String n = grammarUtils.normalizeForMatch(v).toLowerCase(Locale.ROOT).strip();
                if (n.isEmpty() || n.matches("[\\d.,\\s]+")) {
                    continue;
                }
                boolean all = true;
                for (String part : n.split("\\s+")) {
                    String p = part.length() <= 3 ? part : part.substring(0, Math.max(3, part.length() - 2));
                    if (!(part.length() <= 3 ? q.contains(" " + p + " ") : q.contains(" " + p))) {
                        all = false;
                        break;
                    }
                }
                if (all && (bestValue == null || v.length() > bestValue.length())) {
                    bestValue = v;
                }
            }
            if (bestValue != null) {
                out.put(c, bestValue);
            }
        }
        return out;
    }

    private static boolean passes(List<String> row, Map<Integer, String> filters) {
        for (Map.Entry<Integer, String> f : filters.entrySet()) {
            if (!cell(row, f.getKey()).equalsIgnoreCase(f.getValue())) {
                return false;
            }
        }
        return true;
    }

    // Ime reda: "Ime" + "Prezime" kad ih ima, inace prva tekstualna kolona
    private static String label(TableData t, int r) {
        List<String> row = t.getRows().get(r);
        int first = -1;
        int last = -1;
        for (int c = 0; c < t.getHeaders().size(); c++) {
            String h = grammarUtils.normalizeForMatch(t.getHeaders().get(c)).toLowerCase(Locale.ROOT).strip();
            if (first < 0 && (h.equals("ime") || h.equals("ime i prezime") || h.equals("name") || h.equals("first name")
                    || h.equals("naziv") || h.startsWith("naziv "))) {
                first = c;
            } else if (last < 0 && (h.equals("prezime") || h.equals("surname") || h.equals("last name"))) {
                last = c;
            }
        }
        if (first < 0) {
            for (int c = 0; c < row.size(); c++) {
                if (!cell(row, c).isEmpty() && parse(cell(row, c)) == null && !cell(row, c).matches("[\\d.,\\s]+")) {
                    first = c;
                    break;
                }
            }
        }
        return (cell(row, first) + (last >= 0 ? " " + cell(row, last) : "")).strip();
    }

    private static String unit(TableData t, int n) {
        boolean people = t.getHeaders().stream().anyMatch(h -> h.equalsIgnoreCase("Ime") || h.equalsIgnoreCase("Prezime")
                || h.equalsIgnoreCase("Ime i prezime"));
        if (people) {
            int last = n % 10;
            int lastTwo = n % 100;
            return last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? "osobe" : "osoba";
        }
        int last = n % 10;
        int lastTwo = n % 100;
        return last == 1 && lastTwo != 11 ? "red" : last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? "reda" : "redova";
    }

    static LocalDate parse(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = DATE.matcher(s.strip());
        if (!m.matches()) {
            return null;
        }
        try {
            if (m.group(3) != null) {
                return LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            }
            return LocalDate.of(Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String cell(List<String> row, int c) {
        return c >= 0 && c < row.size() && row.get(c) != null ? row.get(c).strip() : "";
    }

    private static String stem(String w) {
        return w.length() <= 5 ? w : w.substring(0, 5);
    }
}
