package agent;

import agent.AIModel.TrainingExample;
import agent.IntentClassifier.Intent;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LearnerTest {

    // Regresiona kapija za CI: model treniran ugradjenim korpusom ne sme da padne ispod izmerene tacnosti na zlatnom
    // skupu (44/50 pri uvodjenju skupa, namera kakvu korisnik vidi). Kad se korpus ili model poboljsa, prag se podize.
    @Test
    void corpusModelKeepsItsAccuracyOnTheGoldenSet() {
        AIModel model = new AIModel();
        Learner.rebuildIntent(model, List.of());
        Learner.Report report = Learner.evaluate(model, Learner.goldenSet());
        assertEquals(50, report.total());
        assertTrue(report.correct() >= 44, "tačnost na zlatnom skupu: " + report.correct() + "/50 " + report.misses());
    }

    @Test
    void goldenSetIsHeldOutFromTheTrainingCorpus() {
        Set<String> corpus = new HashSet<>();
        IntentCorpus.examples().forEach(e -> corpus.add(LearningLog.key(e.text())));
        for (TrainingExample e : Learner.goldenSet()) {
            assertFalse(corpus.contains(LearningLog.key(e.text())), "u korpusu: " + e.text());
        }
    }

    // Mali model u kome JEDNA lekcija moze da prevagne - lekcija koja bi pokvarila vec potvrdjen primer se odbija i
    // pravi model ostaje netaknut; bezopasna lekcija se prihvata i uci
    @Test
    void lessonThatBreaksConfirmedExamplesIsRejected() {
        AIModel model = new AIModel();
        model.train(List.of(
                new TrainingExample("pokazi grad", Intent.EXTRACT_INFORMATION),
                new TrainingExample("koji grad", Intent.EXTRACT_INFORMATION),
                new TrainingExample("popuni obrazac", Intent.FILL_FORM),
                new TrainingExample("popuni uplatnicu", Intent.FILL_FORM)));
        List<TrainingExample> confirmed = List.of(new TrainingExample("grad", Intent.EXTRACT_INFORMATION));
        assertEquals(Intent.EXTRACT_INFORMATION, model.classify("grad"));

        TrainingExample poison = new TrainingExample("grad grad grad grad grad", Intent.FILL_FORM);
        Learner.Decision rejected = Learner.tryLearn(model, poison, confirmed);
        assertFalse(rejected.accepted());
        assertEquals(1, rejected.broken().size());
        assertEquals(Intent.EXTRACT_INFORMATION, model.classify("grad"), "odbijena lekcija ne sme da promeni model");

        Learner.Decision accepted = Learner.tryLearn(model, new TrainingExample("popuni nalog", Intent.FILL_FORM), confirmed);
        assertTrue(accepted.accepted());
        assertEquals(Intent.FILL_FORM, model.classify("nalog"));
    }

    @Test
    void signatureTracksWhichLessonsTheModelWasBuiltFrom() {
        TrainingExample a = new TrainingExample("Ko je iz Niša?", Intent.EXTRACT_INFORMATION);
        TrainingExample b = new TrainingExample("napravi uplatnicu", Intent.FILL_FORM);
        assertEquals(null, Learner.signature(List.of()));
        assertEquals(Learner.signature(List.of(a, b)), Learner.signature(List.of(
                new TrainingExample("КО ЈЕ ИЗ НИША", Intent.EXTRACT_INFORMATION), b)));
        assertFalse(Learner.signature(List.of(a, b)).equals(Learner.signature(List.of(b, a))));
        assertFalse(Learner.signature(List.of(a)).equals(Learner.signature(List.of(
                new TrainingExample("Ko je iz Niša?", Intent.AGGREGATE_QUERY)))));

        AIModel model = new AIModel();
        Learner.rebuildIntent(model, List.of(a, b));
        assertEquals(Learner.signature(List.of(a, b)), model.getLessonsSignature());
    }

    @Test
    void rebuildReplaysLessonsOnTopOfTheCorpus() {
        AIModel model = new AIModel();
        String odd = "zorkice odradi onu stvar";
        Learner.rebuildIntent(model, List.of(
                new TrainingExample(odd, Intent.MERGE_DOCUMENTS),
                new TrainingExample(odd, Intent.MERGE_DOCUMENTS),
                new TrainingExample(odd, Intent.MERGE_DOCUMENTS)));
        assertEquals(IntentCorpus.VERSION, model.getIntentCorpusVersion());
        assertEquals(Intent.MERGE_DOCUMENTS, model.classify(odd));
    }
}
