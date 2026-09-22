package agent;

//Povezuje AIModel metode (classify, extractEntities, search, extract) - prima zahtev i vraca rezultate
//made by: @seemovitch

import agent.IntentClassifier.Intent;
import model.DocumentData;
import model.FormTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AIInfoExtractor {

    private final AIModel model;

    public AIInfoExtractor(AIModel model) {
        this.model = model;
    }

    public Map<String, String> process(DocumentData data, String request) {
        Intent intent = model.classify(request);
        Map<String, String> results = new LinkedHashMap<>();

        // Cela recenica prvo - filterRows sada kombinuje vise pronadjenih kljucnih reci (AND), pa je obicno precizniji
        // odgovor od pojedinacnih entiteta. Na entitete se prelazi samo ako cela recenica ne nadje nista.
        String fullResult = lookup(intent, data, request);
        if (fullResult != null) {
            results.put(request, fullResult);
            return results;
        }

        List<String> entities = model.extractEntities(request);
        if (entities.isEmpty()) {
            results.put(request, null);
            return results;
        }

        for (String entity : entities) {
            results.put(entity, lookup(intent, data, entity));
        }
        return results;
    }

    private String lookup(Intent intent, DocumentData data, String query) {
        return intent == Intent.FILL_FORM ? model.search(data, query) : model.extract(data, query);
    }

    // Isto sto i process, ali vraca STRUKTURIRANU tabelu (zaglavlja + redovi, samo relevantne kolone) za
    // izvoz u Excel umesto teksta za cet. Cela recenica prvo (isti prioritet kao process); ako ne nadje
    // nista, pada na pojedinacne entitete formatirane kao dve kolone (Entitet, Rezultat).
    public AIModel.ExtractionTable processForExport(DocumentData data, String request) {
        AIModel.ExtractionTable table = model.extractForExport(data, request);
        if (table != null) {
            return table;
        }

        List<String> entities = model.extractEntities(request);
        if (entities.isEmpty()) {
            return null;
        }

        List<List<String>> rows = new ArrayList<>();
        for (String entity : entities) {
            String value = model.extract(data, entity);
            if (value != null && !value.isBlank()) {
                rows.add(List.of(entity, value));
            }
        }
        return rows.isEmpty() ? null : new AIModel.ExtractionTable(List.of("Entitet", "Rezultat"), rows);
    }

    // Nalazi osobu/red u sourceData koja odgovara zahtevu (npr. "za Nikola Jovanović"), pa za svako polje
    // sablona (naziv onako kako se pojavljuje u dokumentu, npr. "ради у фирми") pronalazi odgovarajucu
    // vrednost medju kolonama tog reda (padezno/pismo-tolerantno poklapanje, isti mehanizam kao ostatak modela)
    public Map<String, String> resolveFormFields(FormTemplate template, DocumentData sourceData, String request) {
        return resolveFields(template, model.extractFields(sourceData, request));
    }

    // Isto kao resolveFormFields, ali za SVAKU osobu/red koji odgovara zahtevu (npr. "za sve iz Beograda") -
    // jedna resena mapa polje->vrednost po osobi, spremno da se svaka posebno upise u svoj primerak sablona.
    public List<Map<String, String>> resolveFormFieldsForAll(FormTemplate template, DocumentData sourceData, String request) {
        List<Map<String, String>> resolvedList = new ArrayList<>();
        for (Map<String, String> personFields : model.extractAllFields(sourceData, request)) {
            resolvedList.add(resolveFields(template, personFields));
        }
        return resolvedList;
    }

    private static final Pattern SPEC_PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

    // Sastavlja vrednost polja iz sablona tipa "{Ime uplatioca} {Prezime uplatioca}\n{Adresa uplatioca}": svaka
    // {Kolona} se zamenjuje vrednoscu kolone tog naziva (bez obzira na velika slova i dijakritike); red u kom
    // nijedna kolona nije pronadjena/popunjena se izostavlja. Vraca null ako nije ostalo nijedan red.
    private String expandSpec(String spec, Map<String, String> personFields) {
        Map<String, String> byFoldedHeader = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : personFields.entrySet()) {
            byFoldedHeader.put(utils.grammarUtils.foldDiacritics(e.getKey()).toLowerCase(Locale.ROOT).trim(), e.getValue());
        }

        List<String> lines = new ArrayList<>();
        for (String line : spec.split("\\R")) {
            Matcher m = SPEC_PLACEHOLDER.matcher(line);
            StringBuilder sb = new StringBuilder();
            boolean anyValue = false;
            while (m.find()) {
                String[] keyAndFormat = m.group(1).split("\\|", 2);
                String key = utils.grammarUtils.foldDiacritics(keyAndFormat[0]).toLowerCase(Locale.ROOT).trim();
                String v = byFoldedHeader.get(key);
                if (v != null && !v.isBlank()) {
                    anyValue = true;
                    if (keyAndFormat.length > 1 && keyAndFormat[1].trim().equals("novac")) {
                        v = formatAmount(v);
                    }
                }
                m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : v.trim()));
            }
            m.appendTail(sb);
            if (!anyValue) {
                continue;
            }
            String cleaned = sb.toString().replaceAll("\\s+", " ").replaceAll("\\s+,", ",")
                    .replaceAll("^[\\s,;]+|[\\s,;]+$", "");
            if (!cleaned.isEmpty()) {
                lines.add(cleaned);
            }
        }
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    // Iznos u srpskom formatu novca: 5000 -> "5.000,00", 1234.5 -> "1.234,50". Prepoznaje i "5,000.00" i "5000,5";
    // ako vrednost nije broj, vraca se nepromenjena.
    static String formatAmount(String raw) {
        String s = raw.trim().replaceAll("[\\s\\u00A0]", "").replaceAll("(?i)(rsd|din\\.?|eur)$", "");
        if (!s.matches("-?[\\d.,]+")) {
            return raw;
        }
        int lastDot = s.lastIndexOf('.');
        int lastComma = s.lastIndexOf(',');
        int decimalPos = -1;
        if (lastDot >= 0 && lastComma >= 0) {
            decimalPos = Math.max(lastDot, lastComma);
        } else if (lastComma >= 0) {
            decimalPos = s.indexOf(',') == lastComma && s.length() - lastComma - 1 <= 2 ? lastComma : -1;
        } else if (lastDot >= 0) {
            decimalPos = s.indexOf('.') == lastDot && s.length() - lastDot - 1 <= 2 ? lastDot : -1;
        }
        String intPart = decimalPos >= 0 ? s.substring(0, decimalPos) : s;
        String fracPart = decimalPos >= 0 ? s.substring(decimalPos + 1) : "";
        intPart = intPart.replaceAll("[.,]", "");
        if (!intPart.matches("-?\\d+") || !fracPart.matches("\\d*")) {
            return raw;
        }
        java.math.BigDecimal value = new java.math.BigDecimal(intPart + (fracPart.isEmpty() ? "" : "." + fracPart))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        java.text.DecimalFormatSymbols symbols = new java.text.DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        return new java.text.DecimalFormat("#,##0.00", symbols).format(value);
    }

    private Map<String, String> resolveFields(FormTemplate template, Map<String, String> personFields) {
        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> fields = template.getFields();
        for (String field : fields) {
            // Polja koja se sastavljaju iz vise kolona (npr. uplatilac = ime + prezime + adresa) imaju sablon
            // vrednosti; ako ga nije moguce popuniti (baza nema te kolone), pada se na poklapanje po labeli
            String spec = template.getValueSpecs().get(field);
            String value = spec == null ? null : expandSpec(spec, personFields);
            if (value == null) {
                value = model.matchField(field, personFields);
            }

            // Polje sablona bez odgovarajuceg headera (kolone) u bazi se PRESKACE - ostaje prazno, umesto da se
            // popuni "nekom" vrednoscu (npr. prvom kolonom baze)
            if (value != null) {
                resolved.put(field, value);
            }
        }
        return resolved;
    }
}
