package agent;

import model.DocumentData;
import model.TableData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryKeywordsTest {

    private static AIModel model;
    private static DocumentData people;

    @BeforeAll
    static void setUp() {
        model = new AIModel();
        model.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        model.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        people = data(List.of("Ime", "Prezime", "Grad", "Plata"),
                List.of("Ana", "Anic", "Beograd", "5000"),
                List.of("Bora", "Boric", "Nis", "15000"),
                List.of("Ceca", "Cecic", "Beograd", "25000"));
    }

    @SafeVarargs
    private static DocumentData data(List<String> headers, List<String>... rows) {
        return new DocumentData(new ArrayList<>(List.of(new TableData(headers, List.of(rows)))), "");
    }

    private static List<String> firstNames(AIModel.ExtractionTable table) {
        assertNotNull(table, "upit nije nasao nista");
        int col = table.headers().indexOf("Ime");
        List<String> names = new ArrayList<>();
        for (List<String> row : table.rows()) {
            names.add(row.get(col));
        }
        return names;
    }

    @Test
    void rangeWordsWorkWithAndWithoutDiacriticsAndInCyrillic() {
        for (String q : List.of("ko ima platu vise od 10000", "ko ima platu više od 10000", "ко има плату више од 10000")) {
            assertEquals(List.of("Bora", "Ceca"), firstNames(model.extractForExport(people, q)), q);
        }
        for (String q : List.of("plata izmedju 1000 i 20000", "plata između 1000 i 20000", "плата између 1000 и 20000")) {
            assertEquals(List.of("Ana", "Bora"), firstNames(model.extractForExport(people, q)), q);
        }
    }

    @Test
    void aggregateWorksOnSerbianFormattedAmounts() {
        DocumentData payments = data(List.of("Ime", "Iznos"),
                List.of("Ana", "5.000,00"), List.of("Bora", "12.500,00"), List.of("Ceca", "900,00"));
        AIModel.ExtractionTable max = model.extractForExport(payments, "koja je najveća uplata");
        assertNotNull(max);
        assertTrue(max.rows().get(0).contains("Bora"));
    }

    // "u Nišu" bez dijakritika je "u nisu" - to je mesto, ne negacija "nisu"
    @Test
    void placeInLocativeIsNotANegation() {
        DocumentData pay = data(List.of("Ime", "Grad", "Plata"),
                List.of("Ana", "Beograd", "5000"), List.of("Bora", "Niš", "15000"), List.of("Ceca", "Niš", "25000"));
        for (String q : List.of("zbir plata u Nišu", "zbir plata u Nisu", "збир плата у Нишу")) {
            AIModel.ExtractionTable sum = model.extractForExport(pay, q);
            assertNotNull(sum, q);
            assertEquals("40000", sum.rows().get(0).get(0), q);
        }
        for (String q : List.of("ko nije iz Niša", "Ко није из Ниша?", "ko nisu iz Nisa")) {
            assertEquals(List.of("Ana"), firstNames(model.extractForExport(pay, q)), q);
        }
    }

    @Test
    void referencesDataTellsDocumentQuestionsFromUnrelatedPrompts() {
        assertTrue(model.referencesData(people, "ko je iz Beograda"));
        assertTrue(model.referencesData(people, "koja je prosecna plata"));
        assertFalse(model.referencesData(people, "napisi mi pesmu"));
        assertFalse(model.referencesData(people, "Koliko je sati?"));

        DocumentData text = new DocumentData(new ArrayList<>(), "Rok za prijavu je 15. maj.\nPrijave se salju postom.");
        assertTrue(model.referencesData(text, "Koji je rok za prijavu?"));
        assertFalse(model.referencesData(text, "napisi mi pesmu"));
    }
}
