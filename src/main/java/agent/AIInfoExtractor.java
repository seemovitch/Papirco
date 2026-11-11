package agent;

//Povezuje AIModel metode (classify, extractEntities, search, extract) - prima zahtev i vraca rezultate
//made by: @seemovitch

import agent.IntentClassifier.Intent;
import model.DocumentData;
import model.FormTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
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
        return process(data, request, model.classify(request));
    }

    // Pitanje o podacima (namera vec odlucena u prozoru): uvek odgovor modela (analitika), nikad pretraga redova za
    // popunjavanje - klasifikator ponekad "Koliko radnika nije dobilo bonus?" vidi kao FILL_FORM pa bi odgovor bio
    // samo broj nadjenih redova
    public Map<String, String> answer(DocumentData data, String request) {
        return process(data, request, Intent.EXTRACT_INFORMATION);
    }

    private Map<String, String> process(DocumentData data, String request, Intent intent) {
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
    //
    // Vrednosti polja ukucane u recenici ("iznos 5000, svrha clanarina") imaju prednost nad bazom. Postupak:
    //  1. red(ovi) se traze u recenici BEZ ukucanih vrednosti (njihove reci ne smeju postati uslovi pretrage);
    //     polja "uplatilac"/"primalac" (lookup labele) u ovom koraku ostaju u recenici, jer "za uplatioca Luku
    //     Jovanovica" znaci pretragu, a ne vrednost;
    //  2. ako nista nije nadjeno, i ta polja se tumace kao ukucane vrednosti ("uplatilac Zoran Zoric");
    //  3. "za sve" bez ijednog uslova znaci svaki red baze;
    //  4. bez ijednog reda a sa ukucanim vrednostima pravi se jedan obrazac samo od njih.
    public List<Map<String, String>> resolveFormFieldsForAll(FormTemplate template, DocumentData sourceData, String request) {
        boolean cyrillicInput = utils.grammarUtils.isCyrillic(request);
        request = FieldOverrides.toLatin(request);
        List<FieldOverrides.Pair> pairs = FieldOverrides.find(template, request);
        List<FieldOverrides.Pair> definite = new ArrayList<>();
        List<FieldOverrides.Pair> ambiguous = new ArrayList<>();
        List<FieldOverrides.Pair> lookupOnly = new ArrayList<>();
        boolean allWord = PromptRouter.hasAllWord(request);
        for (FieldOverrides.Pair p : pairs) {
            if (p.ambiguous()) {
                ambiguous.add(p);
            } else if (p.start() >= 0 && model.anyCellContainsPhrase(sourceData, request.substring(p.start(), Math.min(p.end(), request.length())))) {
                // "Generalni konzulat Republike Srbije u Cirihu": naziv polja ("konzulat") je samo deo vrednosti iz baze
                lookupOnly.add(p);
            } else if (allWord && p.start() >= 0 && !model.extractAllFields(sourceData, p.raw()).isEmpty()) {
                // "za SVE uplate sa svrhom Clanarina": vrednost koja postoji u bazi je uslov pretrage, ne ukucana vrednost
                lookupOnly.add(p);
            } else {
                definite.add(p);
            }
        }

        Map<String, String> manual = new LinkedHashMap<>();
        for (FieldOverrides.Pair p : definite) {
            manual.put(p.label(), p.value());
        }

        List<FieldOverrides.Pair> removedFirst = new ArrayList<>(definite);
        // Ukucano cirilicom ostaje cirilica u obrascu (prepoznavanje polja radi na latinici, vrednosti se vracaju)
        java.util.function.UnaryOperator<Map<String, String>> keepScript = values -> {
            if (cyrillicInput) {
                values.replaceAll((label, v) -> label.equals("valuta") ? v : utils.grammarUtils.latToCyr(v));
            }
            return values;
        };
        List<Map<String, String>> people = model.extractAllFields(sourceData, FieldOverrides.remove(request, removedFirst));
        if (people.isEmpty() && !ambiguous.isEmpty()) {
            for (FieldOverrides.Pair p : ambiguous) {
                manual.put(p.label(), p.value());
            }
            List<FieldOverrides.Pair> everything = new ArrayList<>(definite);
            everything.addAll(ambiguous);
            everything.addAll(lookupOnly);
            people = model.extractAllFields(sourceData, FieldOverrides.remove(request, everything));
        }
        if (people.isEmpty() && lookupOnly.isEmpty() && ambiguous.isEmpty()
                && PromptRouter.requestsEveryRow(FieldOverrides.remove(request, pairs), template, sourceData)) {
            people = model.extractEveryRow(sourceData);
        }

        List<Map<String, String>> resolvedList = new ArrayList<>();
        if (people.isEmpty()) {
            // Uslov pretrage ("za sve uplate sa svrhom X") koji nista ne nalazi znaci NULA obrazaca, a ne obrazac
            // od ukucanih vrednosti
            // (isto vazi kad recenica ima "sve": to je trazenje SKUPA redova iz baze, ne jednog rucnog obrasca)
            if (!manual.isEmpty() && lookupOnly.isEmpty() && !allWord) {
                // redosled polja kao u sablonu - od prve ukucane vrednosti se pravi i ime fajla
                Map<String, String> ordered = new LinkedHashMap<>();
                for (String field : template.getFields()) {
                    if (manual.containsKey(field)) {
                        ordered.put(field, manual.get(field));
                    }
                }
                manual.forEach(ordered::putIfAbsent);
                resolvedList.add(keepScript.apply(ordered));
            }
            return resolvedList;
        }
        for (Map<String, String> personFields : people) {
            Map<String, String> resolved = resolveFields(template, personFields);
            resolved.putAll(keepScript.apply(new LinkedHashMap<>(manual)));
            resolvedList.add(resolved);
        }
        return resolvedList;
    }


    private static final Pattern SPEC_PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");
    // Vrednost koja je samo crtica ("-", "–", "—") ili prazna - u bazi to znaci "nije primenljivo"
    private static final Pattern DASH_ONLY = Pattern.compile("[\\-\\u2010-\\u2015\\s]+");

    private static String foldHeader(String header) {
        return utils.grammarUtils.normalizeForMatch(header).toLowerCase(Locale.ROOT).replace('_', ' ').trim();
    }

    // Sastavlja vrednost polja iz sablona tipa "{Ime uplatioca} {Prezime uplatioca}\n{Adresa uplatioca}": svaka
    // {Kolona} se zamenjuje vrednoscu kolone tog naziva (bez obzira na velika slova i dijakritike); red u kom
    // nijedna kolona nije pronadjena/popunjena se izostavlja. Vraca null ako nije ostalo nijedan red.
    private String expandSpec(String spec, Map<String, String> personFields) {
        // Nazivi kolona se porede bez velikih slova, dijakritika i razlike izmedju "_" i razmaka ("MESTO_UPLATE" = "Mesto uplate")
        Map<String, String> byFoldedHeader = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : personFields.entrySet()) {
            byFoldedHeader.put(foldHeader(e.getKey()), e.getValue());
        }

        List<String> lines = new ArrayList<>();
        for (String line : spec.split("\\R")) {
            Matcher m = SPEC_PLACEHOLDER.matcher(line);
            StringBuilder sb = new StringBuilder();
            boolean anyValue = false;
            while (m.find()) {
                String[] keyAndFormat = m.group(1).split("\\|", 2);
                String key = foldHeader(keyAndFormat[0]);
                String v = byFoldedHeader.get(key);
                // sama crtica ("—") znaci "nema vrednosti"
                if (v != null && DASH_ONLY.matcher(v.trim()).matches()) {
                    v = null;
                }
                if (v != null && !v.isBlank()) {
                    String format = keyAndFormat.length > 1 ? keyAndFormat[1].trim() : "";
                    if (format.equals("velika")) {
                        v = v.toUpperCase(Locale.ROOT);
                    }
                    // "novac" = srpski format iznosa; "novac0" isto, ali nula znaci "nema iznosa" (polje ostaje prazno)
                    if (format.equals("novac") || format.equals("novac0")) {
                        v = formatAmount(v);
                        if (format.equals("novac0") && v.equals("0,00")) {
                            v = null;
                        }
                    }
                }
                if (v != null && !v.isBlank()) {
                    anyValue = true;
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
        String s = raw.trim().replaceAll("[\\s\\u00A0]", "").replaceAll("(?iu)(rsd|dinara|dinar|din\\.?|eur|evra|evro|eura|\\u20ac)$", "");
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

    private static boolean specColumnsExist(String spec, Map<String, String> personFields) {
        Set<String> folded = new HashSet<>();
        for (String header : personFields.keySet()) {
            folded.add(foldHeader(header));
        }
        Matcher m = SPEC_PLACEHOLDER.matcher(spec);
        while (m.find()) {
            if (folded.contains(foldHeader(m.group(1).split("\\|", 2)[0]))) {
                return true;
            }
        }
        return false;
    }

    private Map<String, String> resolveFields(FormTemplate template, Map<String, String> personFields) {
        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> fields = template.getFields();
        for (String field : fields) {
            // Polja koja se sastavljaju iz vise kolona (npr. uplatilac = ime + prezime + adresa) imaju sablon
            // vrednosti; ako ga nije moguce popuniti (baza nema te kolone), pada se na poklapanje po labeli
            String spec = template.getValueSpecs().get(field);
            String value = spec == null ? null : expandSpec(spec, personFields);
            // ...ali samo ako baza NEMA nijednu od kolona iz sablona; ako kolona postoji a u ovom redu je prazna,
            // polje ostaje prazno (inace bi se popunilo nekom slicno nazvanom kolonom, npr. "tarifni broj" = "broj")
            if (value == null && (spec == null || !specColumnsExist(spec, personFields))) {
                value = model.matchField(field, personFields);
            }

            // Polje sablona bez odgovarajuceg headera (kolone) u bazi se PRESKACE - ostaje prazno, umesto da se
            // popuni "nekom" vrednoscu (npr. prvom kolonom baze)
            if (value != null && !DASH_ONLY.matcher(value).matches()) {
                resolved.put(field, value);
            }
        }
        return resolved;
    }
}
