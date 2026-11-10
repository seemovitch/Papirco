package agent;

import model.DocumentData;
import model.TableData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// "Koliko puta se rec Grand pojavljuje u dokumentu?" - tacan broj pojavljivanja reci ili izraza
class WordCounterTest {

    @Test
    void termIsFoundInManyPhrasings() {
        assertEquals("Grand", WordCounter.term("Koliko puta se rec Grand pojavljuje u dokumentu"));
        assertEquals("Grand", WordCounter.term("Koliko puta se reč „Grand” pojavljuje u dokumentu?"));
        assertEquals("Beograd", WordCounter.term("koliko puta se pominje Beograd u tekstu"));
        assertEquals("Zakupac", WordCounter.term("koliko puta piše Zakupac"));
        assertEquals("ugovor", WordCounter.term("broj pojavljivanja reci ugovor"));
        assertEquals("Marko Petrović", WordCounter.term("koliko se puta javlja ime Marko Petrović"));
        assertEquals("zakup", WordCounter.term("koliko ima reci 'zakup' u ugovoru"));
        assertEquals("depozit", WordCounter.term("koliko puta se spominje depozit u ovom ugovoru?"));
        assertEquals("Hotel Grand", WordCounter.term("koliko puta se pojavljuje \"Hotel Grand\""));
        assertEquals("Beograd", WordCounter.term("КОЛИКО ПУТА СЕ ПОЈАВЉУЈЕ Beograd"));
        // nije pitanje o broju pojavljivanja
        assertNull(WordCounter.term("Koliko radnika ima u Novom Sadu?"));
        assertNull(WordCounter.term("kolika je kirija"));
        assertNull(WordCounter.term("koliko puta"));
        // pitanja o podacima u tabeli ostaju Zorki
        assertNull(WordCounter.term("Koliko puta je Partizan pobedio?"));
        assertNull(WordCounter.term("koliko puta je Marko Markovic glasao"));
    }

    @Test
    void countsWholeWordsWithFormsListedSeparately() {
        DocumentData d = new DocumentData(new ArrayList<>(),
                "Hotel Grand je u centru. Gosti hotela Grand dolaze iz Granda i Grandu. GRAND ponuda.\n"
                        + "Grandiozno! Grandovski? Ovo nije grand-slam.");
        WordCounter.Count c = WordCounter.count(d, "Grand", true);
        assertEquals(3, c.exact()); // Grand, Grand, GRAND (velika slova ne smetaju)
        assertEquals(1, c.forms().get("Granda"));
        assertEquals(1, c.forms().get("Grandu"));
        assertEquals(5, c.total()); // ne: Grandiozno (predugacak nastavak), "grand-slam" je druga rec
        assertEquals("Reč „Grand” se u dokumentu pojavljuje 5 puta (tačno „Grand” 3, „Granda” 1, „Grandu” 1).",
                WordCounter.answer(c, null));
    }

    @Test
    void phrasesTablesScriptsAndZero() {
        TableData t = new TableData(List.of("Ime", "Grad"), List.of(List.of("Marko", "Beograd"), List.of("Ana", "Београд")));
        DocumentData d = new DocumentData(List.of(t), "Kancelarija je u Beogradu, a Hotel Grand u Nisu. Hotel Grand radi.");
        // celije tabela (i cirilica) se broje kad su tabele zasebne (Word, Excel)
        WordCounter.Count bg = WordCounter.count(d, "Beograd", true);
        assertEquals(2, bg.exact());
        assertEquals(1, bg.forms().get("Beogradu"));
        // PDF: tabele su vec deo teksta - ne broje se dvaput
        assertEquals(0, WordCounter.count(d, "Beograd", false).exact());
        assertEquals(2, WordCounter.count(d, "Hotel Grand", true).total());
        assertEquals("Izraz „Hotel Grand” se u dokumentu pojavljuje 2 puta.", WordCounter.answer(WordCounter.count(d, "Hotel Grand", true), null));
        WordCounter.Count none = WordCounter.count(d, "Pariz", true);
        assertEquals("Reč „Pariz” se ne pojavljuje u dokumentu.", WordCounter.answer(none, null));
        assertEquals("Reč „Ana” se u dokumentu pojavljuje jednom.", WordCounter.answer(WordCounter.count(d, "Ana", true), null));
    }

    @Test
    void severalFiles() {
        java.util.Map<String, WordCounter.Count> per = new java.util.LinkedHashMap<>();
        per.put("ugovor.docx", WordCounter.count(new DocumentData(new ArrayList<>(), "Grand i Grand i Granda."), "Grand", true));
        per.put("aneks.pdf", WordCounter.count(new DocumentData(new ArrayList<>(), "Hotel Grand."), "Grand", false));
        assertEquals("Reč „Grand” se u prikačenim dokumentima pojavljuje 4 puta: ugovor.docx 3, aneks.pdf 1.",
                WordCounter.answerFiles("Grand", per));
        per.clear();
        per.put("a.docx", WordCounter.count(new DocumentData(new ArrayList<>(), "nista"), "Grand", true));
        assertEquals("Reč „Grand” se ne pojavljuje u prikačenim dokumentima.", WordCounter.answerFiles("Grand", per));
    }

    @Test
    void fleetingA() {
        assertTrue(WordCounter.sameWord("zakupac", "zakupca"));
        assertTrue(WordCounter.sameWord("zakupac", "zakupcu"));
        assertTrue(WordCounter.sameWord("beograd", "beogradu"));
        assertTrue(!WordCounter.sameWord("grand", "grandiozno"));
        assertTrue(!WordCounter.sameWord("ana", "ane"));
        assertTrue(!WordCounter.sameWord("java", "javafx"));
        assertTrue(!WordCounter.sameWord("model", "models"));
        assertTrue(WordCounter.sameWord("aplikacija", "aplikacijama"));
    }

    @Test
    void sameFormInAnyScriptOrCaseIsOne() {
        DocumentData d = new DocumentData(new ArrayList<>(), "праксе Праксе prakse praksu Praksa");
        WordCounter.Count c = WordCounter.count(d, "praksa", true);
        assertEquals(1, c.exact());
        assertEquals(3, c.forms().get("prakse"));
        assertEquals(1, c.forms().get("praksu"));
        assertEquals(2, c.forms().size());
    }
}
