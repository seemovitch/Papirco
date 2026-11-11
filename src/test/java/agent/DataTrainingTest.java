package agent;

import model.DocumentData;
import model.FormTemplate;
import model.TableData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Obuka na demo podacima (Desktop\Data): odgovor iz teksta ugovora, poredjenje cenovnika, pitanja o datumima,
// imenovana polja sablona ([/*IME*/]), "PDV-a" u brojanju reci
class DataTrainingTest {

    private static final String CONTRACT = """
            Ugovor o saradnji br. 14/2026 — strana 1
            Zaključen dana 3. februara 2026. godine u Novom Sadu, između:
            1. Primer d.o.o., Bulevar oslobođenja 100, 21000 Novi Sad, koje zastupa direktor Petar Primerović (u daljem tekstu:
            Naručilac), i
            2. Kodlab Demo d.o.o., Bulevar Mihajla Pupina 10, koje zastupa direktorka Jelena Demić (u
            daljem tekstu: Izvršilac).
            Član 3. Cena
            Ukupna cena za izradu i uvođenje Softvera iznosi 1.800.000,00 dinara, bez PDV-a. PDV se obračunava u skladu sa
            zakonom.
            Član 6. Garantni rok
            Izvršilac daje garanciju na ispravan rad Softvera u trajanju od 12 (dvanaest)
            meseci od dana potpisivanja zapisnika o primopredaji.
            U garantnom roku Izvršilac je dužan da otkloni prijavljene greške, i to kritične greške u roku od 24 časa.
            Član 9. Rešavanje sporova
            Ukoliko to nije moguće, nadležan je Privredni sud u Novom Sadu.
            """;

    @Test
    void contractSentences() {
        assertTrue(TextAnswer.best(CONTRACT, "Kolika je ukupna cena ugovora?").contains("1.800.000"));
        assertTrue(TextAnswer.best(CONTRACT, "Koliki je garantni rok?").contains("12 (dvanaest)"));
        assertTrue(TextAnswer.best(CONTRACT, "Ko zastupa izvršioca?").contains("Jelena Demić"));
        assertTrue(TextAnswer.best(CONTRACT, "Koji sud je nadležan?").contains("Privredni sud"));
        // "d.o.o." i "br. 14" ne dele recenicu
        assertEquals(List.of("Primer d.o.o., Bulevar 1.", "Drugo."), TextAnswer.split("Primer d.o.o., Bulevar 1. Drugo."));
        assertNull(TextAnswer.best(CONTRACT, "Koliko košta kafa u Parizu?"));
    }

    @Test
    void wordCountWithHyphenForms() {
        DocumentData d = new DocumentData(new ArrayList<>(), CONTRACT);
        WordCounter.Count c = WordCounter.count(d, "PDV", false);
        assertEquals(2, c.total());
        assertEquals(1, c.forms().get("PDV-a"));
        assertEquals(2, WordCounter.count(d, "garantni", false).total()); // Garantni (naslov), garantnom
    }

    private static TableData prices(String... rows) {
        List<List<String>> r = new ArrayList<>();
        for (String row : rows) {
            r.add(List.of(row.split(";")));
        }
        return new TableData(List.of("Šifra", "Artikal", "Cena"), r);
    }

    @Test
    void priceListComparison() {
        TableCompare.Named old = new TableCompare.Named("Cenovnik_2025", prices("K1;Papir A4;620", "K2;Toner HP 85A;6,900",
                "K3;USB fleš;890", "K4;Koverta američka;8", "K5;Lenjir;90"));
        TableCompare.Named neu = new TableCompare.Named("Cenovnik_2026", prices("K1;Papir A4;680", "K2;Toner HP 85A;7,400",
                "K3;USB fleš;840", "K5;Lenjir;90", "K6;Podloga za miša;350"));
        // redosled prikacivanja ne menja sta je staro (godina u nazivu)
        String up = TableCompare.answer(neu, old, "Šta je poskupelo?");
        assertTrue(up.startsWith("Poskupelo: 2 (cena, Cenovnik_2025 → Cenovnik_2026)"), up);
        assertTrue(up.contains("Toner HP 85A: 6.900 → 7.400 (+500; +7,2%)"), up);
        assertTrue(TableCompare.answer(old, neu, "Koji artikli su pojeftinili?").contains("USB fleš: 890 → 840"));
        assertTrue(TableCompare.answer(old, neu, "Šta je novo?").contains("Podloga za miša - 350"));
        assertTrue(TableCompare.answer(old, neu, "Koji artikli su izbačeni?").contains("Koverta američka"));
        assertEquals("Papir A4: 620 → 680 (+60; +9,7%, Cenovnik_2025 → Cenovnik_2026)",
                TableCompare.answer(old, neu, "Za koliko je poskupeo papir A4?"));
        assertTrue(TableCompare.answer(old, neu, "Uporedi cenovnike").contains("poskupelo 2, pojeftinilo 1, novo 1, izbačeno 1, bez promene 1"));
        assertNull(TableCompare.kind("Koliko artikala ima u cenovniku?"));
    }

    private static DocumentData staff() {
        TableData t = new TableData(List.of("Ime", "Prezime", "Sektor", "Datum zaposlenja"), List.of(
                List.of("Vuk", "Zdravković", "Finansije", "13.01.2012."),
                List.of("Maja", "Milošević", "IT", "19.12.2025."),
                List.of("Ana", "Ilić", "IT", "05.04.2024."),
                List.of("Petar", "Antić", "Finansije", "10.02.2024.")));
        return new DocumentData(new ArrayList<>(List.of(t)), "");
    }

    @Test
    void dateQuestions() {
        assertEquals("Najranije (Datum zaposlenja): Vuk Zdravković - 13.01.2012.", DateQuery.answer(staff(), "Ko je najduže zaposlen?"));
        assertEquals("Najkasnije (Datum zaposlenja): Maja Milošević - 19.12.2025.", DateQuery.answer(staff(), "Ko je poslednji zaposlen?"));
        assertEquals("Pronađeno: 2 osobe (Datum zaposlenja: 2024)", DateQuery.answer(staff(), "Koliko je ljudi zaposleno 2024. godine?"));
        assertEquals("Pronađeno: 1 osoba (Datum zaposlenja: 2024) (Sektor = IT)", DateQuery.answer(staff(), "Koliko je u IT primljeno 2024?"));
        // nije pitanje o datumu
        assertNull(DateQuery.answer(staff(), "Koliko zaposlenih radi u IT?"));
        assertNull(DateQuery.answer(staff(), "Ko je najstariji zaposleni?"));
    }

    @Test
    void namedTemplateFields() {
        FormTemplate t = FormTemplate.detectBlanks("Potvrda.docx",
                "Ovim potvrđujemo da je [/*IME*/] [/*PREZIME*/] zaposlen od [/*DATUM_ZAPOSLENJA*/], sektor {{SEKTOR}}.\nU Novom Sadu, dana ____");
        assertEquals(List.of("ime", "prezime", "datum zaposlenja", "sektor", "U Novom Sadu, dana"), t.getFields());
        assertTrue(form.Filler.isIssueDateLabel("U Novom Sadu, dana"));
        assertTrue(form.Filler.isIssueDateLabel("Datum"));
        assertTrue(!form.Filler.isIssueDateLabel("datum rođenja"));
        assertTrue(!form.Filler.isIssueDateLabel("datum zaposlenja"));
    }

    @Test
    void englishPlacesFollowTheData() {
        DocumentData serbian = staff();
        serbian.getTables().get(0).getRows();
        DocumentData withBeograd = new DocumentData(new ArrayList<>(List.of(new TableData(List.of("Grad"), List.of(List.of("Beograd"))))), "");
        DocumentData withBelgrade = new DocumentData(new ArrayList<>(List.of(new TableData(List.of("City"), List.of(List.of("Belgrade"))))), "");
        assertEquals("Koliko employees work u Beograd?", EnglishPrompt.toSerbian("How many employees work in Belgrade?", withBeograd));
        assertEquals("Koliko employees work u Belgrade?", EnglishPrompt.toSerbian("How many employees work in Belgrade?", withBelgrade));
        assertEquals("Koji je najskuplji item?", EnglishPrompt.toSerbian("What is the most expensive item?"));
    }
}
