package parser;

//Parsira Excel dokumente (.xls / .xlsx) u DocumentData
//made by: @seemovitch

import model.Document;
import model.DocumentData;
import model.TableData;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class ExcelParser {

    public DocumentData parse(Document document) throws IOException {
        try (InputStream inputStream = new FileInputStream(document.getDocumentPath());
             Workbook workbook = WorkbookFactory.create(inputStream)) {

            List<TableData> tables = new ArrayList<>();
            for (Sheet sheet : workbook) {
                if (isAuxiliarySheet(sheet.getSheetName())) {
                    continue;
                }
                TableData table = parseSheet(sheet);
                if (table != null && tables.stream().noneMatch(t -> isTransliteratedCopy(t, table))) {
                    tables.add(table);
                }
            }
            return new DocumentData(tables, "");
        }
    }

    // Listovi sa opisom kolona, izvorima i napomenama nisu podaci - ne smeju da se pretrazuju kao podaci
    private static boolean isAuxiliarySheet(String name) {
        String n = utils.grammarUtils.normalizeForMatch(name == null ? "" : name).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return n.startsWith("opis") || n.startsWith("izvori") || n.startsWith("napomen") || n.startsWith("legenda")
                || n.startsWith("readme") || n.startsWith("polje u obrazc") || n.startsWith("uputstvo");
    }

    // List koji je samo latinicna kopija cirilicnog (ista zaglavlja i broj redova, skoro sve celije iste nakon transliteracije;
    // ne mora biti savrseno - "inox"/"inoks", "MW"/"MV"): bez ovoga bi svaki red bio pronadjen dvaput
    private static boolean isTransliteratedCopy(TableData original, TableData other) {
        if (original.getRows().size() != other.getRows().size() || original.getHeaders().size() != other.getHeaders().size()
                || original.getRows().isEmpty()) {
            return false;
        }
        int same = 0;
        int total = 0;
        for (int r = 0; r < original.getRows().size(); r++) {
            List<String> a = original.getRows().get(r);
            List<String> b = other.getRows().get(r);
            for (int c = 0; c < Math.max(a.size(), b.size()); c++) {
                String x = c < a.size() ? a.get(c) : "";
                String y = c < b.size() ? b.get(c) : "";
                if (x.isBlank() && y.isBlank()) {
                    continue;
                }
                total++;
                if (utils.grammarUtils.cyrToLat(x).equalsIgnoreCase(utils.grammarUtils.cyrToLat(y))) {
                    same++;
                }
            }
        }
        return total > 0 && same >= 0.9 * total;
    }
    private TableData parseSheet(Sheet sheet) {
        int firstRowNum = sheet.getFirstRowNum();
        int lastRowNum = sheet.getLastRowNum();
        if (firstRowNum < 0 || firstRowNum > lastRowNum) {
            return null;
        }

        // Fiksan locale: bez njega se brojevi ispisuju po jeziku sistema ("5.000,00" na srpskom Windows-u, "5,000.00"
        // na engleskom), pa bi ista tabela na drugom racunaru davala drugacije vrednosti celija
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        List<String> headers = readRow(sheet.getRow(firstRowNum), formatter);

        List<List<String>> rows = new ArrayList<>();
        for (int r = firstRowNum + 1; r <= lastRowNum; r++) {
            List<String> values = readRow(sheet.getRow(r), formatter);
            if (isBlankRow(values)) {
                continue;
            }
            rows.add(values);
        }

        return new TableData(headers, rows);
    }

    private List<String> readRow(Row row, DataFormatter formatter) {
        List<String> values = new ArrayList<>();
        if (row == null) {
            return values;
        }
        for (int c = 0; c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            values.add(cell == null ? "" : formatter.formatCellValue(cell));
        }
        return values;
    }

    private boolean isBlankRow(List<String> values) {
        for (String value : values) {
            if (!value.isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
