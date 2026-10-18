package parser;

import agent.AIModel;
import agent.IntentCorpus;
import form.Filler;
import model.Document;
import model.DocumentData;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ExcelLocaleTest {

    @Test
    void sameResultsOnSerbianAndEnglishWindows(@TempDir Path dir) throws Exception {
        Path xlsx = dir.resolve("plate.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Podaci");
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            sheet.createRow(0).createCell(0).setCellValue("Ime");
            sheet.getRow(0).createCell(1).setCellValue("Plata");
            String[] names = {"Ana", "Bora", "Ceca"};
            double[] pay = {5000, 125000, 900};
            for (int i = 0; i < names.length; i++) {
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(names[i]);
                row.createCell(1).setCellValue(pay[i]);
                row.getCell(1).setCellStyle(money);
            }
            try (OutputStream out = Files.newOutputStream(xlsx)) {
                wb.write(out);
            }
        }

        AIModel model = new AIModel();
        model.retrainIntent(IntentCorpus.examples(), IntentCorpus.VERSION);
        Locale original = Locale.getDefault();
        try {
            for (String tag : List.of("en-US", "sr-Latn-RS", "de-DE")) {
                Locale.setDefault(Locale.forLanguageTag(tag));
                DocumentData data = new ExcelParser().parse(new Document("plate.xlsx", xlsx.toString(), Document.DocumentType.xlsx));
                AIModel.ExtractionTable max = model.extractForExport(data, "ko ima najveću platu");
                assertNotNull(max, tag);
                assertEquals("Bora", max.rows().get(0).get(max.headers().indexOf("Ime")), tag);
            }
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void budgetFormGetsSerbianNumbersRight(@TempDir Path dir) throws Exception {
        String name = "Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.xlsx";
        Path template = dir.resolve(name);
        try (InputStream in = ExcelLocaleTest.class.getResourceAsStream("/templates/" + name)) {
            Files.copy(in, template);
        }
        Path out = dir.resolve("out");
        new Filler().fillDocxTemplateForAllTo(template.toString(),
                List.of(Map.of("ukupan budžet", "12.500", "1. broj jedinica", "1,5", "1. ukupan iznos", "12.500,50")), out);
        Path filled;
        try (var files = Files.list(out)) {
            filled = files.findFirst().orElseThrow();
        }
        try (XSSFWorkbook wb = new XSSFWorkbook(Files.newInputStream(filled))) {
            Sheet sheet = wb.getSheetAt(0);
            assertEquals(12500.0, sheet.getRow(16).getCell(5).getNumericCellValue());
            assertEquals(1.5, sheet.getRow(10).getCell(3).getNumericCellValue());
            assertEquals(12500.5, sheet.getRow(10).getCell(5).getNumericCellValue());
        }
    }
}
