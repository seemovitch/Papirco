package ui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import utils.I18n;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Linija napretka: zapis vremena i prevod opisa posla
class ProgressLineTest {

    @AfterEach
    void back() {
        I18n.setLanguage(I18n.Lang.SR);
    }

    @Test
    void clockFormat() {
        assertEquals("0:07", ProgressLine.clock(7));
        assertEquals("1:05", ProgressLine.clock(65));
        assertEquals("1:00:01", ProgressLine.clock(3601));
    }

    @Test
    void taskTextsInEnglish() {
        I18n.setLanguage(I18n.Lang.EN);
        assertEquals("Filling forms", I18n.t("Popunjavam obrasce"));
        assertEquals("Zorka MEGA is rewriting the request for Zorka…", I18n.t("Zorka MEGA prepisuje zahtev za Zorku…"));
        assertEquals("Downloading Zorka 3.0 (1.1 GB of 2.5 GB)", I18n.t("Preuzimam Zorka 3.0 (1.1 GB od 2.5 GB)"));
        assertEquals("Step 2: Koliko radnika ima u Nišu?", I18n.t("Korak 2: Koliko radnika ima u Nišu?"));
        assertEquals("Loading plate.xlsx…", I18n.t("Učitavam plate.xlsx…"));
        assertEquals("Creating the Excel file (1312 rows)…", I18n.t("Pravim Excel fajl (1312 redova)…"));
    }
}
