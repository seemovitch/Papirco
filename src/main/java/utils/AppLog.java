package utils;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

// Lokalni dnevnik gresaka (Faza 2): korisnik vidi kratku, razumljivu poruku i oznaku greske ("E-1432-3"), a sve
// detalje (stack trace, verzija programa, Java, sistem) ide u logs/papirco-0.log u radnom direktorijumu - taj fajl
// korisnik moze da posalje podrsci. Fajl se rotira (najvise 3 fajla po 1 MB), nista se ne salje nikuda.
// Samo java.util.logging iz JDK-a - bez dodatnih biblioteka.
public final class AppLog {

    public static final Path DIR = AppPaths.of("logs");
    static final int LIMIT_BYTES = 1024 * 1024;
    static final int FILES = 3;

    private static final Logger LOG = Logger.getLogger("papirco");
    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static volatile boolean initialized;
    private static volatile Path directory = DIR;

    private AppLog() {
    }

    // Poziva se jednom na pocetku (GUI i CLI); bez toga se poruke samo prosledjuju standardnom izlazu
    public static synchronized void init(String appVersion) {
        if (initialized) {
            return;
        }
        initialized = true;
        LOG.setUseParentHandlers(false);
        LOG.setLevel(Level.INFO);
        try {
            Files.createDirectories(directory);
            FileHandler file = new FileHandler(directory.resolve("papirco-%g.log").toString(), LIMIT_BYTES, FILES, true);
            file.setEncoding("UTF-8");
            file.setFormatter(new LineFormatter());
            LOG.addHandler(file);
        } catch (IOException | SecurityException e) {
            // bez prava pisanja u radni direktorijum program i dalje radi, samo bez dnevnika
            LOG.setUseParentHandlers(true);
        }
        info("Pokretanje: " + appVersion + " · Java " + System.getProperty("java.version") + " · "
                + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " · memorija do " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB");
    }

    // Za testove: dnevnik u drugom direktorijumu
    public static synchronized void useDirectory(Path dir) {
        directory = dir;
    }

    public static void info(String message) {
        LOG.info(message);
    }

    public static void warn(String message) {
        LOG.warning(message);
    }

    // Belezi gresku sa svim detaljima i vraca oznaku koju korisnik vidi (po njoj se greska nalazi u dnevniku)
    public static String error(String context, Throwable t) {
        String id = "E-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HHmm")) + "-" + COUNTER.incrementAndGet();
        StringWriter trace = new StringWriter();
        if (t != null) {
            t.printStackTrace(new PrintWriter(trace));
        }
        LOG.severe("[" + id + "] " + context + (t == null ? "" : "\n" + trace));
        return id;
    }

    // Poruka za korisnika: "Greska pri <context>: <razlog>. Detalji su u logs/papirco-0.log (oznaka E-1432-3)."
    // Razlog je poruka izuzetka samo kad je napisana za ljude (nasa poruka, fajl ne postoji, nema prava...); za
    // programske greske (NullPointerException, indeks van opsega...) pise "neocekivana greska".
    public static String userMessage(String context, Throwable t) {
        String id = error(context, t);
        return "Greška pri " + context + ": " + reason(t) + ". Detalji su u " + DIR.resolve("papirco-0.log")
                + " (oznaka " + id + ").";
    }

    // Upozorenje (program nastavlja da radi): "Upozorenje: podesavanja nisu sacuvana (razlog, oznaka E-1432-3)"
    public static String warning(String what, Throwable t) {
        String id = error("Upozorenje: " + what, t);
        return "Upozorenje: " + what + " (" + reason(t) + ", oznaka " + id + ")";
    }

    static String reason(Throwable t) {
        Throwable root = t;
        while (root != null && root.getCause() != null && root.getCause() != root
                && (root instanceof RuntimeException && root.getClass() == RuntimeException.class
                || root instanceof java.util.concurrent.ExecutionException
                || root instanceof java.lang.reflect.InvocationTargetException)) {
            root = root.getCause();
        }
        if (root == null) {
            return "nepoznat uzrok";
        }
        if (root instanceof java.nio.file.NoSuchFileException e) {
            return "fajl ne postoji (" + e.getFile() + ")";
        }
        if (root instanceof java.nio.file.AccessDeniedException e) {
            return "nema prava pristupa fajlu (" + e.getFile() + ")";
        }
        if (root instanceof java.io.FileNotFoundException) {
            return "fajl ne postoji ili je otvoren u drugom programu";
        }
        if (root instanceof OutOfMemoryError) {
            return "nema dovoljno memorije za ovaj fajl";
        }
        String msg = root.getMessage();
        boolean programmingError = root instanceof NullPointerException || root instanceof IndexOutOfBoundsException
                || root instanceof ClassCastException || root instanceof IllegalMonitorStateException
                || root instanceof ArithmeticException || root instanceof StackOverflowError;
        if (programmingError || msg == null || msg.isBlank() || msg.length() > 300) {
            return "neočekivana greška u programu";
        }
        return msg.strip().replaceAll("[.\\s]+$", "");
    }

    private static final class LineFormatter extends Formatter {
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

        @Override
        public String format(LogRecord r) {
            return LocalDateTime.now().format(TIME) + " " + r.getLevel().getName() + " " + r.getMessage()
                    + System.lineSeparator();
        }
    }
}
