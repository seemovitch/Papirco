package agent;

import llm.DocumentAssistant;
import llm.LlmClient;
import llm.LlmServer;
import llm.LlmTier;
import model.DocumentData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Zorka 3.0: pitanja o tekstu dokumenta i sazeci (training/qwen-docs/*.txt, qwen-doc-questions.tsv, qwen-doc-summaries.tsv)
// Nacini: Z = Zorka 2.0 sama (pretraga teksta), Q = Qwen sam, ZQ = Zorka pa Qwen kad Zorka odustane, QZ = Qwen pa Zorka.
// Pokretanje (iz foldera projekta): java -cp "target/test-classes;target/classes;<biblioteke>" agent.DocEval [hugo-mini|zorka-3.0|zorka-mega] [-v]
public final class DocEval {

    static final String DIR = "src/main/resources/training/";

    public static void main(String[] args) throws Exception {
        boolean verbose = List.of(args).contains("-v");
        LlmTier tier = LlmTier.ZORKA_3;
        for (String a : args) {
            for (LlmTier t : LlmTier.values()) {
                if (t.fileName().startsWith(a.toLowerCase(Locale.ROOT))) {
                    tier = t;
                }
            }
        }
        AIModel zorka = AIModel.load("models/zorka-2.0.bin");
        LlmServer server = new LlmServer(Path.of("llm"));
        if (!server.available(tier)) {
            System.out.println(server.missingDescription(tier));
            return;
        }
        long t0 = System.nanoTime();
        server.start(tier);
        System.out.printf("%s (%s) pokrenut za %.1f s%n", tier.displayName(), tier.baseModel(), (System.nanoTime() - t0) / 1e9);
        DocumentAssistant docs = new DocumentAssistant(server, new LlmClient(Duration.ofSeconds(300)));
        try {
            questions(zorka, docs, tier, verbose, "qwen-doc-questions.tsv");
            questions(zorka, docs, tier, verbose, "qwen-doc-heldout.tsv");
            summaries(docs, tier);
        } finally {
            server.stop();
        }
    }

    static String text(String doc) throws Exception {
        return Files.readString(Path.of(DIR + "qwen-docs/" + doc + ".txt"), StandardCharsets.UTF_8);
    }

    static void questions(AIModel zorka, DocumentAssistant docs, LlmTier tier, boolean verbose, String set) throws Exception {
        int n = 0, z = 0, q = 0, zq = 0, qz = 0, answeredWrong = 0;
        long millis = 0;
        for (String line : lines(set)) {
            String[] p = line.split("\t");
            String text = text(p[0]);
            DocumentData d = new DocumentData(new ArrayList<>(), text);
            boolean unknown = p[2].equals("NEPOZNATO");
            n++;
            String za = QwenEval.zorkaAnswer(zorka, d, p[1]);
            long t0 = System.nanoTime();
            DocumentAssistant.TextAnswer ta = docs.ask(text, p[1], tier.contextTokens());
            millis += (System.nanoTime() - t0) / 1_000_000;
            String qa = ta == null ? null : ta.answer();
            boolean zOk = ok(za, p[2], unknown);
            boolean qOk = ok(qa, p[2], unknown);
            boolean zqOk = ok(za != null ? za : qa, p[2], unknown);
            boolean qzOk = ok(qa != null ? qa : za, p[2], unknown);
            z += zOk ? 1 : 0;
            q += qOk ? 1 : 0;
            zq += zqOk ? 1 : 0;
            qz += qzOk ? 1 : 0;
            if (qa != null && !qOk) {
                answeredWrong++;
            }
            if (verbose || !qOk) {
                System.out.println((qOk ? "OK   " : "MISS ") + p[0] + " | " + p[1] + "   očekivano: " + p[2]
                        + "\n      Qwen:  " + (qa == null ? "(nema odgovora)" : qa + "   [citat: " + ta.quote() + "]")
                        + "\n      Zorka: " + QwenEval.shorten(za));
            }
        }
        System.out.printf("== " + set + " (%d)   Z %d/%d   Q %d/%d   ZQ %d/%d   QZ %d/%d   (Qwen pogrešno odgovorio: %d, prosečno %d ms)%n",
                n, z, n, q, n, zq, n, qz, n, answeredWrong, millis / Math.max(1, n));
    }

    static void summaries(DocumentAssistant docs, LlmTier tier) throws Exception {
        int n = 0, ok = 0, clean = 0;
        long millis = 0;
        for (String line : lines("qwen-doc-summaries.tsv")) {
            String[] p = line.split("\t");
            String text = text(p[0]);
            long t0 = System.nanoTime();
            String s = docs.summarize(text, tier.contextTokens());
            millis += (System.nanoTime() - t0) / 1_000_000;
            n++;
            boolean hasFacts = s != null && ok(s, p[1], false);
            boolean noInvented = s != null && llmMissing(text, s).isEmpty();
            ok += hasFacts ? 1 : 0;
            clean += noInvented ? 1 : 0;
            System.out.println((hasFacts && noInvented ? "OK   " : "MISS ") + p[0] + "   činjenice: " + p[1]
                    + (noInvented ? "" : "   IZMIŠLJENI BROJEVI: " + llmMissing(text, s))
                    + "\n      " + (s == null ? "(nema sažetka)" : s));
        }
        System.out.printf("== sažeci (%d)   sa svim činjenicama %d/%d   bez izmišljenih brojeva %d/%d   (prosečno %d ms)%n",
                n, ok, n, clean, n, millis / Math.max(1, n));
    }

    static java.util.Set<String> llmMissing(String text, String s) {
        try {
            java.lang.reflect.Method m = DocumentAssistant.class.getDeclaredMethod("missingNumbers", String.class, String.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Set<String> r = (java.util.Set<String>) m.invoke(null, text, s);
            return r;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // "a && b" - sve; "a|b" - bilo koja
    static boolean ok(String answer, String expected, boolean unknown) {
        if (unknown) {
            return answer == null;
        }
        if (answer == null) {
            return false;
        }
        String a = QwenEval.norm(answer);
        for (String part : expected.split(" && ")) {
            boolean any = false;
            for (String alt : part.split("\\|")) {
                any |= a.contains(QwenEval.norm(alt));
            }
            if (!any) {
                return false;
            }
        }
        return true;
    }

    static List<String> lines(String set) throws Exception {
        return Files.readAllLines(Path.of(DIR + set), StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
    }
}
