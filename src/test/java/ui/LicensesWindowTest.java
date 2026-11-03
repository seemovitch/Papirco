package ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 5: prozor "Licence" sadrzi pun tekst svake licence (obaveza za komercijalnu upotrebu)
class LicensesWindowTest {

    @Test
    void everyLicenseTextIsBundled() {
        String all = LicensesWindow.allText();
        assertFalse(all.contains("nije pronađen"), "svi fajlovi licenci postoje u aplikaciji");
        assertTrue(all.contains("Apache License") && all.contains("Version 2.0, January 2004"), "Apache 2.0 (Qwen3, biblioteke)");
        assertTrue(all.contains("MIT License") && all.contains("The ggml authors"), "MIT (llama.cpp)");
        assertTrue(all.contains("SIL OPEN FONT LICENSE"), "OFL (Liberation Sans)");
        assertTrue(all.contains("Apache POI") && all.contains("JavaFX") && all.contains("Tabula"), "pregled biblioteka");
    }
}
