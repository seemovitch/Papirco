package agent;

//Template za pronalazenje trazenih entiteta/informacija iz dokumenta - implementira ga AIModel
//made by: @seemovitch

import java.util.List;

public interface EntityExtractor {

    List<String> extractEntities(String request);
}
