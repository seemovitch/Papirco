package agent;

import model.DocumentData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

// Papirco na engleskom: engleska pitanja nad tabelama sa engleskim nazivima kolona (AutoTables "ZE", "FE", ...).
//   english-questions.tsv - skup za podesavanje (ista pitanja kao auto-questions.tsv)
//   english-heldout.tsv   - napisan pre prevodioca, ne podesava se prema njemu
// Kolone: bez prevoda (engleski zahtev ide pravo Zorki) i sa prevodom (agent.EnglishPrompt).
// Pokretanje: java -cp "target/test-classes;target/classes;<biblioteke>" agent.EnglishEval [-v]
public final class EnglishEval {

    public static void main(String[] args) throws Exception {
        boolean verbose = List.of(args).contains("-v");
        AIModel zorka = AIModel.load("models/zorka-2.0.bin");
        zorka.setDataContext(new DataContext(null));
        for (String set : List.of("english-questions.tsv", "english-heldout.tsv")) {
            int n = 0, raw = 0, tr = 0;
            for (String line : Files.readAllLines(Path.of(QwenEval.SETS, set), StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] p = line.split("\t");
                DocumentData d = AutoTables.doc(p[0]);
                List<String> keys = List.of(p[2].split(" && "));
                String a0 = QwenEval.zorkaAnswer(zorka, d, p[1]);
                String sr = EnglishPrompt.toSerbian(p[1]);
                String a1 = QwenEval.zorkaAnswer(zorka, d, sr);
                boolean g0 = a0 != null && QwenEval.containsAll(a0, keys);
                boolean g1 = a1 != null && QwenEval.containsAll(a1, keys);
                n++;
                raw += g0 ? 1 : 0;
                tr += g1 ? 1 : 0;
                if (verbose || !g1) {
                    System.out.println((g1 ? "+ " : "- ") + p[0] + " " + p[1] + "  ->  " + sr + "\n     očekivano " + keys + "  dobijeno: "
                            + (a1 == null ? "(ništa)" : a1.length() > 220 ? a1.substring(0, 220) + "…" : a1));
                }
            }
            System.out.printf("%s: bez prevoda %d/%d, sa prevodom %d/%d%n%n", set, raw, n, tr, n);
        }
        // srpski skupovi Zorke 2.0 ne smeju da izgube nijedan odgovor (40/40, 29/30, 19/20)
        for (String set : List.of("auto-questions.tsv", "auto-heldout.tsv", "auto-heldout2.tsv")) {
            int n = 0, ok = 0;
            for (String line : Files.readAllLines(Path.of(QwenEval.SETS, set), StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] p = line.split("	");
                String a = QwenEval.zorkaAnswer(zorka, AutoTables.doc(p[0]), p[1]);
                boolean g = a != null && QwenEval.containsAll(a, List.of(p[2].split(" && ")));
                n++;
                ok += g ? 1 : 0;
                if (!g) {
                    System.out.println("- " + p[0] + " " + p[1] + "  dobijeno: " + a);
                }
            }
            System.out.printf("%s (srpski): %d/%d%n", set, ok, n);
        }
    }
}
