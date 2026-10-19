package agent;

import utils.grammarUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

// Kes za poredjenje teksta (Faza 3): pretraga uporedjuje SVAKU celiju tabele sa upitom, vise puta po upitu (filteri,
// grupe, provera da li upit pominje podatke...), a ranije je pri svakom poredjenju iznova normalizovala istu celiju i
// iznova kompajlirala isti regularni izraz - na 2000 redova ~0,5 s po upitu. Ovde se normalizovan oblik svake celije,
// njene reci, padezni oblici reci i kompajlirani izrazi racunaju JEDNOM i pamte. Rezultat poredjenja je isti (kesira
// se samo cista funkcija ulaznog teksta), pa se kes ne mora brisati kad se tabela promeni.
final class TextCache {

    // Gornja granica po mapi - podaci su obicno par hiljada razlicitih celija; preko toga se mapa samo isprazni
    private static final int MAX_ENTRIES = 100_000;

    private final Map<String, String> normalized = new ConcurrentHashMap<>();
    private final Map<String, String> folded = new ConcurrentHashMap<>();
    private final Map<String, List<String>> words = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> wordSets = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> caseForms = new ConcurrentHashMap<>();
    private final Map<String, Pattern> patterns = new ConcurrentHashMap<>();

    private static <V> V memo(Map<String, V> map, String key, Function<String, V> compute) {
        V value = map.get(key);
        if (value == null) {
            if (map.size() >= MAX_ENTRIES) {
                map.clear();
            }
            value = compute.apply(key);
            map.put(key, value);
        }
        return value;
    }

    // grammarUtils.normalizeForMatch (cirilica -> latinica, bez dijakritika)
    String normalized(String text) {
        return memo(normalized, text, grammarUtils::normalizeForMatch);
    }

    // Tekst sveden na oblik za poredjenje BEZ obzira na velika/mala slova, na isti nacin na koji regex sa
    // CASE_INSENSITIVE | UNICODE_CHARACTER_CLASS poredi znakove - sluzi za brzu proveru "da li se ovo uopste
    // pojavljuje u upitu" pre skupljeg regularnog izraza
    String folded(String text) {
        return memo(folded, text, TextCache::fold);
    }

    static String fold(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        text.codePoints().forEach(c -> sb.appendCodePoint(Character.toLowerCase(Character.toUpperCase(c))));
        return sb.toString();
    }

    // Uredjene reci teksta (samo za citanje)
    List<String> words(String text, Function<String, List<String>> compute) {
        return memo(words, text, t -> Collections.unmodifiableList(compute.apply(t)));
    }

    Set<String> wordSet(String text, Function<String, Set<String>> compute) {
        return memo(wordSets, text, t -> Collections.unmodifiableSet(compute.apply(t)));
    }

    Set<String> caseForms(String word, Function<String, Set<String>> compute) {
        return memo(caseForms, word, w -> Collections.unmodifiableSet(compute.apply(w)));
    }

    Pattern pattern(String regex, int flags) {
        return memo(patterns, flags + ":" + regex, k -> Pattern.compile(regex, flags));
    }
}
