package agent;

import llm.CommandExecutor;
import llm.Json;
import llm.LlmAssistant;
import llm.LlmClient;
import llm.LlmServer;
import llm.LlmTier;
import llm.MegaAssistant;
import llm.TableCommand;
import model.DocumentData;
import model.TableData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Zorka MEGA: slozeni zahtevi (mega-compound.tsv), poredjenje dva fajla (mega-compare.tsv), pisanje teksta (mega-writing.tsv)
// Pokretanje (iz foldera projekta): java -cp "target/test-classes;target/classes;<biblioteke>" agent.MegaEval [zorka-mega|zorka-3.0] [-v]
public final class MegaEval {

    static final String DIR = "src/main/resources/training/";

    public static void main(String[] args) throws Exception {
        boolean verbose = List.of(args).contains("-v");
        LlmTier tier = LlmTier.ZORKA_MEGA;
        for (String a : args) {
            for (LlmTier t : LlmTier.values()) {
                if (t.fileName().startsWith(a.toLowerCase(Locale.ROOT))) {
                    tier = t;
                }
            }
        }
        AIModel zorka = AIModel.load("models/zorka-2.0.bin");
        zorka.setDataContext(new DataContext(null));
        LlmServer server = new LlmServer(Path.of("llm"));
        if (!server.available(tier)) {
            System.out.println(server.missingDescription(tier));
            return;
        }
        long t0 = System.nanoTime();
        server.start(tier);
        System.out.printf("%s (%s) pokrenut za %.1f s%n", tier.displayName(), tier.baseModel(), (System.nanoTime() - t0) / 1e9);
        LlmClient client = new LlmClient(Duration.ofSeconds(300));
        LlmAssistant tables = new LlmAssistant(server, client);
        MegaAssistant mega = new MegaAssistant(server, client, tables);
        try {
            compound(zorka, mega, verbose, "[podešavanje]", rows("mega-compound.tsv", null));
            compare(mega, verbose, "[podešavanje]", rows("mega-compare.tsv", null));
            writing(mega, tier, verbose, "[podešavanje]", rows("mega-writing.tsv", null));
            compound(zorka, mega, verbose, "[NOVO]", rows("mega-heldout.tsv", "slozen"));
            compare(mega, verbose, "[NOVO]", rows("mega-heldout.tsv", "poredi").stream().map(r -> new String[]{r[1], r[2]}).toList());
            writing(mega, tier, verbose, "[NOVO]", rows("mega-heldout.tsv", "pisi"));
        } finally {
            server.stop();
        }
    }

    // ---- slozeni zahtevi: Zorka sama (cela recenica) naspram MEGA plana (svaki korak odgovara Zorka) ----

    static void compound(AIModel zorka, MegaAssistant mega, boolean verbose, String label, List<String[]> rows) throws Exception {
        int n = 0, z = 0, m = 0;
        long millis = 0;
        for (String[] p : rows) {
            DocumentData d = AutoTables.doc(p[0]);
            List<String> keys = new ArrayList<>();
            for (String gold : p[2].split(" \\|\\| ")) {
                TableCommand cmd = TableCommand.fromJson(Json.firstObject(gold));
                keys.addAll(QwenEval.keys(CommandExecutor.execute(d.getTables().get(0), cmd), cmd));
            }
            n++;
            String za = QwenEval.zorkaAnswer(zorka, d, p[1]);
            long t0 = System.nanoTime();
            List<String> steps = mega.plan(d, p[1]);
            millis += (System.nanoTime() - t0) / 1_000_000;
            StringBuilder ma = new StringBuilder();
            for (String s : steps) {
                String a = QwenEval.zorkaAnswer(zorka, d, s);
                ma.append(a == null ? "" : a).append(" || ");
            }
            boolean zOk = za != null && QwenEval.containsAll(za, keys);
            boolean mOk = QwenEval.containsAll(ma.toString(), keys);
            z += zOk ? 1 : 0;
            m += mOk ? 1 : 0;
            if (verbose || !mOk) {
                System.out.println((mOk ? "OK   " : "MISS ") + p[0] + " " + p[1] + "   očekivano: " + keys + "\n      koraci: " + steps
                        + "\n      MEGA:  " + QwenEval.shorten(ma.toString()));
            }
        }
        System.out.printf("== " + label + " složeni zahtevi (%d)   Zorka sama %d/%d   MEGA koraci pa Zorka %d/%d   (plan prosečno %d ms)%n",
                n, z, n, m, n, millis / Math.max(1, n));
    }

    // ---- poredjenje dva fajla ----

    // "februar": iste fakture, druge kolicine (pa i Ukupno) i drugi statusi - deterministicki
    static TableData february(TableData january) {
        List<String> h = january.getHeaders();
        int kol = h.indexOf("Količina"), cena = h.indexOf("Cena po komadu"), uk = h.indexOf("Ukupno"), st = h.indexOf("Status");
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < january.getRows().size(); i++) {
            List<String> r = new ArrayList<>(january.getRows().get(i));
            int k = Math.max(1, Integer.parseInt(r.get(kol)) + (i * 7) % 5 - 2);
            r.set(kol, "" + k);
            r.set(uk, "" + (k * Integer.parseInt(r.get(cena))));
            if (i % 4 == 1) {
                r.set(st, r.get(st).equals("Plaćeno") ? "Neplaćeno" : "Plaćeno");
            }
            rows.add(r);
        }
        return new TableData(h, rows);
    }

    static void compare(MegaAssistant mega, boolean verbose, String label, List<String[]> rows) throws Exception {
        TableData jan = AutoTables.table("F");
        TableData feb = february(jan);
        List<MegaAssistant.NamedTable> files = List.of(new MegaAssistant.NamedTable("januar", jan),
                new MegaAssistant.NamedTable("februar", feb));
        int n = 0, ok = 0;
        long millis = 0;
        for (String[] p : rows) {
            TableCommand gold = TableCommand.fromJson(Json.firstObject(p[1]));
            List<String> keys = new ArrayList<>();
            if (!gold.groupBy().isEmpty()) {
                Map<String, Double> a = CommandExecutor.groupValues(jan, gold);
                Map<String, Double> b = CommandExecutor.groupValues(feb, gold);
                String top = a.entrySet().stream().max(Map.Entry.comparingByValue()).get().getKey();
                keys.add(top);
                keys.add(fmt(a.get(top)));
                keys.add(fmt(b.get(top)));
            } else {
                keys.add(fmt(CommandExecutor.scalar(jan, gold)));
                keys.add(fmt(CommandExecutor.scalar(feb, gold)));
            }
            n++;
            long t0 = System.nanoTime();
            String r = mega.compare(files, p[0]);
            millis += (System.nanoTime() - t0) / 1_000_000;
            boolean good = r != null && QwenEval.containsAll(r, keys);
            ok += good ? 1 : 0;
            if (verbose || !good) {
                System.out.println((good ? "OK   " : "MISS ") + p[0] + "   očekivano: " + keys + "\n      " + QwenEval.shorten(r));
            }
        }
        System.out.printf("== " + label + " poređenje dva fajla (%d)   MEGA %d/%d   (prosečno %d ms)%n", n, ok, n, millis / Math.max(1, n));
    }

    // ---- pisanje ----

    static void writing(MegaAssistant mega, LlmTier tier, boolean verbose, String label, List<String[]> rows) throws Exception {
        int n = 0, ok = 0;
        long millis = 0;
        for (String[] p : rows) {
            DocumentData d;
            List<String> keys = new ArrayList<>();
            if (p[0].startsWith("doc:")) {
                d = new DocumentData(new ArrayList<>(), DocEval.text(p[0].substring(4)));
                keys.addAll(List.of(p[2].split(" && ")));
            } else {
                d = AutoTables.doc(p[0]);
                for (String gold : p[2].split(" \\|\\| ")) {
                    TableCommand cmd = TableCommand.fromJson(Json.firstObject(gold));
                    keys.addAll(QwenEval.keys(CommandExecutor.execute(d.getTables().get(0), cmd), cmd));
                }
            }
            n++;
            long t0 = System.nanoTime();
            MegaAssistant.Written w = mega.write(d, p[1], tier.contextTokens());
            millis += (System.nanoTime() - t0) / 1_000_000;
            boolean good = w != null && containsAllAnyCase(w.text(), keys);
            ok += good ? 1 : 0;
            System.out.println((good ? "OK   " : "MISS ") + p[0] + " " + p[1] + "   očekivano: " + keys
                    + "\n      " + (w == null ? "(nema teksta)" : w.title() + " | " + w.text().replace("\n", " / ")));
        }
        System.out.printf("== " + label + " pisanje (%d)   sa svim ključnim podacima %d/%d   (prosečno %d ms)%n", n, ok, n, millis / Math.max(1, n));
    }

    // kao QwenEval.containsAll, ali naziv moze biti u drugom padezu ("Novi Sad" = "Novom Sadu"): svaka rec kljuca se
    // trazi po korenu (bez poslednja dva slova, najmanje 3 slova)
    static boolean containsAllAnyCase(String text, List<String> keys) {
        String t = QwenEval.norm(text);
        for (String key : keys) {
            boolean any = false;
            for (String alt : key.split("\\|")) {
                boolean all = true;
                for (String w : QwenEval.norm(alt).split("\\s+")) {
                    String stem = w.matches(".*\\d.*") || w.length() <= 4 ? w : w.substring(0, Math.max(3, w.length() - 2));
                    all &= t.contains(stem);
                }
                any |= all;
            }
            if (!any) {
                return false;
            }
        }
        return true;
    }

    // redovi skupa (kolone odvojene tabom); kind != null: samo redovi te vrste, bez kolone vrste
    static List<String[]> rows(String set, String kind) throws Exception {
        List<String[]> out = new ArrayList<>();
        for (String line : QwenEval.lines(set)) {
            String[] p = line.split("\t");
            if (kind == null) {
                out.add(p);
            } else if (p[0].equals(kind)) {
                out.add(java.util.Arrays.copyOfRange(p, 1, p.length));
            }
        }
        return out;
    }

    static String fmt(double v) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.ROOT);
        sym.setGroupingSeparator('.');
        sym.setDecimalSeparator(',');
        return new DecimalFormat(v == Math.rint(v) ? "#,##0" : "#,##0.00", sym).format(v);
    }
}
