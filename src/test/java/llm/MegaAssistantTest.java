package llm;

import model.TableData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Zorka MEGA: prepoznavanje slozenih zahteva, poredjenja i pisanja; tacne vrednosti po fajlu i po grupi
class MegaAssistantTest {

    @Test
    void requestKindsAreRecognized() {
        assertTrue(MegaAssistant.isCompound("kolko nas ima u nisu i kolka nam je prosecna plata"));
        assertTrue(MegaAssistant.isCompound("izdvoj sve iz Beograda pa izvezi u excel"));
        assertTrue(MegaAssistant.isCompound("Ko ima najveću platu? Ko je najmlađi?"));
        assertFalse(MegaAssistant.isCompound("Koliko zaposlenih iz prodaje radi u Novom Sadu?"));
        assertTrue(MegaAssistant.isCompare("uporedi januar i februar"));
        assertTrue(MegaAssistant.isCompare("kolika je razlika u prometu"));
        assertFalse(MegaAssistant.isCompare("kolki je promet"));
        assertTrue(MegaAssistant.isWriting("napiši kratak izveštaj o platama po sektorima"));
        assertTrue(MegaAssistant.isWriting("sastavi dopis kupcima o dugu"));
        assertTrue(MegaAssistant.isWriting("napiši podsetnik dizajneru do kada treba da preda rad"));
        assertFalse(MegaAssistant.isWriting("napiši mi pesmu"));
    }

    @Test
    void sameCommandOnEveryFileGivesExactValues() {
        TableData jan = CommandExecutorTest.employees();
        TableCommand sum = TableCommand.fromJson(Json.firstObject("{\"operacija\":\"zbir\",\"kolona\":\"Plata\",\"uslovi\":[]}"));
        assertEquals(365000.0, CommandExecutor.scalar(jan, sum));
        TableCommand count = TableCommand.fromJson(Json.firstObject(
                "{\"operacija\":\"broj\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"=\",\"vrednost\":\"Beogradu\"}]}"));
        assertEquals(3.0, CommandExecutor.scalar(jan, count));
        TableCommand byCity = TableCommand.fromJson(Json.firstObject(
                "{\"operacija\":\"zbir\",\"kolona\":\"Plata\",\"uslovi\":[],\"grupisi_po\":\"Grad\"}"));
        Map<String, Double> g = CommandExecutor.groupValues(jan, byCity);
        assertEquals(180000.0, g.get("Beograd"));
        assertEquals(130000.0, g.get("Novi Sad"));
        // kolona koje nema u drugom fajlu -> nema vrednosti (ne izmisljena nula)
        TableData other = new TableData(List.of("Ime", "Grad"), List.of(List.of("Ana", "Niš")));
        assertEquals(null, CommandExecutor.scalar(other, sum));
    }

    @Test
    void changeShowsDifferenceAndPercent() {
        assertEquals(" (+166.000, +13,45%)", MegaAssistant.change(1234000.0, 1400000.0));
        assertEquals(" (-2, -20,00%)", MegaAssistant.change(10.0, 8.0));
        assertEquals(" (±0, ±0,00%)", MegaAssistant.change(5.0, 5.0));
        assertEquals("", MegaAssistant.change(null, 5.0));
    }
}
