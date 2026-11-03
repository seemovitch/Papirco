package agent;

import llm.CommandExecutor;
import llm.Json;
import llm.LlmAssistant;
import llm.LlmClient;
import llm.LlmServer;
import llm.LlmTier;
import llm.TableCommand;
import model.DocumentData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Meri Zorku 2.0 samu i nacine na koje Qwen koristi Zorku, na:
//   qwen-free-questions.tsv  - 60 slobodno napisanih pitanja (ocekivano se racuna iz tacne komande)
//   auto-questions.tsv, auto-heldout.tsv, auto-heldout2.tsv - postojeci skupovi Zorke 2.0 (40/40, 29/30, 19/20)
// Pravilo: novi nacin ne sme biti losiji od Zorke 2.0 ni na jednom postojecem skupu.
//
// Nacini (kolone izvestaja):
//   Z   - Zorka 2.0 sama
//   ZK  - Zorka prva; kad odustane, Qwen komanda nad tabelom (Faza 2)
//   ZPK - Zorka prva; kad odustane, Qwen PREPISE zahtev pa ga Zorka obradi; ako ni tada ne ume, Qwen komanda (prozor)
//   PZK - Qwen prvi prepise SVAKI zahtev, Zorka ga obradi (pa original, pa komanda) - Qwen kao "prednji deo" Zorke
//
// Pokretanje (iz foldera projekta; Qwen iz llm/ ili PAPIRCO_LLM_URL):
//   java -cp "target/test-classes;target/classes;<biblioteke>" agent.QwenEval [hugo-mini|zorka-3.0|zorka-mega] [-v]
public final class QwenEval {

    static final String SETS = "src/main/resources/training/";
    static final String[] MODES = {"Z", "ZK", "ZPK", "PZK"};

    public static void main(String[] args) throws Exception {
        boolean verbose = List.of(args).contains("-v");
        LlmTier tier = LlmTier.HUGO_MINI;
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
        LlmAssistant qwen = null;
        if (server.available(tier)) {
            long t0 = System.nanoTime();
            server.start(tier);
            System.out.printf("%s pokrenut za %.1f s%n", tier.displayName(), (System.nanoTime() - t0) / 1e9);
            qwen = new LlmAssistant(server, new LlmClient(Duration.ofSeconds(180)));
        } else {
            System.out.println(server.missingDescription(tier) + "\n-> merim samo Zorku 2.0\n");
        }
        try {
            System.out.println("Načini: Z = Zorka sama, ZK = Zorka pa Qwen komanda, ZPK = Zorka pa Qwen prepis za Zorku pa komanda,"
                    + " PZK = Qwen prepis prvi pa Zorka pa komanda");
            run(zorka, qwen, "qwen-free-questions.tsv", true, verbose);
            for (String set : List.of("auto-questions.tsv", "auto-heldout.tsv", "auto-heldout2.tsv")) {
                run(zorka, qwen, set, false, verbose);
            }
        } finally {
            server.stop();
        }
    }

    // Odgovor svakog nacina za jedno pitanje (null = bez odgovora / "Nisam siguran")
    static String[] answers(AIModel zorka, LlmAssistant qwen, DocumentData d, String q, String[] rewriteOut) throws Exception {
        String z = zorkaAnswer(zorka, d, q);
        if (qwen == null) {
            return new String[]{z, z, z, z};
        }
        String[] cmd = new String[1];
        boolean[] cmdDone = new boolean[1];
        java.util.function.Supplier<String> command = () -> {
            if (!cmdDone[0]) {
                cmdDone[0] = true;
                try {
                    LlmAssistant.Result r = qwen.answer(d, q);
                    cmd[0] = r == null ? null : r.answer().description() + " | " + r.answer().text();
                } catch (Exception e) {
                    cmd[0] = null;
                }
            }
            return cmd[0];
        };
        LlmAssistant.Rewrite rw = qwen.rewrite(d, null, null, q);
        rewriteOut[0] = rw == null ? "(nema)" : rw.action() + ": " + rw.request();
        boolean unknown = rw != null && rw.unknown();
        String zr = rw != null && !unknown ? zorkaAnswer(zorka, d, rw.request()) : null;

        String zk = z != null ? z : command.get();
        String zpk = z != null ? z : unknown ? null : zr != null ? zr : command.get();
        String pzk = unknown ? null : zr != null ? zr : z != null ? z : command.get();
        return new String[]{z, zk, zpk, pzk};
    }

    static void run(AIModel zorka, LlmAssistant qwen, String set, boolean free, boolean verbose) throws Exception {
        int n = 0;
        int[] ok = new int[MODES.length];
        long millis = 0;
        for (String line : lines(set)) {
            String[] p = line.split("\t");
            DocumentData d = AutoTables.doc(p[0]);
            String q = p[1];
            boolean unknown = free && p[2].equals("NEPOZNATO");
            List<String> keys;
            if (unknown) {
                keys = List.of();
            } else if (free) {
                TableCommand gold = TableCommand.fromJson(Json.firstObject(p[2]));
                keys = keys(CommandExecutor.execute(d.getTables().get(0), gold), gold);
            } else {
                keys = List.of(p[2].split(" && "));
            }
            n++;
            long t0 = System.nanoTime();
            String[] rw = new String[1];
            String[] a = answers(zorka, qwen, d, q, rw);
            millis += (System.nanoTime() - t0) / 1_000_000;
            boolean[] good = new boolean[MODES.length];
            for (int m = 0; m < MODES.length; m++) {
                good[m] = unknown ? a[m] == null : a[m] != null && containsAll(a[m], keys);
                ok[m] += good[m] ? 1 : 0;
            }
            boolean interesting = !good[2] || !good[3] || good[0] != good[2];
            if (verbose || qwen != null && interesting) {
                StringBuilder sb = new StringBuilder();
                for (int m = 0; m < MODES.length; m++) {
                    sb.append(MODES[m]).append(good[m] ? "+ " : "- ");
                }
                System.out.println(sb + set.substring(0, 4) + " " + p[0] + " " + q + "   očekivano: " + (unknown ? "bez odgovora" : keys)
                        + "\n      prepis: " + rw[0]
                        + "\n      Zorka:  " + shorten(a[0]) + "\n      ZPK:    " + shorten(a[2]));
            }
        }
        StringBuilder sb = new StringBuilder(String.format("== %-26s", set));
        for (int m = 0; m < MODES.length; m++) {
            sb.append(String.format("  %s %d/%d", MODES[m], ok[m], n));
        }
        if (qwen != null) {
            sb.append(String.format("   (prosečno %d ms po pitanju)", millis / Math.max(1, n)));
        }
        System.out.println(sb);
    }

    // Kljucne vrednosti iz tacnog odgovora: broj/zbir/prosek, najveci + ko, prva grupa + vrednost
    static List<String> keys(CommandExecutor.Answer gold, TableCommand cmd) {
        String[] lines = gold.text().split("\n");
        List<String> keys = new ArrayList<>();
        if (!cmd.groupBy().isEmpty()) {
            Matcher m = Pattern.compile("^1\\. (.+): ([\\d.,]+)").matcher(lines[1]);
            if (m.find()) {
                keys.add(m.group(1));
                keys.add(m.group(2));
            }
            return keys;
        }
        Matcher num = Pattern.compile("(\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?|\\d+(?:,\\d+)?)").matcher(lines[0].replaceAll("„[^”]*”", ""));
        switch (cmd.operation()) {
            case "najveci", "najmanji" -> {
                if (cmd.limit() > 1) {
                    // "1. Kristina, Gajić - 179.000"
                    for (int i = 1; i < lines.length; i++) {
                        Matcher m = Pattern.compile("^\\d+\\. .* - ([\\d.,]+)$").matcher(lines[i]);
                        if (m.find()) {
                            keys.add(m.group(1));
                        }
                    }
                } else {
                    // "Najveća vrednost (Godine): Dušan, Krstić - 62" - vrednost, a red po prvoj ILI drugoj vrednosti
                    Matcher m = Pattern.compile(": (.+) - ([\\d.,]+)$").matcher(lines[0]);
                    if (m.find()) {
                        keys.add(m.group(2));
                        keys.add(m.group(1).replace(", ", "|"));
                    }
                }
            }
            default -> {
                if (num.find()) {
                    keys.add(num.group(1));
                }
            }
        }
        return keys;
    }

    // Isto kao prozor: pitanje koje ne pominje nista iz podataka (a nije analiticko) -> "Nisam siguran" (null)
    static String zorkaAnswer(AIModel m, DocumentData d, String q) {
        boolean analytic = m.isAnalyticQuery(d, q);
        if (!analytic && !m.referencesData(d, q) && m.extractEntities(q).isEmpty()) {
            return null;
        }
        m.clearLastInterpretation();
        String ans;
        try {
            ans = m.extract(d, q);
        } catch (RuntimeException e) {
            return null;
        }
        if (ans == null || ans.isBlank()) {
            return null;
        }
        ParsedQuery pq = m.lastInterpretation();
        return (pq == null ? "" : pq.describe()) + " | " + ans;
    }

    static boolean containsAll(String answer, List<String> keys) {
        String a = norm(answer);
        // "A113|Bušilica" = bilo koja od vrednosti
        return keys.stream().allMatch(k -> List.of(k.split("\\|")).stream().anyMatch(alt -> a.contains(norm(alt))));
    }

    static String norm(String s) {
        return utils.grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT).replace("_", " ")
                .replaceAll("(?<=\\d)\\.(?=\\d{3})", "").replaceAll("(?<=\\d) (?=\\d{3})", "")
                .replaceAll("(?<=\\d),(?=\\d)", ".");
    }

    static List<String> lines(String set) throws Exception {
        return Files.readAllLines(Path.of(SETS + set), StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
    }

    static String shorten(String s) {
        if (s == null) {
            return "(bez odgovora)";
        }
        s = s.replace("\n", " / ");
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
