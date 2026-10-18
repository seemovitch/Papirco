package utils;

//Transliteracija cirilica<->latinica i detekcija pisma za srpski jezik
//made by: @seemovitch

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class grammarUtils {

    private static final Pattern CYRILLIC_LETTER = Pattern.compile("\\p{IsCyrillic}");

    private static final Map<Character, String> CYR_TO_LAT = buildCyrToLat();
    private static final Map<String, String> LAT_DIGRAPH_TO_CYR = buildLatDigraphToCyr();
    private static final Map<Character, Character> LAT_SINGLE_TO_CYR = buildLatSingleToCyr();
    private static final Map<String, String> KNOWN_TRANSLITERATIONS = buildKnownTransliterations();

    // Strane reci/brendovi cije se izgovor ne poklapa sa srpskom fonetskom ortografijom (npr. "Coca-Cola"
    // ima tvrdo K, ne "C"->"Ц" kao kod domacih reci) - dopuni po potrebi kad se nadje jos ovakvih slucajeva
    private static Map<String, String> buildKnownTransliterations() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("Coca-Cola", "Кока-Кола");
        map.put("Coca Cola", "Кока Кола");
        return map;
    }

    private static Map<Character, String> buildCyrToLat() {
        String cyr = "АБВГДЂЕЖЗИЈКЛЉМНЊОПРСТЋУФХЦЧЏШабвгдђежзијклљмнњопрстћуфхцчџш";
        String[] lat = {
                "A", "B", "V", "G", "D", "Đ", "E", "Ž", "Z", "I", "J", "K", "L", "Lj", "M", "N", "Nj", "O", "P", "R", "S", "T", "Ć", "U", "F", "H", "C", "Č", "Dž", "Š",
                "a", "b", "v", "g", "d", "đ", "e", "ž", "z", "i", "j", "k", "l", "lj", "m", "n", "nj", "o", "p", "r", "s", "t", "ć", "u", "f", "h", "c", "č", "dž", "š"
        };
        Map<Character, String> map = new LinkedHashMap<>();
        for (int i = 0; i < cyr.length(); i++) {
            map.put(cyr.charAt(i), lat[i]);
        }
        return map;
    }

    private static Map<String, String> buildLatDigraphToCyr() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("Lj", "Љ");
        map.put("LJ", "Љ");
        map.put("lj", "љ");
        map.put("Nj", "Њ");
        map.put("NJ", "Њ");
        map.put("nj", "њ");
        map.put("Dž", "Џ");
        map.put("DŽ", "Џ");
        map.put("dž", "џ");
        return map;
    }

    private static Map<Character, Character> buildLatSingleToCyr() {
        String lat = "ABVGDĐEŽZIJKLMNOPRSTĆUFHCČŠabvgdđežzijklmnoprstćufhcčš";
        String cyr = "АБВГДЂЕЖЗИЈКЛМНОПРСТЋУФХЦЧШабвгдђежзијклмнопрстћуфхцчш";
        Map<Character, Character> map = new LinkedHashMap<>();
        for (int i = 0; i < lat.length(); i++) {
            map.put(lat.charAt(i), cyr.charAt(i));
        }
        return map;
    }

    public static String cyrToLat(String text) {
        if (text == null) {
            return null;
        }
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            result.append(CYR_TO_LAT.getOrDefault(c, String.valueOf(c)));
        }
        return result.toString();
    }

    public static String latToCyr(String text) {
        if (text == null) {
            return null;
        }
        String withKnownTerms = applyKnownTransliterations(text);

        StringBuilder result = new StringBuilder(withKnownTerms.length());
        int i = 0;
        while (i < withKnownTerms.length()) {
            if (i + 1 < withKnownTerms.length()) {
                String digraph = LAT_DIGRAPH_TO_CYR.get(withKnownTerms.substring(i, i + 2));
                if (digraph != null) {
                    result.append(digraph);
                    i += 2;
                    continue;
                }
            }
            char c = withKnownTerms.charAt(i);
            result.append(LAT_SINGLE_TO_CYR.getOrDefault(c, c));
            i++;
        }
        return result.toString();
    }

    // Zamenjuje poznate strane reci/brendove njihovim ispravnim fonetskim oblikom pre nego sto ostatak
    // teksta prodje kroz doslovnu zamenu slovo-po-slovo
    private static String applyKnownTransliterations(String text) {
        String result = text;
        for (Map.Entry<String, String> entry : KNOWN_TRANSLITERATIONS.entrySet()) {
            result = Pattern.compile(Pattern.quote(entry.getKey()), Pattern.CASE_INSENSITIVE)
                    .matcher(result).replaceAll(Matcher.quoteReplacement(entry.getValue()));
        }
        return result;
    }

    public static boolean isCyrillic(String text) {
        return text != null && CYRILLIC_LETTER.matcher(text).find();
    }

    // Vraca tekst na latinici bez obzira na kojem je pismu originalno napisan - korisno kao zajednicki oblik za poredjenje
    public static String normalizeToLatin(String text) {
        if (text == null) {
            return null;
        }
        return isCyrillic(text) ? cyrToLat(text) : text;
    }

    // Skida srpske latinicne dijakritike (š->s, č/ć->c, ž->z, đ->dj) - SAMO za poredjenje, ne za prikaz.
    // Mnogi korisnici kucaju upite bez dijakritika (npr. "opstina" umesto "opština", "Cukarica" umesto
    // "Čukarica") - bez ovoga bi takav upit potpuno promasio podatke koji dijakritike ipak imaju.
    public static String foldDiacritics(String text) {
        if (text == null) {
            return null;
        }
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case 'š', 'Š' -> result.append(Character.isUpperCase(c) ? 'S' : 's');
                case 'č', 'ć' -> result.append('c');
                case 'Č', 'Ć' -> result.append('C');
                case 'ž', 'Ž' -> result.append(Character.isUpperCase(c) ? 'Z' : 'z');
                case 'đ' -> result.append("dj");
                case 'Đ' -> result.append("Dj");
                default -> result.append(c);
            }
        }
        return result.toString();
    }

    // Zajednicki oblik za POREDJENJE (ne za prikaz) - cirilica->latinica, pa skidanje dijakritika - da bi
    // upit na bilo kom pismu, sa ili bez dijakritika, poklopio podatke na bilo kom pismu/sa dijakritikom
    public static String normalizeForMatch(String text) {
        return foldDiacritics(normalizeToLatin(text));
    }

    // Genitiv jednine za ime mesta/grada (npr. "Beograd" -> "Beograda", "Novi Sad" -> "Novog Sada"),
    // za upotrebu iza predloga koji obavezno traze genitiv (npr. "iz", "od"). Radi na oba pisma - rezultat
    // je u istom pismu u kom je i ulaz. Deklinira SVAKU rec viserecnog imena posebno (npr. pridev "Novi" -> "Novog").
    // Napomena: pokriva regularne obrasce (muski rod na suglasnik, "-ac" sa nepostojanim "a", zenski rod na "-a",
    // srednji rod na "-o", pridev na "-i"); ne pokriva nepravilne foneticke promene (npr. "Šabac" -> "Šapca").
    public static String toGenitiveCase(String placeName) {
        if (placeName == null || placeName.isBlank()) {
            return placeName;
        }
        boolean cyrillic = isCyrillic(placeName);
        String latin = cyrToLat(placeName);

        String[] words = latin.split(" ", -1);
        for (int i = 0; i < words.length; i++) {
            words[i] = declineWordToGenitive(words[i]);
        }
        String result = String.join(" ", words);

        return cyrillic ? latToCyr(result) : result;
    }

    private static String declineWordToGenitive(String word) {
        if (word.isEmpty()) {
            return word;
        }
        String lower = word.toLowerCase(Locale.ROOT);

        if (lower.endsWith("i") && word.length() > 1) {
            // pridevski nastavak muskog roda jednine, npr. "Novi" -> "Novog"
            return word.substring(0, word.length() - 1) + "og";
        }
        if (lower.endsWith("o") && word.length() > 1) {
            // srednji rod na "-o", npr. "Pancevo" -> "Panceva"
            return word.substring(0, word.length() - 1) + "a";
        }
        if (lower.endsWith("a") && word.length() > 1) {
            // zenski rod na "-a", npr. "Subotica" -> "Subotice"
            return word.substring(0, word.length() - 1) + "e";
        }
        if (word.length() > 3 && lower.regionMatches(word.length() - 2, "ac", 0, 2)) {
            // nepostojano "a" kod reci na "-ac", npr. "Kragujevac" -> "Kragujevca"
            return word.substring(0, word.length() - 2) + word.charAt(word.length() - 1) + "a";
        }
        // regularna muska imenica na suglasnik, npr. "Beograd" -> "Beograda"
        return word + "a";
    }
}
