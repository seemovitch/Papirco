package llm;

import model.TableData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 2 (Qwen): komanda se proverava protiv podataka, kolone sa malo vrednosti se navode cele, potvrdjeni primeri
class QwenPhase2Test {

    @TempDir
    Path tmp;

    static TableCommand cmd(String json) {
        return TableCommand.fromJson(Json.firstObject(json));
    }

    @Test
    void valueThatIsNotInTheDataIsSentBackWithTheExistingValues() {
        TableData t = CommandExecutorTest.employees();
        String problem = LlmAssistant.groundingProblem(t, cmd(
                "{\"operacija\":\"prosek\",\"kolona\":\"Plata\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"=\",\"vrednost\":\"bg\"}]}"));
        assertTrue(problem != null && problem.contains("„bg”") && problem.contains("Beograd, Novi Sad, Niš"), problem);
        // padezni oblik i deo teksta su u redu
        assertNull(LlmAssistant.groundingProblem(t, cmd(
                "{\"operacija\":\"broj\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"=\",\"vrednost\":\"Beogradu\"}]}")));
        assertNull(LlmAssistant.groundingProblem(t, cmd(
                "{\"operacija\":\"broj\",\"uslovi\":[{\"kolona\":\"Ime\",\"odnos\":\"sadrzi\",\"vrednost\":\"ar\"}]}")));
    }

    @Test
    void listedGroupValuesBecomeGroupingAndUnaskedNegationIsDropped() {
        // izmereno na Qwen3 1.7B: "prosecna plata po gradovima" -> Grad = Beograd i Grad = Nis i ...
        TableCommand grouped = LlmAssistant.repair(cmd("{\"operacija\":\"prosek\",\"kolona\":\"Plata\",\"uslovi\":["
                + "{\"kolona\":\"Grad\",\"odnos\":\"=\",\"vrednost\":\"Beograd\"},{\"kolona\":\"Grad\",\"odnos\":\"=\",\"vrednost\":\"Niš\"},"
                + "{\"kolona\":\"Godine\",\"odnos\":\">\",\"vrednost\":\"30\"}]}"), "prosecna plata po gradovima za starije od 30");
        assertEquals("Grad", grouped.groupBy());
        assertEquals(1, grouped.conditions().size());
        assertTrue(CommandExecutor.execute(CommandExecutorTest.employees(), grouped).text().contains("1. Beograd: 90.000"));

        // "od Tehnomarketa" -> != Tehnomarketa: bez reci odricanja to je "="
        String neq = "{\"operacija\":\"broj\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"!=\",\"vrednost\":\"Beograd\"}]}";
        assertEquals("=", LlmAssistant.repair(cmd(neq), "koliko ih je iz beograda").conditions().get(0).relation());
        assertEquals("!=", LlmAssistant.repair(cmd(neq), "koliko ih nije iz beograda").conditions().get(0).relation());
        assertEquals("!=", LlmAssistant.repair(cmd(neq), "svi osim beograda").conditions().get(0).relation());
    }

    @Test
    void forgottenValueFromTheQuestionIsAdded() {
        TableData t = CommandExecutorTest.employees();
        // "kolko ih ima u nisu" -> model: broj redova kolone Grad (bez uslova)
        TableCommand fixed = LlmAssistant.addMentionedValue(t, cmd("{\"operacija\":\"broj\",\"kolona\":\"Grad\",\"uslovi\":[]}"),
                "kolko ih ima u nisu");
        assertEquals("Grad = Niš", fixed.conditions().get(0).column() + " = " + fixed.conditions().get(0).value());
        assertTrue(CommandExecutor.execute(t, fixed).text().contains("Pronađeno: 1 red"));
        // nijedna vrednost se ne pominje -> komanda ostaje ista
        TableCommand same = LlmAssistant.addMentionedValue(t, cmd("{\"operacija\":\"broj\",\"kolona\":\"Grad\",\"uslovi\":[]}"),
                "koliko ima ukupno");
        assertTrue(same.conditions().isEmpty());
    }

    @Test
    void numbersOnlyInNumericColumns() {
        TableData t = CommandExecutorTest.employees();
        String notNumeric = LlmAssistant.groundingProblem(t, cmd("{\"operacija\":\"zbir\",\"kolona\":\"Grad\",\"uslovi\":[]}"));
        assertTrue(notNumeric.contains("nije brojčana") && notNumeric.contains("Plata, Godine"), notNumeric);
        String notANumber = LlmAssistant.groundingProblem(t, cmd(
                "{\"operacija\":\"broj\",\"uslovi\":[{\"kolona\":\"Godine\",\"odnos\":\">\",\"vrednost\":\"trideset\"}]}"));
        assertTrue(notANumber.contains("nije broj"), notANumber);
    }

    @Test
    void shortValueListsAreGivenInFullAndConfirmedExamplesComeFirst() {
        TableData t = CommandExecutorTest.employees();
        List<QwenExamples.Example> confirmed = List.of(new QwenExamples.Example(QwenExamples.key(t.getHeaders()),
                "ko je najmatoriji", "{\"operacija\":\"najveci\",\"kolona\":\"Godine\"}"));
        String prompt = LlmAssistant.systemPrompt(t, confirmed);
        assertTrue(prompt.contains("Grad (tekst), sve vrednosti: Beograd, Novi Sad, Niš"), prompt);
        assertTrue(prompt.contains("Plata (broj), npr.:"), prompt);
        assertTrue(prompt.indexOf("ko je najmatoriji") < prompt.indexOf("kolika je prosečna vrednost"), prompt);
    }

    @Test
    void confirmedExamplesAreStoredAndNeOverridesDa() {
        QwenExamples store = new QwenExamples(tmp.resolve("llm-primeri.tsv"));
        List<String> headers = CommandExecutorTest.employees().getHeaders();
        String c1 = "{\"operacija\":\"najveci\",\"kolona\":\"Godine\",\"uslovi\":[]}";
        String c2 = "{\"operacija\":\"prosek\",\"kolona\":\"Plata\",\"uslovi\":[]}";
        store.record(headers, "ko je najmatoriji", c1, true);
        store.record(headers, "kolka je plata u proseku", c2, true);
        // najslicnije pitanje prvo
        List<QwenExamples.Example> found = store.relevant(headers, "kolka je prosecna plata u bg", 4);
        assertEquals(2, found.size());
        assertEquals("kolka je plata u proseku", found.get(0).question());
        // "Ne" za isto pitanje brise primer
        store.record(headers, "ko je najmatoriji", c1, false);
        assertEquals(1, store.relevant(headers, "ko je najmatoriji", 4).size());
        // tabela sa drugim kolonama ne dobija ove primere
        assertTrue(store.relevant(List.of("Broj fakture", "Kupac", "Ukupno"), "prosek", 4).isEmpty());
        // ista tabela sa jos jednom kolonom ih dobija
        assertEquals(1, store.relevant(List.of("Ime", "Grad", "Plata", "Godine", "Sektor"), "plata", 4).size());
    }
}
