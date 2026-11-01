package utils;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.NoSuchFileException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 2: korisnik vidi razumljiv razlog i oznaku greske, a ne stack trace
class AppLogTest {

    @Test
    void programmingErrorsAreNotShownRaw() {
        assertEquals("neočekivana greška u programu", AppLog.reason(new NullPointerException("Cannot invoke \"x\" because y is null")));
        assertEquals("neočekivana greška u programu", AppLog.reason(new IndexOutOfBoundsException("Index 5 out of bounds")));
        assertEquals("neočekivana greška u programu", AppLog.reason(new RuntimeException((String) null)));
    }

    @Test
    void readableReasonsAreKept() {
        assertEquals("fajl je prevelik (120 MB, najviše 100 MB)", AppLog.reason(new IOException("fajl je prevelik (120 MB, najviše 100 MB).")));
        assertTrue(AppLog.reason(new NoSuchFileException("C:/x.xlsx")).startsWith("fajl ne postoji"));
        assertEquals("nema dovoljno memorije za ovaj fajl", AppLog.reason(new OutOfMemoryError("Java heap space")));
        // omotana greska sa pozadinske niti: razlog je uzrok, ne omotac
        assertTrue(AppLog.reason(new RuntimeException(new NoSuchFileException("a.docx"))).startsWith("fajl ne postoji"));
    }

    @Test
    void userMessageHasContextReasonAndId() {
        String msg = AppLog.userMessage("učitavanju dokumenta", new IOException("Excel fajl nije ispravan"));
        assertTrue(msg.startsWith("Greška pri učitavanju dokumenta: Excel fajl nije ispravan."), msg);
        assertTrue(msg.matches(".*\\(oznaka E-\\d{4}-\\d+\\)\\.$"), msg);
        assertFalse(msg.contains("at java."), msg);
        String warn = AppLog.warning("podešavanja nisu sačuvana", new IOException("disk je pun"));
        assertTrue(warn.startsWith("Upozorenje: podešavanja nisu sačuvana (disk je pun, oznaka E-"), warn);
    }
}
