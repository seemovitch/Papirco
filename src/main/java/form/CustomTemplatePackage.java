package form;

//Jedan ".papirco-template" fajl = obican zip sa dva unosa: "template.properties" (polja sablona, vidi
//CustomTemplateCodec) i izvorni PRAZAN dokument (npr. "source.docx") iz kog su polja prepoznata. Spajanje ova
//dva u jedan fajl je ono sto sablon cini PRENOSIVIM - moze se poslati drugoj osobi ili ucitati na drugoj
//instalaciji aplikacije i odmah koristiti, bez ponovnog otkrivanja gde su polja u dokumentu. Izvorni dokument
//mora ici zajedno sa poljima jer DocxFormReader (spajanje popunjenih obrazaca) poredi popunjenu kopiju bas sa
//OVIM praznim originalom.
//made by: @seemovitch

import form.CustomTemplateCodec.CustomTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class CustomTemplatePackage {

    private CustomTemplatePackage() {
    }

    public record Loaded(CustomTemplate template, Path extractedSource) {
    }

    public static void write(Path outFile, CustomTemplate template, Path sourceDocument) throws IOException {
        Properties props = CustomTemplateCodec.encode(template);
        StringWriter sw = new StringWriter();
        props.store(sw, "Papirco custom template");

        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(outFile))) {
            zip.putNextEntry(new ZipEntry("template.properties"));
            zip.write(sw.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();

            zip.putNextEntry(new ZipEntry(template.sourceFileName()));
            Files.copy(sourceDocument, zip);
            zip.closeEntry();
        }
    }

    // extractToDir = gde se izvorni dokument raspakuje da bi mogao da se ucita (npr. temp folder) - vraca
    // putanju do tog raspakovanog fajla, template.properties se cita direktno iz zip-a (ne raspakuje se)
    public static Loaded read(Path templateFile, Path extractToDir) throws IOException {
        try (ZipFile zip = new ZipFile(templateFile.toFile())) {
            ZipEntry propsEntry = zip.getEntry("template.properties");
            if (propsEntry == null) {
                throw new IOException("Nevažeći .papirco-template fajl (nedostaje template.properties): " + templateFile);
            }
            Properties props = new Properties();
            try (Reader r = new InputStreamReader(zip.getInputStream(propsEntry), StandardCharsets.UTF_8)) {
                props.load(r);
            }
            CustomTemplate template = CustomTemplateCodec.decode(props);

            ZipEntry sourceEntry = zip.getEntry(template.sourceFileName());
            if (sourceEntry == null) {
                throw new IOException("Nevažeći .papirco-template fajl (nedostaje izvorni dokument "
                        + template.sourceFileName() + "): " + templateFile);
            }
            Files.createDirectories(extractToDir);
            Path extracted = extractToDir.resolve(template.sourceFileName());
            try (InputStream in = zip.getInputStream(sourceEntry)) {
                Files.copy(in, extracted, StandardCopyOption.REPLACE_EXISTING);
            }
            return new Loaded(template, extracted);
        }
    }
}
