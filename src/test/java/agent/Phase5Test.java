package agent;

import agent.IntentClassifier.Intent;
import model.DocumentData;
import model.TableData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Zorka 1.9: analiticka pitanja uz kontekst podataka (Analytics, DataContext). Mala izborna tabela u formatu RIK, sa
// vrednostima izracunatim rucno, ukljucujuci gresku u podacima (vise glasalih nego upisanih, bez naziva i opstine).
class Phase5Test {

    @TempDir
    Path tmp;

    private AIModel model;
    private DocumentData elections;

    @BeforeEach
    void setUp() {
        model = new AIModel();
        model.setFeatureSet(AIModel.FEATURES_ZORKA_1_9);
        model.retrainIntent(IntentCorpus.examplesFor(model), IntentCorpus.VERSION);
        model.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        model.setDataContext(new DataContext(tmp.resolve("kontekst.tsv")));
        elections = elections();
    }

    // bm_naziv, opstina, okrug_region, upisani, glasali, vazeci, nevazeci, lista_1, lista_2, lista_3
    private static DocumentData elections() {
        List<String> headers = List.of("bm_naziv", "opstina", "okrug_region", "upisani_biraci", "glasali_biraci",
                "vazeci_glasovi", "nevazeci_listici", "lista_1", "lista_2", "lista_3");
        String bg = "Београдски регион/Град Београд";
        String bor = "Регион Јужне и Источне Србије/Борски управни округ";
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("ОШ \"АРНАЈЕВО\"", "Градска општина Барајево", bg, "100", "60", "58", "2", "30", "8", "20"));
        rows.add(List.of("ОШ \"РАВНИ ГАЈ\"", "Градска општина Барајево", bg, "200", "150", "148", "2", "50", "18", "80"));
        rows.add(List.of("ДОМ КУЛТУРЕ", "Кладово", bor, "300", "120", "118", "2", "90", "8", "20"));
        rows.add(List.of("МЕСНА ЗАЈЕДНИЦА", "Кладово", bor, "50", "0", "0", "0", "0", "0", "0"));
        rows.add(List.of("", "", "", "100", "300", "300", "0", "50", "50", "200"));
        return new DocumentData(new ArrayList<>(List.of(new TableData(headers, rows))), "");
    }

    private String ask(String question) {
        model.clearLastInterpretation();
        return model.extract(elections, question);
    }

    @Test
    void countsRowsInARangeForANamedList() {
        // lista_1: 30, 50, 90, 0, 50 -> izmedju 30 i 90 su cetiri reda
        String answer = ask("Na koliko mesta je glasalo izmedju 30 i 90 ljudi za listu Aleksandar Vucic?");
        assertTrue(answer.contains("Broj biračkih mesta gde je lista_1 (Aleksandar Vučić) između 30 i 90: 4 (od 5)"), answer);
        assertTrue(model.lastInterpretation().describe().contains("brojanje"), model.lastInterpretation().describe());
    }

    @Test
    void winsAreCountedAgainstTheOtherLists() {
        // lista_1 ima najvise glasova u 1. i 3. redu; 4. red nema glasova
        String answer = ask("Na koliko mesta je lista Aleksandar Vucic pobedila?");
        assertTrue(answer.contains("na 2 od 4 biračkih mesta"), answer);
    }

    @Test
    void shareIsComputedFromAllListVotes() {
        // 220 od 624 glasa za liste
        String answer = ask("Koliki procenat glasova je osvojio Aleksandar Vucic?");
        assertTrue(answer.contains("220 od 624 glasova = 35,26%"), answer);
    }

    @Test
    void turnoutIsARatioOfSumsPerGroupAndBlankGroupsAreSkipped() {
        // Barajevo (60+150)/(100+200) = 70%, Kladovo 120/350 = 34,29%; red bez opstine nije "opstina"
        assertTrue(ask("Na kojoj opstini je izasao najmanji procenat glasaca?").contains("Kladovo - 34,29%"));
        String best = ask("U kojoj opstini je najveca izlaznost?");
        assertTrue(best.contains("Gradska opština Barajevo - 70,00%"), best);
    }

    @Test
    void impossibleTurnoutIsLeftOutAndReported() {
        // red sa 300 glasalih od 100 upisanih (300%) ne sme da bude "najveca izlaznost", ali se navodi
        String answer = ask("Koje biracko mesto ima najvecu izlaznost u procentima?");
        assertTrue(answer.contains("Izostavljeno 1"), answer);
        assertTrue(answer.contains("OŠ \"RAVNI GAJ\" - 75,00%"), answer);
    }

    @Test
    void answersFollowTheScriptOfTheQuestion() {
        assertTrue(ask("Koje je najvece biracko mesto?").contains("DOM KULTURE"));
        assertTrue(ask("Које је највеће бирачко место?").contains("ДОМ КУЛТУРЕ"));
    }

    @Test
    void rankingOrdinalDifferenceAndZero() {
        String rank = ask("Daj mi rang listu svih lista");
        assertTrue(rank.indexOf("lista_3") < rank.indexOf("lista_1") && rank.indexOf("lista_1") < rank.indexOf("lista_2"), rank);
        assertTrue(ask("Ko je drugi po broju glasova?").contains("2. po broju glasova: lista_1"));
        assertTrue(ask("Kolika je razlika izmedju lista_1 i lista_3?").contains("Razlika: -100 glasova"));
        assertTrue(ask("Na koliko birackih mesta niko nije glasao?").contains(": 1 (od 5)"));
    }

    @Test
    void groupFilterAndComparisonWithTheWholeTable() {
        String answer = ask("Kolika je izlaznost u Barajevu u odnosu na celu tabelu?");
        assertTrue(answer.contains("70,00%"), answer);
        assertTrue(answer.contains("Cela tabela: 84,00%"), answer);
        assertTrue(ask("Koja lista je bila prva u opstini Kladovo?").contains("Pobednik (opstina = Kladovo): lista_1"));
    }

    // "U kom okrugu je DOBIO najvise glasova?" - bez subjekta: odnosi se na listu iz prethodnog pitanja
    @Test
    void followUpQuestionUsesTheSubjectOfThePreviousOne() {
        ask("Koliki procenat glasova je osvojio Aleksandar Vucic?");
        assertEquals("lista_1", model.conversationSubject());
        String answer = ask("U kom okrugu je dobio najveci broj glasova?");
        // Borski okrug 90 > Beograd 80
        assertTrue(answer.contains("Borski upravni okrug - 90"), answer);
    }

    // Novo ime posle pitanja o nekom drugom nije "on" iz prethodnog pitanja (nadjeno u prozoru: posle pitanja o Vucicu,
    // "Koliki procenat je osvojio Dragan Djilas?" je vracalo Vucicev procenat)
    @Test
    void anUnknownNameIsNotReplacedByThePreviousSubject() {
        ask("Koliki procenat glasova je osvojio Aleksandar Vucic?");
        assertEquals("lista_1", model.conversationSubject());
        String answer = ask("Koliki procenat glasova je osvojio Dragan Djilas?");
        assertTrue(answer.contains("Ne znam koja kolona je „Dragan Djilas”"), answer);
        assertTrue(ask("Na koliko mesta je pobedio Dragan Djilas?").contains("Ne znam koja kolona je „Dragan Djilas”"));
    }

    // Nepoznato ime -> agent pita; posle "lista_3 je Dragan Djilas" zna ga i pamti u kontekst.tsv
    @Test
    void unknownNamesAreLearnedFromAStatement() {
        assertTrue(ask("Koliki procenat glasova je osvojio Dragan Djilas?").contains("Ne znam koja kolona je „Dragan Djilas”"));
        String reply = model.learnContextStatement(elections, "lista_3 je Dragan Djilas");
        assertNotNull(reply);
        assertTrue(reply.contains("lista_3"), reply);
        assertTrue(ask("Koliki procenat glasova je osvojio Dragan Djilas?").contains("320 od 624 glasova = 51,28%"));
        List<DataContext.Concept> reloaded = new DataContext(tmp.resolve("kontekst.tsv")).learned();
        assertEquals(1, reloaded.size());
        assertEquals("Dragan Djilas", reloaded.get(0).label());

        // definicija nove izracunate mere
        assertNotNull(model.learnContextStatement(elections, "aktivnost je glasali_biraci / upisani_biraci"));
        assertTrue(ask("Kolika je aktivnost u Kladovu?").contains("34,29%"));
        // obicna izjava o podacima nije ucenje konteksta
        assertNull(model.learnContextStatement(elections, "Marko je iz Beograda"));
        assertNull(model.learnContextStatement(elections, "lista_1 je 500"));
    }

    // Tabela bez konteksta: analitika uzima samo brojanje, sortiranje i prosek/zbir po grupi; ostalo je kao do sada
    @Test
    void ordinaryTablesKeepTheirAnswersExceptCountsAndGroupAverages() {
        DocumentData people = people();
        List<List<String>> rows = people.getTables().get(0).getRows();
        long over = rows.stream().filter(r -> Integer.parseInt(r.get(4)) > 100000).count();
        String count = model.extract(people, "Koliko zaposlenih ima platu vecu od 100000?");
        assertTrue(count.startsWith("Broj redova gde je Plata veće od 100000: " + over + " (od 30)"), count);

        double sum = 0;
        int n = 0;
        for (List<String> r : rows) {
            if (r.get(1).equals("Beograd")) {
                sum += Integer.parseInt(r.get(4));
                n++;
            }
        }
        String avg = model.extract(people, "Prosek plata po gradovima");
        assertTrue(avg.contains("Grad: Beograd, prosek: Plata: " + Analytics.fmtInt(sum / n)), avg);

        assertFalse(model.isAnalyticQuery(people, "iz kog grada je Vladimir"));
        assertFalse(model.isAnalyticQuery(people, "U kom gradu je najveca plata?"));
        assertFalse(model.isAnalyticQuery(people, "Ko ima najvecu platu?"));
        assertFalse(model.isAnalyticQuery(people, "broj učenika u školi Kralj Petar"));
    }

    // Stariji modeli (bez obelezja ANALYTICS) rade kao i pre
    @Test
    void olderModelsDoNotUseAnalytics() {
        AIModel old = new AIModel();
        old.setFeatureSet(AIModel.FEATURES_ZORKA_1_8);
        old.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        assertFalse(old.isAnalyticQuery(elections, "Koliki procenat glasova je osvojio Aleksandar Vucic?"));
        assertNotEquals(ask("Koliki procenat glasova je osvojio Aleksandar Vucic?"),
                old.extract(elections, "Koliki procenat glasova je osvojio Aleksandar Vucic?"));
        assertNull(old.learnContextStatement(elections, "lista_3 je Dragan Djilas"));
        assertEquals(IntentCorpus.examples().size(), IntentCorpus.examplesFor(old).size());
    }

    // Isporuceni Zorka 1.9: namera je ista kao kod 1.8 na zlatnom skupu, a analiticka pitanja (i neprimecena) nikad nisu
    // "popuni obrazac" - u prozoru bi to moglo da doda red u tabelu umesto da odgovori
    @Test
    void shippedModelRoutesAnalyticQuestionsAsQuestions() throws Exception {
        AIModel shipped = AIModel.load("models/zorka-1.9.bin");
        assertEquals(AIModel.FEATURES_ZORKA_1_9, shipped.getFeatureSet());
        assertTrue(Learner.evaluate(shipped, Learner.goldenSet()).correct() >= 48);
        for (String set : List.of("analytics-questions", "heldout-analytics", "heldout2-analytics")) {
            for (String question : questions(set)) {
                Intent intent = shipped.classify(question);
                assertTrue(intent == Intent.AGGREGATE_QUERY || intent == Intent.EXTRACT_INFORMATION, question + " -> " + intent);
            }
        }
    }

    // Skupovi pitanja su odvojeni: nijedno test pitanje nije medju primerima za trening namere
    @Test
    void heldOutQuestionsAreNotTrainingExamples() throws Exception {
        List<String> training = IntentCorpus.analyticsExamples().stream().map(e -> LearningLog.key(e.text())).toList();
        for (String set : List.of("heldout-analytics", "heldout2-analytics")) {
            for (String question : questions(set)) {
                assertFalse(training.contains(LearningLog.key(question)), question);
            }
        }
        assertEquals(12, questions("analytics-questions").size());
        assertEquals(30, questions("heldout-analytics").size());
        assertEquals(20, questions("heldout2-analytics").size());
    }

    private static List<String> questions(String set) throws Exception {
        List<String> out = new ArrayList<>();
        try (InputStream in = Phase5Test.class.getResourceAsStream("/training/" + set + ".tsv")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    out.add(line.split("\t")[0]);
                }
            }
        }
        return out;
    }

    private static DocumentData people() {
        Random r = new Random(5);
        List<String> headers = List.of("Ime", "Grad", "Godine", "Staž", "Plata", "Bonus");
        String[] cities = {"Beograd", "Niš", "Novi Sad"};
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            rows.add(List.of("Osoba" + i, cities[i % 3], String.valueOf(25 + r.nextInt(35)), String.valueOf(1 + r.nextInt(30)),
                    String.valueOf(60000 + r.nextInt(100) * 1000), String.valueOf(r.nextInt(20) * 1000)));
        }
        return new DocumentData(new ArrayList<>(List.of(new TableData(headers, rows))), "");
    }
}
