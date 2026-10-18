package agent;

import agent.AIModel.TrainingExample;
import agent.IntentClassifier.Intent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LearningLogTest {

    @Test
    void confirmedAndCorrectedPromptsBecomeLessonsAndTheLatestDecisionWins(@TempDir Path dir) throws IOException {
        LearningLog log = new LearningLog(dir.resolve("learning-log.tsv"));
        log.append("Zorka 1.6", "Ko je iz Beograda?", Intent.EXTRACT_INFORMATION, "DA", null, "", "EXTRACT_INFORMATION | Grad=Beograd", LearningLog.Status.AKTIVNO);
        log.append("Zorka 1.6", "napravi\tuplatnicu\nza Anu", Intent.EXTRACT_INFORMATION, "NE", Intent.FILL_FORM, "Pogrešno popunjeno", "", LearningLog.Status.AKTIVNO);
        log.append("Zorka 1.6", "nesto", Intent.FILL_FORM, "NE", null, "Drugo: los izlaz", "", LearningLog.Status.BELESKA);
        log.append("Zorka 1.6", "ko je iz beograda", Intent.EXTRACT_INFORMATION, "NE", Intent.AGGREGATE_QUERY, "", "", LearningLog.Status.ODBIJENO);
        // isti upit (drugo pismo/velika slova) - kasnija odluka zamenjuje raniju
        log.append("Zorka 1.6", "КО ЈЕ ИЗ БЕОГРАДА", Intent.EXTRACT_INFORMATION, "NE", Intent.AGGREGATE_QUERY, "", "", LearningLog.Status.AKTIVNO);

        List<LearningLog.Entry> entries = log.entries();
        assertEquals(5, entries.size());
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), entries.stream().map(LearningLog.Entry::id).toList());
        assertEquals("napravi uplatnicu za Anu", entries.get(1).prompt());

        List<TrainingExample> lessons = log.lessons();
        assertEquals(2, lessons.size());
        assertEquals(new TrainingExample("napravi uplatnicu za Anu", Intent.FILL_FORM), lessons.get(0));
        assertEquals(Intent.AGGREGATE_QUERY, lessons.get(1).intent());
    }

    @Test
    void forgettingRemovesOnlyMatchingActiveLessons(@TempDir Path dir) throws IOException {
        LearningLog log = new LearningLog(dir.resolve("learning-log.tsv"));
        log.append("Zorka 1.6", "Napravi uplatnicu za Anu", Intent.FILL_FORM, "DA", null, "", "", LearningLog.Status.AKTIVNO);
        log.append("Zorka 1.6", "Ko je iz Niša?", Intent.EXTRACT_INFORMATION, "DA", null, "", "", LearningLog.Status.AKTIVNO);

        List<LearningLog.Entry> forgotten = log.forget("UPLATNICU");
        assertEquals(1, forgotten.size());
        assertEquals(List.of(new TrainingExample("Ko je iz Niša?", Intent.EXTRACT_INFORMATION)), log.lessons());
        assertEquals(LearningLog.Status.ZABORAVLJENO, log.entries().get(0).status());
        assertTrue(log.forget("nema toga").isEmpty());
    }

    @Test
    void importsTheOldFeedbackFileOnce(@TempDir Path dir) throws IOException {
        Path feedback = dir.resolve("feedback.tsv");
        Files.write(feedback, List.of(
                "2026-09-29T17:49:05\tZorka 1.3\tEXTRACT_INFORMATION\tDA\t\tIzdvoj sve iz Beograda u eksel",
                "2026-09-29T18:02:45\tZorka 1.3\tFILL_FORM\tNE\tPodaci nisu ispravno uneseni\tNapravi uplatnicu za sve",
                "2026-10-05T03:08:37\tZorka 1.4\tFILL_FORM\tNE\tPogrešno popunjeno: Agregatni upit (prosek/zbir/najveća...)\tprosek uplata"),
                StandardCharsets.UTF_8);
        LearningLog log = new LearningLog(dir.resolve("learning-log.tsv"));
        assertEquals(3, log.importLegacyFeedback(feedback));
        assertEquals(0, log.importLegacyFeedback(feedback));

        assertEquals(List.of(
                new TrainingExample("Izdvoj sve iz Beograda u eksel", Intent.EXTRACT_INFORMATION),
                new TrainingExample("prosek uplata", Intent.AGGREGATE_QUERY)), log.lessons());
        assertEquals(LearningLog.Status.BELESKA, log.entries().get(1).status());
    }
}
