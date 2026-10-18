package utils;

//Koristi se za lakse upravljanje dokumentima, npr. uzimanje tipa
//made by: @seemovitch

import model.Document;

public class docUtils {

    static String extension;
    String name;
    Document.DocumentType type;

    public static Document.DocumentType determineType(String name){
        if(name == null || !name.contains(".")){
            return Document.DocumentType.INVALID;
        }

        for(int i = name.length() - 1; i >= 0; i--){
          if(name.charAt(i) == '.'){
              extension = name.substring(i+1);
              return switch (extension){
                  case "xlsx" -> Document.DocumentType.xlsx;
                  case "xls" -> Document.DocumentType.xls;
                  case "docx" -> Document.DocumentType.docx;
                  case "doc" -> Document.DocumentType.doc;
                  case "pdf" -> Document.DocumentType.pdf;
                  default -> Document.DocumentType.INVALID;
              };
          }
        }
        return Document.DocumentType.INVALID;
    }

}
