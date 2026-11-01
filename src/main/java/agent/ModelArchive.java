package agent;

//Arhiva poznatih verzija naucenog modela ("Zorka 1.0", kasnije "Zorka 1.1", "Zorka 2.0"...): svaka verzija je
//zaseban .bin fajl u models/, popisan u models/models.txt (naziv\tfajl naziv\tvreme kreiranja, jedna verzija po
//redu). Prvi put kad se arhiva pokrene (models/models.txt jos ne postoji), pravi je i registruje "Zorka 1.0" -
//ako vec postoji naucen model iz vremena PRE arhive (ai-model.bin u radnom direktorijumu), on postaje bas ta
//verzija (premesti se), umesto da se odbaci. Nova verzija se kasnije dodaje pozivom register(...) - odatle je
//odmah dostupna svakome ko cita list() (npr. meni modela u AppWindow), bez ikakve druge izmene.
//made by: @seemovitch

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ModelArchive {

    public record ModelEntry(String name, String fileName, long createdMillis) {
    }

    public static final String FIRST_MODEL_NAME = "Zorka 1.0";

    private static final Path DIR = utils.AppPaths.of("models");
    private static final Path MANIFEST = DIR.resolve("models.txt");
    private static final Path LOCAL_DIR = DIR.resolve("local");
    // Stanje modela od pre arhive - ako postoji a arhiva jos ne postoji, njega preuzima prva verzija ("Zorka 1.0")
    private static final Path LEGACY_MODEL_FILE = utils.AppPaths.of("ai-model.bin");

    // Sve poznate verzije, redom kako su registrovane (najstarija/podrazumevana prva). Prvi poziv u radnom
    // direktorijumu pravi arhivu ako je jos nema (uz migraciju eventualnog ai-model.bin).
    public List<ModelEntry> list() {
        try {
            ensureBootstrapped();
        } catch (IOException e) {
            List<ModelEntry> fallback = new ArrayList<>();
            fallback.add(defaultEntry());
            return fallback;
        }
        List<ModelEntry> entries = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(MANIFEST, StandardCharsets.UTF_8)) {
                String[] parts = line.split("\t", 3);
                if (parts.length == 3) {
                    try {
                        entries.add(new ModelEntry(parts[0], parts[1], Long.parseLong(parts[2])));
                    } catch (NumberFormatException ignored) {
                        // preskoci nevazeci red umesto da sruši citavu listu
                    }
                }
            }
        } catch (IOException ignored) {
            // pada na podrazumevano ispod
        }
        if (entries.isEmpty()) {
            entries.add(defaultEntry());
        }
        return entries;
    }

    // NAJNOVIJA verzija (po vremenu kreiranja) - ona je podrazumevana pri pokretanju GUI-ja i CLI-ja
    public ModelEntry latest() {
        ModelEntry best = null;
        for (ModelEntry e : list()) {
            if (best == null || e.createdMillis() >= best.createdMillis()) {
                best = e;
            }
        }
        return best;
    }

    // Fabricka (u git-u) kopija te verzije - nikad se ne menja tokom rada aplikacije
    public Path shippedFileFor(ModelEntry entry) {
        return DIR.resolve(entry.fileName());
    }

    // Lokalna kopija te verzije sa svim sto je naucila na ovom racunaru (models/local/, nije u git-u) - ovde se cuva
    // svako dotreniravanje, pa se fabricki .bin u git-u ne menja pri svakom promptu
    public Path fileFor(ModelEntry entry) {
        return LOCAL_DIR.resolve(entry.fileName());
    }

    // Odakle se verzija ucitava: lokalna kopija ako postoji, inace fabricka
    public Path fileToLoad(ModelEntry entry) {
        Path local = fileFor(entry);
        return Files.exists(local) ? local : shippedFileFor(entry);
    }

    // Putanja za cuvanje (lokalna kopija), uz pravljenje models/local/ ako jos ne postoji
    public Path saveTarget(ModelEntry entry) throws IOException {
        Files.createDirectories(LOCAL_DIR);
        return fileFor(entry);
    }

    // Registruje NOVU verziju (npr. buduce "Zorka 1.1") - ako ime vec postoji, vraca POSTOJECI zapis nepromenjen.
    // Sama ne pravi .bin fajl - to radi pozivalac (npr. model.save(archive.shippedFileFor(entry).toString())), tipicno
    // tako sto sacuva TRENUTNO stanje modela pod novim imenom pre nego sto nastavi da ga menja.
    public ModelEntry register(String name, String fileName) throws IOException {
        ensureBootstrapped();
        for (ModelEntry e : list()) {
            if (e.name().equalsIgnoreCase(name)) {
                return e;
            }
        }
        ModelEntry entry = new ModelEntry(name, fileName, System.currentTimeMillis());
        Files.writeString(MANIFEST, entry.name() + "\t" + entry.fileName() + "\t" + entry.createdMillis() + System.lineSeparator(),
                StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return entry;
    }

    private ModelEntry defaultEntry() {
        return new ModelEntry(FIRST_MODEL_NAME, fileNameFor(FIRST_MODEL_NAME), 0L);
    }

    private void ensureBootstrapped() throws IOException {
        if (Files.exists(MANIFEST)) {
            return;
        }
        Files.createDirectories(DIR);
        String fileName = fileNameFor(FIRST_MODEL_NAME);
        Path target = DIR.resolve(fileName);
        if (!Files.exists(target) && Files.exists(LEGACY_MODEL_FILE)) {
            Files.move(LEGACY_MODEL_FILE, target);
        }
        Files.writeString(MANIFEST, FIRST_MODEL_NAME + "\t" + fileName + "\t" + System.currentTimeMillis() + System.lineSeparator(),
                StandardCharsets.UTF_8);
    }

    private static String fileNameFor(String name) {
        String sanitized = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]+", "-").replaceAll("^-+|-+$", "");
        return sanitized + ".bin";
    }
}
