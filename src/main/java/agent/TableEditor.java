package agent;

import model.DocumentData;
import model.TableData;
import utils.NameNormalizer;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Izmena ucitane Excel tabele iz recenice ("Dodaj Petra Petrovica iz Nisa", "Marko je iz Beograda, plata 5000"):
// popunjava prazna polja postojeceg reda, dodaje nov red ili novu kolonu. Izdvojeno iz AIModel (Faza 3).
final class TableEditor {

    private final AIModel model;
    private final ValueMatcher valueMatcher;
    private final TableQuery tableQuery;
    private final FormFieldMatcher formFields;

    TableEditor(AIModel model, ValueMatcher valueMatcher, TableQuery tableQuery, FormFieldMatcher formFields) {
        this.model = model;
        this.valueMatcher = valueMatcher;
        this.tableQuery = tableQuery;
        this.formFields = formFields;
    }

    // Bilo koji broj pomenut u recenici (npr. "plata 250000", "sa platom od 300000") - koristi se pri
    // popunjavanju Excel podataka da se broj vezuje za eksplicitno pomenutu numericku kolonu
    private static final Pattern NUMBER_TOKEN = Pattern.compile("\\d+(?:[.,]\\d+)?");

    // Iz recenice (npr. "Marko Markovic je iz Beograda", "Dodaj Petra Petrovica sa platom 220000") pokusava
    // da popuni PRAZNE celije postojeceg reda ako prepozna na koju se osobu odnosi (isto poklapanje vrednosti
    // kao filterRows, plus ime/prezime preko NB entity-ekstraktora, plus eksplicitno "Kolona = Vrednost"),
    // ili da doda NOV red na kraju tabele ako nijedan postojeci red ne odgovara. Ako "Kolona = Vrednost"
    // pominje kolonu koja jos ne postoji, ona se DODAJE na kraj tabele (prazna za sve ostale redove).
    // Nikad ne pregazuje vec upisanu vrednost. Vraca null ako recenica nije dovoljno informativna.
    public AIModel.FillOutcome fillFromStatement(DocumentData data, String request) {
        // Pitanje ("Ko je iz Beograda a nije zaposlen?") nije izjava sa novim podacima - inace bi se u tabelu
        // upisao nov red (npr. Ime = "Beograda") i napravio fajl na Desktopu
        // Isto vazi za naredbu za popunjavanje obrasca ("Napravi uplatnicu za ... ID = 1"): to nije izjava sa novim
        // podacima, pa ni "=" u njoj ne sme da napravi kolonu ili red
        if (formFields.looksLikeQuestion(request) || model.startsWithFillCommand(request)) {
            return null;
        }
        List<String> entities = model.extractEntities(request);
        Map<String, String> explicitAssignments = extractExplicitAssignments(request);

        List<TableData> tables = data.getTables();
        for (int tableIndex = 0; tableIndex < tables.size(); tableIndex++) {
            TableData table = tables.get(tableIndex);
            List<String> headers = new ArrayList<>(table.getHeaders());
            List<List<String>> rows = new ArrayList<>();
            for (List<String> row : table.getRows()) {
                rows.add(new ArrayList<>(row));
            }

            Map<Integer, String> valueMatches = tableQuery.buildValueFilters(request, table.getRows());

            // Eksplicitne dodele ("Kolona = Vrednost") - ako kolona jos ne postoji, dodaje se na kraj
            // tabele (za SVE redove, prazna osim za red koji se upravo popunjava/dodaje)
            List<String> addedColumns = new ArrayList<>();
            Map<Integer, String> explicitColumnAssignments = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : explicitAssignments.entrySet()) {
                String headerName = explicitHeaderName(entry.getKey(), headers);
                if (headerName == null) {
                    continue;
                }
                int col = findHeaderColumn(headers, headerName);
                if (col == -1) {
                    headers.add(headerName);
                    for (List<String> row : rows) {
                        row.add("");
                    }
                    col = headers.size() - 1;
                    addedColumns.add(headerName);
                }
                explicitColumnAssignments.put(col, entry.getValue());
            }

            // Identitet (SAMO ime/prezime) se koristi da se PRONADJE red - namerno odvojeno od ostalih
            // prepoznatih vrednosti (npr. grad), jer bi npr. "Beograd" bio i vrednost koju treba upisati I
            // (pogresno) uslov za pronalazenje reda, sto bi upravo onemogucilo pronalazenje reda kod kog je
            // ta celija jos prazna (zbog cega se i pokusava popunjavanje)
            int imeCol = findHeaderColumn(headers, "ime");
            int prezimeCol = findHeaderColumn(headers, "prezime");
            // Ime/prezime uzeti iz recenice (ne iz postojece celije) mogu biti u padezu ("Dodaj Petra Petrovica") -
            // u tabelu se upisuju u nominativu (Petar Petrovic)
            String[] nominativeNames = entities.isEmpty() ? null : NameNormalizer.toNominative(entities.get(0),
                    entities.size() > 1 ? entities.get(1) : null, columnValues(rows, imeCol));
            Map<Integer, String> identity = new LinkedHashMap<>();
            if (imeCol != -1) {
                String ime = valueMatches.containsKey(imeCol) ? valueMatches.get(imeCol)
                        : explicitColumnAssignments.containsKey(imeCol) ? explicitColumnAssignments.get(imeCol)
                        : (nominativeNames != null ? nominativeNames[0] : null);
                if (ime != null) {
                    identity.put(imeCol, ime);
                }
            }
            if (prezimeCol != -1) {
                String prezime = valueMatches.containsKey(prezimeCol) ? valueMatches.get(prezimeCol)
                        : explicitColumnAssignments.containsKey(prezimeCol) ? explicitColumnAssignments.get(prezimeCol)
                        : (entities.size() > 1 ? nominativeNames[1] : null);
                if (prezime != null) {
                    identity.put(prezimeCol, prezime);
                }
            }
            // Tabela ima samo JEDNU spojenu kolonu za ime ("Puno ime", "Ime i prezime", "Prezime i ime"): ime i
            // prezime iz recenice se upisuju zajedno, u redosledu koji vec koriste postojeci redovi te kolone
            int fullNameCol = -1;
            if (imeCol == -1 && prezimeCol == -1) {
                for (int c = 0; c < headers.size(); c++) {
                    if (formFields.isFullNameHeader(headers.get(c))) {
                        fullNameCol = c;
                        break;
                    }
                }
            }
            if (fullNameCol != -1) {
                String full = valueMatches.containsKey(fullNameCol) ? valueMatches.get(fullNameCol)
                        : explicitColumnAssignments.containsKey(fullNameCol) ? explicitColumnAssignments.get(fullNameCol)
                        : (nominativeNames != null ? joinNameForColumn(nominativeNames[0],
                                entities.size() > 1 ? nominativeNames[1] : null, rows, fullNameCol, headers.get(fullNameCol)) : null);
                if (full != null) {
                    identity.put(fullNameCol, full);
                }
            }
            // Tabela nema ime/prezime kolone - nema boljeg nacina da se identifikuje red, pa se koriste
            // SVE prepoznate vrednosti (stari, manje pouzdan nacin)
            if (identity.isEmpty()) {
                identity = valueMatches;
            }

            if (identity.isEmpty() && explicitColumnAssignments.isEmpty()) {
                continue;
            }

            Set<Integer> claimedCols = new HashSet<>(valueMatches.keySet());
            claimedCols.addAll(identity.keySet());
            claimedCols.addAll(explicitColumnAssignments.keySet());
            Map<Integer, String> numericAssignments = extractNumericAssignments(request, headers, table.getRows(), claimedCols);

            // Sve prepoznate vrednosti su kandidati za popunjavanje praznih celija KOD VEC PRONADJENOG reda -
            // dodaju se redom prioriteta (najniji prvi), tako da poslednji upisan "pobedjuje" u slucaju sukoba:
            // slobodne vrednosti u recenici < brojevi vezani za kolonu < ime/prezime < eksplicitno "Kolona = Vrednost"
            Map<Integer, String> fillCandidates = new LinkedHashMap<>(valueMatches);
            fillCandidates.putAll(numericAssignments);
            fillCandidates.putAll(identity);
            fillCandidates.putAll(explicitColumnAssignments);

            int matchedRowIndex = -1;
            if (!identity.isEmpty()) {
                for (int r = 0; r < rows.size(); r++) {
                    if (tableQuery.rowMatchesFilters(rows.get(r), identity, false)) {
                        matchedRowIndex = r;
                        break;
                    }
                }
            }

            Map<String, String> applied = new LinkedHashMap<>();

            if (matchedRowIndex != -1) {
                applyIfBlank(rows.get(matchedRowIndex), headers, fillCandidates, applied);
                if (applied.isEmpty()) {
                    continue;
                }
                return new AIModel.FillOutcome(headers, rows, false, applied, addedColumns, tableIndex);
            }

            List<String> newRow = new ArrayList<>(Collections.nCopies(headers.size(), ""));
            applyIfBlank(newRow, headers, fillCandidates, applied);
            if (applied.isEmpty()) {
                continue;
            }
            // Recenica koja samo IMENUJE osobu ("Zoran Zoric") ne nosi nikakav podatak - ne pravi se red sa praznim
            // poljima (npr. kad korisnik samo pomene osobu uz ucitan sablon)
            Set<String> identityHeaders = new HashSet<>();
            for (int c : identity.keySet()) {
                identityHeaders.add(headers.get(c));
            }
            boolean identityIsName = imeCol != -1 || prezimeCol != -1 || fullNameCol != -1;
            if (identityIsName && identityHeaders.containsAll(applied.keySet()) && explicitColumnAssignments.isEmpty()) {
                continue;
            }
            rows.add(newRow);
            return new AIModel.FillOutcome(headers, rows, true, applied, addedColumns, tableIndex);
        }

        return null;
    }

    // "Petar" + "Petrovic" -> "Petar Petrovic" ili "Petrovic Petar", zavisno od toga kako su vec upisani postojeci redovi
    // kolone (prva rec poznato ime = ime-prezime; poslednja = prezime-ime); bez podataka odlucuje header
    private String joinNameForColumn(String first, String last, List<List<String>> rows, int col, String header) {
        if (last == null || last.isBlank()) {
            return first;
        }
        int nameFirst = 0;
        int surnameFirst = 0;
        for (String value : columnValues(rows, col)) {
            String[] tokens = value.trim().split("\\s+");
            if (tokens.length < 2) {
                continue;
            }
            if (NameNormalizer.isKnownFirstName(tokens[0])) {
                nameFirst++;
            } else if (NameNormalizer.isKnownFirstName(tokens[tokens.length - 1])) {
                surnameFirst++;
            }
        }
        boolean surnameFirstOrder = nameFirst == surnameFirst
                ? valueMatcher.wordList(header).indexOf("prezime") == 0
                : surnameFirst > nameFirst;
        return surnameFirstOrder ? last + " " + first : first + " " + last;
    }

    // Sve vrednosti jedne kolone (prazna lista ako kolona ne postoji)
    private List<String> columnValues(List<List<String>> rows, int col) {
        List<String> values = new ArrayList<>();
        if (col < 0) {
            return values;
        }
        for (List<String> row : rows) {
            if (col < row.size() && !row.get(col).isBlank()) {
                values.add(row.get(col));
            }
        }
        return values;
    }

    // Upisuje vrednost u kolonu SAMO ako je celija trenutno prazna - nikad ne pregazuje vec postojeci podatak
    private void applyIfBlank(List<String> row, List<String> headers, Map<Integer, String> assignments, Map<String, String> applied) {
        for (Map.Entry<Integer, String> entry : assignments.entrySet()) {
            int col = entry.getKey();
            String value = entry.getValue();
            if (col >= row.size() || value == null || value.isBlank() || !row.get(col).isBlank()) {
                continue;
            }
            row.set(col, value);
            applied.put(headers.get(col), value);
        }
    }

    // Trazi kolonu ciji header (bilo koje pismo) doslovno odgovara datoj reci (npr. "ime", "prezime")
    private int findHeaderColumn(List<String> headers, String target) {
        for (int c = 0; c < headers.size(); c++) {
            if (grammarUtils.normalizeForMatch(headers.get(c)).trim().equalsIgnoreCase(target)) {
                return c;
            }
        }
        return -1;
    }

    // Eksplicitna dodela "Kolona = Vrednost" u recenici (npr. "Marko Markovic, Firma = Microsoft") - svaki
    // deo odvojen zapetom/tackom-zapetom koji sadrzi "=" se tumaci kao par naziv-kolone/vrednost. Ovo je
    // jedini pouzdan nacin da se doda POTPUNO NOVA kolona (ciji naziv model inace nema kako da pogodi), a
    // i za postojece kolone omogucava eksplicitnu vrednost koja jos ne postoji nigde u tabeli (npr. novi grad).
    private Map<String, String> extractExplicitAssignments(String request) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String segment : request.split("[,;]")) {
            int eq = segment.indexOf('=');
            if (eq <= 0 || eq >= segment.length() - 1) {
                continue;
            }
            String header = segment.substring(0, eq).trim();
            String value = segment.substring(eq + 1).trim();
            if (!header.isEmpty() && !value.isEmpty()) {
                result.put(header, value);
            }
        }
        return result;
    }

    // Ime kolone ispred "=": ako se poslednje 1-3 reci teksta poklapaju sa postojecim headerom, uzima se taj header
    // ("... korisnika sa ID = 1" -> ID); inace je to NOVA kolona, ali samo ako je ime kratko (do 3 reci) - cela
    // recenica ispred "=" nije naziv kolone (vraca null i dodela se ignorise)
    private String explicitHeaderName(String text, List<String> headers) {
        int col = tableQuery.findColumnBySuffix(text, headers);
        if (col != -1) {
            return headers.get(col);
        }
        return valueMatcher.wordList(text).size() <= 3 ? text : null;
    }

    // Broj(evi) pomenuti u recenici se redom vezuju za numericke kolone koje su EKSPLICITNO pomenute po
    // nazivu (npr. "plata 250000" -> Plata=250000), preskacuci kolone vec iskoriscene kao filter
    private Map<Integer, String> extractNumericAssignments(String request, List<String> headers, List<List<String>> rows, Set<Integer> excludeCols) {
        Map<Integer, String> result = new LinkedHashMap<>();
        Matcher numberMatcher = NUMBER_TOKEN.matcher(request);
        List<String> numbers = new ArrayList<>();
        while (numberMatcher.find()) {
            numbers.add(numberMatcher.group());
        }
        if (numbers.isEmpty()) {
            return result;
        }

        int numIdx = 0;
        for (int c = 0; c < headers.size() && numIdx < numbers.size(); c++) {
            if (excludeCols.contains(c)) {
                continue;
            }
            if (tableQuery.isNumericColumn(rows, c) && valueMatcher.queryMatchesValue(request, headers.get(c))) {
                result.put(c, numbers.get(numIdx));
                numIdx++;
            }
        }
        return result;
    }
}

