package service;

//Povezuje parsiranje dokumenta (DocumentService) sa AI obradom (AIInfoExtractor) u jedan tok
//made by: @seemovitch

import agent.AIInfoExtractor;
import model.Document;
import model.DocumentData;

import java.io.IOException;
import java.util.Map;

public class DocumentPipeline {

    private final DocumentService documentService = new DocumentService();
    private final AIInfoExtractor aiInfoExtractor;

    public DocumentPipeline(AIInfoExtractor aiInfoExtractor) {
        this.aiInfoExtractor = aiInfoExtractor;
    }

    public Map<String, String> process(Document document, String request) throws IOException {
        DocumentData data = documentService.parse(document);
        return aiInfoExtractor.process(data, request);
    }
}
