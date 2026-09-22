package extraction;

//Template za izvlacenje informacija iz izlaza parsera (DocumentData) - implementira ga AIAgent
//made by: @seemovitch

import model.DocumentData;

public interface InfoExtractor {

    String extract(DocumentData data, String request);
}
