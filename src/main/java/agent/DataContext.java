package agent;

import utils.grammarUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

// Kontekst podataka (Zorka 1.9): znanje o tome STA kolone znace, kojim recima ljudi o njima pricaju i kako se iz njih
// racuna nesto sto ne pise ni u jednoj koloni. "izlaznost" = glasali_biraci / upisani_biraci, "biracko mesto" je red
// tabele (naziv u bm_naziv), "po opstinama" grupise po koloni opstina, "Aleksandar Vucic" je kolona lista_1.
//
// Dva izvora:
//  - paketi konteksta (resources/context/*.tsv) - aktiviraju se SAMO kad tabela ima sve kolone iz reda "kolone",
//    pa izborni recnik ne utice na tabelu zaposlenih;
//  - cinjenice naucene u razgovoru ("lista_3 je Dragan Djilas") - lokalni fajl kontekst.tsv, vaze za svaku tabelu koja
//    ima tu kolonu.
//
// Reci se porede po korenu (vidi sameWord), pa jedan red recnika pokriva padeze: "opstina" = "opstini" = "opstinama".
public final class DataContext {

    public enum Kind {
        RED,        // kako se zove jedan red tabele ("biracko mesto") -> kolona sa nazivom reda
        GRUPA,      // po cemu se grupise ("opstina", "okrug") -> kolona grupe
        MERA,       // velicina koja se meri: kolona ili kolicnik dve kolone u procentima ("izlaznost")
        VELICINA,   // sta znaci "najvece/najmanje <red>" kad mera nije pomenuta ("najvece biracko mesto" -> upisani_biraci)
        NAZIV,      // ime koje stoji umesto naziva kolone ("Aleksandar Vucic" -> lista_1)
        VISE,       // pridev koji znaci "najvise te kolone" ("najstariji" -> Godine, "najskuplji" -> Cena) - Zorka 2.0
        MANJE       // pridev koji znaci "najmanje te kolone" ("najmladji", "najjeftiniji") - Zorka 2.0
    }

    // Jedan pojam: fraze (svaka je niz reci u obliku za poredjenje), cilj ("kolona" ili "kolona / kolona") i odakle je
    public record Concept(Kind kind, List<List<String>> phrases, String target, String source, String label, String plural) {
        public boolean isRatio() {
            return target.contains("/");
        }

        public String numerator() {
            return target.split("/")[0].trim();
        }

        public String denominator() {
            return isRatio() ? target.split("/")[1].trim() : null;
        }
    }

    record Pack(String name, List<String> requiredColumns, List<Concept> concepts) {
    }

    public static final List<String> BUNDLED_PACKS = List.of("izbori");
    static final Path LEARNED_FILE = utils.AppPaths.of("kontekst.tsv");

    private static volatile List<Pack> bundled;

    private final Path learnedFile;
    private List<Concept> learned;

    public DataContext() {
        this(LEARNED_FILE);
    }

    public DataContext(Path learnedFile) {
        this.learnedFile = learnedFile;
    }

    // Pojmovi koji vaze za tabelu sa ovim zaglavljima: paketi cije su sve kolone prisutne + naucene cinjenice cija
    // kolona postoji. Naucene cinjenice idu PRVE - korisnik ima poslednju rec.
    public List<Concept> conceptsFor(List<String> headers) {
        List<String> keys = headers.stream().map(DataContext::headerKey).toList();
        List<Concept> result = new ArrayList<>();
        for (Concept c : learned()) {
            if (targetsPresent(c, keys)) {
                result.add(c);
            }
        }
        for (Pack pack : bundled()) {
            if (pack.requiredColumns().stream().allMatch(keys::contains)) {
                for (Concept c : pack.concepts()) {
                    if (targetsPresent(c, keys)) {
                        result.add(c);
                    }
                }
            }
        }
        return result;
    }

    // Nazivi aktivnih paketa za ova zaglavlja (za /provera i README)
    public List<String> activePacks(List<String> headers) {
        List<String> keys = headers.stream().map(DataContext::headerKey).toList();
        return bundled().stream().filter(p -> p.requiredColumns().stream().allMatch(keys::contains)).map(Pack::name).toList();
    }

    public synchronized List<Concept> learned() {
        if (learned == null) {
            learned = new ArrayList<>();
            if (learnedFile != null && Files.exists(learnedFile)) {
                try {
                    for (String line : Files.readAllLines(learnedFile, StandardCharsets.UTF_8)) {
                        Concept c = parseLine(line, "naučeno");
                        if (c != null) {
                            learned.add(c);
                        }
                    }
                } catch (IOException ignored) {
                    // necitljiv fajl - radi se bez naucenih cinjenica
                }
            }
        }
        return Collections.unmodifiableList(learned);
    }

    // Uci novu cinjenicu ("Dragan Djilas" -> lista_3) i upisuje je u kontekst.tsv; isto ime za drugu kolonu zamenjuje staro
    public synchronized void learn(Kind kind, String phrase, String target) throws IOException {
        learned();
        List<String> words = words(phrase);
        if (words.isEmpty()) {
            return;
        }
        learned.removeIf(c -> c.kind() == kind && c.phrases().contains(words));
        learned.add(0, new Concept(kind, List.of(words), target.trim(), "naučeno", phrase.trim(), phrase.trim()));
        if (learnedFile != null) {
            List<String> lines = new ArrayList<>();
            lines.add("# Kontekst naucen u razgovoru (vidi agent.DataContext): vrsta, fraza, kolona");
            for (int i = learned.size() - 1; i >= 0; i--) {
                Concept c = learned.get(i);
                lines.add(c.kind().name() + "\t" + c.label() + "\t" + c.target());
            }
            Path tmp = learnedFile.resolveSibling(learnedFile.getFileName() + ".tmp");
            Files.write(tmp, lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(tmp, learnedFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ---- poredjenje reci -----------------------------------------------------------------------------------------

    // Reci teksta u obliku za poredjenje: cirilica -> latinica, bez dijakritika, mala slova, '_' razdvaja reci
    public static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String w : grammarUtils.normalizeForMatch(text).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) {
                out.add(w);
            }
        }
        return out;
    }

    // Ista rec u drugom padezu/broju: zajednicki pocetak od bar (duzina-1) slova za kratke reci, odnosno bar
    // max(5, duzina-3) za duze - "mesto/mestu", "opstina/opstinama", "okrug/okruzima", "izlaznost/izlaznosti",
    // ali ne "glasaca/glasova" ni "mesto/mesec". Brojevi moraju biti isti.
    public static boolean sameWord(String pattern, String word) {
        if (pattern.equals(word)) {
            return true;
        }
        if (Character.isDigit(pattern.charAt(0)) || Character.isDigit(word.charAt(0))) {
            return false;
        }
        int common = 0;
        int max = Math.min(pattern.length(), word.length());
        while (common < max && pattern.charAt(common) == word.charAt(common)) {
            common++;
        }
        int need = pattern.length() <= 5 ? pattern.length() - 1 : Math.max(5, pattern.length() - 3);
        if (pattern.length() <= 3) {
            need = pattern.length();
        }
        // "okrug" -> "okruzima", "okrugu": promena poslednjeg suglasnika (g/z, k/c, h/s) pred nastavkom
        if (common < need && pattern.length() >= 5 && common == pattern.length() - 1 && word.length() > common) {
            char p = pattern.charAt(common);
            char w = word.charAt(common);
            if ((p == 'g' && w == 'z') || (p == 'k' && w == 'c') || (p == 'h' && w == 's')) {
                return true;
            }
        }
        return common >= need;
    }

    // Pocetak (indeks reci) prvog pojavljivanja fraze u recima upita, ili -1; reci fraze moraju biti uzastopne
    public static int find(List<String> queryWords, List<String> phrase) {
        outer:
        for (int i = 0; i + phrase.size() <= queryWords.size(); i++) {
            for (int j = 0; j < phrase.size(); j++) {
                if (!sameWord(phrase.get(j), queryWords.get(i + j))) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    // "Upisani_biraci" -> "upisani biraci" (kljuc za poredjenje naziva kolona)
    static String headerKey(String header) {
        return String.join(" ", words(header));
    }

    private static boolean targetsPresent(Concept c, List<String> keys) {
        if (!keys.contains(headerKey(c.numerator()))) {
            return false;
        }
        return !c.isRatio() || keys.contains(headerKey(c.denominator()));
    }

    // ---- ucitavanje paketa ---------------------------------------------------------------------------------------

    private static List<Pack> bundled() {
        List<Pack> packs = bundled;
        if (packs == null) {
            packs = new ArrayList<>();
            for (String name : BUNDLED_PACKS) {
                try (InputStream in = DataContext.class.getResourceAsStream("/context/" + name + ".tsv")) {
                    if (in != null) {
                        packs.add(parsePack(name, new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                    }
                } catch (IOException ignored) {
                    // paket nije citljiv - radi se bez njega
                }
            }
            bundled = packs;
        }
        return packs;
    }

    static Pack parsePack(String name, String text) {
        List<String> required = new ArrayList<>();
        List<Concept> concepts = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String[] parts = line.split("\t");
            if (parts.length >= 2 && parts[0].trim().equals("kolone")) {
                for (int i = 1; i < parts.length; i++) {
                    required.add(headerKey(parts[i]));
                }
                continue;
            }
            Concept c = parseLine(line, name);
            if (c != null) {
                concepts.add(c);
            }
        }
        return new Pack(name, required, concepts);
    }

    private static Concept parseLine(String line, String source) {
        if (line.isBlank() || line.startsWith("#")) {
            return null;
        }
        String[] parts = line.split("\t");
        if (parts.length < 3) {
            return null;
        }
        Kind kind;
        try {
            kind = Kind.valueOf(parts[0].trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
        List<List<String>> phrases = new ArrayList<>();
        for (String p : parts[1].split("\\|")) {
            List<String> w = words(p);
            if (!w.isEmpty()) {
                phrases.add(w);
            }
        }
        // duze fraze prve: "procenat glasaca" pre "glasaca"
        phrases.sort((a, b) -> b.size() - a.size());
        String label = parts[1].split("\\|")[0].trim();
        String plural = parts.length >= 4 && !parts[3].isBlank() ? parts[3].trim() : label;
        return phrases.isEmpty() ? null : new Concept(kind, phrases, parts[2].trim(), source, label, plural);
    }
}
