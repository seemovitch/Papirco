package parser;

import model.Document;
import model.DocumentData;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 2: veliki .xlsx se cita u toku (bez celog fajla u memoriji), a rezultat je isti kao na starom putu
class LargeExcelTest {

    @TempDir
    Path tmp;

    private static Path write(Path file, int rows) throws IOException {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(100)) {
            Sheet info = wb.createSheet("Opis kolona");
            info.createRow(0).createCell(0).setCellValue("pomocni list - ne cita se");
            Sheet s = wb.createSheet("Podaci");
            Row h = s.createRow(0);
            String[] headers = {"Ime", "Grad", "Plata", "Datum", "Napomena"};
            for (int c = 0; c < headers.length; c++) {
                h.createCell(c).setCellValue(headers[c]);
            }
            for (int i = 1; i <= rows; i++) {
                Row r = s.createRow(i);
                r.createCell(0).setCellValue("Osoba " + i);
                r.createCell(1).setCellValue(i % 3 == 0 ? "Beograd" : "Novi Sad");
                r.createCell(2).setCellValue(50000 + (i % 97) * 1000.5);
                r.createCell(3).setCellValue(String.format("%02d.%02d.2024", 1 + i % 28, 1 + i % 12));
                if (i % 7 == 0) {
                    r.createCell(4).setCellValue("napomena " + i); // ponekad popunjena poslednja kolona
                }
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                wb.write(out);
            }
        }
        return file;
    }

    @Test
    void streamingGivesTheSameTableAsReadingTheWholeFile() throws Exception {
        Path file = write(tmp.resolve("veliki.xlsx"), 80_000);
        assertTrue(Files.size(file) >= ExcelParser.STREAMING_FROM_BYTES, "fajl treba da ide putem citanja u toku");
        ExcelParser parser = new ExcelParser();
        DocumentData streamed = parser.parse(new Document("veliki.xlsx", file.toString(), Document.DocumentType.xlsx));
        DocumentData whole = parser.parseWhole(file.toFile());
        assertEquals(1, streamed.getTables().size(), "pomocni list 'Opis kolona' se preskace");
        assertEquals(whole.getTables().get(0).getHeaders(), streamed.getTables().get(0).getHeaders());
        assertEquals(80_000, streamed.getTables().get(0).getRows().size());
        assertEquals(whole.getTables().get(0).getRows(), streamed.getTables().get(0).getRows());
    }

    @Test
    void tooLargeFileGetsAClearMessage() throws Exception {
        Path file = tmp.resolve("ogroman.xlsx");
        try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "rw")) {
            f.setLength(ExcelParser.MAX_FILE_BYTES + 1);
        }
        IOException e = assertThrows(IOException.class,
                () -> new ExcelParser().parse(new Document("ogroman.xlsx", file.toString(), Document.DocumentType.xlsx)));
        assertTrue(e.getMessage().contains("prevelik"), e.getMessage());
    }
}
