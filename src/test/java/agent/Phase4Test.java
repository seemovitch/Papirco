package agent;

import model.DocumentData;
import model.TableData;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Zorka 1.8: sopstveni vektori reci (trenirani samo nad tekstom projekta) i njihova upotreba
class Phase4Test {

    // Isporuceni fajl vektora je tacno ono sto trening daje iz teksta projekta - niceg tudjeg u njemu nema, i svako
    // moze da ga ponovo napravi (java agent.VectorTrainer)
    @Test
    void bundledVectorsAreReproducibleFromTheProjectText() throws Exception {
        WordVectors trained = VectorTrainer.train(VectorTrainer.corpus(), new Random(VectorTrainer.SEED));
        ByteArrayOutputStream fresh = new ByteArrayOutputStream();
        trained.write(fresh);
        byte[] bundled;
        try (InputStream in = WordVectors.class.getResourceAsStream(WordVectors.RESOURCE)) {
            assertNotNull(in, "fali " + WordVectors.RESOURCE);
            bundled = in.readAllBytes();
        }
        assertArrayEquals(bundled, fresh.toByteArray());
    }

    @Test
    void wordsWithTheSameMeaningAreClose() {
        WordVectors v = WordVectors.bundled();
        assertNotNull(v);
        assertTrue(v.similarity("zarada", "plata") > 0.6, "zarada~plata");
        assertTrue(v.similarity("zarada", "plata") > v.similarity("zarada", "adresa") + 0.3);
        assertTrue(v.similarity("razlog", "svrha") > v.similarity("razlog", "telefon") + 0.3);
        // oblik koji nije u recniku dobija vektor iz delova reci
        assertNotNull(v.vector("zaradama"));
        assertTrue(v.similarity("zaradama", "zarada") > 0.5);
    }

    // Test skupovi nisu deo teksta za trening vektora
    @Test
    void testSetsAreHeldOutFromTheVectorTrainingText() throws Exception {
        Set<String> training = new HashSet<>();
        for (List<String> sentence : VectorTrainer.corpus()) {
            training.add(String.join(" ", sentence));
        }
        for (Learner.ColumnExample e : Learner.goldenColumnSet()) {
            assertFalse(training.contains(String.join(" ", WordVectors.key(e.query()).split("[^\\p{L}\\p{N}]+"))), e.query());
        }
        for (String[] e : aggregateSet()) {
            assertFalse(training.contains(String.join(" ", WordVectors.key(e[1]).split("[^\\p{L}\\p{N}]+"))), e[1]);
        }
    }

    // Brojna kolona za agregat/opseg ("prosecna zarada" -> Plata, iako je prva brojna kolona Godine) - izmereno pri
    // uvodjenju: Zorka 1.7 10/17, Zorka 1.8 12/17 (README, odeljak 7d)
    @Test
    void aggregatesFindTheNumericColumnByMeaning() throws Exception {
        int plain = aggregateScore(AIModel.FEATURES_ZORKA_1_7);
        int semantic = aggregateScore(AIModel.FEATURES_ZORKA_1_8);
        assertTrue(plain >= 10, "Zorka 1.7: " + plain);
        assertTrue(semantic >= 12, "Zorka 1.8: " + semantic);
    }

    @Test
    void semanticVotingImprovesIntentOnTheGoldenSet() {
        AIModel model = new AIModel();
        model.setFeatureSet(AIModel.FEATURES_ZORKA_1_8);
        Learner.rebuildIntent(model, List.of());
        Learner.Report report = Learner.evaluate(model, Learner.goldenSet());
        assertTrue(report.correct() >= 48, report.correct() + "/50 " + report.misses());
    }

    // Biranje kolone po znacenju je samo rezerva: gde reci, padezi i sinonimi vec nadju kolonu, odgovor je isti
    @Test
    void meaningNeverOverridesAColumnFoundByWords() {
        WordVectors v = WordVectors.bundled();
        List<Learner.ColumnExample> all = new ArrayList<>(Learner.devColumnSet());
        all.addAll(Learner.goldenColumnSet());
        for (Learner.ColumnExample e : all) {
            List<String> headers = Learner.COLUMN_TABLES.get(e.table());
            List<Integer> lexical = HeaderResolver.resolve(e.query(), headers, null, c -> true);
            if (!lexical.isEmpty()) {
                assertEquals(lexical, HeaderResolver.resolve(e.query(), headers, null, c -> true, v), e.query());
            }
        }
    }

    // Broj racuna je oznaka, ne kolicina novca - "najmanja uplata" ne sme da se racuna nad njim
    @Test
    void accountNumberIsNotAnAmount() {
        AIModel model = new AIModel();
        model.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        assertEquals("Iznos", model.interpret(table("U"), "najmanja uplata").aggregateColumn());
        DocumentData invoices = new DocumentData(new ArrayList<>(List.of(new TableData(List.of("Kupac", "Iznos računa"),
                List.of(List.of("Ana", "1200"), List.of("Bora", "800"))))), "");
        assertEquals("Iznos računa", model.interpret(invoices, "najveći račun").aggregateColumn());
    }

    private static int aggregateScore(int features) throws Exception {
        AIModel model = new AIModel();
        model.setFeatureSet(features);
        model.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        model.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        int ok = 0;
        for (String[] e : aggregateSet()) {
            ParsedQuery p = model.interpret(table(e[0]), e[1]);
            String col = p.aggregateColumn() != null ? p.aggregateColumn() : p.range() != null ? p.range().column() : "";
            if (col.equals(e[2])) {
                ok++;
            }
        }
        return ok;
    }

    private static List<String[]> aggregateSet() throws Exception {
        List<String[]> set = new ArrayList<>();
        try (InputStream in = Phase4Test.class.getResourceAsStream("/training/golden-aggregates.tsv")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.startsWith("#") && !line.isBlank()) {
                    set.add(line.split("\t"));
                }
            }
        }
        assertEquals(17, set.size());
        return set;
    }

    private static DocumentData table(String name) {
        Random r = new Random(5);
        List<String> headers;
        List<List<String>> rows = new ArrayList<>();
        if (name.equals("R")) {
            headers = List.of("Ime", "Grad", "Godine", "Staž", "Plata", "Bonus");
            String[] cities = {"Beograd", "Niš", "Novi Sad"};
            for (int i = 0; i < 30; i++) {
                rows.add(List.of("Osoba" + i, cities[i % 3], String.valueOf(25 + r.nextInt(35)), String.valueOf(1 + r.nextInt(30)),
                        String.valueOf(60000 + r.nextInt(100) * 1000), String.valueOf(r.nextInt(20) * 1000)));
            }
        } else {
            headers = List.of("Uplatilac", "Broj računa", "Iznos", "Provizija");
            for (int i = 0; i < 30; i++) {
                rows.add(List.of("Osoba" + i, String.valueOf(160000000 + i), String.valueOf(500 + r.nextInt(100) * 100),
                        String.valueOf(10 + r.nextInt(50))));
            }
        }
        return new DocumentData(new ArrayList<>(List.of(new TableData(headers, rows))), "");
    }
}
