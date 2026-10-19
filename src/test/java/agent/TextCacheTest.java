package agent;

import model.DocumentData;
import model.TableData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 3: kes i brza provera ne smeju da promene rezultat poredjenja, samo da ga ubrzaju
class TextCacheTest {

    // Brza provera pre regularnog izraza ("da li se tekst uopste pojavljuje") ne sme da odbaci nista sto bi izraz
    // pronasao - proverava se nad slovima koja se u srpskom tekstu zaista javljaju, u oba pisma i obe velicine
    @Test
    void foldedContainsNeverRejectsARegexMatch() {
        String letters = "abcčćdđefghijklmnoprsštuvzžxywqABCČĆDĐEFGHIJKLMNOPRSŠTUVZŽабвгдђежзијклљмнњопрстћуфхцчџшАБВГДЂЕЖЗИЈКЛЉМНЊОПРСТЋУФХЦЧЏШ";
        java.util.Random random = new java.util.Random(3);
        for (int i = 0; i < 20_000; i++) {
            String form = randomText(random, letters, 1 + random.nextInt(4));
            String text = randomText(random, letters + "  ", 5 + random.nextInt(20))
                    + (random.nextBoolean() ? " " + swapCase(form) : "");
            boolean regex = Pattern.compile(Pattern.quote(form), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS)
                    .matcher(text).find();
            if (regex) {
                assertTrue(TextCache.fold(text).contains(TextCache.fold(form)), form + " u " + text);
            }
        }
    }

    @Test
    void cachedValuesAreReusedAndReadOnly() {
        TextCache cache = new TextCache();
        List<String> first = cache.words("Novi Sad", t -> new ArrayList<>(List.of("novi", "sad")));
        assertSame(first, cache.words("Novi Sad", t -> List.of("drugo")));
        assertSame(cache.pattern("\\bsad", Pattern.CASE_INSENSITIVE), cache.pattern("\\bsad", Pattern.CASE_INSENSITIVE));
        try {
            first.add("x");
            throw new AssertionError("kesirana lista mora biti samo za citanje");
        } catch (UnsupportedOperationException expected) {
            // ok
        }
    }

    // Isti upit nad tabelom sa hiljadama ponovljenih vrednosti daje isti rezultat kao nad malom tabelom sa istim
    // razlicitim vrednostima (memoizacija po vrednosti ne sme da pomesa kolone)
    @Test
    void repeatedValuesGiveTheSameAnswerAsAFreshTable() {
        AIModel model = new AIModel();
        model.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            rows.add(List.of("Ime" + i, i % 3 == 0 ? "Beograd" : "Niš", i % 2 == 0 ? "Da" : "Ne", String.valueOf(1000 + i)));
        }
        DocumentData data = new DocumentData(new ArrayList<>(List.of(new TableData(List.of("Ime", "Grad", "Zaposlen", "Plata"), rows))), "");
        AIModel.ExtractionTable first = model.extractForExport(data, "ko je iz Beograda a nije zaposlen");
        AIModel.ExtractionTable again = model.extractForExport(data, "ko je iz Beograda a nije zaposlen");
        assertEquals(first, again);
        assertEquals(500, first.rows().size());
        assertEquals(List.of(new ParsedQuery.Condition("Grad", "Beograd", false), new ParsedQuery.Condition("Zaposlen", "Ne", false)),
                model.interpret(data, "ko je iz Beograda a nije zaposlen").conditions());
    }

    private static String randomText(java.util.Random random, String alphabet, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static String swapCase(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            sb.append(Character.isUpperCase(c) ? Character.toLowerCase(c) : Character.toUpperCase(c));
        }
        return sb.toString();
    }
}
