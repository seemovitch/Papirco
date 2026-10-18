package agent;

//Template za pretragu podataka iz dokumenta na osnovu korisnikovog upita - implementira ga AIModel
//made by: @seemovitch

import model.DocumentData;

public interface QuerryProcessor {

    String search(DocumentData data, String query);
}
