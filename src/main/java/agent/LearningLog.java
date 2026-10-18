package agent;

import agent.AIModel.TrainingExample;
import agent.IntentClassifier.Intent;
import utils.grammarUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Dnevnik ucenja: svaka povratna informacija korisnika (upit, kako je protumacen, sta je asistent uradio, "Da"/"Ne",
// ispravna namera) kao jedan red u learning-log.tsv. Naucene lekcije NISU samo "upecene" u brojace modela - model se u
// svakom trenutku moze ponovo napraviti kao ugradjeni korpus + AKTIVNE lekcije iz dnevnika (vidi Learner.rebuildIntent),
// pa ucenje prezivi novu verziju korpusa, lekcija se moze zaboraviti (/zaboravi), a sve je proverljivo (otvara se u Excelu).
//
// Status reda: AKTIVNO - lekcija koju model uci; BELESKA - samo zabelezeno ("Ne" bez ispravne namere, nema sta da se
// nauci); ODBIJENO - lekciju je odbio regresioni test (pokvarila bi ranije potvrdjene primere); ZABORAVLJENO - korisnik
// je trazio da se zaboravi.
public final class LearningLog {

    public enum Status { AKTIVNO, BELESKA, ODBIJENO, ZABORAVLJENO }

    public record Entry(long id, String time, String model, String prompt, Intent predicted, String verdict,
                        Intent correct, String reason, String interpretation, Status status) {

        // Namera koju ovaj red uci: ispravljena ako je korisnik rekao koja je trebalo, inace potvrdjena ("Da")
        public Intent lessonIntent() {
            if (correct != null) {
                return correct;
            }
            return "DA".equals(verdict) ? predicted : null;
        }

        public boolean isActiveLesson() {
            return status == Status.AKTIVNO && lessonIntent() != null;
        }
    }

    static final String HEADER = String.join("\t", "id", "vreme", "model", "upit", "namera", "odgovor",
            "ispravna_namera", "razlog", "tumacenje", "status");

    private final Path file;

    public LearningLog(Path file) {
        this.file = file;
    }

    public Path file() {
        return file;
    }

    public synchronized List<Entry> entries() {
        if (!Files.exists(file)) {
            return List.of();
        }
        List<Entry> result = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                Entry e = parse(line);
                if (e != null) {
                    result.add(e);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return result;
    }

    // Dodaje red i vraca ga sa dodeljenim id-jem (najveci postojeci + 1)
    public synchronized Entry append(String model, String prompt, Intent predicted, String verdict, Intent correct,
                                     String reason, String interpretation, Status status) throws IOException {
        long id = entries().stream().mapToLong(Entry::id).max().orElse(0) + 1;
        Entry e = new Entry(id, LocalDateTime.now().toString(), model, prompt, predicted, verdict, correct, reason,
                interpretation, status);
        if (!Files.exists(file)) {
            Files.writeString(file, HEADER + System.lineSeparator(), StandardCharsets.UTF_8);
        }
        Files.writeString(file, format(e) + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        return e;
    }

    // Lekcije koje model treba da zna (AKTIVNE), po redosledu ucenja; za isti upit (posle normalizacije: pismo,
    // dijakritici, velika slova) vazi POSLEDNJA - "Da" pa kasnije ispravka istog upita = samo ispravka
    public synchronized List<TrainingExample> lessons() {
        Map<String, TrainingExample> byText = new LinkedHashMap<>();
        for (Entry e : entries()) {
            if (e.isActiveLesson()) {
                String key = key(e.prompt());
                byText.remove(key);
                byText.put(key, new TrainingExample(e.prompt(), e.lessonIntent()));
            }
        }
        return new ArrayList<>(byText.values());
    }

    // Oznacava kao ZABORAVLJENO sve aktivne lekcije ciji upit sadrzi dati tekst (normalizovano) - vraca zaboravljene
    public synchronized List<Entry> forget(String text) throws IOException {
        String needle = key(text);
        if (needle.isBlank()) {
            return List.of();
        }
        List<Entry> all = entries();
        List<Entry> forgotten = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        for (Entry e : all) {
            Entry out = e;
            if (e.isActiveLesson() && key(e.prompt()).contains(needle)) {
                out = new Entry(e.id(), e.time(), e.model(), e.prompt(), e.predicted(), e.verdict(), e.correct(),
                        e.reason(), e.interpretation(), Status.ZABORAVLJENO);
                forgotten.add(out);
            }
            lines.add(format(out));
        }
        if (!forgotten.isEmpty()) {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, lines, StandardCharsets.UTF_8);
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return forgotten;
    }

    // Jednokratni prelazak sa starog feedback.tsv (vreme, model, namera, odgovor, razlog, upit): radi samo dok dnevnik
    // jos ne postoji, da se lekcije naucene pre dnevnika ne izgube pri sledecem ponovnom treniranju. Vraca broj redova.
    public synchronized int importLegacyFeedback(Path feedbackTsv) throws IOException {
        if (Files.exists(file) || !Files.exists(feedbackTsv)) {
            return 0;
        }
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        long id = 0;
        for (String line : Files.readAllLines(feedbackTsv, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            if (f.length < 6) {
                continue;
            }
            Intent predicted = intentOrNull(f[2]);
            if (predicted == null) {
                continue;
            }
            String verdict = f[3];
            Intent correct = null;
            String prefix = "Pogrešno popunjeno: ";
            if (f[4].startsWith(prefix)) {
                correct = intentFromLabel(f[4].substring(prefix.length()));
            }
            Status status = "DA".equals(verdict) || correct != null ? Status.AKTIVNO : Status.BELESKA;
            lines.add(format(new Entry(++id, f[0], f[1], f[5], predicted, verdict, correct, f[4], "", status)));
        }
        Files.write(file, lines, StandardCharsets.UTF_8);
        return (int) id;
    }

    // Nazivi namera kako ih korisnik vidi u dugmicima povratne informacije
    public static String intentLabel(Intent intent) {
        return switch (intent) {
            case FILL_FORM -> "Popunjavanje obrasca";
            case EXTRACT_INFORMATION -> "Pitanje o podacima";
            case MERGE_DOCUMENTS -> "Spajanje dokumenata u Excel";
            case AGGREGATE_QUERY -> "Agregatni upit (prosek/zbir/najveća...)";
        };
    }

    public static Intent intentFromLabel(String label) {
        for (Intent i : Intent.values()) {
            if (intentLabel(i).equals(label.trim())) {
                return i;
            }
        }
        return null;
    }

    static String key(String prompt) {
        return grammarUtils.normalizeForMatch(prompt == null ? "" : prompt).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static String format(Entry e) {
        return String.join("\t", String.valueOf(e.id()), clean(e.time()), clean(e.model()), clean(e.prompt()),
                e.predicted() == null ? "" : e.predicted().name(), clean(e.verdict()),
                e.correct() == null ? "" : e.correct().name(), clean(e.reason()), clean(e.interpretation()),
                e.status().name());
    }

    private static Entry parse(String line) {
        String[] f = line.split("\t", -1);
        if (f.length < 10 || f[0].equals("id")) {
            return null;
        }
        try {
            return new Entry(Long.parseLong(f[0]), f[1], f[2], f[3], intentOrNull(f[4]), f[5], intentOrNull(f[6]),
                    f[7], f[8], Status.valueOf(f[9].trim()));
        } catch (IllegalArgumentException e) {
            return null; // rucno pokvaren red se preskace, ne obara ucitavanje
        }
    }

    private static Intent intentOrNull(String s) {
        try {
            return s == null || s.isBlank() ? null : Intent.valueOf(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\t\\r\\n]+", " ");
    }
}
