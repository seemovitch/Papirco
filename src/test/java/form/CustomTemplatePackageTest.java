package form;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomTemplatePackageTest {

    private static Path zip(Path dir, String sourceFileName, String entryName) throws IOException {
        Path file = dir.resolve("t.papirco-template");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(file))) {
            z.putNextEntry(new ZipEntry("template.properties"));
            z.write(("papircoTemplateFormatVersion=1\ndisplayName=X\nsourceKind=DOCX\nsourceFileName="
                    + sourceFileName.replace("\\", "\\\\") + "\nfields.count=0\n").getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry(entryName));
            z.write("sadrzaj".getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        return file;
    }

    @Test
    void rejectsSourcePathThatEscapesTheExtractFolder(@TempDir Path dir) throws IOException {
        Path extract = dir.resolve("extract");
        for (String evil : List.of("../ESCAPED.txt", "..\\ESCAPED.txt", "sub/x.docx", "C:\\x.docx", "..")) {
            Path file = zip(dir, evil, evil);
            assertThrows(IOException.class, () -> CustomTemplatePackage.read(file, extract), evil);
        }
        assertFalse(Files.exists(dir.resolve("ESCAPED.txt")));
    }

    @Test
    void extractsANormalTemplate(@TempDir Path dir) throws IOException {
        Path extract = dir.resolve("extract");
        CustomTemplatePackage.Loaded loaded = CustomTemplatePackage.read(zip(dir, "source.docx", "source.docx"), extract);
        assertEquals(extract.toAbsolutePath().normalize().resolve("source.docx"), loaded.extractedSource());
        assertTrue(Files.exists(loaded.extractedSource()));
    }
}
