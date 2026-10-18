package agent;

import agent.IntentClassifier.Intent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Zorka 1.7: bogatija obelezja, pitanje samo kad je model nesiguran, karantin za samostalno naucene reci
class Phase2Test {

    private static AIModel plain;
    private static AIModel rich;

    @BeforeAll
    static void setUp() {
        plain = new AIModel();
        Learner.rebuildIntent(plain, List.of());
        plain.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);

        rich = new AIModel();
        rich.setFeatureSet(AIModel.FEATURES_ZORKA_1_7);
        Learner.rebuildIntent(rich, List.of());
        rich.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
    }

    // Regresiona kapija: izmerene vrednosti pri uvodjenju (README, odeljak 7b) ne smeju da padnu
    @Test
    void richerFeaturesBeatPlainWordsOnTheGoldenSets() {
        Learner.Report plainIntent = Learner.evaluate(plain, Learner.goldenSet());
        Learner.Report richIntent = Learner.evaluate(rich, Learner.goldenSet());
        assertTrue(richIntent.correct() >= 47, "namera, Zorka 1.7: " + richIntent.correct() + "/50 " + richIntent.misses());
        assertTrue(richIntent.correct() > plainIntent.correct());

        Learner.EntityReport plainEntities = Learner.evaluateEntities(plain, Learner.goldenEntitySet());
        Learner.EntityReport richEntities = Learner.evaluateEntities(rich, Learner.goldenEntitySet());
        assertTrue(plainEntities.f1() >= 0.95, plainEntities.summary() + " " + plainEntities.mistakes());
        assertTrue(richEntities.f1() >= 0.99, richEntities.summary() + " " + richEntities.mistakes());
    }

    @Test
    void wordEndingsRecognizeUnseenLowercasePlaces() {
        assertEquals(List.of("zrenjaninu"), rich.extractEntities("ko radi u zrenjaninu"));
        assertEquals(List.of("kraljeva"), rich.extractEntities("izdvoj sve iz kraljeva"));
        assertEquals(List.of(), rich.extractEntities("koja je najveća plata"));
    }

    @Test
    void goldenEntitySetIsHeldOutFromTheEntityCorpus() {
        Set<String> corpus = new HashSet<>();
        EntityCorpus.examples().forEach(e -> corpus.add(LearningLog.key(e.text())));
        for (Learner.EntityExample e : Learner.goldenEntitySet()) {
            assertFalse(corpus.contains(LearningLog.key(e.text())), "u korpusu: " + e.text());
        }
    }

    @Test
    void asksOnlyWhenUnsureOrWhenARuleOverrodeTheModel() {
        String clear = "Napravi uplatnicu za Milicu Jovanović";
        assertEquals(Intent.FILL_FORM, rich.classify(clear));
        assertFalse(Learner.needsConfirmation(rich, clear, Intent.FILL_FORM));
        // pravilo je prikazalo drugu nameru od klasifikatora - pita se
        assertTrue(Learner.needsConfirmation(rich, clear, Intent.EXTRACT_INFORMATION));
        // nijedna poznata rec
        assertTrue(Learner.needsConfirmation(rich, "qwxz zzyq", rich.classify("qwxz zzyq")));

        AIModel.IntentScores scores = rich.scoreIntents(clear);
        assertEquals(4, scores.ranked().size());
        assertEquals(1.0, scores.probabilities().stream().mapToDouble(Double::doubleValue).sum(), 1e-9);
    }

    @Test
    void selfLearnedWordsWaitInQuarantine() {
        AIModel model = rich.copy();
        assertFalse(model.observeEntity("Gvozdenović"));
        assertFalse(model.observeEntity("Gvozdenović"));
        assertEquals(2, model.getPendingEntities().get("gvozdenović"));
        assertTrue(model.observeEntity("Gvozdenović"));
        assertTrue(model.getPendingEntities().isEmpty());
        assertTrue(model.extractEntities("pronađi gvozdenović").contains("gvozdenović"));
        assertFalse(model.observeEntity("Gvozdenović"), "vec naucena rec ne ide ponovo u karantin");
    }
}
