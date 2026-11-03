package llm;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Zorka 3.0: provere koje sprecavaju da model izmisli nesto cega nema u dokumentu
class DocumentAssistantTest {

    static final String TEXT = "Član 3.\nMesečna zakupnina iznosi 450 evra, u dinarskoj protivvrednosti. Zakupac plaća zakupninu do 5. u mesecu.\n"
            + "Član 4.\nZakupac pri potpisivanju ugovora plaća depozit u iznosu od 900 evra. Ukupan budžet je 1.200.000 dinara.";

    @Test
    void quoteMustReallyBeInTheDocument() {
        // doslovno, ali bez kvacica i sa drugacijim velikim slovima i interpunkcijom
        assertNull(DocumentAssistant.quoteProblem(TEXT, "Kirija je 450 evra.", "mesecna zakupnina iznosi 450 evra"));
        // jedna izostavljena rec u dugackom citatu je u redu (90% reci redom)
        assertNull(DocumentAssistant.quoteProblem(TEXT, "Depozit je 900 evra.",
                "Zakupac pri potpisivanju ugovora plaća depozit u iznosu od 900 evra"));
        // izmisljen citat
        assertTrue(DocumentAssistant.quoteProblem(TEXT, "Kirija je 500 evra.", "Mesečna zakupnina iznosi 500 evra").contains("ne postoji"));
        // broj iz odgovora koga nema u citatu
        assertTrue(DocumentAssistant.quoteProblem(TEXT, "Kirija je 450 evra plus 50 za parking.",
                "Mesečna zakupnina iznosi 450 evra").contains("50"));
        assertTrue(DocumentAssistant.quoteProblem(TEXT, "450", "").contains("nedostaje"));
    }

    @Test
    void summaryNumbersMustExistInTheDocument() {
        assertEquals(Set.of(), DocumentAssistant.missingNumbers(TEXT, "Zakupnina je 450 evra, depozit 900 evra, budžet 1.200.000 dinara."));
        assertEquals(Set.of("1000"), DocumentAssistant.missingNumbers(TEXT, "Depozit je 1.000 evra."));
        // recenica sa izmisljenim brojem se izbacuje, ostatak ostaje
        assertEquals("Zakupnina je 450 evra.", DocumentAssistant.dropUnsupportedSentences(TEXT,
                "Zakupnina je 450 evra. Depozit je 1.000 evra."));
        assertNull(DocumentAssistant.dropUnsupportedSentences(TEXT, "Depozit je 1.000 evra."));
        // datumi i hiljade: "15.06.2025." i "1.200.000" se porede po delovima / bez tacaka
        assertTrue(DocumentAssistant.numbers("rok 15.06.2025. i 1.200.000").containsAll(List.of("15", "6", "2025", "1200000")));
    }

    @Test
    void summaryRequestsAreRecognized() {
        assertTrue(DocumentAssistant.isSummaryRequest("Šta piše u ovom ugovoru?"));
        assertTrue(DocumentAssistant.isSummaryRequest("sazmi mi dokument"));
        assertTrue(DocumentAssistant.isSummaryRequest("o čemu se radi u ovom zapisniku"));
        assertFalse(DocumentAssistant.isSummaryRequest("kolika je kirija"));
    }

    @Test
    void longDocumentsSendOnlyRelatedPassages() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            sb.append("Član ").append(i).append(". Ovo je opšta odredba o radu bez posebnih podataka.\n");
        }
        sb.append("Član 99. Depozit iznosi 900 evra i vraća se u roku od 15 dana.\n");
        String context = DocumentAssistant.relevantPassages(sb.toString(), "koliki je depozit", 400);
        assertTrue(context.contains("Depozit iznosi 900 evra"), context);
        assertTrue(context.length() <= 400, "" + context.length());
        List<String> parts = DocumentAssistant.chunks(sb.toString(), 500);
        assertTrue(parts.size() > 1 && parts.stream().allMatch(p -> p.length() <= 500));
    }
}
