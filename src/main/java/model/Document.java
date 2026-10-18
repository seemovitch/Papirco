package model;

//Pamti info o dokumentu koji se ucitava i kreira ga kao objekat
//made by: @seemovitch

public class Document {


    String name;
    String path;
    DocumentType type;


    public enum DocumentType {
        INVALID,
        xlsx,
        xls,
        docx,
        doc,
        pdf
    }

    public Document(String name, String path, DocumentType type) {
        this.name = name;
        this.path = path;
        this.type = type;
    }

    public void setDocumentName(String newName){
        this.name = newName;
    }

    public void setDocumentPath(String newPath){
        this.path = newPath;
    }

    public void setDocumentType(DocumentType newType){
        this.type = newType;
    }

    public String getDocumentName(){
        return name;
    }

    public String getDocumentPath(){
        return path;
    }

    public DocumentType getDocumentType(){
        return type;
    }

    @Override
    public String toString() {
        return "Document{" +
                "name='" + name + '\'' +
                ", path='" + path + '\'' +
                ", type=" + type +
                '}';
    }
}
