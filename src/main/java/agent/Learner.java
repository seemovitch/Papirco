package agent;

import agent.AIModel.TrainingExample;
import agent.IntentClassifier.Intent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Kontrolisano ucenje namere: (1) model se pravi iz ugradjenog korpusa + aktivnih lekcija iz dnevnika (rebuildIntent),
// (2) tacnost se meri na regresionom skupu = zlatni (held-out) skup + ranije potvrdjene lekcije (evaluate), i (3) nova
// lekcija se prihvata samo ako model posle nje NIJE losiji na tom skupu (tryLearn) - jedna pogresna potvrda ("Da" na
// pogresno protumacen upit) tako ne moze da pokvari ono sto je vec potvrdjeno kao tacno.
public final class Learner {

    // Najvise koliko puta se jedna lekcija ponovi: sa ~7000 primera u korpusu jedan primer retko promeni odluku Naive
    // Bayes-a, pa se lekcija ponavlja dok model ne odgovori tacno na bas taj upit (vidi teach)
    public static final int MAX_REPEATS = 20;

    private Learner() {
    }

    public record Miss(String text, Intent expected, Intent actual) {
    }

    public record Report(int correct, int total, List<Miss> misses) {
        public double accuracy() {
            return total == 0 ? 1.0 : correct / (double) total;
        }

        public String percent() {
            return String.format(java.util.Locale.ROOT, "%.1f%%", accuracy() * 100);
        }
    }

    // broken = primeri koje je model znao pre lekcije, a posle ne; repeats = koliko puta je lekcija ponovljena;
    // effective = da li model posle lekcije na taj upit odgovara ispravnom namerom (predictIntent)
    public record Decision(boolean accepted, Report before, Report after, List<Miss> broken, int repeats, boolean effective) {
    }

    // Tacnost namere kakvu korisnik vidi (predictIntent: klasifikator + pravilo agregatne reci; bez PromptRouter-a, koji
    // zavisi od ucitanog dokumenta i sablona) na datom skupu
    public static Report evaluate(AIModel model, List<TrainingExample> set) {
        int correct = 0;
        List<Miss> misses = new ArrayList<>();
        for (TrainingExample e : set) {
            Intent actual = model.predictIntent(e.text());
            if (actual == e.intent()) {
                correct++;
            } else {
                misses.add(new Miss(e.text(), e.intent(), actual));
            }
        }
        return new Report(correct, set.size(), misses);
    }

    // Uci lekciju jednom (kao ranije "Da"), pa je ponavlja dok klasifikator ne odgovori tom namerom na taj upit, najvise
    // MAX_REPEATS puta ukupno. Proverava se sam Naive Bayes (bez glasanja po znacenju iz Zorke 1.8) - njega lekcija uci.
    // Deterministicko - isti model i ista lekcija daju isti broj ponavljanja (vidi rebuildIntent).
    public static int teach(AIModel model, TrainingExample lesson) {
        int repeats = 0;
        do {
            model.train(List.of(lesson));
            repeats++;
        } while (repeats < MAX_REPEATS && model.scoreIntents(lesson.text()).best() != lesson.intent());
        return repeats;
    }

    // Isproba lekciju na KOPIJI modela; ako kopija na regresionom skupu ima bar onoliko tacnih koliko i pre, lekcija se
    // uci i u pravom modelu (accepted), inace pravi model ostaje netaknut. Primeri istog teksta kao lekcija se izuzimaju
    // iz skupa - nova odluka korisnika o tom upitu zamenjuje stariju, ne "kvari" je.
    public static Decision tryLearn(AIModel model, TrainingExample lesson, List<TrainingExample> regressionSet) {
        String lessonKey = LearningLog.key(lesson.text());
        List<TrainingExample> set = regressionSet.stream()
                .filter(e -> !LearningLog.key(e.text()).equals(lessonKey)).toList();
        Report before = evaluate(model, set);
        AIModel candidate = model.copy();
        int repeats = teach(candidate, lesson);
        boolean effective = candidate.predictIntent(lesson.text()) == lesson.intent();
        Report after = evaluate(candidate, set);

        Set<String> missedBefore = new HashSet<>();
        before.misses().forEach(m -> missedBefore.add(m.text()));
        List<Miss> broken = after.misses().stream().filter(m -> !missedBefore.contains(m.text())).toList();

        boolean accepted = after.correct() >= before.correct();
        if (accepted) {
            teach(model, lesson);
        }
        return new Decision(accepted, before, after, broken, repeats, effective);
    }

    // Model namere od nule: ugradjeni korpus, pa aktivne lekcije redom, svaka naucena isto kao kad je data (teach) -
    // entiteti, aliasi i naucene reci se ne diraju
    public static void rebuildIntent(AIModel model, List<TrainingExample> lessons) {
        model.retrainIntent(IntentCorpus.examplesFor(model), IntentCorpus.VERSION);
        for (TrainingExample lesson : lessons) {
            teach(model, lesson);
        }
        model.setLessonsSignature(signature(lessons));
    }

    // Otisak liste lekcija (redosled i namere su bitni, jer rebuildIntent uci redom); null za praznu listu - isto kao kod
    // modela koji nikad nije ucio iz dnevnika
    public static String signature(List<TrainingExample> lessons) {
        if (lessons.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (TrainingExample e : lessons) {
            sb.append(LearningLog.key(e.text())).append('\t').append(e.intent()).append('\n');
        }
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return lessons.size() + ":" + java.util.HexFormat.of().formatHex(hash, 0, 8);
        } catch (java.security.NoSuchAlgorithmException e) {
            return lessons.size() + ":" + sb.toString().hashCode();
        }
    }

    // Regresioni skup: zlatni skup + lekcije iz dnevnika; za isti tekst vazi lekcija (korisnik zna bolje od zlatnog skupa)
    public static List<TrainingExample> regressionSet(List<TrainingExample> lessons) {
        Map<String, TrainingExample> byText = new LinkedHashMap<>();
        for (TrainingExample e : goldenSet()) {
            byText.put(LearningLog.key(e.text()), e);
        }
        for (TrainingExample e : lessons) {
            byText.put(LearningLog.key(e.text()), e);
        }
        return new ArrayList<>(byText.values());
    }

    // ---- Pitanje "Da li je ovo bilo uspesno?" samo kad je model nesiguran (Zorka 1.7) ---------------------------------
    // Prag je izmeren 5-strukom unakrsnom proverom nad korpusom i na zlatnom skupu (README, odeljak 7b): ispod 0.99
    // model pita posle ~9% odgovora na korpusu i ~26% na novim formulacijama, a to obuhvata ~62% odnosno ~80% gresaka.
    // Naive Bayes je preterano samouveren (verovatnoce su skoro uvek blizu 1), pa je prag visok.
    public static final double CONFIDENCE_THRESHOLD = 0.99;

    // Treba pitati kad: klasifikator nije dovoljno siguran, ili je prikazanu nameru odredilo pravilo suprotno klasifikatoru
    // (pravilo i model se ne slazu), ili upit nema nijednu rec koju model zna
    public static boolean needsConfirmation(AIModel model, String prompt, Intent shownIntent) {
        AIModel.IntentScores scores = model.scoreIntents(prompt);
        return scores.known() == 0 || scores.best() != shownIntent || scores.confidence() < CONFIDENCE_THRESHOLD;
    }

    // ---- Prepoznavanje kolone iz upita (Zorka 1.8) ---------------------------------------------------------------------

    // Tabele skupova kolona (dev-columns.tsv, golden-columns.tsv): R = radnici, U = uplate, S = skole, K = kupci
    static final Map<String, List<String>> COLUMN_TABLES = Map.of(
            "R", List.of("Ime", "Prezime", "Grad", "Adresa", "Plata", "Telefon", "Email", "Datum rođenja", "Pozicija", "Zaposlen"),
            "U", List.of("Uplatilac", "Primalac", "Iznos", "Svrha uplate", "Datum uplate", "Mesto uplate"),
            "S", List.of("Naziv škole", "Direktor", "Opština", "Broj učenika", "Budžet"),
            "K", List.of("Kupac", "Adresa isporuke", "Kontakt telefon", "Mejl", "Ukupna cena", "Datum porudžbine"));

    public record ColumnExample(String table, String query, String expected) {
    }

    public record ColumnReport(int correct, int total, List<String> mistakes) {
        public String percent() {
            return String.format(java.util.Locale.ROOT, "%.1f%%", total == 0 ? 100.0 : correct * 100.0 / total);
        }
    }

    // Da li je za svaki upit izabrana tacno ocekivana kolona (prvi izbor HeaderResolver-a; prazno = nijedna)
    public static ColumnReport evaluateColumns(AIModel model, List<ColumnExample> set) {
        int correct = 0;
        List<String> mistakes = new ArrayList<>();
        for (ColumnExample e : set) {
            List<String> headers = COLUMN_TABLES.get(e.table());
            List<Integer> chosen = HeaderResolver.resolve(e.query(), headers, null, c -> true, model.semanticVectors());
            String got = chosen.isEmpty() ? "" : headers.get(chosen.get(0));
            if (got.equals(e.expected())) {
                correct++;
            } else {
                mistakes.add("\"" + e.query() + "\" → " + (got.isEmpty() ? "nijedna" : got) + " (treba "
                        + (e.expected().isEmpty() ? "nijedna" : e.expected()) + ")");
            }
        }
        return new ColumnReport(correct, set.size(), mistakes);
    }

    // Zlatni (test) skup kolona - napisan POSLE razvoja, na njemu se nista ne podesava
    public static List<ColumnExample> goldenColumnSet() {
        return columnSet("/training/golden-columns.tsv");
    }

    // Razvojni skup kolona - na njemu je razvijano biranje kolone po znacenju
    public static List<ColumnExample> devColumnSet() {
        return columnSet("/training/dev-columns.tsv");
    }

    private static List<ColumnExample> columnSet(String resource) {
        List<ColumnExample> list = new ArrayList<>();
        for (String line : resourceLines(resource)) {
            if (line.startsWith("#") || line.isBlank()) {
                continue;
            }
            String[] f = line.split("\t", -1);
            if (f.length >= 2 && COLUMN_TABLES.containsKey(f[0].trim())) {
                list.add(new ColumnExample(f[0].trim(), f[1].trim(), f.length > 2 ? f[2].trim() : ""));
            }
        }
        return list;
    }

    // ---- Entiteti ----------------------------------------------------------------------------------------------------

    public record EntityExample(String text, List<String> entities) {
    }

    // Po reci: tp = tacno prepoznat entitet, fp = rec pogresno proglasena entitetom, fn = propusten entitet
    public record EntityReport(int tp, int fp, int fn, List<String> mistakes) {
        public double precision() {
            return tp + fp == 0 ? 1.0 : tp / (double) (tp + fp);
        }

        public double recall() {
            return tp + fn == 0 ? 1.0 : tp / (double) (tp + fn);
        }

        public double f1() {
            double p = precision();
            double r = recall();
            return p + r == 0 ? 0 : 2 * p * r / (p + r);
        }

        public String summary() {
            return String.format(java.util.Locale.ROOT, "preciznost %.1f%%, odziv %.1f%%, F1 %.1f%%",
                    precision() * 100, recall() * 100, f1() * 100);
        }
    }

    public static EntityReport evaluateEntities(AIModel model, List<EntityExample> set) {
        int tp = 0;
        int fp = 0;
        int fn = 0;
        List<String> mistakes = new ArrayList<>();
        for (EntityExample e : set) {
            List<String> expected = new ArrayList<>();
            e.entities().forEach(w -> expected.add(w.toLowerCase(java.util.Locale.ROOT)));
            List<String> found = new ArrayList<>();
            model.extractEntities(e.text()).forEach(w -> found.add(w.toLowerCase(java.util.Locale.ROOT)));
            List<String> remaining = new ArrayList<>(expected);
            List<String> extra = new ArrayList<>();
            for (String w : found) {
                if (remaining.remove(w)) {
                    tp++;
                } else {
                    fp++;
                    extra.add(w);
                }
            }
            fn += remaining.size();
            if (!extra.isEmpty() || !remaining.isEmpty()) {
                mistakes.add("\"" + e.text() + "\"" + (remaining.isEmpty() ? "" : " propušteno " + remaining)
                        + (extra.isEmpty() ? "" : " višak " + extra));
            }
        }
        return new EntityReport(tp, fp, fn, mistakes);
    }

    // Zlatni skup entiteta (resources/training/golden-entity.tsv, linija = recenica<TAB>entiteti razdvojeni razmakom)
    public static List<EntityExample> goldenEntitySet() {
        List<EntityExample> list = new ArrayList<>();
        for (String line : resourceLines("/training/golden-entity.tsv")) {
            int tab = line.indexOf('\t');
            if (line.startsWith("#") || line.isBlank()) {
                continue;
            }
            String text = tab < 0 ? line.trim() : line.substring(0, tab).trim();
            String ents = tab < 0 ? "" : line.substring(tab + 1).trim();
            list.add(new EntityExample(text, ents.isEmpty() ? List.of() : List.of(ents.split("\\s+"))));
        }
        return list;
    }

    private static List<String> resourceLines(String resource) {
        List<String> lines = new ArrayList<>();
        try (InputStream in = Learner.class.getResourceAsStream(resource)) {
            if (in != null) {
                new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines().forEach(lines::add);
            }
        } catch (IOException e) {
            // bez resursa - prazan skup
        }
        return lines;
    }

    // Zlatni skup (resources/training/golden-intent.tsv, linija = NAMERA<TAB>tekst, # = komentar)
    public static List<TrainingExample> goldenSet() {
        List<TrainingExample> list = new ArrayList<>();
        try (InputStream in = Learner.class.getResourceAsStream("/training/golden-intent.tsv")) {
            if (in == null) {
                return list;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (line.startsWith("#") || tab <= 0) {
                    continue;
                }
                try {
                    list.add(new TrainingExample(line.substring(tab + 1).trim(), Intent.valueOf(line.substring(0, tab).trim())));
                } catch (IllegalArgumentException ignored) {
                    // nepoznata namera - red se preskace
                }
            }
        } catch (IOException e) {
            // bez resursa nema zlatnog skupa - regresioni skup su samo lekcije
        }
        return list;
    }
}
