package agent;

import utils.NumberParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Znacenje kolona bez paketa konteksta (Zorka 2.0): iz NAZIVA kolone i iz njenih VREDNOSTI agent sam pravi pojmove
// (DataContext.Concept) koje inace pise covek u paketu kao sto je izbori.tsv:
//  - vrednosti odredjuju ulogu kolone: brojna mera, grupa (tekst sa ponovljenim vrednostima), naziv reda (tekst skoro
//    bez ponavljanja), sifra/broj dokumenta (ne sabira se), datum (preskace se);
//  - naziv kolone daje reci kojima se o koloni prica ("Plata" -> "platu", "Kol." -> "kolicina"), a opsti recnik
//    (resources/context/znacenja.tsv) dodaje sinonime i prideve: "zaradjuje" -> Plata, "najstariji" -> najvise Godine,
//    "najjeftiniji" -> najmanje Cena, "faktura" je jedan red tabele.
// Pojmovi imaju izvor "auto" (ili "auto:prosek" za vrednosti po osobi/komadu - po grupama se racuna prosek, ne zbir).
public final class ColumnSense {

    public enum Role { MERA, GRUPA, NAZIV, SIFRA, DATUM, TEKST }

    public static final String SOURCE = "auto";
    public static final String SOURCE_AVERAGE = "auto:prosek";

    record Entry(List<List<String>> keys, DataContext.Kind kind, List<String> phrases, String extra) {
    }

    // Skracenice u nazivima kolona ("Kol.", "Jed. cena", "Naziv art.") - samo kad iza stoji tacka, osim "br"
    private static final Map<String, String> ABBREVIATIONS = Map.ofEntries(
            Map.entry("kol", "kolicina"), Map.entry("jed", "jedinicna"), Map.entry("kat", "kategorija"),
            Map.entry("art", "artikal"), Map.entry("br", "broj"), Map.entry("god", "godina"), Map.entry("uk", "ukupno"),
            Map.entry("dat", "datum"), Map.entry("min", "minimalna"), Map.entry("max", "maksimalna"),
            Map.entry("sif", "sifra"), Map.entry("kom", "komad"), Map.entry("vr", "vrednost"), Map.entry("cen", "cena"),
            Map.entry("dob", "dobavljac"), Map.entry("naz", "naziv"), Map.entry("pros", "prosecna"),
            Map.entry("izn", "iznos"), Map.entry("mag", "magacin"), Map.entry("proiz", "proizvod"),
            // engleske skracenice (Papirco na engleskom)
            Map.entry("qty", "quantity"), Map.entry("cat", "category"), Map.entry("amt", "amount"), Map.entry("avg", "average"),
            Map.entry("pcs", "pieces"), Map.entry("desc", "description"), Map.entry("no", "number"), Map.entry("num", "number"));

    // Reci koje ne nose znacenje kolone (ne postaju fraze): "Naziv artikla" -> "artikla", "Ukupno" -> nista
    private static final Set<String> GENERIC = Set.of("naziv", "ime", "prezime", "broj", "sifra", "id", "oznaka", "kod",
            "i", "po", "u", "za", "od", "na", "sa", "ukupno", "ukupna", "ukupan", "prosecna", "prosecan", "prosecno",
            "prosek", "jedinicna", "minimalna", "maksimalna", "datum", "rsd", "din", "dinara", "eur", "evra", "kom", "komad", "komadu",
            "komada",
            "name", "number", "code", "the", "of", "per", "in", "total", "average", "unit", "date", "usd", "gbp", "pcs", "pieces");

    // Reci koje smeju da stoje uz kljuc recnika: "Cena PO KOMADU", "JED. cena", "PROSECNA ocena", "Plata (RSD)"
    private static final Set<String> FILLER = Set.of("po", "u", "za", "od", "sa", "na", "i", "komadu", "komad",
            "jedinicna", "ukupna", "ukupno", "ukupan", "prosecna", "prosecan", "prosek", "neto", "bruto", "mesecna",
            "mesecno", "godisnja", "godisnje", "rsd", "din", "dinara", "eur", "evra", "naziv", "broj", "stanju", "iznos",
            "osnovna", "trenutna", "trenutno",
            "per", "unit", "total", "average", "of", "the", "in", "net", "gross", "monthly", "annual", "yearly", "usd", "gbp", "name",
            "number", "amount", "current", "base",
            // jedinice mere u nazivu: "Snaga (KS)", "Kvadratura (m2)", "Masa kg"
            "ks", "kw", "km", "m2", "kg", "cm", "mm", "l");

    // Reci u nazivu koje znace sifru/broj dokumenta - takva kolona se ne sabira i ne prosecuje
    private static final Set<String> ID_WORDS = Set.of("id", "sifra", "indeks", "indeksa", "jmbg", "pib", "maticni",
            "telefon", "oznaka", "kod", "sifre", "racuna", "fakture", "porudzbine", "ugovora", "dokumenta", "registracija",
            "code", "sku", "invoice", "order", "phone", "contract", "document", "registration", "account");

    private static final Pattern DATE = Pattern.compile("\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}\\.?|\\d{4}-\\d{2}-\\d{2}.*");

    private static volatile List<Entry> lexicon;

    private ColumnSense() {
    }

    // Uloga svake kolone, odredjena iz vrednosti (i naziva, za sifre)
    public static Role[] roles(List<String> headers, List<List<String>> rows, boolean[] numeric) {
        Role[] roles = new Role[headers.size()];
        for (int c = 0; c < headers.size(); c++) {
            List<String> hw = headerWords(headers.get(c));
            Set<String> distinct = new HashSet<>();
            int filled = 0;
            int dates = 0;
            int minDigits = Integer.MAX_VALUE;
            boolean integers = true;
            for (List<String> row : rows) {
                String v = c < row.size() ? row.get(c) : null;
                if (v == null || v.isBlank()) {
                    continue;
                }
                filled++;
                distinct.add(v.trim());
                if (DATE.matcher(v.trim()).matches()) {
                    dates++;
                }
                if (numeric[c]) {
                    Double d = NumberParser.parse(v, false);
                    if (d == null || d != Math.rint(d)) {
                        integers = false;
                    } else {
                        minDigits = Math.min(minDigits, String.valueOf(Math.abs(d.longValue())).length());
                    }
                }
            }
            boolean allDistinct = filled > 0 && distinct.size() == filled;
            boolean idName = hw.stream().anyMatch(w -> ID_WORDS.stream().anyMatch(i -> DataContext.sameWord(i, w)))
                    || (!hw.isEmpty() && hw.get(0).equals("broj") && allDistinct && (!numeric[c] || minDigits >= 5));
            if (filled == 0) {
                roles[c] = Role.TEKST;
            } else if (idName && (allDistinct || !numeric[c]) || numeric[c] && allDistinct && integers && minDigits >= 6) {
                roles[c] = Role.SIFRA;
            } else if (numeric[c]) {
                roles[c] = Role.MERA;
            } else if (dates >= filled * 0.8) {
                roles[c] = Role.DATUM;
            } else if (distinct.size() <= Math.max(2, rows.size() / 2) && rows.size() >= 4) {
                roles[c] = Role.GRUPA;
            } else {
                roles[c] = Role.NAZIV;
            }
        }
        return roles;
    }

    // Pojmovi za tabelu bez paketa konteksta
    public static List<DataContext.Concept> infer(List<String> headers, List<List<String>> rows, boolean[] numeric) {
        Role[] roles = roles(headers, rows, numeric);
        List<List<String>> hws = headers.stream().map(ColumnSense::headerWords).toList();

        // kolona sa nazivom reda: tekst skoro bez ponavljanja, pre svega "Ime"/"Naziv"; inace sifra (broj fakture)
        int label = -1;
        for (int c = 0; c < headers.size() && label < 0; c++) {
            if (roles[c] == Role.NAZIV && hws.get(c).stream().anyMatch(w -> w.equals("ime") || w.equals("naziv") || w.equals("prezime")
                    || w.equals("name") || w.equals("surname"))) {
                label = c;
            }
        }
        for (int c = 0; c < headers.size() && label < 0; c++) {
            if (roles[c] == Role.NAZIV) {
                label = c;
            }
        }
        for (int c = 0; c < headers.size() && label < 0; c++) {
            if (roles[c] == Role.SIFRA && !numeric[c]) {
                label = c;
            }
        }

        // (vrsta, kolona) -> fraze; redosled cuva prioritet: recnik pre reci iz naziva
        Map<String, List<List<String>>> phrases = new LinkedHashMap<>();
        Map<String, String> sources = new LinkedHashMap<>();
        String redLabel = null;
        String redPlural = null;
        List<List<String>> redPhrases = new ArrayList<>();

        // kolona ciji je CEO naziv kljuc nekog reda ("Year" = "year") uzima reci samo od takvih redova za tu vrstu - inace bi
        // "Year" dobio i reci za starost ("years": najstariji = najvise), a za godinu proizvodnje najstariji = najmanje
        Set<String> exact = new HashSet<>();
        for (Entry e : lexicon()) {
            for (int c = 0; c < headers.size(); c++) {
                if (e.keys().contains(hws.get(c))) {
                    exact.add(e.kind() + "\t" + c);
                }
            }
        }
        for (Entry e : lexicon()) {
            for (int c = 0; c < headers.size(); c++) {
                if (!matchesKey(hws.get(c), e.keys())) {
                    continue;
                }
                if (exact.contains(e.kind() + "\t" + c) && !e.keys().contains(hws.get(c))) {
                    continue;
                }
                DataContext.Kind k = e.kind();
                if (k == DataContext.Kind.RED) {
                    if (label >= 0) {
                        if (redLabel == null) {
                            redLabel = e.phrases().get(0);
                            redPlural = e.extra() != null ? e.extra() : redLabel;
                        }
                        e.phrases().forEach(p -> addPhrase(redPhrases, p));
                    }
                    break;
                }
                boolean fits = switch (k) {
                    case MERA, VISE, MANJE, VELICINA -> roles[c] == Role.MERA;
                    case GRUPA -> roles[c] == Role.GRUPA;
                    default -> false;
                };
                if (!fits) {
                    continue;
                }
                String key = k.name() + "\t" + headers.get(c);
                List<List<String>> list = phrases.computeIfAbsent(key, x -> new ArrayList<>());
                e.phrases().forEach(p -> addPhrase(list, p));
                if (k == DataContext.Kind.MERA && "prosek".equals(e.extra())) {
                    sources.put(key, SOURCE_AVERAGE);
                }
            }
        }

        // reci iz samog naziva kolone ("Mesto rodjenja" -> "mesto rodjenja", "mesto", "rodjenja")
        for (int c = 0; c < headers.size(); c++) {
            DataContext.Kind k = roles[c] == Role.MERA ? DataContext.Kind.MERA : roles[c] == Role.GRUPA ? DataContext.Kind.GRUPA : null;
            List<String> content = hws.get(c).stream().filter(w -> !GENERIC.contains(w) && !w.chars().allMatch(Character::isDigit)).toList();
            if (k != null) {
                List<List<String>> list = phrases.computeIfAbsent(k.name() + "\t" + headers.get(c), x -> new ArrayList<>());
                if (!content.isEmpty()) {
                    addPhrase(list, String.join(" ", content));
                }
                // ceo naziv ("minimalna zaliha") - da "minimalne" iz naziva ne bude shvaceno kao "najmanja"
                if (hws.get(c).size() >= 2 && content.size() < hws.get(c).size()) {
                    addPhrase(list, String.join(" ", hws.get(c)));
                }
                content.stream().filter(w -> w.length() >= 3).forEach(w -> addPhrase(list, w));
            } else if ((c == label || roles[c] == Role.SIFRA) && label >= 0) {
                // "Broj fakture" -> jedan red je "faktura"; "Naziv art." -> "artikal"
                content.stream().filter(w -> w.length() >= 4 && !ID_WORDS.contains(w) || w.equals("fakture"))
                        .forEach(w -> {
                            addPhrase(redPhrases, w);
                        });
                if (redLabel == null && !content.isEmpty() && roles[c] == Role.SIFRA) {
                    redLabel = content.get(content.size() - 1);
                    redPlural = redLabel;
                }
            }
        }

        List<DataContext.Concept> out = new ArrayList<>();
        if (label >= 0) {
            out.add(new DataContext.Concept(DataContext.Kind.RED, sortPhrases(redPhrases), headers.get(label), SOURCE,
                    redLabel == null ? "red" : redLabel, redPlural == null ? "redova" : redPlural));
        }
        phrases.forEach((key, list) -> {
            if (list.isEmpty()) {
                return;
            }
            String[] parts = key.split("\t", 2);
            DataContext.Kind k = DataContext.Kind.valueOf(parts[0]);
            out.add(new DataContext.Concept(k, sortPhrases(list), parts[1], sources.getOrDefault(key, SOURCE), parts[1], parts[1]));
        });
        return out;
    }

    // Reci naziva kolone, sa razvijenim skracenicama ("Jed. cena" -> jedinicna, cena)
    static List<String> headerWords(String header) {
        List<String> out = new ArrayList<>();
        if (header == null) {
            return out;
        }
        Matcher m = Pattern.compile("([\\p{L}\\p{N}]+)(\\.)?").matcher(header);
        while (m.find()) {
            for (String w : DataContext.words(m.group(1))) {
                String full = ABBREVIATIONS.get(w);
                out.add(full != null && (m.group(2) != null || w.equals("br")) ? full : w);
            }
        }
        return out;
    }

    // Kljuc odgovara nazivu kad su sve reci kljuca u nazivu (uzastopno), a ostale reci naziva su samo dopune
    static boolean matchesKey(List<String> header, List<List<String>> keys) {
        for (List<String> key : keys) {
            int at = -1;
            outer:
            for (int i = 0; i + key.size() <= header.size(); i++) {
                for (int j = 0; j < key.size(); j++) {
                    if (!keyWord(key.get(j), header.get(i + j))) {
                        continue outer;
                    }
                }
                at = i;
                break;
            }
            if (at < 0) {
                continue;
            }
            boolean rest = true;
            for (int i = 0; i < header.size(); i++) {
                if ((i < at || i >= at + key.size()) && !FILLER.contains(header.get(i))) {
                    rest = false;
                    break;
                }
            }
            if (rest) {
                return true;
            }
        }
        return false;
    }

    // Rec kljuca i rec naziva: ista rec ili drugi padez - ali strozije od sameWord, jer je naziv kolone kratak i nema
    // recenicu oko sebe ("staz" nije "Status", "proizvodjac" nije "Proizvod")
    private static boolean keyWord(String key, String word) {
        return key.equals(word) || (key.length() >= 5 && word.length() >= key.length() - 1 && DataContext.sameWord(key, word));
    }

    private static void addPhrase(List<List<String>> list, String phrase) {
        List<String> w = DataContext.words(phrase);
        if (!w.isEmpty() && !list.contains(w)) {
            list.add(w);
        }
    }

    private static List<List<String>> sortPhrases(List<List<String>> list) {
        List<List<String>> sorted = new ArrayList<>(list);
        sorted.sort((a, b) -> b.size() - a.size());
        return sorted;
    }

    public static int lexiconSize() {
        return lexicon().size();
    }

    static List<Entry> lexicon() {
        List<Entry> lex = lexicon;
        if (lex == null) {
            lex = new ArrayList<>();
            try (InputStream in = ColumnSense.class.getResourceAsStream("/context/znacenja.tsv")) {
                if (in != null) {
                    for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                        if (line.isBlank() || line.startsWith("#")) {
                            continue;
                        }
                        String[] p = line.split("\t");
                        if (p.length < 3) {
                            continue;
                        }
                        DataContext.Kind kind;
                        try {
                            kind = DataContext.Kind.valueOf(p[1].trim());
                        } catch (IllegalArgumentException e) {
                            continue;
                        }
                        List<List<String>> keys = new ArrayList<>();
                        for (String k : p[0].split("\\|")) {
                            List<String> w = DataContext.words(k);
                            if (!w.isEmpty()) {
                                keys.add(w);
                            }
                        }
                        List<String> ph = new ArrayList<>();
                        for (String x : p[2].split("\\|")) {
                            if (!x.isBlank()) {
                                ph.add(x.trim());
                            }
                        }
                        lex.add(new Entry(keys, kind, ph, p.length > 3 && !p[3].isBlank() ? p[3].trim() : null));
                    }
                }
            } catch (IOException ignored) {
                // recnik nije citljiv - kolone se prepoznaju samo po nazivu
            }
            lexicon = lex;
        }
        return lex;
    }
}
