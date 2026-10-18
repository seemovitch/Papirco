package utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class NumberParserTest {

    @Test
    void readsEnglishAndSerbianFormats() {
        assertEquals(5000.0, NumberParser.parse("5000", false));
        assertEquals(5000.0, NumberParser.parse("5,000.00", false));
        assertEquals(5000.0, NumberParser.parse("5.000,00", false));
        assertEquals(234000.0, NumberParser.parse("234,000", false));
        assertEquals(1234567.0, NumberParser.parse("1.234.567", false));
        assertEquals(1234567.0, NumberParser.parse("1,234,567", false));
        assertEquals(12500.0, NumberParser.parse("12 500", false));
        assertEquals(150.5, NumberParser.parse("150,50", false));
        assertEquals(-3.5, NumberParser.parse("-3,5", false));
    }

    @Test
    void singleDotGroupDependsOnSource() {
        // iz Excela (DataFormatter) "1.234" je decimalna vrednost; ukucano na srpskom "12.500" je dvanaest hiljada
        assertEquals(1.234, NumberParser.parse("1.234", false));
        assertEquals(12500.0, NumberParser.parse("12.500", true));
        assertEquals(12.5, NumberParser.parse("12.5", true));
    }

    @Test
    void rejectsNonNumbers() {
        assertNull(NumberParser.parse(null, false));
        assertNull(NumberParser.parse("", false));
        assertNull(NumberParser.parse("Ulica 5", false));
        assertNull(NumberParser.parse("Infinity", false));
        assertNull(NumberParser.parse("1.2.3", false));
        assertNull(NumberParser.parse("05.07.2025.", false));
        assertNull(NumberParser.parse("10 20", false));
    }
}
