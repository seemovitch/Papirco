package parser;

//Prosledjuje dokument odgovarajucem parseru na osnovu tipa
//made by: @seemovitch

import model.Document;
import model.DocumentData;

import java.io.IOException;

public class DocumentParser {

    public DocumentData parse(Document document) throws IOException {
        return switch (document.getDocumentType()) {
            case xlsx, xls -> new ExcelParser().parse(document);
            case docx, doc -> new WordParser().parse(document);
            case pdf -> new PDFParser().parse(document);
            case INVALID -> throw new IOException("Neodgovarajući tip dokumenta/Unsupported document type: " + document.getDocumentName());
        };
    }
}
