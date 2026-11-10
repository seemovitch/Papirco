package llm;

//Pitanje ide jezickom modelu: on dobija opis tabele (kolone, tip, vrednosti) i vraca SAMO komandu (TableCommand), a
//CommandExecutor racuna tacan odgovor.
//Faza 2: komanda se proverava protiv PODATAKA - vrednost u uslovu mora da postoji u koloni ("bg" ne postoji -> drugi
//pokusaj dobija razlog i spisak postojecih vrednosti, pa model ispravi u "Beograd"); kolona sa malo razlicitih
//vrednosti se u opisu navodi cela; potvrdjeni primeri korisnika (QwenExamples) idu u uputstvo.
//Kad model ne razume ni posle drugog pokusaja, odgovor je null (tada odgovara Zorka 2.0 ili "Nisam siguran...").
//made by: @seemovitch

import model.DocumentData;
import model.TableData;
import utils.NumberParser;
import utils.grammarUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class LlmAssistant {

    // answer = izracunat odgovor, command = JSON koji je model vratio, headers = kolone tabele (za potvrdjene primere)
    public record Result(CommandExecutor.Answer answer, String command, List<String> headers) {
    }

    static final int EXAMPLE_VALUES = 5;
    // kolona sa najvise ovoliko razlicitih vrednosti se navodi cela (gradovi, sektori, statusi...)
    static final int ALL_VALUES_UP_TO = 15;
    static final int SAMPLE_ROWS = 2000;
    static final int CONFIRMED_EXAMPLES = 4;

    private final LlmServer server;
    private final LlmClient client;
    private final QwenExamples examples;

    public LlmAssistant(LlmServer server, LlmClient client) {
        this(server, client, null);
    }

    public LlmAssistant(LlmServer server, LlmClient client, QwenExamples examples) {
        this.server = server;
        this.client = client;
        this.examples = examples;
    }

    public Result answer(DocumentData data, String question) throws IOException {
        TableData table = pickTable(data, question);
        if (table == null) {
            return null;
        }
        TableCommand cmd = command(table, question);
        CommandExecutor.Answer answer = cmd == null ? null : CommandExecutor.execute(table, cmd);
        return answer == null ? null : new Result(answer, cmd.toJson(), table.getHeaders());
    }

    // Proverena komanda za pitanje nad tabelom (ili null) - Zorka MEGA je izvrsava i nad drugim fajlovima (poredjenje)
    public TableCommand command(TableData table, String question) throws IOException {
        return command(table, question, null);
    }

    // note: dodatno uputstvo (npr. za poredjenje fajlova: bez uslova za mesec/fajl)
    public TableCommand command(TableData table, String question, String note) throws IOException {
        String url = server.baseUrl();
        if (url == null) {
            throw new IOException("jezički model nije pokrenut");
        }
        List<QwenExamples.Example> confirmed = examples == null ? List.of()
                : examples.relevant(table.getHeaders(), question, CONFIRMED_EXAMPLES);
        String system = systemPrompt(table, confirmed) + (note == null ? "" : "\n" + note + "\n");
        Map<String, Object> schema = TableCommand.schema(table.getHeaders());
        String user = question.trim() + " /no_think";
        String problem = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            String prompt = problem == null ? user
                    : user + "\n\nPrethodna komanda nije dobra: " + problem + ". Vrati ispravnu komandu.";
            String raw = client.chat(url, system, prompt, schema);
            TableCommand cmd = TableCommand.fromJson(Json.firstObject(raw));
            if (cmd == null) {
                problem = "nije ispravan JSON sa poljem operacija";
                continue;
            }
            if (cmd.unknown()) {
                return null;
            }
            cmd = correctMentionedValues(table, addMentionedValue(table, repair(cmd, question), question), question);
            problem = groundingProblem(table, cmd);
            if (problem != null) {
                continue;
            }
            if (CommandExecutor.execute(table, cmd) != null) {
                return cmd;
            }
            problem = "kolona ne postoji ili operacija traži brojčanu kolonu";
        }
        return null;
    }

    // ---- Prepis zahteva za Zorku (Qwen koristi Zorkine funkcije) ----
    // Qwen ne odgovara i ne racuna: zahtev korisnika prepisuje jasnim srpskim jezikom, nazivima kolona i vrednostima iz
    // tabele, u obliku koji Zorka razume - pa Zorka odradi sve sto ume (analitika, kontekst izbora, obrasci, izvoz u
    // Excel/Word, dopuna tabele, naucena imena). akcija kaze koju Zorkinu funkciju zahtev trazi.

    public record Rewrite(String action, String request) {
        public boolean unknown() {
            return "nepoznato".equals(action) || request == null || request.isBlank();
        }
    }

    public static final List<String> ACTIONS = List.of("pitanje", "izvoz", "popuni_obrazac", "dopuna_tabele", "nepoznato");

    static Map<String, Object> rewriteSchema() {
        Map<String, Object> props = new java.util.LinkedHashMap<>();
        props.put("akcija", Map.of("type", "string", "enum", ACTIONS));
        props.put("zahtev", Map.of("type", "string", "maxLength", 400));
        Map<String, Object> o = new java.util.LinkedHashMap<>();
        o.put("type", "object");
        o.put("properties", props);
        o.put("required", List.of("akcija", "zahtev"));
        o.put("additionalProperties", false);
        return o;
    }

    // formName/formFields: ucitan obrazac (ili null) - da Qwen zna polja za "popuni_obrazac"
    public Rewrite rewrite(DocumentData data, String formName, List<String> formFields, String request) throws IOException {
        String url = server.baseUrl();
        if (url == null) {
            throw new IOException("jezički model nije pokrenut");
        }
        TableData table = pickTable(data, request);
        List<QwenExamples.Example> confirmed = examples == null || table == null ? List.of()
                : examples.relevantRewrites(table.getHeaders(), request, CONFIRMED_EXAMPLES);
        String raw = client.chat(url, rewritePrompt(table, formName, formFields, confirmed), request.trim() + " /no_think",
                rewriteSchema());
        Map<String, Object> json = Json.firstObject(raw);
        if (json == null || !ACTIONS.contains(String.valueOf(json.get("akcija")))) {
            return null;
        }
        String text = String.valueOf(json.get("zahtev")).replaceAll("\\s+", " ").trim();
        return new Rewrite(String.valueOf(json.get("akcija")), text);
    }

    static String rewritePrompt(TableData table, String formName, List<String> formFields, List<QwenExamples.Example> confirmed) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ti si deo programa Papirco. Asistentkinja Zorka razume zahteve napisane jasnim, pravilnim srpskim jezikom ")
          .append("(sa č, ć, š, ž, đ), u kojima se kolone i vrednosti zovu tačno kako stoje u tabeli. Tvoj posao je da ")
          .append("korisnikov zahtev PREPIŠEŠ tako da ga Zorka razume. Ne odgovaraj na pitanje i ništa ne računaj.\n")
          .append(utils.I18n.english() ? "Zahtev može biti napisan na engleskom: prepiši ga na srpski, a nazive kolona i "
                  + "vrednosti ostavi tačno kako stoje u tabeli.\n" : "")
          .append("Pravila:\n")
          .append("- ispravi greške u kucanju, dodaj kvačice, raspiši skraćenice i sleng (bg -> Beograd, ns -> Novi Sad, ")
          .append("kolko -> koliko, matori -> star, lova/pare -> iznos ili plata)\n")
          .append("- koristi nazive kolona i vrednosti iz tabele; zadrži smisao i SVE uslove; ništa ne dodaj\n")
          .append("- piši kratko pitanje ili naredbu o ISTOJ stvari koju korisnik traži - ne menjaj temu i ne prepisuj primere\n")
          .append("- akcija: pitanje (pitanje o podacima), izvoz (rezultat treba u Excel ili Word - zadrži \"u excel\"/\"u word\"), ")
          .append("popuni_obrazac (popunjavanje obrasca: \"Popuni <obrazac> sa sledećim podacima: polje = vrednost; polje = vrednost\"), ")
          .append("dopuna_tabele (korisnik daje NOVE podatke za tabelu: \"Kolona = vrednost, Kolona = vrednost\"), ")
          .append("nepoznato (zahtev nema veze sa podacima ni obrascem, npr. pesma, vreme, kafa - tada zahtev \"\")\n\n");
        List<ColumnInfo> cols = List.of();
        if (table != null) {
            cols = describeColumns(table);
            sb.append("Tabela ima ").append(table.getRows().size()).append(" redova i kolone:\n");
            for (ColumnInfo c : cols) {
                sb.append("- ").append(c.name()).append(" (").append(c.numeric() ? "broj" : "tekst").append(")");
                if (!c.examples().isEmpty()) {
                    sb.append(c.complete() ? ", sve vrednosti: " : ", npr.: ").append(String.join(", ", c.examples()));
                }
                sb.append('\n');
            }
        }
        if (formName != null && formFields != null && !formFields.isEmpty()) {
            sb.append("Učitan obrazac: ").append(formName).append(", polja: ").append(String.join(", ", formFields)).append('\n');
        }
        sb.append("\nPrimeri:\n");
        for (QwenExamples.Example e : confirmed) {
            sb.append("Zahtev: ").append(e.question()).append('\n').append("Odgovor: ").append(e.command()).append('\n');
        }
        ColumnInfo num = cols.stream().filter(ColumnInfo::numeric).findFirst().orElse(null);
        ColumnInfo text = cols.stream().filter(c -> !c.numeric() && c.complete() && !c.examples().isEmpty()).findFirst().orElse(null);
        if (num != null && text != null) {
            String v = text.examples().get(0);
            String sloppy = grammarUtils.foldDiacritics(v).toLowerCase(Locale.ROOT);
            sb.append("Zahtev: kolko je prosecno ").append(grammarUtils.foldDiacritics(num.name()).toLowerCase(Locale.ROOT))
              .append(" za ").append(sloppy).append('\n')
              .append("Odgovor: {\"akcija\":\"pitanje\",\"zahtev\":").append(q("Kolika je prosečna " + num.name() + " za " + v + "?")).append("}\n");
            sb.append("Zahtev: izbaci mi sve za ").append(sloppy).append(" u eksel\n")
              .append("Odgovor: {\"akcija\":\"izvoz\",\"zahtev\":").append(q("Izdvoj sve za " + v + " u excel")).append("}\n");
            sb.append("Zahtev: ").append(grammarUtils.foldDiacritics(num.name()).toLowerCase(Locale.ROOT)).append(" po ")
              .append(grammarUtils.foldDiacritics(text.name()).toLowerCase(Locale.ROOT)).append('\n')
              .append("Odgovor: {\"akcija\":\"pitanje\",\"zahtev\":").append(q("Prosečna " + num.name() + " po " + text.name()))
              .append("}\n");
        }
        if (formName != null && formFields != null && formFields.size() >= 2) {
            sb.append("Zahtev: popuni ovo za marka markovica, ").append(formFields.get(1).toLowerCase(Locale.ROOT)).append(" 500\n")
              .append("Odgovor: {\"akcija\":\"popuni_obrazac\",\"zahtev\":").append(q("Popuni " + formName + " sa sledećim podacima: "
                      + formFields.get(0) + " = Marko Marković; " + formFields.get(1) + " = 500")).append("}\n");
        }
        sb.append("Zahtev: napisi mi pesmu\n")
          .append("Odgovor: {\"akcija\":\"nepoznato\",\"zahtev\":\"\"}\n");
        return sb.toString();
    }

    // Ispravke cestih mehanickih gresaka malog modela (izmereno na Qwen3 1.7B, vidi agent.QwenEval):
    //  - "prosek plata po gradovima" -> model nabroji SVE gradove kao uslove (Grad = Beograd i Grad = Nis...), sto ne
    //    odgovara nijednom redu: vise "=" uslova na istoj koloni sa razlicitim vrednostima znaci grupisanje po toj koloni
    //  - "!=" bez ijedne reci odricanja u pitanju ("od Tehnomarketa" -> != Tehnomarketa) je zapravo "="
    static TableCommand repair(TableCommand cmd, String question) {
        List<TableCommand.Condition> conditions = new ArrayList<>(cmd.conditions());
        String groupBy = cmd.groupBy();
        java.util.Map<String, Set<String>> valuesByColumn = new java.util.LinkedHashMap<>();
        for (TableCommand.Condition c : conditions) {
            if (c.relation().equals("=")) {
                valuesByColumn.computeIfAbsent(norm(c.column()), k -> new LinkedHashSet<>()).add(norm(c.value()));
            }
        }
        for (java.util.Map.Entry<String, Set<String>> e : valuesByColumn.entrySet()) {
            if (e.getValue().size() >= 2 && (groupBy.isEmpty() || norm(groupBy).equals(e.getKey()))) {
                String column = conditions.stream().filter(c -> norm(c.column()).equals(e.getKey())).findFirst().get().column();
                conditions.removeIf(c -> c.relation().equals("=") && norm(c.column()).equals(e.getKey()));
                groupBy = column;
            }
        }
        if (!NEGATION.matcher(" " + norm(question) + " ").find()) {
            conditions.replaceAll(c -> c.relation().equals("!=") ? new TableCommand.Condition(c.column(), "=", c.value()) : c);
        }
        return new TableCommand(cmd.operation(), cmd.column(), conditions, groupBy, cmd.order(), cmd.limit());
    }

    // "koliko je neplacenih faktura" -> model: Status = Placeno. Kad se vrednost iz uslova NE pominje u pitanju, a
    // TACNO jedna druga vrednost iste kolone se pominje (isti koren reci), uslov dobija tu vrednost
    static TableCommand correctMentionedValues(TableData table, TableCommand cmd, String question) {
        List<String> words = new ArrayList<>();
        for (String w : norm(question).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() >= 4) {
                words.add(w);
            }
        }
        List<TableCommand.Condition> fixed = new ArrayList<>();
        boolean changed = false;
        for (TableCommand.Condition c : cmd.conditions()) {
            int col = CommandExecutor.columnIndex(table.getHeaders(), c.column());
            if (col < 0 || !c.relation().equals("=") || mentioned(norm(c.value()), words)) {
                fixed.add(c);
                continue;
            }
            Set<String> values = new LinkedHashSet<>();
            for (List<String> row : table.getRows()) {
                if (col < row.size() && row.get(col) != null && !row.get(col).isBlank()) {
                    values.add(row.get(col).trim());
                }
                if (values.size() > ALL_VALUES_UP_TO) {
                    break;
                }
            }
            List<String> hits = values.stream().filter(v -> !norm(v).equals(norm(c.value())) && allWordsMentioned(norm(v), words)).toList();
            if (hits.size() == 1 && values.size() <= ALL_VALUES_UP_TO) {
                fixed.add(new TableCommand.Condition(c.column(), "=", hits.get(0)));
                changed = true;
            } else {
                fixed.add(c);
            }
        }
        return changed ? new TableCommand(cmd.operation(), cmd.column(), fixed, cmd.groupBy(), cmd.order(), cmd.limit()) : cmd;
    }

    // kandidat za zamenu: SVAKA njegova rec (od 4+ slova) ima isti koren kao neka rec pitanja
    private static boolean allWordsMentioned(String value, List<String> words) {
        List<String> parts = List.of(value.split("\\s+")).stream().filter(p -> p.length() >= 4).toList();
        return !parts.isEmpty() && parts.stream().allMatch(p -> words.stream().anyMatch(w -> CommandExecutor.sameWords(w, p)));
    }

    // vrednost (jedna rec) se pominje u pitanju - isti koren kao neka rec pitanja
    private static boolean mentioned(String value, List<String> words) {
        if (value.contains(" ")) {
            return true; // viserecne vrednosti se ne diraju
        }
        return words.stream().anyMatch(w -> CommandExecutor.sameWords(w, value));
    }

    // "kolko ima garsonjera" -> model izabere tekstualnu kolonu Tip, ali zaboravi uslov Tip = Garsonjera. Kad je kolona
    // komande tekstualna, bez uslova na njoj, a rec iz pitanja ima isti koren kao TACNO jedna vrednost te kolone
    // ("garsonjera", "dizelasa" -> Dizel), dodaje se taj uslov (kolona tada nije mera, nego filter).
    static TableCommand addMentionedValue(TableData table, TableCommand cmd, String question) {
        int col = CommandExecutor.columnIndex(table.getHeaders(), cmd.column());
        if (col < 0 || cmd.conditions().stream().anyMatch(c -> CommandExecutor.columnIndex(table.getHeaders(), c.column()) == col)) {
            return cmd;
        }
        String colName = table.getHeaders().get(col);
        if (describeColumns(table).stream().anyMatch(c -> c.name().equals(colName) && c.numeric())) {
            return cmd;
        }
        Set<String> values = new LinkedHashSet<>();
        for (List<String> row : table.getRows()) {
            if (col < row.size() && row.get(col) != null && !row.get(col).isBlank()) {
                values.add(row.get(col).trim());
            }
        }
        String match = null;
        for (String word : norm(question).split("[^\\p{L}\\p{N}]+")) {
            if (word.length() < 4) {
                continue;
            }
            for (String v : values) {
                String nv = norm(v);
                if (!nv.contains(" ") && CommandExecutor.sameWords(word, nv)) {
                    if (match != null && !match.equals(v)) {
                        return cmd; // dvosmisleno - ne pogadja se
                    }
                    match = v;
                }
            }
        }
        if (match == null) {
            return cmd;
        }
        List<TableCommand.Condition> conditions = new ArrayList<>(cmd.conditions());
        conditions.add(new TableCommand.Condition(colName, "=", match));
        boolean numericOp = switch (cmd.operation()) {
            case "prosek", "zbir", "najveci", "najmanji" -> true;
            default -> false;
        };
        // tekstualna kolona nije mera: broj/spisak ostaju, a za brojcane operacije kolonu bira grounding (greska -> novi pokusaj)
        return new TableCommand(cmd.operation(), numericOp ? cmd.column() : "", conditions, cmd.groupBy(), cmd.order(), cmd.limit());
    }

    private static final java.util.regex.Pattern NEGATION =
            java.util.regex.Pattern.compile("[^\\p{L}](nije|nisu|ne|nema|nemaju|bez|osim|sem|izuzev|van|razlicit\\p{L}*|drug\\p{L}*)[^\\p{L}]");

    // Da li komanda ima smisla nad OVIM podacima: tekstualna vrednost iz uslova mora da postoji u koloni, brojevi se
    // porede samo u brojcanoj koloni, a prosek/zbir/najveci/najmanji traze brojcanu kolonu. null = u redu.
    static String groundingProblem(TableData table, TableCommand cmd) {
        List<String> headers = table.getHeaders();
        List<ColumnInfo> info = describeColumns(table);
        boolean numericOp = switch (cmd.operation()) {
            case "prosek", "zbir", "najveci", "najmanji" -> true;
            default -> false;
        };
        if (numericOp) {
            int col = CommandExecutor.columnIndex(headers, cmd.column());
            if (col >= 0 && !numeric(info, headers.get(col))) {
                return "kolona „" + headers.get(col) + "” nije brojčana, a " + cmd.operation() + " traži brojeve (brojčane kolone: "
                        + String.join(", ", info.stream().filter(ColumnInfo::numeric).map(ColumnInfo::name).toList()) + ")";
            }
        }
        for (TableCommand.Condition c : cmd.conditions()) {
            int col = CommandExecutor.columnIndex(headers, c.column());
            if (col < 0) {
                return "kolona „" + c.column() + "” ne postoji";
            }
            boolean numericRelation = c.relation().startsWith(">") || c.relation().startsWith("<");
            if (numericRelation) {
                if (NumberParser.parse(c.value(), true) == null) {
                    return "„" + c.value() + "” nije broj, a odnos " + c.relation() + " traži broj";
                }
                continue;
            }
            boolean found = false;
            for (List<String> row : table.getRows()) {
                String cell = col < row.size() && row.get(col) != null ? row.get(col) : "";
                TableCommand.Condition probe = c.relation().equals("sadrzi") ? c
                        : new TableCommand.Condition(c.column(), "=", c.value());
                if (CommandExecutor.matches(cell, probe, true)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                ColumnInfo ci = info.stream().filter(i -> i.name().equals(headers.get(col))).findFirst().orElse(null);
                String known = ci == null || ci.examples().isEmpty() ? "" : " (postojeće vrednosti: " + String.join(", ", ci.examples()) + ")";
                return "vrednost „" + c.value() + "” ne postoji u koloni „" + headers.get(col) + "”" + known;
            }
        }
        return null;
    }

    private static boolean numeric(List<ColumnInfo> info, String name) {
        return info.stream().anyMatch(i -> i.name().equals(name) && i.numeric());
    }

    public static java.util.Optional<List<String>> pickTableHeaders(DocumentData data, String question) {
        TableData t = pickTable(data, question);
        return t == null ? java.util.Optional.empty() : java.util.Optional.of(t.getHeaders());
    }

    // Tabela o kojoj je pitanje: ona cije se kolone pominju u pitanju, inace najveca
    static TableData pickTable(DocumentData data, String question) {
        if (data == null || data.getTables() == null) {
            return null;
        }
        String q = norm(question);
        TableData best = null;
        int bestScore = -1;
        for (TableData t : data.getTables()) {
            if (t.getHeaders() == null || t.getHeaders().isEmpty() || t.getRows() == null || t.getRows().isEmpty()) {
                continue;
            }
            int score = 0;
            for (String h : t.getHeaders()) {
                String n = norm(h);
                if (n.length() >= 3 && q.contains(n.substring(0, Math.min(n.length(), 5)))) {
                    score += 1000;
                }
            }
            score += Math.min(999, t.getRows().size() / 100);
            if (score > bestScore) {
                best = t;
                bestScore = score;
            }
        }
        return best;
    }

    static String systemPrompt(TableData table) {
        return systemPrompt(table, List.of());
    }

    static String systemPrompt(TableData table, List<QwenExamples.Example> confirmed) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ti si deo programa Papirco. Pitanje korisnika o tabeli pretvaraš u JSON komandu, a program zatim sam ")
          .append("računa tačan odgovor - ti ništa ne računaš. Pitanja su na srpskom, često bez kvačica (č, ć, š, ž, đ), ")
          .append("sa skraćenicama (bg = Beograd, ns = Novi Sad), slengom ili greškama u kucanju.\n")
          .append(utils.I18n.english() ? "Pitanje može biti i na engleskom.\n" : "")
          .append("Pravila:\n")
          .append("- operacija: prosek, zbir, najveci, najmanji, broj (koliko redova), spisak (prikaži redove), ")
          .append("ili nepoznato kad pitanje nije o ovoj tabeli ili ne može da se izrazi komandom.\n")
          .append("- kolona: kolona nad kojom se računa; za prosek, zbir, najveci i najmanji mora biti brojčana kolona. ")
          .append("Za broj i spisak \"\" ili kolona po kojoj se sortira.\n")
          .append("- uslovi: koji redovi se uzimaju. Vrednost piši TAČNO kako stoji u tabeli (vidi vrednosti ispod), u osnovnom ")
          .append("obliku: \"u Beogradu\" -> \"Beograd\", \"iz Novog Sada\" -> \"Novi Sad\". Za brojeve koristi >, <, >=, <=; ")
          .append("\"sadrzi\" za deo teksta; \"!=\" SAMO kad pitanje kaže \"nije\", \"bez\" ili \"osim\".\n")
          .append("- grupisi_po: kolona kad pitanje traži rezultat za svaku grupu (\"po gradovima\", \"za svaki grad\", ")
          .append("\"u kom gradu je najviše\", \"koji sektor ima najveći prosek\"), inače \"\". Za grupe NE nabrajaj vrednosti u uslovima.\n")
          .append("- redosled i limit: za \"prvih 5\", \"top 10\", \"sortiraj\"; inače \"\" i 0. \"Ko je najstariji\" je ")
          .append("najveci po koloni godina, \"ko zarađuje najmanje\" je najmanji po plati.\n\n");

        List<ColumnInfo> cols = describeColumns(table);
        sb.append("Tabela ima ").append(table.getRows().size()).append(" redova i kolone:\n");
        for (ColumnInfo c : cols) {
            sb.append("- ").append(c.name()).append(" (").append(c.numeric() ? "broj" : "tekst").append(")");
            if (!c.examples().isEmpty()) {
                sb.append(c.complete() ? ", sve vrednosti: " : ", npr.: ").append(String.join(", ", c.examples()));
            }
            sb.append('\n');
        }

        sb.append("\nPrimeri:\n");
        for (QwenExamples.Example e : confirmed) {
            sb.append("Pitanje: ").append(e.question()).append('\n').append("Komanda: ").append(e.command()).append('\n');
        }
        ColumnInfo num = cols.stream().filter(ColumnInfo::numeric).findFirst().orElse(null);
        ColumnInfo text = cols.stream().filter(c -> !c.numeric() && c.complete() && !c.examples().isEmpty()).findFirst()
                .orElse(cols.stream().filter(c -> !c.numeric() && !c.examples().isEmpty()).findFirst().orElse(null));
        if (num != null && text != null) {
            String v = text.examples().get(0);
            sb.append("Pitanje: kolika je prosečna vrednost ").append(num.name()).append(" za ").append(v).append('\n')
              .append("Komanda: {\"operacija\":\"prosek\",\"kolona\":").append(q(num.name()))
              .append(",\"uslovi\":[{\"kolona\":").append(q(text.name())).append(",\"odnos\":\"=\",\"vrednost\":").append(q(v))
              .append("}],\"grupisi_po\":\"\",\"redosled\":\"\",\"limit\":0}\n");
            sb.append("Pitanje: prosečna ").append(num.name()).append(" po ").append(text.name()).append('\n')
              .append("Komanda: {\"operacija\":\"prosek\",\"kolona\":").append(q(num.name()))
              .append(",\"uslovi\":[],\"grupisi_po\":").append(q(text.name()))
              .append(",\"redosled\":\"opadajuci\",\"limit\":0}\n");
            sb.append("Pitanje: koliko ima redova za svaku vrednost ").append(text.name()).append('\n')
              .append("Komanda: {\"operacija\":\"broj\",\"kolona\":\"\",\"uslovi\":[],\"grupisi_po\":").append(q(text.name()))
              .append(",\"redosled\":\"opadajuci\",\"limit\":0}\n");
            sb.append("Pitanje: prvih 3 sa najvećom vrednošću ").append(num.name()).append('\n')
              .append("Komanda: {\"operacija\":\"najveci\",\"kolona\":").append(q(num.name()))
              .append(",\"uslovi\":[],\"grupisi_po\":\"\",\"redosled\":\"\",\"limit\":3}\n");
        }
        sb.append("Pitanje: napiši mi pesmu\n")
          .append("Komanda: {\"operacija\":\"nepoznato\",\"kolona\":\"\",\"uslovi\":[],\"grupisi_po\":\"\",\"redosled\":\"\",\"limit\":0}\n");
        return sb.toString();
    }

    // complete = examples su SVE razlicite vrednosti kolone
    record ColumnInfo(String name, boolean numeric, List<String> examples, boolean complete) {
    }

    static List<ColumnInfo> describeColumns(TableData table) {
        List<ColumnInfo> out = new ArrayList<>();
        List<String> headers = table.getHeaders();
        int rows = Math.min(SAMPLE_ROWS, table.getRows().size());
        for (int c = 0; c < headers.size(); c++) {
            String name = headers.get(c);
            if (name == null || name.isBlank()) {
                continue;
            }
            int filled = 0;
            int numbers = 0;
            Set<String> distinct = new LinkedHashSet<>();
            boolean tooMany = false;
            for (int r = 0; r < rows; r++) {
                List<String> row = table.getRows().get(r);
                String v = c < row.size() && row.get(c) != null ? row.get(c).trim() : "";
                if (v.isEmpty()) {
                    continue;
                }
                filled++;
                if (NumberParser.parse(v, false) != null) {
                    numbers++;
                }
                if (!tooMany && v.length() <= 40) {
                    distinct.add(v);
                    tooMany = distinct.size() > ALL_VALUES_UP_TO;
                }
            }
            boolean numeric = filled > 0 && numbers * 10 >= filled * 8;
            boolean complete = !tooMany && !numeric && rows == table.getRows().size();
            List<String> examples = new ArrayList<>(distinct);
            if (!complete && examples.size() > EXAMPLE_VALUES) {
                examples = examples.subList(0, EXAMPLE_VALUES);
            }
            out.add(new ColumnInfo(name, numeric, new ArrayList<>(examples), complete));
        }
        return out;
    }

    private static String q(String s) {
        return Json.write(s);
    }

    private static String norm(String s) {
        return s == null ? "" : grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT);
    }
}
