package ui;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

// U cetu samo konacan odgovor - bez spiska redova i entiteta (primeri su stvarni izlazi Zorke 2.0)
class AnswerTextTest {

    @Test
    void rowSearchBecomesACount() {
        assertEquals("Pronađeno: 5 osoba", AnswerText.summarize(
                "Ime: Stefan, Prezime: Đorđević, Grad: Niš; Ime: Luka, Prezime: Ilić, Grad: Niš; Ime: Vuk, Prezime: Mitić, Grad: Niš; "
                        + "Ime: Miloš, Prezime: Lazić, Grad: Niš; Ime: Igor, Prezime: Mladenović, Grad: Niš"));
        assertEquals("Pronađeno: 3 osobe", AnswerText.summarize("Ime: A, Grad: X; Ime: B, Grad: X; Ime: C, Grad: X"));
        assertEquals("Pronađeno: 2 reda", AnswerText.summarize("Broj fakture: F-1; Broj fakture: F-2"));
        assertEquals("Pronađeno: Marko, Beograd", AnswerText.summarize("Ime: Marko, Grad: Beograd"));
    }

    @Test
    void countsAggregatesAndExtremesAreOneSentence() {
        assertEquals("Pronađeno: 10 zaposlenih (Grad = Novi Sad)", AnswerText.summarize(
                "Broj zaposlenih (Grad = Novi Sad): 10 (od 10); zaposleni:; Ime: Marko, Grad: Novi Sad; Ime: Nikola, Grad: Novi Sad; "
                        + "… i još 8 (ceo spisak: dodaj „u excel” na kraj pitanja)"));
        assertEquals("Ukupno Plata (Sektor = Logistika): 911.000", AnswerText.summarize("Ukupno Plata (Sektor = Logistika): 911000"));
        assertEquals("Prosek Bonus: 23.500", AnswerText.summarize("Prosek (Bonus): 23500"));
        assertEquals("Prosek Plata: 117.966,67", AnswerText.summarize("prosek: Plata: 117966,67"));
        assertEquals("Najveća vrednost (Plata): Kristina Gajić - 179.000", AnswerText.summarize(
                "Najveća vrednost (Plata) - zaposleni: Kristina Gajić - 179000; Ime: Kristina Gajić, Grad: Beograd, Plata: 179000"));
        // godine i kratki brojevi ostaju bez tacke
        assertEquals("Najmanja vrednost (Godina izgradnje): Njegoševa 38 - 1962", AnswerText.summarize(
                "Najmanja vrednost (Godina izgradnje) - red: Njegoševa 38 - 1962; Adresa: Njegoševa 38, Grad: Beograd, Godina izgradnje: 1962"));
    }

    @Test
    void groupsAndValueCounts() {
        assertEquals("Prosek Plata po Grad:\n1. Beograd - 134.857,14\n2. Novi Sad - 118.000", AnswerText.summarize(
                "prosek: Plata po: Grad; Grad:; Grad: Beograd, prosek: Plata: 134857,14; Grad: Novi Sad, prosek: Plata: 118000"));
        assertEquals("Sektor: Prodaja (3), Logistika (2)", AnswerText.summarize(
                "Sektor: Logistika, Prodaja, Prodaja, Logistika, Prodaja"));
    }

    @Test
    void nothingAndSeveralEntities() {
        Map<String, String> none = new LinkedHashMap<>();
        none.put("napravi mi kafu", null);
        assertEquals("Ništa nije pronađeno.", AnswerText.summarize(none));
        Map<String, String> two = new LinkedHashMap<>();
        two.put("Marko", "Ime: Marko, Grad: Beograd");
        two.put("Ana", "Ime: Ana, Grad: Niš");
        assertEquals("Marko: Pronađeno: Marko, Beograd\nAna: Pronađeno: Ana, Niš", AnswerText.summarize(two));
        assertEquals(2, AnswerText.rowCount(two));
    }
}
