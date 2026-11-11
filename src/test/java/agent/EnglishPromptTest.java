package agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Papirco na engleskom: prepoznavanje engleskog zahteva i prevod u srpski oblik za Zorku
class EnglishPromptTest {

    @Test
    void detectsEnglishButNotSerbian() {
        assertTrue(EnglishPrompt.looksEnglish("Who has the highest salary?"));
        assertTrue(EnglishPrompt.looksEnglish("Average salary by department"));
        assertTrue(EnglishPrompt.looksEnglish("How many times does the word Grand appear in the document?"));
        assertTrue(EnglishPrompt.looksEnglish("Fill the form for Marko Petrović"));
        assertFalse(EnglishPrompt.looksEnglish("Ko ima najveću platu?"));
        assertFalse(EnglishPrompt.looksEnglish("Koliko zaposlenih radi u prodaji?"));
        assertFalse(EnglishPrompt.looksEnglish("Prosečna plata po sektorima"));
        assertFalse(EnglishPrompt.looksEnglish("/nauceno"));
    }

    @Test
    void translatesStructureAndKeepsDataWords() {
        assertEquals("Ko ima najveća salary?", EnglishPrompt.toSerbian("Who has the highest salary?"));
        assertEquals("Prosek salary po department", EnglishPrompt.toSerbian("Average salary by department"));
        assertEquals("Koliko employees work u Novi Sad?", EnglishPrompt.toSerbian("How many employees work in Novi Sad?"));
        // iza "highest" kolona u jednini; "older than 50" -> godine
        assertEquals("Koji city ima najveća salary?", EnglishPrompt.toSerbian("Which city has the highest salaries?"));
        assertEquals("Koliko people je starije od 50 years?", EnglishPrompt.toSerbian("How many people are older than 50?"));
        // tekst pod navodnicima se ne dira
        assertEquals("Koliko puta se pojavljuje reč „Hotel Grand” u dokumentu?",
                EnglishPrompt.toSerbian("How many times does the word \"Hotel Grand\" appear in the document?"));
    }

    @Test
    void wordCountAndFormsWorkThroughTranslation() {
        assertEquals("Grand", WordCounter.term(EnglishPrompt.toSerbian("How many times does the word Grand appear in the document?")));
        assertEquals("Beograd", WordCounter.term(EnglishPrompt.toSerbian("How often does Beograd appear in the text?")));
        assertEquals("Popuni obrazac za Marko Petrović", EnglishPrompt.toSerbian("Fill the form for Marko Petrović"));
        assertEquals("Izdvoj sve o Luka Lukić u excel", EnglishPrompt.toSerbian("Extract everything about Luka Lukić to excel"));
        assertEquals("Sažmi dokument", EnglishPrompt.toSerbian("Summarize the document"));
    }

    @Test
    void singular() {
        assertEquals("salary", EnglishPrompt.singular("salaries"));
        assertEquals("bonus", EnglishPrompt.singular("bonuses"));
        assertEquals("price", EnglishPrompt.singular("prices"));
        assertEquals("status", EnglishPrompt.singular("status"));
        assertEquals("ECTS", EnglishPrompt.singular("ECTS"));
    }
}
