package llm;

//Primeri koje je korisnik potvrdio ("Da li je odgovor tacan?" -> Da): pitanje i komanda koju je Qwen dao. Sledeci put,
//nad tabelom sa slicnim kolonama, najslicnija potvrdjena pitanja idu u uputstvo modelu kao primeri - tako Qwen uci iz
//ispravki BEZ ponovnog treniranja. "Ne" brise taj primer (poslednja odluka o istom pitanju vazi).
//Fajl: llm-primeri.tsv (pored projekta, odnosno u %LOCALAPPDATA%\Papirco) - kolone: kljuc tabele, DA/NE, pitanje, komanda.
//made by: @seemovitch

import utils.grammarUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class QwenExamples {

    public record Example(String tableKey, String question, String command) {
    }

    private final Path file;

    public QwenExamples() {
        this(utils.AppPaths.of("llm-primeri.tsv"));
    }

    public QwenExamples(Path file) {
        this.file = file;
    }

    public synchronized void record(List<String> headers, String question, String command, boolean correct) {
        String line = String.join("\t", key(headers), correct ? "DA" : "NE", clean(question), clean(command));
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            utils.AppLog.warn("primer za Qwen nije sačuvan: " + e.getMessage());
        }
    }

    // Do max potvrdjenih primera za ovu tabelu, najslicniji pitanju prvi. Primer vazi za tabelu sa bar pola istih
    // kolona, i samo ako sve kolone iz njegove komande postoje u ovoj tabeli.
    public synchronized List<Example> relevant(List<String> headers, String question, int max) {
        return find(headers, question, max, false);
    }

    // Potvrdjeni prepisi zahteva za Zorku ({"akcija":...,"zahtev":...}), vidi LlmAssistant.rewrite
    public synchronized List<Example> relevantRewrites(List<String> headers, String question, int max) {
        return find(headers, question, max, true);
    }

    private List<Example> find(List<String> headers, String question, int max, boolean rewrites) {
        Map<String, Example> latest = new LinkedHashMap<>();
        Set<String> wrong = new HashSet<>();
        if (Files.isRegularFile(file)) {
            try {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    String[] p = line.split("\t", 4);
                    if (p.length < 4) {
                        continue;
                    }
                    String id = p[0] + "\t" + norm(p[2]);
                    if (p[1].equals("DA")) {
                        latest.put(id, new Example(p[0], p[2], p[3]));
                        wrong.remove(id);
                    } else {
                        latest.remove(id);
                        wrong.add(id);
                    }
                }
            } catch (IOException e) {
                utils.AppLog.warn("primeri za Qwen nisu pročitani: " + e.getMessage());
            }
        }
        Set<String> cols = new HashSet<>();
        for (String h : headers) {
            cols.add(norm(h));
        }
        Set<String> qWords = words(question);
        List<Example> candidates = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (Example e : latest.values()) {
            Set<String> exampleCols = new HashSet<>(List.of(e.tableKey().split("\\|")));
            long shared = exampleCols.stream().filter(cols::contains).count();
            if (shared * 2 < Math.max(exampleCols.size(), cols.size()) || (rewrites ? !isRewrite(e.command()) : !commandFits(e.command(), cols))) {
                continue;
            }
            Set<String> w = words(e.question());
            w.retainAll(qWords);
            int pos = 0;
            while (pos < scores.size() && scores.get(pos) >= w.size()) {
                pos++;
            }
            candidates.add(pos, e);
            scores.add(pos, w.size());
        }
        return candidates.subList(0, Math.min(max, candidates.size()));
    }

    static boolean isRewrite(String command) {
        java.util.Map<String, Object> json = Json.firstObject(command);
        return json != null && json.containsKey("akcija") && json.containsKey("zahtev");
    }

    private static boolean commandFits(String command, Set<String> cols) {
        TableCommand cmd = TableCommand.fromJson(Json.firstObject(command));
        if (cmd == null) {
            return false;
        }
        List<String> used = new ArrayList<>(List.of(cmd.column(), cmd.groupBy()));
        cmd.conditions().forEach(c -> used.add(c.column()));
        return used.stream().filter(c -> !c.isBlank()).allMatch(c -> cols.contains(norm(c)));
    }

    static String key(List<String> headers) {
        List<String> parts = new ArrayList<>();
        for (String h : headers) {
            if (h != null && !h.isBlank()) {
                parts.add(norm(h));
            }
        }
        return String.join("|", parts);
    }

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        for (String w : norm(s).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() >= 3) {
                out.add(w.length() > 5 ? w.substring(0, 5) : w);
            }
        }
        return out;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\t\\r\\n]+", " ").trim();
    }

    private static String norm(String s) {
        return s == null ? "" : grammarUtils.normalizeForMatch(s.trim()).toLowerCase(Locale.ROOT);
    }
}
