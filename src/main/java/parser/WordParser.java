package parser;

//Parsira Word dokumente (.doc / .docx) u DocumentData
//made by: @seemovitch

import model.Document;
import model.DocumentData;
import model.TableData;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class WordParser {

    public DocumentData parse(Document document) throws IOException {
        if (document.getDocumentType() == Document.DocumentType.doc) {
            return parseDoc(document.getDocumentPath());
        }
        return parseDocx(document.getDocumentPath());
    }

    private DocumentData parseDocx(String path) throws IOException {
        try (InputStream inputStream = new FileInputStream(path);
             XWPFDocument docx = new XWPFDocument(inputStream)) {

            StringBuilder text = new StringBuilder();
            for (XWPFParagraph paragraph : docx.getParagraphs()) {
                text.append(paragraph.getText()).append("\n");
            }

            List<TableData> tables = new ArrayList<>();
            for (XWPFTable table : docx.getTables()) {
                TableData tableData = parseTable(table);
                if (tableData != null) {
                    tables.add(tableData);
                }
            }

            return new DocumentData(tables, text.toString());
        }
    }

    private DocumentData parseDoc(String path) throws IOException {
        try (InputStream inputStream = new FileInputStream(path);
             HWPFDocument doc = new HWPFDocument(inputStream);
             WordExtractor extractor = new WordExtractor(doc)) {

            String text = String.join("\n", extractor.getParagraphText());
            return new DocumentData(new ArrayList<>(), text);
        }
    }

    private TableData parseTable(XWPFTable table) {
        List<XWPFTableRow> rows = table.getRows();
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

    private List<String> readRow(XWPFTableRow row) {
        List<String> values = new ArrayList<>();
        for (XWPFTableCell cell : row.getTableCells()) {
            values.add(cell.getText());
        }
        return values;
    }
}
