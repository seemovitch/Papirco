package ui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import utils.I18n;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Papirco na engleskom: prevod teksta prozora i odgovora (utils.I18n + resources/i18n/en.tsv)
class I18nTest {

    @AfterEach
    void back() {
        I18n.setLanguage(I18n.Lang.SR);
    }

    @Test
    void serbianIsUnchanged() {
        I18n.setLanguage(I18n.Lang.SR);
        assertEquals("Pronađeno: 10 zaposlenih", I18n.message("Pronađeno: 10 zaposlenih"));
        assertEquals("Podešavanja", I18n.t("Podešavanja"));
    }

    @Test
    void uiTextAndComposedMessages() {
        I18n.setLanguage(I18n.Lang.EN);
        assertEquals("Settings", I18n.t("Podešavanja"));
        assertEquals("Write a prompt...", I18n.t("Napiši prompt..."));
        assertEquals("Document loaded: plate.xlsx", I18n.t("Dokument učitan: plate.xlsx"));
        assertEquals("Add documents (up to 5)", I18n.t("Dodaj dokumente (do 5)"));
        // kratke reci samo kao ceo tekst
        assertEquals("Yes", I18n.t("Da"));
        assertEquals("Was this done correctly?", I18n.t("Da li je ovo bilo uspešno odrađeno?"));
        assertEquals("Error while loading the document: the file does not exist or is open in another program. Details are in C:\\x\\papirco-0.log (code E-1-2).",
                I18n.t("Greška pri učitavanju dokumenta: fajl ne postoji ili je otvoren u drugom programu. Detalji su u C:\\x\\papirco-0.log (oznaka E-1-2)."));
    }

    @Test
    void answersAndNumbers() {
        I18n.setLanguage(I18n.Lang.EN);
        assertEquals("Found: 1,312 employees (City = Novi Sad)", I18n.message("Pronađeno: 1.312 zaposlenih (City = Novi Sad)"));
        assertEquals("Average Salary: 117,966.67", I18n.message("Prosek Salary: 117.966,67"));
        assertEquals("Highest value (average grade): Management - 9.26",
                I18n.message("Najveća vrednost (prosečna Average grade): Management - 9,26"));
        assertEquals("Sorted by Salary (highest first), total 30:\n1. Kristina - 179,000\n… and 5 more",
                I18n.message("Sortirano po Salary (od najveće), ukupno 30:\n1. Kristina - 179.000\n… i još 5"));
        assertEquals("Found: 4 employees where Salary is greater than 150,000",
                I18n.message("Pronađeno: 4 zaposlenih gde je Salary veće od 150.000"));
        assertEquals("The word “Grand” appears 5 times in the document (exactly “Grand” 3, “Granda” 1, “Grandu” 1).",
                I18n.message("Reč „Grand” se u dokumentu pojavljuje 5 puta (tačno „Grand” 3, „Granda” 1, „Grandu” 1)."));
        // datumi i sifre se ne diraju
        assertEquals("Date: 26.03.2012, F-2024-003", I18n.message("Date: 26.03.2012, F-2024-003"));
    }
}
