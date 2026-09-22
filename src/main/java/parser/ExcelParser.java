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

public class ExcelParser {

    public DocumentData parse(Document document) throws IOException {
        try (InputStream inputStream = new FileInputStream(document.getDocumentPath());
             Workbook workbook = WorkbookFactory.create(inputStream)) {

            List<TableData> tables = new ArrayList<>();
            for (Sheet sheet : workbook) {
                TableData table = parseSheet(sheet);
                if (table != null) {
                    tables.add(table);
                }
            }
            return new DocumentData(tables, "");
        }
    }

    private TableData parseSheet(Sheet sheet) {
        int firstRowNum = sheet.getFirstRowNum();
        int lastRowNum = sheet.getLastRowNum();
        if (firstRowNum < 0 || firstRowNum > lastRowNum) {
            return null;
        }

        DataFormatter formatter = new DataFormatter();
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
