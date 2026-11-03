package llm;

import model.TableData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 1 (Qwen): komanda koju vrati jezicki model izvrsava Papirco - tacno, bez obzira na model
class CommandExecutorTest {

    static TableData employees() {
        return new TableData(List.of("Ime", "Grad", "Plata", "Godine"), List.of(
                List.of("Marko", "Beograd", "80000", "34"),
                List.of("Ana", "Beograd", "100000", "41"),
                List.of("Jovan", "Novi Sad", "60000", "29"),
                List.of("Mila", "Niš", "55000", "52"),
                List.of("Petar", "Novi Sad", "70000", "45"),
                List.of("Sara", "Beograd", "", "23")));
    }

    static TableCommand cmd(String json) {
        return TableCommand.fromJson(Json.firstObject(json));
    }

    @Test
    void averageWithFilterIsExact() {
        CommandExecutor.Answer a = CommandExecutor.execute(employees(), cmd(
                "{\"operacija\":\"prosek\",\"kolona\":\"Plata\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"=\",\"vrednost\":\"Beograd\"}],"
                        + "\"grupisi_po\":\"\",\"redosled\":\"\",\"limit\":0}"));
        assertNotNull(a);
        assertTrue(a.text().contains("90.000"), a.text()); // (80000 + 100000) / 2; Sara nema platu
        assertTrue(a.text().contains("iz 2 reda"), a.text());
        assertTrue(a.description().contains("Grad = Beograd"), a.description());
    }

    @Test
    void caseFormOfValueStillMatches() {
        // model prepisao "u Nišu" umesto osnovnog oblika - drugi pokusaj trpi padezni nastavak
        CommandExecutor.Answer a = CommandExecutor.execute(employees(), cmd(
                "{\"operacija\":\"broj\",\"kolona\":\"\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"=\",\"vrednost\":\"Novom Sadu\"}]}"));
        assertTrue(a.text().contains("Pronađeno: 2 reda"), a.text());
    }

    @Test
    void groupedCountAndSum() {
        CommandExecutor.Answer count = CommandExecutor.execute(employees(), cmd(
                "{\"operacija\":\"broj\",\"kolona\":\"\",\"uslovi\":[],\"grupisi_po\":\"Grad\",\"redosled\":\"opadajuci\",\"limit\":0}"));
        assertTrue(count.text().contains("1. Beograd: 3"), count.text());
        CommandExecutor.Answer sum = CommandExecutor.execute(employees(), cmd(
                "{\"operacija\":\"zbir\",\"kolona\":\"Plata\",\"uslovi\":[],\"grupisi_po\":\"Grad\",\"redosled\":\"\",\"limit\":0}"));
        assertTrue(sum.text().contains("1. Beograd: 180.000"), sum.text());
        assertTrue(sum.text().contains("Novi Sad: 130.000"), sum.text());
    }

    @Test
    void maxReturnsTheRowAndTopN() {
        CommandExecutor.Answer max = CommandExecutor.execute(employees(), cmd(
                "{\"operacija\":\"najveci\",\"kolona\":\"Godine\",\"uslovi\":[],\"limit\":0}"));
        assertTrue(max.text().contains("52") && max.text().contains("Mila"), max.text());
        CommandExecutor.Answer top = CommandExecutor.execute(employees(), cmd(
                "{\"operacija\":\"najmanji\",\"kolona\":\"Plata\",\"uslovi\":[{\"kolona\":\"Godine\",\"odnos\":\">\",\"vrednost\":\"30\"}],\"limit\":2}"));
        assertTrue(top.text().contains("1. Mila, Niš - 55.000") && top.text().contains("2. Petar, Novi Sad - 70.000"), top.text());
    }

    @Test
    void listWithContainsAndNotEqual() {
        CommandExecutor.Answer list = CommandExecutor.execute(employees(), cmd(
                "{\"operacija\":\"spisak\",\"kolona\":\"Plata\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"!=\",\"vrednost\":\"Beograd\"},"
                        + "{\"kolona\":\"Ime\",\"odnos\":\"sadrzi\",\"vrednost\":\"a\"}],\"redosled\":\"opadajuci\"}"));
        // van Beograda: Jovan, Mila, Petar (svi imaju "a"), sortirano po plati opadajuce
        assertTrue(list.text().startsWith("Pronađeno: 3 reda:"), list.text());
        assertTrue(list.text().split("\n")[1].contains("Petar"), list.text());
    }

    @Test
    void unknownColumnOrOperationGivesNoAnswer() {
        assertNull(CommandExecutor.execute(employees(), cmd("{\"operacija\":\"prosek\",\"kolona\":\"Visina\",\"uslovi\":[]}")));
        assertNull(CommandExecutor.execute(employees(), cmd("{\"operacija\":\"prosek\",\"kolona\":\"\",\"uslovi\":[]}")));
        assertNull(CommandExecutor.execute(employees(), cmd("{\"operacija\":\"nepoznato\"}")));
        assertNull(cmd("{\"operacija\":\"obrisi_sve\"}"));
    }

    @Test
    void schemaLocksColumnNamesToHeaders() {
        Map<String, Object> schema = TableCommand.schema(List.of("Ime", "Plata"));
        String json = Json.write(schema);
        assertTrue(json.contains("\"enum\":[\"\",\"Ime\",\"Plata\"]"), json);
        assertTrue(json.contains("\"required\""), json);
        assertEquals(json, Json.write(Json.parse(json)));
    }

    @Test
    void jsonRoundTrip() {
        Object v = Json.parse("{\"a\":[1,2.5,\"č\\n\\\"x\\\"\",true,null,{}],\"b\":\"\\u0161\"}");
        assertEquals("{\"a\":[1,2.5,\"č\\n\\\"x\\\"\",true,null,{}],\"b\":\"š\"}", Json.write(v));
        assertNull(Json.firstObject("nema json-a"));
        assertNotNull(Json.firstObject("Evo: {\"operacija\":\"broj\"} hvala"));
    }
}
