package agent;

import llm.LlmAssistant;
import llm.LlmClient;
import llm.LlmServer;
import llm.LlmTier;
import model.DocumentData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

// Papirco na engleskom uz Qwen model, kao u prozoru: Zorka odgovara na prevod (agent.EnglishPrompt); kad odustane,
// Qwen prepise ENGLESKI original za Zorku; ako ni tada ne ume, Qwen komanda nad tabelom (racuna Papirco).
// Skupovi: english-questions.tsv i english-heldout.tsv nad AutoTables "ZE", "FE", ...
// Kolone: Z = Zorka sa prevodom, ZPK = Zorka pa Qwen prepis pa komanda.
// Pokretanje: java -cp "target/test-classes;target/classes;<biblioteke>" agent.EnglishQwenEval [hugo-mini|zorka-3.0|zorka-mega] [-v]
public final class EnglishQwenEval {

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
        utils.I18n.setLanguage(utils.I18n.Lang.EN);
        AIModel zorka = AIModel.load("models/zorka-2.0.bin");
        zorka.setDataContext(new DataContext(null));
        LlmServer server = new LlmServer(Path.of("llm"));
        if (!server.available(tier)) {
            System.out.println(server.missingDescription(tier));
            return;
        }
        server.start(tier);
        LlmAssistant qwen = new LlmAssistant(server, new LlmClient(Duration.ofSeconds(180)));
        System.out.println(tier.displayName() + " (engleski)");
        try {
            for (String set : List.of("english-questions.tsv", "english-heldout.tsv")) {
                int n = 0, z = 0, zpk = 0;
                long t0 = System.nanoTime();
                for (String line : Files.readAllLines(Path.of(QwenEval.SETS, set), StandardCharsets.UTF_8)) {
                    if (line.isBlank() || line.startsWith("#")) {
                        continue;
                    }
                    String[] p = line.split("\t");
                    DocumentData d = AutoTables.doc(p[0]);
                    List<String> keys = List.of(p[2].split(" && "));
                    String a = QwenEval.zorkaAnswer(zorka, d, EnglishPrompt.toSerbian(p[1]));
                    boolean gz = a != null && QwenEval.containsAll(a, keys);
                    String how = "Zorka";
                    if (a == null) {
                        LlmAssistant.Rewrite rw = qwen.rewrite(d, null, null, p[1]);
                        if (rw != null && !rw.unknown()) {
                            a = QwenEval.zorkaAnswer(zorka, d, rw.request());
                            how = "prepis: " + rw.request();
                        }
                        if (a == null) {
                            LlmAssistant.Result r = qwen.answer(d, p[1]);
                            a = r == null ? null : r.answer().description() + " | " + r.answer().text();
                            how = "komanda";
                        }
                    }
                    boolean g = a != null && QwenEval.containsAll(a, keys);
                    n++;
                    z += gz ? 1 : 0;
                    zpk += g ? 1 : 0;
                    if (verbose || !g) {
                        System.out.println((g ? "+ " : "- ") + p[0] + " " + p[1] + "  [" + how + "]\n     očekivano " + keys
                                + "  dobijeno: " + (a == null ? "(ništa)" : a.length() > 200 ? a.substring(0, 200) + "…" : a));
                    }
                }
                System.out.printf("%s: Z %d/%d, ZPK %d/%d (%.0f s)%n%n", set, z, n, zpk, n, (System.nanoTime() - t0) / 1e9);
            }
        } finally {
            server.stop();
            utils.I18n.setLanguage(utils.I18n.Lang.SR);
        }
    }
}
