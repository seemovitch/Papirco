package agent;

import model.DocumentData;
import model.TableData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParsedQueryTest {

    private static AIModel model;
    private static DocumentData people;

    @BeforeAll
    static void setUp() {
        model = new AIModel();
        model.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        model.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        people = new DocumentData(new ArrayList<>(List.of(new TableData(List.of("Ime", "Prezime", "Grad", "Plata", "Zaposlen"),
                List.of(List.of("Ana", "Anić", "Beograd", "120000", "Da"),
                        List.of("Bora", "Borić", "Niš", "90000", "Ne"),
                        List.of("Dragan", "Dragić", "Beograd", "75000", "Ne"))))), "");
    }

    @Test
    void aggregateWithFilter() {
        ParsedQuery q = model.interpret(people, "Prosek plata iz Beograda");
        assertEquals(ParsedQuery.Aggregate.AVERAGE, q.aggregate());
        assertEquals("Plata", q.aggregateColumn());
        assertEquals(List.of(new ParsedQuery.Condition("Grad", "Beograd", false)), q.conditions());
        assertEquals("prosek kolone „Plata“ · uslovi: Grad = Beograd · rezultat: u Excel",
                q.withAction(IntentClassifier.Intent.AGGREGATE_QUERY, "EXCEL").describe());
        assertEquals("AGGREGATE_QUERY | AVERAGE(Plata) | Grad=Beograd | -> EXCEL",
                q.withAction(IntentClassifier.Intent.AGGREGATE_QUERY, "EXCEL").toLogString());
    }

    @Test
    void rangeAndNegatedClause() {
        ParsedQuery range = model.interpret(people, "ko ima platu veću od 80000");
        assertEquals(new ParsedQuery.Range("Plata", 80000.0, null, false), range.range());
        assertNull(range.aggregate());

        ParsedQuery negated = model.interpret(people, "Ko je iz Beograda a nije zaposlen?");
        assertTrue(negated.conditions().contains(new ParsedQuery.Condition("Grad", "Beograd", false)), negated.toString());
        assertTrue(negated.conditions().stream().anyMatch(c -> c.column().equals("Zaposlen")), negated.toString());
    }

    @Test
    void unrelatedPromptHasNoInterpretation() {
        assertTrue(model.interpret(people, "napiši mi pesmu").isEmpty());
    }
}
