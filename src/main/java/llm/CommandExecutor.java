package llm;

//Izvrsava TableCommand nad tabelom - ovde se racuna (prosek, zbir, najveci, najmanji, broj, spisak), uvek tacno,
//nezavisno od toga koliko je jezicki model velik. Nazivi kolona se proveravaju protiv zaglavlja; nepoznata kolona
//ili operacija "nepoznato" -> null (asistent tada kaze "Nisam siguran da mogu to da uradim.").
//made by: @seemovitch

import model.TableData;
import utils.NumberParser;
import utils.grammarUtils;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CommandExecutor {

    // text = odgovor (vise redova), description = kako je pitanje protumaceno (za "Shvatio sam: ...")
    public record Answer(String text, String description) {
    }

    static final int SHOWN_ROWS = 15;

    private CommandExecutor() {
    }

    public static Answer execute(TableData table, TableCommand cmd) {
        if (table == null || cmd == null || cmd.unknown() || table.getHeaders() == null) {
            return null;
        }
        List<String> headers = table.getHeaders();
        boolean numericOp = switch (cmd.operation()) {
            case "prosek", "zbir", "najveci", "najmanji" -> true;
            default -> false;
        };
        int col = cmd.column().isEmpty() ? -1 : columnIndex(headers, cmd.column());
        if (!cmd.column().isEmpty() && col < 0 || numericOp && col < 0) {
            return null;
        }
        int group = cmd.groupBy().isEmpty() ? -1 : columnIndex(headers, cmd.groupBy());
        if (!cmd.groupBy().isEmpty() && group < 0) {
            return null;
        }
        List<int[]> condCols = new ArrayList<>();
        for (TableCommand.Condition c : cmd.conditions()) {
            int ci = columnIndex(headers, c.column());
            if (ci < 0) {
                return null;
            }
            condCols.add(new int[]{ci});
        }

        List<List<String>> rows = filter(table.getRows(), cmd.conditions(), condCols, false);
        if (rows.isEmpty() && cmd.conditions().stream().anyMatch(c -> c.relation().equals("="))) {
            // "u Beogradu" -> Beograd: model ponekad prepise oblik iz pitanja - drugi pokusaj trpi padezne nastavke
            rows = filter(table.getRows(), cmd.conditions(), condCols, true);
        }
        String description = describe(cmd, headers, col, group, rows);
        List<String> lines = new ArrayList<>();
        if (group >= 0) {
            grouped(cmd, headers, rows, col, group, lines);
        } else {
            switch (cmd.operation()) {
                case "broj" -> lines.add("Pronađeno: " + fmt(rows.size()) + " " + rowNoun(rows.size()));
                case "prosek", "zbir" -> total(cmd, headers, rows, col, lines);
                case "najveci", "najmanji" -> extreme(cmd, headers, rows, col, lines);
                default -> list(cmd, headers, rows, col, lines);
            }
        }
        return new Answer(String.join("\n", lines), description);
    }

    // ---- vrednosti za poredjenje fajlova (Zorka MEGA) ----

    // Jedna vrednost komande nad tabelom: broj redova, prosek, zbir, najveca ili najmanja vrednost; null kad kolona
    // ne postoji u ovoj tabeli ili nema brojeva
    public static Double scalar(TableData table, TableCommand cmd) {
        List<List<String>> rows = rowsFor(table, cmd);
        if (rows == null) {
            return null;
        }
        if (cmd.operation().equals("broj") || cmd.operation().equals("spisak")) {
            return (double) rows.size();
        }
        int col = columnIndex(table.getHeaders(), cmd.column());
        return col < 0 ? null : aggregate(cmd.operation(), rows, col);
    }

    // Vrednost po grupi (kolona cmd.groupBy()); null kad kolona ne postoji u ovoj tabeli
    public static Map<String, Double> groupValues(TableData table, TableCommand cmd) {
        List<List<String>> rows = rowsFor(table, cmd);
        int group = columnIndex(table.getHeaders(), cmd.groupBy());
        if (rows == null || group < 0) {
            return null;
        }
        boolean count = cmd.operation().equals("broj") || cmd.operation().equals("spisak");
        int col = count ? -1 : columnIndex(table.getHeaders(), cmd.column());
        if (!count && col < 0) {
            return null;
        }
        Map<String, List<List<String>>> byGroup = new LinkedHashMap<>();
        for (List<String> r : rows) {
            String key = cell(r, group).isBlank() ? "(prazno)" : cell(r, group).trim();
            byGroup.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<List<String>>> e : byGroup.entrySet()) {
            Double v = count ? (double) e.getValue().size() : aggregate(cmd.operation(), e.getValue(), col);
            if (v != null) {
                out.put(e.getKey(), v);
            }
        }
        return out;
    }

    private static List<List<String>> rowsFor(TableData table, TableCommand cmd) {
        List<int[]> condCols = new ArrayList<>();
        for (TableCommand.Condition c : cmd.conditions()) {
            int ci = columnIndex(table.getHeaders(), c.column());
            if (ci < 0) {
                return null;
            }
            condCols.add(new int[]{ci});
        }
        List<List<String>> rows = filter(table.getRows(), cmd.conditions(), condCols, false);
        if (rows.isEmpty() && cmd.conditions().stream().anyMatch(c -> c.relation().equals("="))) {
            rows = filter(table.getRows(), cmd.conditions(), condCols, true);
        }
        return rows;
    }

    private static Double aggregate(String op, List<List<String>> rows, int col) {
        double sum = 0;
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        int n = 0;
        for (List<String> r : rows) {
            Double v = number(cell(r, col));
            if (v != null) {
                sum += v;
                min = Math.min(min, v);
                max = Math.max(max, v);
                n++;
            }
        }
        if (n == 0) {
            return null;
        }
        return switch (op) {
            case "prosek" -> sum / n;
            case "najveci" -> max;
            case "najmanji" -> min;
            default -> sum;
        };
    }

    // ---- operacije ----

    private static void total(TableCommand cmd, List<String> headers, List<List<String>> rows, int col, List<String> lines) {
        double sum = 0;
        int n = 0;
        for (List<String> r : rows) {
            Double v = number(cell(r, col));
            if (v != null) {
                sum += v;
                n++;
            }
        }
        if (n == 0) {
            lines.add(noNumbers(headers.get(col), rows.size()));
            return;
        }
        boolean avg = cmd.operation().equals("prosek");
        lines.add((avg ? "Prosek" : "Zbir") + " kolone „" + headers.get(col) + "”: " + fmt(avg ? sum / n : sum)
                + " (iz " + fmt(n) + " " + rowsWord(n) + ").");
    }

    private static void extreme(TableCommand cmd, List<String> headers, List<List<String>> rows, int col, List<String> lines) {
        List<List<String>> numeric = new ArrayList<>(rows.stream().filter(r -> number(cell(r, col)) != null).toList());
        if (numeric.isEmpty()) {
            lines.add(noNumbers(headers.get(col), rows.size()));
            return;
        }
        boolean max = cmd.operation().equals("najveci");
        Comparator<List<String>> byValue = Comparator.comparingDouble(r -> number(cell(r, col)));
        numeric.sort(max ? byValue.reversed() : byValue);
        int k = Math.max(1, Math.min(cmd.limit() == 0 ? 1 : cmd.limit(), SHOWN_ROWS));
        String word = max ? "Najveća" : "Najmanja";
        if (k == 1) {
            List<String> best = numeric.get(0);
            // "Najveća vrednost (Godine): Dušan, Krstić - 62"
            lines.add(word + " vrednost (" + headers.get(col) + "): " + shortRow(headers, best, col) + " - " + fmt(number(cell(best, col))));
        } else {
            lines.add((max ? "Najvećih " : "Najmanjih ") + Math.min(k, numeric.size()) + " po koloni „" + headers.get(col) + "”:");
            for (int r = 0; r < Math.min(k, numeric.size()); r++) {
                List<String> row = numeric.get(r);
                lines.add((r + 1) + ". " + shortRow(headers, row, col) + " - " + fmt(number(cell(row, col))));
            }
        }
    }

    private static void list(TableCommand cmd, List<String> headers, List<List<String>> rows, int col, List<String> lines) {
        List<List<String>> sorted = new ArrayList<>(rows);
        if (col >= 0 && !cmd.order().isEmpty()) {
            Comparator<List<String>> c = Comparator.comparing(r -> sortKey(cell(r, col)));
            sorted.sort(cmd.order().equals("opadajuci") ? c.reversed() : c);
        }
        if (sorted.isEmpty()) {
            lines.add("Nijedan red ne odgovara uslovima.");
            return;
        }
        int limit = cmd.limit() > 0 ? Math.min(cmd.limit(), sorted.size()) : sorted.size();
        int shown = Math.min(limit, SHOWN_ROWS);
        // konacna poruka: koliko je pronadjeno (jedan red -> njegove vrednosti); redovi se nabrajaju samo kad je trazen
        // redosled ili broj ("prvih 5 po plati"), i to skraceno
        if (sorted.size() == 1) {
            lines.add("Pronađeno: " + shortRow(headers, sorted.get(0), -1));
            return;
        }
        lines.add("Pronađeno: " + fmt(sorted.size()) + " " + rowNoun(sorted.size()) + (cmd.order().isEmpty() && cmd.limit() == 0 ? "" : ":"));
        if (!cmd.order().isEmpty() || cmd.limit() > 0) {
            for (int r = 0; r < shown; r++) {
                lines.add((r + 1) + ". " + shortRow(headers, sorted.get(r), -1) + (col >= 0 ? " - " + cell(sorted.get(r), col) : ""));
            }
            if (limit > shown) {
                lines.add("… i još " + fmt(limit - shown));
            }
        }
    }

    private static void grouped(TableCommand cmd, List<String> headers, List<List<String>> rows, int col, int group,
                                List<String> lines) {
        Map<String, double[]> acc = new LinkedHashMap<>(); // {zbir, broj sa brojem, broj redova, min, max}
        for (List<String> r : rows) {
            String key = cell(r, group).isBlank() ? "(prazno)" : cell(r, group).trim();
            double[] a = acc.computeIfAbsent(key, k -> new double[]{0, 0, 0, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY});
            a[2]++;
            Double v = col >= 0 ? number(cell(r, col)) : null;
            if (v != null) {
                a[0] += v;
                a[1]++;
                a[3] = Math.min(a[3], v);
                a[4] = Math.max(a[4], v);
            }
        }
        String op = cmd.operation();
        boolean needsNumbers = !op.equals("broj") && !op.equals("spisak");
        List<Map.Entry<String, Double>> values = new ArrayList<>();
        for (Map.Entry<String, double[]> e : acc.entrySet()) {
            double[] a = e.getValue();
            if (needsNumbers && a[1] == 0) {
                continue;
            }
            double v = switch (op) {
                case "prosek" -> a[0] / a[1];
                case "zbir" -> a[0];
                case "najveci" -> a[4];
                case "najmanji" -> a[3];
                default -> a[2];
            };
            values.add(Map.entry(e.getKey(), v));
        }
        if (values.isEmpty()) {
            lines.add(needsNumbers ? noNumbers(headers.get(col), rows.size()) : "Nijedan red ne odgovara uslovima.");
            return;
        }
        boolean ascending = cmd.order().isEmpty() ? op.equals("najmanji") : cmd.order().equals("rastuci");
        Comparator<Map.Entry<String, Double>> c = Map.Entry.comparingByValue();
        values.sort(ascending ? c : c.reversed());
        int limit = cmd.limit() > 0 ? Math.min(cmd.limit(), values.size()) : values.size();
        int shown = Math.min(limit, SHOWN_ROWS);
        String what = switch (op) {
            case "prosek" -> "Prosek kolone „" + headers.get(col) + "”";
            case "zbir" -> "Zbir kolone „" + headers.get(col) + "”";
            case "najveci" -> "Najveća vrednost kolone „" + headers.get(col) + "”";
            case "najmanji" -> "Najmanja vrednost kolone „" + headers.get(col) + "”";
            default -> "Broj redova";
        };
        lines.add(what + " po koloni „" + headers.get(group) + "”:");
        for (int k = 0; k < shown; k++) {
            Map.Entry<String, Double> e = values.get(k);
            String extra = op.equals("broj") || op.equals("spisak") ? "" : " (" + fmt(acc.get(e.getKey())[1]) + " " + rowsWord((int) acc.get(e.getKey())[1]) + ")";
            lines.add((k + 1) + ". " + e.getKey() + ": " + fmt(e.getValue()) + extra);
        }
        if (limit > shown) {
            lines.add("… i još " + fmt(limit - shown));
        }
    }

    // ---- filtriranje ----

    private static List<List<String>> filter(List<List<String>> rows, List<TableCommand.Condition> conditions,
                                             List<int[]> cols, boolean lenient) {
        List<List<String>> out = new ArrayList<>();
        for (List<String> r : rows) {
            boolean ok = true;
            for (int k = 0; k < conditions.size() && ok; k++) {
                ok = matches(cell(r, cols.get(k)[0]), conditions.get(k), lenient);
            }
            if (ok) {
                out.add(r);
            }
        }
        return out;
    }

    static boolean matches(String cell, TableCommand.Condition c, boolean lenient) {
        Double cv = number(cell);
        Double vv = NumberParser.parse(c.value(), true);
        return switch (c.relation()) {
            case ">" -> cv != null && vv != null && cv > vv;
            case "<" -> cv != null && vv != null && cv < vv;
            case ">=" -> cv != null && vv != null && cv >= vv;
            case "<=" -> cv != null && vv != null && cv <= vv;
            case "sadrzi" -> norm(cell).contains(norm(c.value()));
            case "!=" -> !equal(cell, c.value(), cv, vv, false);
            default -> equal(cell, c.value(), cv, vv, lenient);
        };
    }

    private static boolean equal(String cell, String value, Double cv, Double vv, boolean lenient) {
        if (cv != null && vv != null) {
            return cv.doubleValue() == vv.doubleValue();
        }
        String a = norm(cell);
        String b = norm(value);
        if (a.equals(b)) {
            return true;
        }
        return lenient && sameWords(a, b);
    }

    // Isti broj reci i svaka par reci ima isti koren ("novom sadu" = "novi sad", "beogradu" = "beograd")
    static boolean sameWords(String a, String b) {
        String[] x = a.split("\\s+");
        String[] y = b.split("\\s+");
        if (x.length != y.length) {
            return false;
        }
        for (int k = 0; k < x.length; k++) {
            if (!sameStem(x[k], y[k])) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameStem(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        int p = 0;
        while (p < a.length() && p < b.length() && a.charAt(p) == b.charAt(p)) {
            p++;
        }
        return p >= 3 && p >= Math.max(a.length(), b.length()) - 3 && p >= Math.min(a.length(), b.length()) - 1;
    }

    // ---- pomocno ----

    static int columnIndex(List<String> headers, String name) {
        if (name == null || name.isBlank()) {
            return -1;
        }
        for (int k = 0; k < headers.size(); k++) {
            if (name.equals(headers.get(k))) {
                return k;
            }
        }
        String n = norm(name);
        for (int k = 0; k < headers.size(); k++) {
            if (norm(headers.get(k)).equals(n)) {
                return k;
            }
        }
        return -1;
    }

    private static String norm(String s) {
        return s == null ? "" : grammarUtils.normalizeForMatch(s.trim()).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String cell(List<String> row, int col) {
        return col >= 0 && col < row.size() && row.get(col) != null ? row.get(col) : "";
    }

    private static Double number(String s) {
        return s == null || s.isBlank() ? null : NumberParser.parse(s, false);
    }

    // brojevi se porede kao brojevi, ostalo kao tekst
    private static Comparable<Object> sortKey(String v) {
        Double d = number(v);
        String key = d != null ? String.format(Locale.ROOT, "0%025.6f", d + 1e12) : "1" + norm(v);
        @SuppressWarnings({"unchecked", "rawtypes"})
        Comparable<Object> c = (Comparable) key;
        return c;
    }

    // prve dve popunjene vrednosti reda (ime i prezime, sifra i naziv...) - dovoljno da se red prepozna
    private static String shortRow(List<String> headers, List<String> row, int skip) {
        List<String> parts = new ArrayList<>();
        for (int c = 0; c < headers.size() && parts.size() < 2; c++) {
            String v = cell(row, c);
            if (c != skip && !v.isBlank()) {
                parts.add(v.trim());
            }
        }
        return String.join(", ", parts);
    }

    // 1 red, 2-4 reda, 5+ redova
    static String rowNoun(int n) {
        int last = n % 10;
        int lastTwo = n % 100;
        if (last == 1 && lastTwo != 11) {
            return "red";
        }
        return last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? "reda" : "redova";
    }

    private static String noNumbers(String column, int rows) {
        return rows == 0 ? "Nijedan red ne odgovara uslovima."
                : "Kolona „" + column + "” nema brojeve u redovima koji odgovaraju uslovima.";
    }

    private static String rowsWord(int n) {
        // genitiv posle "iz": iz 1/2/3/4 reda, iz 5 redova, iz 21 reda, iz 11-14 redova
        int last = n % 10;
        int lastTwo = n % 100;
        return last >= 1 && last <= 4 && (lastTwo < 11 || lastTwo > 14) ? "reda" : "redova";
    }

    static String fmt(double v) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.ROOT);
        sym.setGroupingSeparator('.');
        sym.setDecimalSeparator(',');
        return new DecimalFormat(v == Math.rint(v) ? "#,##0" : "#,##0.00", sym).format(v);
    }

    private static String describe(TableCommand cmd, List<String> headers, int col, int group, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append(switch (cmd.operation()) {
            case "prosek" -> "prosek";
            case "zbir" -> "zbir";
            case "najveci" -> "najveća vrednost";
            case "najmanji" -> "najmanja vrednost";
            case "broj" -> "broj redova";
            default -> "spisak redova";
        });
        if (col >= 0) {
            sb.append(" kolone „").append(headers.get(col)).append("”");
        }
        if (!cmd.conditions().isEmpty()) {
            List<String> conds = new ArrayList<>();
            for (TableCommand.Condition c : cmd.conditions()) {
                String rel = c.relation().equals("sadrzi") ? "sadrži" : c.relation();
                int ci = columnIndex(headers, c.column());
                // "Beogradu" -> prikazuje se vrednost kako stoji u tabeli ("Beograd")
                String shown = c.relation().equals("=") && !rows.isEmpty() && !cell(rows.get(0), ci).isBlank() ? cell(rows.get(0), ci).trim() : c.value();
                conds.add(headers.get(ci) + " " + rel + " " + shown);
            }
            sb.append(", gde je ").append(String.join(" i ", conds));
        }
        if (group >= 0) {
            sb.append(", po koloni „").append(headers.get(group)).append("”");
        }
        if (!cmd.order().isEmpty()) {
            sb.append(", ").append(cmd.order().equals("rastuci") ? "rastuće" : "opadajuće");
        }
        if (cmd.limit() > 0) {
            sb.append(", najviše ").append(cmd.limit());
        }
        return sb.toString();
    }
}
