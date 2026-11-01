package agent;

import model.DocumentData;
import model.TableData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Zorka 2.0: znacenje kolona bilo koje tabele iz naziva i vrednosti (ColumnSense, context/znacenja.tsv) - analitika
// radi i nad tabelama za koje niko nije napisao paket konteksta.
class Phase6Test {

    @TempDir
    Path tmp;

    private AIModel model;

    @BeforeEach
    void setUp() {
        model = newModel(AIModel.FEATURES_ZORKA_2_0);
    }

    private AIModel newModel(int features) {
        AIModel m = new AIModel();
        m.setFeatureSet(features);
        m.retrainIntent(IntentCorpus.examplesFor(m), IntentCorpus.VERSION);
        m.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        m.setDataContext(new DataContext(tmp.resolve("kontekst.tsv")));
        return m;
    }

    private static String ask(AIModel m, DocumentData data, String question) {
        m.clearLastInterpretation();
        String answer = m.extract(data, question);
        ParsedQuery pq = m.lastInterpretation();
        return (pq == null ? "" : pq.describe()) + " | " + (answer == null ? "" : answer);
    }

    // isto poredjenje kao za izborna pitanja: bez dijakritika, bez tacaka hiljada, decimalni zarez = tacka
    private static String norm(String s) {
        return utils.grammarUtils.normalizeForMatch(s).toLowerCase().replace("_", " ")
                .replaceAll("(?<=\\d)\\.(?=\\d{3})", "").replaceAll("(?<=\\d) (?=\\d{3})", "")
                .replaceAll("(?<=\\d),(?=\\d)", ".");
    }

    private static List<String[]> questions(String file) throws Exception {
        List<String[]> out = new ArrayList<>();
        try (InputStream in = Phase6Test.class.getResourceAsStream("/training/" + file)) {
            assertNotNull(in, file);
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    out.add(line.split("\t"));
                }
            }
        }
        return out;
    }

    private int score(AIModel m, String file, List<String> misses) throws Exception {
        int ok = 0;
        for (String[] q : questions(file)) {
            String got = norm(ask(m, AutoTables.doc(q[0]), q[1]));
            boolean all = true;
            for (String part : q[2].split(" && ")) {
                all &= got.contains(norm(part));
            }
            if (all) {
                ok++;
            } else {
                misses.add(q[0] + ": " + q[1]);
            }
        }
        return ok;
    }

    private static boolean[] numeric(TableData t) {
        boolean[] num = new boolean[t.getHeaders().size()];
        for (int c = 0; c < num.length; c++) {
            final int col = c;
            num[c] = t.getRows().stream().allMatch(r -> utils.NumberParser.parse(r.get(col), false) != null);
        }
        return num;
    }

    @Test
    void rolesComeFromValuesAndNames() {
        TableData z = AutoTables.table("Z");
        ColumnSense.Role[] roles = ColumnSense.roles(z.getHeaders(), z.getRows(), numeric(z));
        // Ime, Prezime, Sektor, Grad, Datum zaposlenja, Godine, Plata, Bonus
        assertEquals(List.of(ColumnSense.Role.NAZIV, ColumnSense.Role.NAZIV, ColumnSense.Role.GRUPA, ColumnSense.Role.GRUPA,
                ColumnSense.Role.DATUM, ColumnSense.Role.MERA, ColumnSense.Role.MERA, ColumnSense.Role.MERA), List.of(roles));
        // broj fakture i sifra artikla su sifre - ne sabiraju se; brojni broj racuna (svi razliciti, 9 cifara) takodje
        TableData f = AutoTables.table("F");
        assertEquals(ColumnSense.Role.SIFRA, ColumnSense.roles(f.getHeaders(), f.getRows(), numeric(f))[0]);
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            rows.add(List.of("Osoba" + i, "" + (160000000 + i), "" + (500 + i * 100)));
        }
        TableData u = new TableData(List.of("Uplatilac", "Broj računa", "Iznos"), rows);
        ColumnSense.Role[] ur = ColumnSense.roles(u.getHeaders(), rows, numeric(u));
        assertEquals(ColumnSense.Role.SIFRA, ur[1]);
        assertEquals(ColumnSense.Role.MERA, ur[2]);
    }

    @Test
    void abbreviationsAndStrictLexiconKeys() {
        assertEquals(List.of("jedinicna", "cena"), ColumnSense.headerWords("Jed. cena"));
        assertEquals(List.of("naziv", "artikal"), ColumnSense.headerWords("Naziv art."));
        assertEquals(List.of("kolicina"), ColumnSense.headerWords("Kol."));
        // "Kol." nije "Kolika" iz pitanja: prosecna cena, ne prosecna kolicina
        String a = ask(model, AutoTables.doc("M"), "Kolika je prosečna cena artikla?");
        assertTrue(norm(a).contains("8004"), a);
        // kljuc "staz" ne odgovara koloni "Status", "proizvodjac" ne odgovara koloni "Proizvod"
        assertFalse(ColumnSense.matchesKey(List.of("status"), List.of(List.of("staz"))));
        assertFalse(ColumnSense.matchesKey(List.of("proizvod"), List.of(List.of("proizvodjac"))));
        assertTrue(ColumnSense.matchesKey(List.of("cena", "po", "komadu"), List.of(List.of("cena"))));
        assertFalse(ColumnSense.matchesKey(List.of("godina", "studija"), List.of(List.of("godine"))));
    }

    @Test
    void synonymsAndAdjectivesFindTheColumn() {
        DocumentData z = AutoTables.doc("Z");
        String earns = ask(model, z, "Ko najviše zarađuje?");
        assertTrue(earns.contains("Kristina Gajić") && earns.contains("179000"), earns);
        String youngest = norm(ask(model, z, "Ko je najmlađi?"));
        assertTrue(youngest.contains("najmanje: godine") && youngest.contains("23"), youngest);
        String cheapest = ask(model, AutoTables.doc("M"), "Koji artikal je najjeftiniji?");
        assertTrue(cheapest.contains("Ručka") && cheapest.contains("1100"), cheapest);
        String newest = ask(model, AutoTables.doc("A"), "Najnoviji automobil");
        assertTrue(newest.contains("2022"), newest);
    }

    @Test
    void perPersonValuesAreAveragedPerGroupAndTotalsAreSummed() {
        // plata je vrednost po osobi: "su najvece plate" po gradu je prosek (Beograd), zbir bi bio Novi Sad
        String city = ask(model, AutoTables.doc("Z"), "U kom gradu su najveće plate?");
        assertTrue(city.contains("prosek") && city.contains("Beograd"), city);
        // iznos fakture se sabira po kupcu
        String buyer = ask(model, AutoTables.doc("F"), "Koji kupac je potrošio najviše?");
        assertTrue(buyer.contains("Omega Group") && buyer.contains("1525700"), buyer);
        // jednina ("najveca plata") pita gde je pojedinacna najveca plata - to ostaje obicnoj pretrazi
        String single = ask(model, AutoTables.doc("Z"), "U kom gradu je najveća plata?");
        assertFalse(single.contains("prosek"), single);
    }

    @Test
    void negationOrdinalsAndUnknownCountUnits() {
        String unpaid = ask(model, AutoTables.doc("F"), "Koliko faktura nije plaćeno?");
        assertTrue(unpaid.contains("Neplaćeno") && unpaid.contains(": 10 ("), unpaid);
        String first = ask(model, AutoTables.doc("S"), "Koliko studenata je na prvoj godini?");
        assertTrue(first.contains(": 11 ("), first);
        String expensive = ask(model, AutoTables.doc("N"), "Koliko nekretnina košta više od 300000?");
        assertTrue(expensive.contains(": 7 ("), expensive);
        // "u marketingu" je sektor Marketing, ne ime Marko
        String marketing = ask(model, AutoTables.doc("Z"), "Kolika je ukupna plata u marketingu?");
        assertTrue(marketing.contains("Marketing") && marketing.contains("390000"), marketing);
    }

    @Test
    void questionSetsMeetMeasuredAccuracy() throws Exception {
        List<String> misses = new ArrayList<>();
        assertEquals(40, score(model, "auto-questions.tsv", misses), misses.toString());
        misses.clear();
        assertTrue(score(model, "auto-heldout.tsv", misses) >= 29, misses.toString());
        misses.clear();
        assertTrue(score(model, "auto-heldout2.tsv", misses) >= 19, misses.toString());
    }

    @Test
    void zorka19IsUnchangedOnOrdinaryTables() throws Exception {
        AIModel old = newModel(AIModel.FEATURES_ZORKA_1_9);
        List<String> misses = new ArrayList<>();
        // izmereno pre Zorke 2.0 - stari model radi kao i ranije
        assertEquals(21, score(old, "auto-questions.tsv", misses), misses.toString());
        assertFalse(ask(old, AutoTables.doc("Z"), "Ko najviše zarađuje?").contains("Kristina"));
    }

    @Test
    void electionPackStillWinsOverInferredMeanings() {
        // tabela sa paketom konteksta ne dobija izvedene pojmove - izborna pitanja se tumace isto kao u Zorki 1.9
        List<String> headers = List.of("bm_naziv", "opstina", "okrug_region", "upisani_biraci", "glasali_biraci",
                "vazeci_glasovi", "nevazeci_listici", "lista_1", "lista_2", "lista_3");
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("ОШ \"АРНАЈЕВО\"", "Барајево", "Београд", "100", "60", "58", "2", "30", "8", "20"));
        rows.add(List.of("ДОМ КУЛТУРЕ", "Кладово", "Бор", "300", "120", "118", "2", "90", "8", "20"));
        rows.add(List.of("МЕСНА ЗАЈЕДНИЦА", "Кладово", "Бор", "50", "0", "0", "0", "0", "0", "0"));
        DocumentData data = new DocumentData(new ArrayList<>(List.of(new TableData(headers, rows))), "");
        AIModel old = newModel(AIModel.FEATURES_ZORKA_1_9);
        for (String q : List.of("Kolika je izlaznost?", "Na koliko mesta je lista_1 dobila više od 50 glasova?",
                "Koja lista je pobedila?", "Izlaznost po opštinama")) {
            assertEquals(ask(old, data, q), ask(model, data, q), q);
        }
    }

    @Test
    void shippedModelIsZorka20AndNewest() throws Exception {
        AIModel shipped = AIModel.load("models/zorka-2.0.bin");
        assertEquals(AIModel.FEATURES_ZORKA_2_0, shipped.getFeatureSet());
        List<String> lines = Files.readAllLines(Path.of("models/models.txt"));
        long newest = 0;
        String newestName = null;
        for (String l : lines) {
            String[] p = l.split("\t");
            if (p.length >= 3 && Long.parseLong(p[2].trim()) > newest) {
                newest = Long.parseLong(p[2].trim());
                newestName = p[0];
            }
        }
        assertEquals("Zorka 2.0", newestName);
    }

    @Test
    void heldOutQuestionsAreNotTuningQuestions() throws Exception {
        Set<String> tuning = new HashSet<>();
        for (String[] q : questions("auto-questions.tsv")) {
            tuning.add(q[1].toLowerCase());
        }
        for (String file : List.of("auto-heldout.tsv", "auto-heldout2.tsv")) {
            for (String[] q : questions(file)) {
                assertFalse(tuning.contains(q[1].toLowerCase()), q[1]);
            }
        }
    }
}
