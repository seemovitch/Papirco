package form;

//Registar korisnicki napravljenih sablona (vidi CustomTemplateCodec/CustomTemplatePackage): svaki sablon je
//zaseban ".papirco-template" fajl u custom-templates/, popisan u custom-templates/templates.txt (naziv\tfajl
//naziv\tvreme kreiranja, jedan sablon po redu) - isti oblik manifesta kao agent.ModelArchive koristi za modele.
//Za razliku od modela, ovde nema "podrazumevanog prvog" sablona niti migracije stare verzije - ako manifest
//ne postoji ili je prazan, lista sablona je prosto prazna.
//made by: @seemovitch

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class TemplateArchive {

    public record TemplateEntry(String name, String fileName, long createdMillis) {
    }

    private static final Path DIR = utils.AppPaths.of("custom-templates");
    private static final Path MANIFEST = DIR.resolve("templates.txt");

    // Svi registrovani sabloni, redom kako su registrovani (najstariji prvi)
    public List<TemplateEntry> list() {
        try {
            ensureBootstrapped();
        } catch (IOException e) {
            return new ArrayList<>();
        }
        List<TemplateEntry> entries = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(MANIFEST, StandardCharsets.UTF_8)) {
                String[] parts = line.split("\t", 3);
                if (parts.length == 3) {
                    try {
                        entries.add(new TemplateEntry(parts[0], parts[1], Long.parseLong(parts[2])));
                    } catch (NumberFormatException ignored) {
                        // preskoci nevazeci red umesto da sruši citavu listu
                    }
                }
            }
        } catch (IOException ignored) {
            // prazna lista ispod
        }
        return entries;
    }

    public TemplateEntry findByName(String name) {
        for (TemplateEntry e : list()) {
            if (e.name().equalsIgnoreCase(name)) {
                return e;
            }
        }
        return null;
    }

    // Puna putanja do .papirco-template fajla te stavke (unutar custom-templates/)
    public Path fileFor(TemplateEntry entry) {
        return DIR.resolve(entry.fileName());
    }

    // Registruje NOVI sablon - ako ime vec postoji, vraca POSTOJECI zapis nepromenjen (isto kao
    // ModelArchive.register). Sama ne pravi .papirco-template fajl - to radi pozivalac
    // (CustomTemplatePackage.write u fileFor(entry)), tipicno pre ili odmah posle ovog pozivanja.
    public TemplateEntry register(String name, String fileName) throws IOException {
        ensureBootstrapped();
        TemplateEntry existing = findByName(name);
        if (existing != null) {
            return existing;
        }
        TemplateEntry entry = new TemplateEntry(name, fileName, System.currentTimeMillis());
        Files.writeString(MANIFEST, entry.name() + "\t" + entry.fileName() + "\t" + entry.createdMillis() + System.lineSeparator(),
                StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return entry;
    }

    // Bezbedno ime fajla izvedeno iz prikazanog naziva sablona (isti postupak kao ModelArchive.fileNameFor)
    public static String fileNameFor(String name) {
        String sanitized = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]+", "-").replaceAll("^-+|-+$", "");
        return sanitized + ".papirco-template";
    }

    private void ensureBootstrapped() throws IOException {
        if (Files.exists(MANIFEST)) {
            return;
        }
        Files.createDirectories(DIR);
        Files.writeString(MANIFEST, "", StandardCharsets.UTF_8, StandardOpenOption.CREATE);
    }
}
