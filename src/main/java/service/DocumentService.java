package service;

//Ulazna tacka za parsiranje dokumenata
//made by: @seemovitch

import model.Document;
import model.DocumentData;
import parser.DocumentParser;

import java.io.IOException;

public class DocumentService {

    private final DocumentParser documentParser = new DocumentParser();

    public DocumentData parse(Document document) throws IOException {
        return documentParser.parse(document);
    }
}
