package llm;

//Zorka MEGA (Qwen3 8B): slozeni zahtevi, poredjenje vise fajlova i pisanje teksta iz podataka. U sva tri slucaja
//jezicki model RAZUME i PISE, a racuna Papirco:
//  - slozen zahtev ("koliko ih ima u Nisu i kolika im je prosecna plata", "izdvoj ... pa izvezi u excel"): model ga
//    razbije na korake jasnim srpskim jezikom (kao prepis za Zorku), a svaki korak obradi Zorka kao obican zahtev
//  - poredjenje ("uporedi januar i februar"): model da JEDNU komandu nad tabelom (TableCommand), Papirco je izvrsi nad
//    SVAKIM prikacenim fajlom i ispise vrednosti, razliku i promenu u procentima
//  - pisanje ("napisi kratak izvestaj o platama po sektorima"): model prvo izabere cinjenice (komande nad tabelom ili
//    pasuse dokumenta), Papirco ih izracuna, pa model napise tekst SAMO iz njih; svaki broj u tekstu mora postojati u
//    cinjenicama ili zahtevu (inace drugi pokusaj, pa se recenice sa izmisljenim brojem izbacuju)
//made by: @seemovitch

import model.DocumentData;
import model.TableData;
import utils.grammarUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class MegaAssistant {

    public static final int MAX_STEPS = 4;
    public static final int MAX_FACTS = 4;

    private static final Pattern COMPOUND = Pattern.compile(
            "(\\bpa\\b|\\bzatim\\b|\\bonda\\b|posle toga|nakon toga|\\?.*\\?|"
                    + "\\bi (koliko|kolik|kolk|ko |koji|koja|koje|gde|kada|izvezi|izvoz|popuni|napravi|napisi|sacuvaj|izdvoj|prikazi|sortiraj))");
    private static final Pattern COMPARE = Pattern.compile("(uporedi|uporedjenje|poredi|poredjenje|razlik|u odnosu na|naspram|\\bvs\\b)");
    private static final Pattern WRITING = Pattern.compile(
            "(napisi|sastavi|pripremi|izradi|napravi)\\b.{0,40}\\b(izvestaj|dopis|pismo|mejl|email|e-mail|odgovor|obavestenje|"
                    + "poruk|saopstenj|rezime|tekst|objav|opomen|molb|zahtev|podsetnik|napomen|uputstv|plan|cestitk|zalb|izjav|"
                    + "zapisnik|informacij|pregled|analiz|sazet|predlog|ponud)");

    public record Written(String title, String text) {
    }

    // vrednost jednog fajla u poredjenju
    public record NamedTable(String name, TableData table) {
    }

    private final LlmServer server;
    private final LlmClient client;
    private final LlmAssistant tables;

    public MegaAssistant(LlmServer server, LlmClient client, LlmAssistant tables) {
        this.server = server;
        this.client = client;
        this.tables = tables;
    }

    public static boolean isCompound(String request) {
        return request != null && COMPOUND.matcher(norm(request)).find();
    }

    public static boolean isCompare(String request) {
        return request != null && COMPARE.matcher(norm(request)).find();
    }

    public static boolean isWriting(String request) {
        return request != null && WRITING.matcher(norm(request)).find();
    }

    // ---- slozen zahtev -> koraci za Zorku ----

    static Map<String, Object> planSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("koraci", Map.of("type", "array", "items", Map.of("type", "string", "maxLength", 300),
                "minItems", 1, "maxItems", MAX_STEPS));
        return object(props);
    }

    // Koraci (1..4) - svaki je zaseban zahtev koji Zorka razume; jedan korak znaci da zahtev nije slozen
    public List<String> plan(DocumentData data, String request) throws IOException {
        TableData table = data == null ? null : LlmAssistant.pickTable(data, request);
        StringBuilder sb = new StringBuilder();
        sb.append("Ti si deo programa Papirco. Zahtev korisnika može tražiti više stvari odjednom. Razbij ga na korake: ")
          .append("svaki korak je JEDAN zaseban zahtev, napisan jasnim srpskim jezikom (sa č, ć, š, ž, đ), sa nazivima kolona i ")
          .append("vrednostima iz tabele, kao da ga korisnik kuca posebno. Ne odgovaraj i ništa ne računaj.\n")
          .append("- uslov iz prvog dela ponovi u drugom SAMO kad se drugi deo odnosi na iste (\"im\", \"njihova\", \"tamo\"); ")
          .append("\"koliki su ukupni bonusi\" bez takve reči znači svi, bez uslova\n")
          .append("- koraci moraju biti o onome što korisnik pita - ne prepisuj primer\n")
          .append("- zadrži \"u excel\" / \"u word\" u koraku na koji se odnosi\n")
          .append("- ako zahtev traži samo jednu stvar, vrati jedan korak\n- najviše ").append(MAX_STEPS).append(" koraka\n\n");
        appendTable(sb, table);
        sb.append("\nPrimer oblika (A, B i X su delovi korisnikovog zahteva):\nZahtev: A u X i kolika im je B\n")
          .append("Koraci: [\"A u X?\", \"Kolika je B u X?\"]\n");
        Map<String, Object> json = Json.firstObject(client.chat(baseUrl(), sb.toString(), request.trim() + " /no_think",
                planSchema(), 600));
        List<String> steps = new ArrayList<>();
        List<Object> raw = json == null ? null : Json.asList(json.get("koraci"));
        if (raw != null) {
            for (Object o : raw) {
                String s = o == null ? "" : o.toString().replaceAll("\\s+", " ").trim();
                if (!s.isEmpty() && steps.size() < MAX_STEPS) {
                    steps.add(s);
                }
            }
        }
        return steps;
    }

    // ---- poredjenje fajlova ----

    // Jedna komanda (napravljena nad prvom tabelom) izvrsena nad svakom tabelom; null kad model ne razume
    public String compare(List<NamedTable> files, String request) throws IOException {
        if (files.size() < 2) {
            return null;
        }
        // nazivi fajlova i reci poredjenja nisu deo komande - Papirco istu komandu izvrsi nad svakim fajlom
        String question = norm(request);
        for (NamedTable f : files) {
            question = question.replace(norm(f.name()), " ");
        }
        question = question.replaceAll("(uporedi\\p{L}*|poredi\\p{L}*|poredjenj\\p{L}*|razlik\\p{L}*|u odnosu na|naspram|\\bvs\\b)", " ")
                .replaceAll("\\b(u|za|i|izmedju|od|do|mesec\\p{L}*)\\s*(?=\\s|$)", " ").replaceAll("\\s+", " ").trim();
        if (question.isEmpty()) {
            question = request;
        }
        String note = "Korisnik poredi više fajlova (" + String.join(", ", files.stream().map(NamedTable::name).toList())
                + "). Papirco će ISTU komandu izvršiti nad svakim fajlom i sam izračunati razliku - zato u komandi NE stavljaj "
                + "uslove za fajl, mesec ili period. Komanda daje jednu vrednost koja se poredi: \"promet\", \"ukupan iznos\" i "
                + "\"vrednost\" su zbir kolone sa ukupnim iznosom; \"koliko je prodato\" je zbir količine; \"broj\" / \"koliko "
                + "faktura\" je broj redova; \"prosečna\" je prosek; \"po kategorijama\" je grupisi_po.";
        TableCommand cmd = tables.command(files.get(0).table(), question, note);
        if (cmd == null) {
            return null;
        }
        String what = CommandExecutor.execute(files.get(0).table(), cmd) == null ? "" : describe(cmd);
        List<String> lines = new ArrayList<>();
        if (!cmd.groupBy().isEmpty()) {
            List<Map<String, Double>> values = new ArrayList<>();
            for (NamedTable f : files) {
                values.add(CommandExecutor.groupValues(f.table(), cmd));
            }
            if (values.stream().anyMatch(v -> v == null)) {
                return null;
            }
            lines.add(what + " - " + files.get(0).name() + " → " + files.get(files.size() - 1).name() + ":");
            java.util.Set<String> groups = new java.util.LinkedHashSet<>();
            values.forEach(v -> groups.addAll(v.keySet()));
            int shown = 0;
            for (String g : groups) {
                if (shown++ >= 12) {
                    lines.add("… i još " + (groups.size() - 12));
                    break;
                }
                List<String> cells = new ArrayList<>();
                for (Map<String, Double> v : values) {
                    cells.add(v.containsKey(g) ? CommandExecutor.fmt(v.get(g)) : "-");
                }
                Double first = values.get(0).get(g);
                Double last = values.get(values.size() - 1).get(g);
                lines.add(g + ": " + String.join(" → ", cells) + change(first, last));
            }
            return String.join("\n", lines);
        }
        List<Double> values = new ArrayList<>();
        for (NamedTable f : files) {
            values.add(CommandExecutor.scalar(f.table(), cmd));
        }
        if (values.stream().allMatch(v -> v == null)) {
            return null;
        }
        lines.add(what + ":");
        for (int i = 0; i < files.size(); i++) {
            lines.add("• " + files.get(i).name() + ": " + (values.get(i) == null ? "nema podatka" : CommandExecutor.fmt(values.get(i)))
                    + (i == 0 ? "" : change(values.get(i - 1), values.get(i))));
        }
        return String.join("\n", lines);
    }

    // " (+166.000, +13,45%)"
    static String change(Double from, Double to) {
        if (from == null || to == null) {
            return "";
        }
        double d = to - from;
        String sign = d > 0 ? "+" : d < 0 ? "-" : "±";
        String pct = from == 0 ? "" : ", " + sign + String.format(Locale.ROOT, "%.2f", Math.abs(d) / Math.abs(from) * 100).replace('.', ',') + "%";
        return " (" + sign + CommandExecutor.fmt(Math.abs(d)) + pct + ")";
    }

    static String describe(TableCommand cmd) {
        String op = switch (cmd.operation()) {
            case "prosek" -> "Prosek kolone „" + cmd.column() + "”";
            case "zbir" -> "Zbir kolone „" + cmd.column() + "”";
            case "najveci" -> "Najveća vrednost kolone „" + cmd.column() + "”";
            case "najmanji" -> "Najmanja vrednost kolone „" + cmd.column() + "”";
            default -> "Broj redova";
        };
        if (!cmd.conditions().isEmpty()) {
            List<String> c = new ArrayList<>();
            for (TableCommand.Condition x : cmd.conditions()) {
                c.add(x.column() + " " + (x.relation().equals("sadrzi") ? "sadrži" : x.relation()) + " " + x.value());
            }
            op += " (" + String.join(", ", c) + ")";
        }
        if (!cmd.groupBy().isEmpty()) {
            op += " po koloni „" + cmd.groupBy() + "”";
        }
        return op;
    }

    // ---- pisanje teksta ----

    static Map<String, Object> factsSchema(List<String> headers) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("cinjenice", Map.of("type", "array", "items", TableCommand.schema(headers), "minItems", 1, "maxItems", MAX_FACTS));
        return object(props);
    }

    static Map<String, Object> textSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("naslov", Map.of("type", "string", "maxLength", 120));
        props.put("tekst", Map.of("type", "string", "maxLength", 4000));
        return object(props);
    }

    // Tekst (izvestaj, dopis, odgovor...) iz cinjenica; null kad nema cinjenica ili model ne napise nista
    public Written write(DocumentData data, String request, int contextTokens) throws IOException {
        String url = baseUrl();
        String facts = facts(url, data, request, contextTokens);
        if (facts == null || facts.isBlank()) {
            return null;
        }
        String system = "Ti si deo programa Papirco. Napiši na " + utils.I18n.answerLanguage() + " jeziku ono što korisnik traži (izveštaj, dopis, pismo, "
                + "odgovor...), poslovnim stilom, kratko i jasno. Koristi SAMO činjenice ispod: ne dodaj imena, datume, iznose ni "
                + "brojeve kojih tamo nema; brojeve prepiši tačno. Gde nedostaje podatak (potpis, datum, adresa), stavi oznaku u "
                + "uglastim zagradama, npr. [Ime i prezime]. naslov: kratak naslov dokumenta.\n\nČINJENICE:\n" + facts;
        String problem = null;
        Written last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            String user = request.trim() + (problem == null ? "" : "\n\nPrethodni tekst nije dobar: " + problem + ".") + " /no_think";
            Map<String, Object> json = Json.firstObject(client.chat(url, system, user, textSchema(), 1500));
            if (json == null) {
                problem = "nije ispravan JSON";
                continue;
            }
            String text = String.valueOf(json.get("tekst")).trim();
            String title = String.valueOf(json.get("naslov")).replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) {
                problem = "tekst je prazan";
                continue;
            }
            last = new Written(title.isEmpty() ? "Dokument" : title, text);
            Set<String> missing = DocumentAssistant.missingNumbers(facts + "\n" + request, text);
            if (missing.isEmpty()) {
                return last;
            }
            problem = "brojevi " + String.join(", ", missing) + " ne postoje u činjenicama";
        }
        if (last == null) {
            return null;
        }
        // recenice sa izmisljenim brojem se izbacuju (pasusi ostaju)
        List<String> paragraphs = new ArrayList<>();
        for (String p : last.text().split("\\n")) {
            String kept = p.isBlank() ? "" : DocumentAssistant.dropUnsupportedSentences(facts + "\n" + request, p);
            if (kept != null) {
                paragraphs.add(kept);
            }
        }
        String text = String.join("\n", paragraphs).trim();
        return text.isEmpty() ? null : new Written(last.title(), text);
    }

    // Cinjenice za tekst: iz tabele - komande koje izabere model, izracunate (Papirco); iz dokumenta - pasusi teksta
    String facts(String url, DocumentData data, String request, int contextTokens) throws IOException {
        TableData table = data == null ? null : LlmAssistant.pickTable(data, request);
        if (table == null) {
            String text = data == null ? null : data.getText();
            return text == null || text.isBlank() ? null
                    : DocumentAssistant.relevantPassages(text, request, DocumentAssistant.budgetChars(contextTokens) / 2);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Ti si deo programa Papirco. Korisnik traži tekst (izveštaj, dopis...) iz tabele. Izaberi do ")
          .append(MAX_FACTS).append(" komandi nad tabelom čiji rezultati su potrebni za taj tekst (ukupno, prosek, broj, ")
          .append("najveći, po grupama...). Ne piši tekst i ništa ne računaj - samo komande.\n")
          .append("Pravila za komandu: operacija prosek/zbir/najveci/najmanji/broj/spisak; kolona za prosek/zbir/najveci/najmanji ")
          .append("mora biti brojčana; vrednosti u uslovima tačno kako stoje u tabeli; grupisi_po za \"po sektorima\".\n")
          .append("- \"ukupan iznos\", \"promet\", \"ukupno\" je zbir; \"najbolji\", \"najveći\" je najveci; \"koliko ljudi/faktura\" ")
          .append("je broj; \"prosečna\" je prosek\n")
          .append("- NE dodaj uslove koje zahtev ne traži; prva komanda je ono što zahtev najviše traži\n")
          .append("- \"ukupan iznos ...\" je zbir BEZ grupisanja (jedan broj); grupisi_po samo kad zahtev kaže \"po ...\" ili \"za svaki\"\n")
          .append("- o najboljoj/najvećoj osobi ili stvari (\"najbolji student\") - najveci BEZ grupisanja, da se zna ko je to\n\n");
        appendTable(sb, table);
        Map<String, Object> json = Json.firstObject(client.chat(url, sb.toString(), request.trim() + " /no_think",
                factsSchema(table.getHeaders()), 800));
        List<Object> raw = json == null ? null : Json.asList(json.get("cinjenice"));
        List<String> facts = new ArrayList<>();
        if (raw != null) {
            for (Object o : raw) {
                TableCommand cmd = TableCommand.fromJson(Json.asMap(o));
                if (cmd == null || cmd.unknown()) {
                    continue;
                }
                cmd = LlmAssistant.correctMentionedValues(table, LlmAssistant.addMentionedValue(table, LlmAssistant.repair(cmd, request), request), request);
                if (LlmAssistant.groundingProblem(table, cmd) != null) {
                    continue;
                }
                CommandExecutor.Answer a = CommandExecutor.execute(table, cmd);
                if (a != null) {
                    facts.add("- " + a.description() + ": " + a.text().replace("\n", "; "));
                }
            }
        }
        if (facts.isEmpty()) {
            return null;
        }
        return "Tabela ima " + table.getRows().size() + " redova.\n" + String.join("\n", facts);
    }

    // ---- pomocno ----

    static void appendTable(StringBuilder sb, TableData table) {
        if (table == null) {
            return;
        }
        sb.append("Tabela ima ").append(table.getRows().size()).append(" redova i kolone:\n");
        for (LlmAssistant.ColumnInfo c : LlmAssistant.describeColumns(table)) {
            sb.append("- ").append(c.name()).append(" (").append(c.numeric() ? "broj" : "tekst").append(")");
            if (!c.examples().isEmpty()) {
                sb.append(c.complete() ? ", sve vrednosti: " : ", npr.: ").append(String.join(", ", c.examples()));
            }
            sb.append('\n');
        }
    }

    private String baseUrl() throws IOException {
        String url = server.baseUrl();
        if (url == null) {
            throw new IOException("jezički model nije pokrenut");
        }
        return url;
    }

    static String norm(String s) {
        return s == null ? "" : grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT);
    }

    private static Map<String, Object> object(Map<String, Object> props) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("type", "object");
        o.put("properties", props);
        o.put("required", new ArrayList<>(props.keySet()));
        o.put("additionalProperties", false);
        return o;
    }
}
