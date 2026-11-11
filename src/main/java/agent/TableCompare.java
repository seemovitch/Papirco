package agent;

//Poredjenje dve verzije iste tabele (cenovnik 2025 i 2026, stanje januar i februar) bez jezickog modela - tacno:
//  "Šta je poskupelo?", "Koji artikli su pojeftinili?", "Šta je novo?", "Šta je izbačeno?",
//  "Koliko je poskupeo Toner HP 85A?", "Uporedi cenovnike"
//Redovi se uparuju po koloni sa jedinstvenim vrednostima u obe tabele (sifra, pa naziv), a porede se po brojnoj koloni
//koju imaju obe (cena, kolicina...). Starija tabela je ona sa ranijom godinom u nazivu fajla, inace prva prikacena.
//made by: @seemovitch

import model.TableData;
import utils.NumberParser;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TableCompare {

    public enum Kind { UP, DOWN, NEW, REMOVED, ITEM, ALL }

    public record Named(String name, TableData table) {
    }

    private record Change(String key, String label, Double before, Double after) {
        double diff() {
            return after - before;
        }
    }

    private static final Pattern YEAR = Pattern.compile("(19|20)\\d{2}");
    private static final int MAX_LINES = 12;

    private TableCompare() {
    }

    // Vrsta zahteva za poredjenje; null - zahtev nije poredjenje dve tabele
    public static Kind kind(String request) {
        String n = " " + grammarUtils.normalizeForMatch(request == null ? "" : request).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}%]+", " ") + " ";
        boolean item = n.matches(".* (koliko|za koliko|kolika|koliki) .*") || n.contains(" razlika u ceni ")
                || n.matches(".* how much .*");
        boolean up = n.matches(".* (poskupe\\p{L}*|poskupljen\\p{L}*|skuplj\\p{L}*|poveca\\p{L}*|porasl\\p{L}*|porast\\p{L}*|"
                + "visu cenu|veca cena|vecu cenu|vise kosta|more expensive|increased|went up|price increase\\p{L}*) .*");
        boolean down = n.matches(".* (pojeftin\\p{L}*|jeftinij\\p{L}*|smanj\\p{L}*|snizen\\p{L}*|pal[aoie]? |nizu cenu|niza cena|"
                + "manju cenu|manja cena|cheaper|decreased|went down|price drop\\p{L}*) .*");
        if (item && (up || down)) {
            return Kind.ITEM;
        }
        if (up && !down) {
            return Kind.UP;
        }
        if (down && !up) {
            return Kind.DOWN;
        }
        if (n.matches(".* (izbacen\\p{L}*|uklonjen\\p{L}*|ukinut\\p{L}*|nestal\\p{L}*|vise nije|vise nema|nema vise|"
                + "removed|dropped|discontinued|missing|no longer) .*")) {
            return Kind.REMOVED;
        }
        if (n.matches(".* (novi|nove|novo|novih|novog|dodat\\p{L}*|dodaj\\p{L}* u novi|new|added) .*")
                && !n.matches(".* (dodaj|dodajte|unesi|upisi) .*")) {
            return Kind.NEW;
        }
        if (n.matches(".* (uporedi|uporedite|uporedjivanje|poredjenje|poredi|razlik\\p{L}*|promen\\p{L}*|izmen\\p{L}*|"
                + "compare|comparison|difference\\p{L}*|changes|changed) .*")) {
            return Kind.ALL;
        }
        return null;
    }

    // Odgovor na zahtev za poredjenje dve tabele; null kad tabele nemaju zajednicku kolonu za uparivanje i broj za poredjenje
    public static String answer(Named first, Named second, String request) {
        Kind kind = kind(request);
        if (kind == null) {
            return null;
        }
        Named older = first;
        Named newer = second;
        Integer y1 = year(first.name());
        Integer y2 = year(second.name());
        if (y1 != null && y2 != null && y1 > y2) {
            older = second;
            newer = first;
        }
        TableData a = older.table();
        TableData b = newer.table();
        int keyA = keyColumn(a, b);
        if (keyA < 0) {
            return null;
        }
        String keyHeader = a.getHeaders().get(keyA);
        int keyB = b.getHeaders().indexOf(keyHeader);
        int valueA = valueColumn(a, b, request);
        if (valueA < 0) {
            return null;
        }
        String valueHeader = a.getHeaders().get(valueA);
        int valueB = b.getHeaders().indexOf(valueHeader);
        int labelA = labelColumn(a, keyA);
        int labelB = labelA < 0 ? -1 : b.getHeaders().indexOf(a.getHeaders().get(labelA));

        Map<String, List<String>> rowsA = index(a, keyA);
        Map<String, List<String>> rowsB = index(b, keyB);
        List<Change> up = new ArrayList<>();
        List<Change> down = new ArrayList<>();
        List<Change> same = new ArrayList<>();
        List<Change> added = new ArrayList<>();
        List<Change> removed = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : rowsA.entrySet()) {
            List<String> ra = e.getValue();
            List<String> rb = rowsB.get(e.getKey());
            String label = label(ra, keyA, labelA);
            Double va = number(ra, valueA);
            if (rb == null) {
                removed.add(new Change(cell(ra, keyA), label, va, null));
                continue;
            }
            Double vb = number(rb, valueB);
            if (va == null || vb == null) {
                continue;
            }
            Change c = new Change(cell(ra, keyA), label, va, vb);
            (vb > va ? up : vb < va ? down : same).add(c);
        }
        for (Map.Entry<String, List<String>> e : rowsB.entrySet()) {
            if (!rowsA.containsKey(e.getKey())) {
                List<String> rb = e.getValue();
                added.add(new Change(cell(rb, keyB), label(rb, keyB, labelB), null, number(rb, valueB)));
            }
        }
        up.sort(Comparator.comparingDouble((Change c) -> -Math.abs(c.diff())));
        down.sort(Comparator.comparingDouble((Change c) -> -Math.abs(c.diff())));
        String from = older.name() + " → " + newer.name();
        String measure = valueHeader.toLowerCase(Locale.ROOT);
        return switch (kind) {
            case UP -> up.isEmpty() ? "Ništa nije poskupelo (" + from + ")."
                    : "Poskupelo: " + up.size() + " (" + measure + ", " + from + "):\n" + lines(up, true);
            case DOWN -> down.isEmpty() ? "Ništa nije pojeftinilo (" + from + ")."
                    : "Pojeftinilo: " + down.size() + " (" + measure + ", " + from + "):\n" + lines(down, true);
            case NEW -> added.isEmpty() ? "Nema novih stavki u " + newer.name() + "."
                    : "Novo u " + newer.name() + ": " + added.size() + "\n" + lines(added, false);
            case REMOVED -> removed.isEmpty() ? "Nijedna stavka nije izbačena (" + from + ")."
                    : "Izbačeno iz " + newer.name() + ": " + removed.size() + "\n" + lines(removed, false);
            case ITEM -> item(request, up, down, same, added, removed, from);
            case ALL -> "Poređenje " + from + " (" + measure + "): poskupelo " + up.size() + ", pojeftinilo " + down.size()
                    + ", novo " + added.size() + ", izbačeno " + removed.size() + ", bez promene " + same.size() + "."
                    + section("Poskupelo", up, true) + section("Pojeftinilo", down, true)
                    + section("Novo", added, false) + section("Izbačeno", removed, false);
        };
    }

    private static String item(String request, List<Change> up, List<Change> down, List<Change> same, List<Change> added,
                               List<Change> removed, String from) {
        List<Change> all = new ArrayList<>(up);
        all.addAll(down);
        all.addAll(same);
        Set<String> q = words(request);
        Change best = null;
        double bestScore = 0;
        for (Change c : all) {
            Set<String> w = words(c.label() + " " + c.key());
            long hit = w.stream().filter(q::contains).count();
            double score = hit - w.size() / 100.0; // izmedju jednakih: kraci naziv (tacnije poklapanje)
            if (hit > 0 && score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best == null) {
            return null;
        }
        return best.label() + ": " + num(best.before()) + " → " + num(best.after()) + " (" + signed(best.diff())
                + (best.before() != 0 ? "; " + signedPercent(best.diff() / best.before() * 100) : "") + ", " + from + ")";
    }

    private static String section(String title, List<Change> list, boolean withDiff) {
        return list.isEmpty() ? "" : "\n" + title + ":\n" + lines(list, withDiff);
    }

    private static String lines(List<Change> list, boolean withDiff) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(MAX_LINES, list.size()); i++) {
            Change c = list.get(i);
            if (withDiff) {
                out.add((i + 1) + ". " + c.label() + ": " + num(c.before()) + " → " + num(c.after()) + " (" + signed(c.diff())
                        + (c.before() != 0 ? "; " + signedPercent(c.diff() / c.before() * 100) : "") + ")");
            } else {
                Double v = c.after() != null ? c.after() : c.before();
                out.add((i + 1) + ". " + c.label() + (v == null ? "" : " - " + num(v)));
            }
        }
        if (list.size() > MAX_LINES) {
            out.add("… i još " + (list.size() - MAX_LINES));
        }
        return String.join("\n", out);
    }

    // kolona za uparivanje: vrednosti jedinstvene u obe tabele i bar polovina zajednickih; sifra pre naziva
    private static int keyColumn(TableData a, TableData b) {
        int best = -1;
        double bestScore = 0;
        for (int c = 0; c < a.getHeaders().size(); c++) {
            int cb = b.getHeaders().indexOf(a.getHeaders().get(c));
            if (cb < 0) {
                continue;
            }
            Set<String> va = values(a, c);
            Set<String> vb = values(b, cb);
            if (va.size() < a.getRows().size() || vb.size() < b.getRows().size() || va.isEmpty()) {
                continue; // ponavlja se - nije kljuc
            }
            Set<String> common = new HashSet<>(va);
            common.retainAll(vb);
            double share = (double) common.size() / Math.min(va.size(), vb.size());
            if (share < 0.5 || allNumbers(va)) {
                continue;
            }
            // kraci nazivi (sifra) su pouzdaniji kljuc od dugih opisa
            double avgLen = va.stream().mapToInt(String::length).average().orElse(99);
            double score = share + 1.0 / (1 + avgLen);
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    // brojna kolona koju imaju obe tabele; ako zahtev pominje kolonu ("kolicina") - ta
    private static int valueColumn(TableData a, TableData b, String request) {
        Set<String> q = words(request);
        int first = -1;
        for (int c = 0; c < a.getHeaders().size(); c++) {
            String h = a.getHeaders().get(c);
            int cb = b.getHeaders().indexOf(h);
            if (cb < 0 || !mostlyNumbers(a, c) || !mostlyNumbers(b, cb)) {
                continue;
            }
            if (words(h).stream().anyMatch(q::contains)) {
                return c;
            }
            if (first < 0) {
                first = c;
            }
        }
        return first;
    }

    // naziv stavke za prikaz: tekstualna kolona sa najduzim vrednostima (naziv artikla), ako kljuc nije vec naziv
    private static int labelColumn(TableData t, int key) {
        int best = -1;
        double bestLen = 0;
        for (int c = 0; c < t.getHeaders().size(); c++) {
            if (c == key || mostlyNumbers(t, c)) {
                continue;
            }
            final int col = c;
            double len = t.getRows().stream().mapToInt(r -> cell(r, col).length()).average().orElse(0);
            if (len > bestLen) {
                bestLen = len;
                best = c;
            }
        }
        double keyLen = t.getRows().stream().mapToInt(r -> cell(r, key).length()).average().orElse(0);
        return bestLen > keyLen ? best : -1;
    }

    private static String label(List<String> row, int key, int label) {
        return label < 0 ? cell(row, key) : cell(row, label);
    }

    private static Map<String, List<String>> index(TableData t, int key) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        for (List<String> r : t.getRows()) {
            String k = norm(cell(r, key));
            if (!k.isEmpty()) {
                m.putIfAbsent(k, r);
            }
        }
        return m;
    }

    private static Set<String> values(TableData t, int c) {
        Set<String> s = new HashSet<>();
        for (List<String> r : t.getRows()) {
            String v = norm(cell(r, c));
            if (!v.isEmpty()) {
                s.add(v);
            }
        }
        return s;
    }

    private static boolean allNumbers(Set<String> values) {
        return values.stream().allMatch(v -> NumberParser.parse(v, false) != null);
    }

    private static boolean mostlyNumbers(TableData t, int c) {
        long nums = t.getRows().stream().filter(r -> NumberParser.parse(cell(r, c), false) != null).count();
        return !t.getRows().isEmpty() && nums >= t.getRows().size() * 0.8;
    }

    private static Double number(List<String> row, int c) {
        return NumberParser.parse(cell(row, c), false);
    }

    private static String cell(List<String> row, int c) {
        return c >= 0 && c < row.size() && row.get(c) != null ? row.get(c).strip() : "";
    }

    private static String norm(String s) {
        return grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        Matcher m = Pattern.compile("[\\p{L}\\p{N}]+").matcher(norm(s));
        while (m.find()) {
            if (m.group().length() >= 2) {
                out.add(m.group());
            }
        }
        return out;
    }

    private static Integer year(String name) {
        Matcher m = YEAR.matcher(name);
        Integer y = null;
        while (m.find()) {
            y = Integer.parseInt(m.group());
        }
        return y;
    }

    // 7400 -> "7.400", 12.5 -> "12,50"
    static String num(Double v) {
        if (v == null) {
            return "";
        }
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            return String.format(Locale.ROOT, "%,d", (long) Math.rint(v)).replace(',', '.');
        }
        return String.format(Locale.ROOT, "%,.2f", v).replace(',', '#').replace('.', ',').replace('#', '.');
    }

    private static String signed(double d) {
        return (d > 0 ? "+" : d < 0 ? "−" : "") + num(Math.abs(d));
    }

    private static String signedPercent(double p) {
        return (p > 0 ? "+" : p < 0 ? "−" : "") + String.format(Locale.ROOT, "%.1f", Math.abs(p)).replace('.', ',') + "%";
    }
}
