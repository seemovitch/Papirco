package agent;

import agent.IntentClassifier.Intent;
import model.DocumentData;
import model.FormTemplate;
import model.TableData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptRouterTest {

    private static AIModel model;
    private static PromptRouter router;
    private static DocumentData people;

    @BeforeAll
    static void setUp() {
        model = new AIModel();
        model.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        model.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        router = new PromptRouter(model);
        people = new DocumentData(new ArrayList<>(List.of(new TableData(List.of("Ime", "Prezime", "Grad"),
                List.of(List.of("Ana", "Anic", "Beograd"), List.of("Bora", "Boric", "Nis"))))), "");
    }

    @Test
    void everyMergeExampleOfTheCorpusIsStillAMergeRequest() {
        for (AIModel.TrainingExample e : IntentCorpus.examples()) {
            if (e.intent() == Intent.MERGE_DOCUMENTS) {
                assertTrue(PromptRouter.isMergeFormsRequest(e.text()), e.text());
            }
        }
    }

    @Test
    void noQuestionOrFillExampleOfTheCorpusIsAMergeRequest() {
        for (AIModel.TrainingExample e : IntentCorpus.examples()) {
            if (e.intent() == Intent.EXTRACT_INFORMATION || e.intent() == Intent.FILL_FORM) {
                assertFalse(PromptRouter.isMergeFormsRequest(e.text()), e.text());
            }
        }
    }

    @Test
    void exportingASearchIsNotMerging() {
        assertFalse(PromptRouter.isMergeFormsRequest("izvuci podatke iz dokumenta u excel"));
        assertFalse(PromptRouter.isMergeFormsRequest("izvezi sve iz Beograda iz ovog fajla u excel"));
        assertFalse(PromptRouter.isMergeFormsRequest("sastavi spisak svih iz Beograda u excel"));
        assertTrue(PromptRouter.isMergeFormsRequest("spoji ove dokumente u excel"));
        assertTrue(PromptRouter.isMergeFormsRequest("napravi excel od ovih obrazaca"));
        assertTrue(PromptRouter.isMergeFormsRequest("prebaci sve prikačene fajlove u xlsx"));
    }

    @Test
    void ordinaryWordsAreNotFillVerbs() {
        for (String w : List.of("popust", "popusta", "sastanak", "izrazi", "izdanje", "spreman", "spremna")) {
            assertFalse(PromptRouter.isFillVerb(w, Set.of()), w);
        }
        for (String w : List.of("popuni", "popuny", "napravi", "narpavi", "spremi", "sastavi", "izdaj", "stampaj")) {
            assertTrue(PromptRouter.isFillVerb(w, Set.of()), w);
        }
        assertTrue(PromptRouter.isFormObject("obrazac", Set.of()));
        assertTrue(PromptRouter.isFormObject("obrasca", Set.of()));
    }

    @Test
    void questionWithDiscountIsAQuestionNotAFormRequest() {
        FormTemplate template = new FormTemplate("x.pdf", List.of("ime"));
        assertEquals(PromptRouter.Route.ANSWER_QUESTION, router.route(people, template, "x", List.of(), "Koliki je popust za Anu?"));
        assertEquals(PromptRouter.Route.FILL_TEMPLATE, router.route(people, template, "x", List.of(), "Napravi obrazac za Anu Anic"));
    }

    @Test
    void recognizesPromptsTheAssistantCannotDo() {
        assertFalse(router.looksActionable("napiši mi pesmu"));
        assertFalse(router.looksActionable("zdravo"));
        assertTrue(router.looksActionable("Ko je iz Beograda?"));
        assertTrue(router.looksActionable("Napravi uplatnicu za Luku Jovanovića"));
        assertTrue(router.looksActionable("Dodaj Petra Petrovića iz Niša"));
        assertTrue(router.looksActionable("prosek plata"));
    }
}
