package llm;

//Komanda nad tabelom koju jezicki model vraca umesto odgovora - model samo RAZUME pitanje, a racuna CommandExecutor.
//Primer: "kolika je prosecna plata u Beogradu" ->
//  {"operacija":"prosek","kolona":"Plata","uslovi":[{"kolona":"Grad","odnos":"=","vrednost":"Beograd"}],
//   "grupisi_po":"","redosled":"","limit":0}
//JSON sema (schema) zakljucava nazive kolona na stvarna zaglavlja tabele: llama.cpp tada ni ne moze da izmisli kolonu.
//made by: @seemovitch

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record TableCommand(String operation, String column, List<Condition> conditions, String groupBy,
                           String order, int limit) {

    public record Condition(String column, String relation, String value) {
    }

    public static final List<String> OPERATIONS =
            List.of("prosek", "zbir", "najveci", "najmanji", "broj", "spisak", "nepoznato");
    public static final List<String> RELATIONS = List.of("=", "!=", "sadrzi", ">", "<", ">=", "<=");
    public static final List<String> ORDERS = List.of("", "rastuci", "opadajuci");

    public boolean unknown() {
        return "nepoznato".equals(operation);
    }

    // Iz JSON-a koji je vratio model; null ako nedostaje operacija ili je nepoznata
    public static TableCommand fromJson(Map<String, Object> json) {
        if (json == null) {
            return null;
        }
        String op = str(json.get("operacija"));
        if (!OPERATIONS.contains(op)) {
            return null;
        }
        List<Condition> conditions = new ArrayList<>();
        List<Object> raw = Json.asList(json.get("uslovi"));
        if (raw != null) {
            for (Object o : raw) {
                Map<String, Object> c = Json.asMap(o);
                if (c == null) {
                    continue;
                }
                String rel = str(c.get("odnos"));
                conditions.add(new Condition(str(c.get("kolona")), RELATIONS.contains(rel) ? rel : "=",
                        str(c.get("vrednost"))));
            }
        }
        String order = str(json.get("redosled"));
        int limit = json.get("limit") instanceof Number n ? (int) Math.max(0, Math.min(1000, n.longValue())) : 0;
        return new TableCommand(op, str(json.get("kolona")), conditions, str(json.get("grupisi_po")),
                ORDERS.contains(order) ? order : "", limit);
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    public String toJson() {
        List<Map<String, Object>> conds = new ArrayList<>();
        for (Condition c : conditions) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kolona", c.column());
            m.put("odnos", c.relation());
            m.put("vrednost", c.value());
            conds.add(m);
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("operacija", operation);
        o.put("kolona", column);
        o.put("uslovi", conds);
        o.put("grupisi_po", groupBy);
        o.put("redosled", order);
        o.put("limit", limit);
        return Json.write(o);
    }

    // JSON sema za llama.cpp ("response_format": json_schema): nazivi kolona su zakljucani na zaglavlja tabele
    public static Map<String, Object> schema(List<String> headers) {
        List<String> columns = new ArrayList<>();
        columns.add("");
        for (String h : headers) {
            if (h != null && !h.isBlank() && !columns.contains(h)) {
                columns.add(h);
            }
        }
        Map<String, Object> condition = object(
                "kolona", Map.of("type", "string", "enum", columns.subList(1, columns.size())),
                "odnos", Map.of("type", "string", "enum", RELATIONS),
                "vrednost", Map.of("type", "string"));
        return object(
                "operacija", Map.of("type", "string", "enum", OPERATIONS),
                "kolona", Map.of("type", "string", "enum", columns),
                "uslovi", Map.of("type", "array", "items", condition, "maxItems", 5),
                "grupisi_po", Map.of("type", "string", "enum", columns),
                "redosled", Map.of("type", "string", "enum", ORDERS),
                "limit", Map.of("type", "integer", "minimum", 0, "maximum", 1000));
    }

    // {"type":"object","properties":{...},"required":[sve],"additionalProperties":false}, polja redom kako su data
    private static Map<String, Object> object(Object... keyValues) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (int k = 0; k < keyValues.length; k += 2) {
            props.put((String) keyValues[k], keyValues[k + 1]);
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("type", "object");
        o.put("properties", props);
        o.put("required", new ArrayList<>(props.keySet()));
        o.put("additionalProperties", false);
        return o;
    }
}
