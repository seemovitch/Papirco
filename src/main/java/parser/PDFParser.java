package parser;

//Parsira PDF dokumente (tekst i tabele) u DocumentData
//made by: @seemovitch

import model.Document;
import model.DocumentData;
import model.TableData;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import technology.tabula.ObjectExtractor;
import technology.tabula.Page;
import technology.tabula.RectangularTextContainer;
import technology.tabula.Table;
import technology.tabula.extractors.SpreadsheetExtractionAlgorithm;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class PDFParser {

    public DocumentData parse(Document document) throws IOException {
        try (PDDocument pdf = PDDocument.load(new File(document.getDocumentPath()))) {
            String text = new PDFTextStripper().getText(pdf);
            List<TableData> tables = extractTables(pdf);
            return new DocumentData(tables, text);
        }
    }

    private List<TableData> extractTables(PDDocument pdf) throws IOException {
        List<TableData> tables = new ArrayList<>();
        SpreadsheetExtractionAlgorithm algorithm = new SpreadsheetExtractionAlgorithm();

        try (ObjectExtractor extractor = new ObjectExtractor(pdf)) {
            Iterator<Page> pages = extractor.extract();
            while (pages.hasNext()) {
                Page page = pages.next();
                for (Table table : algorithm.extract(page)) {
                    TableData tableData = toTableData(table);
                    if (tableData != null) {
                        tables.add(tableData);
                    }
                }
            }
        }

        return tables;
    }

    private TableData toTableData(Table table) {
        List<List<RectangularTextContainer>> rows = table.getRows();
        if (rows.isEmpty()) {
            return null;
        }

        List<String> headers = readRow(rows.get(0));
        List<List<String>> dataRows = new ArrayList<>();
        for (int r = 1; r < rows.size(); r++) {
            dataRows.add(readRow(rows.get(r)));
        }

        return new TableData(headers, dataRows);
    }

    private List<String> readRow(List<RectangularTextContainer> row) {
        List<String> values = new ArrayList<>();
        for (RectangularTextContainer cell : row) {
            values.add(cell.getText().trim());
        }
        return values;
    }
}
