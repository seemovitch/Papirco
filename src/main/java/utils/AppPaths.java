package utils;

//Gde aplikacija cuva svoje fajlove (modele, dnevnik ucenja, podesavanja, istoriju...).
//Pokrenuta iz projekta (IntelliJ, mvn, java -cp): kao i do sada, u radnom direktorijumu.
//Instalirana (instaler napravljen alatom jpackage, koji postavlja svojstvo "jpackage.app-path"): u
//%LOCALAPPDATA%\Papirco, jer folder instalacije (Program Files) nije upisiv; fabricki modeli iz instalacije se pri
//pokretanju kopiraju tamo, a lokalno nauceno (models/local) se nikad ne dira.
//made by: @seemovitch

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class AppPaths {

    private static final Path DATA_DIR = dataDir();

    private AppPaths() {
    }

    private static Path dataDir() {
        if (System.getProperty("jpackage.app-path") == null) {
            return null;
        }
        String local = System.getenv("LOCALAPPDATA");
        Path base = local != null && !local.isBlank() ? Path.of(local)
                : Path.of(System.getProperty("user.home"), "AppData", "Local");
        return base.resolve("Papirco");
    }

    public static boolean installed() {
        return DATA_DIR != null;
    }

    // Putanja fajla ili foldera aplikacije (relativna u projektu, u %LOCALAPPDATA%\Papirco kad je instalirana)
    public static Path of(String name) {
        return DATA_DIR == null ? Path.of(name) : DATA_DIR.resolve(name);
    }

    // Poziva se jednom, na pocetku main-a: priprema folder podataka instalirane aplikacije
    public static void prepare() {
        if (DATA_DIR == null) {
            return;
        }
        try {
            Files.createDirectories(DATA_DIR);
            Path shipped = Path.of(System.getProperty("jpackage.app-path")).toAbsolutePath().getParent()
                    .resolve("app").resolve("models");
            if (Files.isDirectory(shipped)) {
                copyFactoryModels(shipped, DATA_DIR.resolve("models"));
            }
        } catch (IOException e) {
            System.err.println("Papirco: folder podataka nije pripremljen: " + e.getMessage());
        }
    }

    // Fabricki .bin fajlovi se uvek osvezavaju iz instalacije (nikad se ne menjaju tokom rada); spisak verzija
    // (models.txt) se dopunjuje samo verzijama koje jos nisu u njemu, da se ne izgube lokalno registrovane
    static void copyFactoryModels(Path shipped, Path target) throws IOException {
        Files.createDirectories(target);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(shipped, "*.bin")) {
            for (Path f : files) {
                Files.copy(f, target.resolve(f.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Path shippedManifest = shipped.resolve("models.txt");
        Path manifest = target.resolve("models.txt");
        if (!Files.exists(shippedManifest)) {
            return;
        }
        if (!Files.exists(manifest)) {
            Files.copy(shippedManifest, manifest);
            return;
        }
        List<String> lines = new ArrayList<>();
        Set<String> known = new HashSet<>();
        for (String line : Files.readAllLines(manifest, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                lines.add(line);
                known.add(line.split("\t", 2)[0]);
            }
        }
        boolean added = false;
        for (String line : Files.readAllLines(shippedManifest, StandardCharsets.UTF_8)) {
            if (!line.isBlank() && known.add(line.split("\t", 2)[0])) {
                lines.add(line);
                added = true;
            }
        }
        if (added) {
            Files.write(manifest, lines, StandardCharsets.UTF_8);
        }
    }
}
