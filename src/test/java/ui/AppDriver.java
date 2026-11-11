package ui;

import javafx.application.Platform;
import javafx.stage.Stage;
import utils.I18n;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Obuka/merenje na stvarnim fajlovima kroz PRAVI prozor (AppWindow), bez klikova: prozor se pokrene nevidljiv, fajlovi
// se ucitaju istim metodama kao klik na karticu, a zahtev ide istim putem kao dugme "Pošalji" (forZorka + processPrompt).
// Proverava se konacna poruka u cetu; za popunjavanje - broj i tekst napravljenih fajlova.
//
// Skup: postavka<TAB>zahtev<TAB>ocekivano (vidi resources/training/data-questions.tsv).
// Pokretanje IZ RADNOG FOLDERA koji ima kopiju models/ (prozor tamo pise istoriju i dnevnike), sa -Duser.home=<folder>
// da popunjeni fajlovi ne idu na pravi Desktop:
//   java -Duser.home=<radni>\home -Dpapirco.data=<Desktop\Data> -cp ... ui.AppDriver <skup.tsv>... [-v]
public final class AppDriver {

    private static AppWindow app;
    private static Stage stage;

    public static void main(String[] args) throws Exception {
        boolean verbose = List.of(args).contains("-v");
        // -auto: skupovi nad test tabelama Zorke (auto-questions.tsv, english-questions.tsv...) - postavka je id tabele
        boolean auto = List.of(args).contains("-auto");
        Path data = Path.of(System.getProperty("papirco.data", System.getProperty("user.home") + "/Desktop/Data"));
        CountDownLatch up = new CountDownLatch(1);
        Platform.startup(() -> {
            try {
                app = new AppWindow();
                stage = new Stage();
                stage.setOpacity(0);
                stage.setX(-30000);
                app.start(stage);
                stage.setX(-30000);
            } catch (Exception e) {
                e.printStackTrace();
            }
            up.countDown();
        });
        up.await();
        Platform.setImplicitExit(false);
        int allN = 0;
        int allOk = 0;
        try {
            for (String set : args) {
                if (set.startsWith("-")) {
                    continue;
                }
                int n = 0;
                int ok = 0;
                String loaded = null;
                for (String line : Files.readAllLines(Path.of(set), StandardCharsets.UTF_8)) {
                    if (line.isBlank() || line.startsWith("#")) {
                        continue;
                    }
                    String[] p = line.split("\t");
                    String setup = p[0];
                    boolean english = setup.startsWith("en:") || List.of(args).contains("-en");
                    setup = setup.replaceFirst("^en:", "");
                    if (auto) {
                        setup = "T:" + setup;
                    }
                    I18n.setLanguage(english ? I18n.Lang.EN : I18n.Lang.SR);
                    if (!setup.equals(loaded)) {
                        setup(setup, data);
                        loaded = setup;
                    }
                    long t0 = System.nanoTime();
                    String answer;
                    String verdict;
                    try {
                        answer = ask(p[1]);
                        verdict = check(answer, List.of(p[2].split(" && ")));
                    } catch (Throwable t) {
                        Throwable root = t;
                        while (root.getCause() != null) {
                            root = root.getCause();
                        }
                        answer = "(greška: " + root + ")";
                        verdict = "greška";
                        root.printStackTrace(System.out);
                    }
                    long ms = (System.nanoTime() - t0) / 1_000_000;
                    boolean good = verdict == null;
                    n++;
                    ok += good ? 1 : 0;
                    if (verbose || !good) {
                        System.out.println((good ? "+ " : "- ") + p[0] + " | " + p[1] + "   (" + ms + " ms)\n     očekivano: " + p[2]
                                + (good ? "" : "   [" + verdict + "]") + "\n     odgovor:   "
                                + oneLine(answer, 300));
                    }
                }
                System.out.printf("%s: %d/%d%n%n", Path.of(set).getFileName(), ok, n);
                System.out.flush();
                allN += n;
                allOk += ok;
            }
            System.out.printf("UKUPNO: %d/%d%n", allOk, allN);
        } finally {
            I18n.setLanguage(I18n.Lang.SR);
            Platform.exit();
            System.exit(0);
        }
    }

    // Ucitavanje fajlova kao klikom: Z, C25, C26, CC (oba cenovnika zajedno), U, PZ (sablon + zaposleni)
    private static void setup(String setup, Path data) throws Exception {
        set("currentFormTemplate", null);
        set("currentFormPath", null);
        if (setup.startsWith("T:")) {
            loadDoc(autoTable(setup.substring(2)));
            flush();
            return;
        }
        switch (setup) {
            case "Z" -> loadDoc(data.resolve("zaposleni_demo.xlsx"));
            case "C25" -> loadDoc(data.resolve("Cenovnik_2025.xlsx"));
            case "C26" -> loadDoc(data.resolve("Cenovnik_2026.xlsx"));
            case "U" -> loadDoc(data.resolve("Ugovor_o_saradnji.pdf"));
            case "CC" -> {
                loadDoc(data.resolve("Cenovnik_2025.xlsx"));
                @SuppressWarnings("unchecked")
                List<File> attached = (List<File>) get("attachedDocuments");
                attached.add(data.resolve("Cenovnik_2026.xlsx").toFile());
                call("rebuildCurrentDocumentFromAttached");
            }
            case "PZ" -> {
                loadDoc(data.resolve("zaposleni_demo.xlsx"));
                call("doLoadFormFile", new Class<?>[]{File.class, boolean.class}, data.resolve("Potvrda_o_zaposlenju.docx").toFile(), false);
            }
            default -> throw new IllegalArgumentException("nepoznata postavka: " + setup);
        }
        flush();
    }

    // Test tabele Zorke (agent.AutoTables) kao Excel fajlovi u radnom folderu - isti put kroz prozor kao pravi fajl
    private static Path autoTable(String id) throws Exception {
        Path file = Path.of("auto-" + id + ".xlsx").toAbsolutePath();
        if (Files.exists(file)) {
            return file;
        }
        Method doc = Class.forName("agent.AutoTables").getDeclaredMethod("doc", String.class);
        doc.setAccessible(true);
        model.TableData t = ((model.DocumentData) doc.invoke(null, id)).getTables().get(0);
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            org.apache.poi.ss.usermodel.Sheet sh = wb.createSheet("Podaci");
            org.apache.poi.ss.usermodel.Row h = sh.createRow(0);
            for (int c = 0; c < t.getHeaders().size(); c++) {
                h.createCell(c).setCellValue(t.getHeaders().get(c));
            }
            for (int r = 0; r < t.getRows().size(); r++) {
                org.apache.poi.ss.usermodel.Row row = sh.createRow(r + 1);
                List<String> cells = t.getRows().get(r);
                for (int c = 0; c < cells.size(); c++) {
                    String v = cells.get(c);
                    // brojevi kao brojevi (kao u pravom Excelu); "9,86" i datumi ostaju tekst
                    if (v.matches("-?\\d{1,15}")) {
                        row.createCell(c).setCellValue(Double.parseDouble(v));
                    } else {
                        row.createCell(c).setCellValue(v);
                    }
                }
            }
            try (var out = Files.newOutputStream(file)) {
                wb.write(out);
            }
        }
        return file;
    }

    private static void loadDoc(Path file) throws Exception {
        call("doLoadDocumentFile", new Class<?>[]{File.class}, file.toFile());
    }

    // Zahtev istim putem kao dugme "Pošalji"; vraca poruke asistenta koje su posle toga stigle u cet
    private static long askedAt;

    private static String ask(String input) throws Exception {
        askedAt = System.currentTimeMillis();
        @SuppressWarnings("unchecked")
        List<String> transcript = (List<String>) get("chatTranscript");
        flush();
        int before = transcript.size();
        set("qwenStage", 0);
        set("qwenOriginal", input);
        Method fz = AppWindow.class.getDeclaredMethod("forZorka", String.class);
        fz.setAccessible(true);
        String q = (String) fz.invoke(app, input);
        call("processPrompt", new Class<?>[]{String.class}, q);
        flush();
        flush();
        List<String> out = new ArrayList<>();
        for (int i = before; i < transcript.size(); i++) {
            out.add(transcript.get(i).replaceFirst("^\\[[^]]*] [^:]+: ", ""));
        }
        return String.join("\n", out);
    }

    // null = tacno; inace razlog
    static String check(String answer, List<String> keys) throws Exception {
        String text = answer;
        List<String> want = new ArrayList<>();
        for (String k : keys) {
            if (k.startsWith("#")) {
                int expected = Integer.parseInt(k.substring(1));
                Matcher m = Pattern.compile("(?:sačuvano u|saved to): (.+?)(?: \\(|$)", Pattern.MULTILINE).matcher(answer);
                if (!m.find()) {
                    return "nema napravljenih fajlova";
                }
                Path folder = Path.of(m.group(1).trim());
                List<Path> files;
                // samo fajlovi napravljeni ovim zahtevom (folder moze imati i ranije)
                try (var s = Files.list(folder)) {
                    files = s.filter(f -> f.toString().matches("(?i).*\\.(docx|pdf)$"))
                            .filter(f -> f.toFile().lastModified() >= askedAt - 5).toList();
                }
                if (files.size() != expected) {
                    return "fajlova " + files.size() + ", treba " + expected;
                }
                StringBuilder sb = new StringBuilder();
                for (Path f : files) {
                    sb.append(fileText(f)).append('\n');
                }
                text = sb.toString();
            } else {
                want.add(k);
            }
        }
        String a = norm(text);
        for (String k : want) {
            if (!a.contains(norm(k))) {
                return "nema \"" + k + "\"";
            }
        }
        return null;
    }

    private static String fileText(Path f) throws Exception {
        if (f.toString().toLowerCase(Locale.ROOT).endsWith(".docx")) {
            try (InputStream in = Files.newInputStream(f);
                 org.apache.poi.xwpf.usermodel.XWPFDocument d = new org.apache.poi.xwpf.usermodel.XWPFDocument(in);
                 org.apache.poi.xwpf.extractor.XWPFWordExtractor ex = new org.apache.poi.xwpf.extractor.XWPFWordExtractor(d)) {
                return ex.getText();
            }
        }
        try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.pdmodel.PDDocument.load(f.toFile())) {
            return new org.apache.pdfbox.text.PDFTextStripper().getText(d);
        }
    }

    // bez kvacica i velikih slova; brojevi bez razdvajanja hiljada, decimalni zarez -> tacka (srpski i engleski zapis)
    static String norm(String s) {
        String n = utils.grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT);
        n = n.replaceAll("(?<=\\d)[.,](?=\\d{3}(?!\\d))", "");
        n = n.replaceAll("(?<=\\d),(?=\\d)", ".");
        return n;
    }

    private static String oneLine(String s, int max) {
        String o = s.replace("\n", " / ");
        return o.length() > max ? o.substring(0, max) + "…" : o;
    }

    private static void flush() throws InterruptedException {
        CountDownLatch l = new CountDownLatch(1);
        Platform.runLater(l::countDown);
        l.await();
    }

    private static Object call(String name, Class<?>[] types, Object... argv) throws Exception {
        Method m = AppWindow.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(app, argv);
    }

    private static Object call(String name) throws Exception {
        return call(name, new Class<?>[0]);
    }

    private static Object get(String name) throws Exception {
        Field f = AppWindow.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(app);
    }

    private static void set(String name, Object value) throws Exception {
        Field f = AppWindow.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(app, value);
    }
}
