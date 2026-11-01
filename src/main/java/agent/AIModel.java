package agent;

//Treniran Naive Bayes model za klasifikaciju namere i entitete, koji takodje koristi ostale template interfejse
//made by: @seemovitch

import extraction.InfoExtractor;
import model.DocumentData;
import model.TableData;
import utils.grammarUtils;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class AIModel implements IntentClassifier, EntityExtractor, QuerryProcessor, InfoExtractor, Serializable {

    private static final long serialVersionUID = 1L;

    private final Tokenizer tokenizer = new Tokenizer();

    // Delovi bez naucenog stanja (Faza 3): AIModel cuva SAMO ono sto se uci i serijalizuje (brojaci Naive Bayes-a, aliasi,
    // naucene reci), a poredjenje vrednosti, pretraga tabela, izmena tabele i polja obrazaca su u svojim klasama. Nisu
    // deo sacuvanog modela (transient) - prave se pri kreiranju i pri ucitavanju (readObject), pa .bin format ostaje isti.
    private transient ValueMatcher valueMatcher;
    private transient TableQuery tableQuery;
    private transient FormFieldMatcher formFields;
    private transient TableEditor tableEditor;
    private transient Analytics analytics;

    public AIModel() {
        initParts();
    }

    private void initParts() {
        valueMatcher = new ValueMatcher(this::getAliases);
        tableQuery = new TableQuery(this, valueMatcher);
        formFields = new FormFieldMatcher(this, valueMatcher, tableQuery);
        tableEditor = new TableEditor(this, valueMatcher, tableQuery, formFields);
        analytics = new Analytics(this, tableQuery);
    }

    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        initParts();
    }

    private final Map<Intent, Map<String, Integer>> wordCountsByIntent = new HashMap<>();
    private final Map<Intent, Integer> totalWordsByIntent = new HashMap<>();
    private final Map<Intent, Integer> exampleCountByIntent = new HashMap<>();
    private boolean trained = false;

    // Naive Bayes po tokenu (ENTITET/NIJE-ENTITET) nad feature-ima: sama rec, da li je velikim slovom, da li je
    // prva rec, prethodna rec (vidi tokenFeatures)
    // 'final' namerno izostavljen - stariji sacuvani modeli (pre ove izmene) ove mape nece imati pri deserijalizaciji
    private Map<Boolean, Map<String, Integer>> entityFeatureCounts = new HashMap<>();
    private Map<Boolean, Integer> entityFeatureTotals = new HashMap<>();
    private Map<Boolean, Integer> entityExampleCounts = new HashMap<>();
    private boolean entityModelTrained = false;

    // Verzija ugradjenog korpusa za trening entiteta (vidi EntityCorpus) kojim je ovaj model vec treniran; stariji
    // sacuvani modeli ovo polje nemaju (deserijalizuje se kao 0) pa se pri sledecem pokretanju dotrenira
    private int entityCorpusVersion = 0;

    public int getEntityCorpusVersion() {
        return entityCorpusVersion;
    }

    // Ponovo trenira klasifikator entiteta od nule nad datim primerima (namera, aliasi i naucene reci se ne diraju)
    public void retrainEntities(List<EntityTrainingExample> examples, int corpusVersion) {
        ensureEntityStateInitialized();
        entityFeatureCounts.clear();
        entityFeatureTotals.clear();
        entityExampleCounts.clear();
        trainEntities(examples);
        entityCorpusVersion = corpusVersion;
    }

    // Rucno dodate reci/nadimci/sinonimi (npr. mesta ili ljudi koje gramaticka pravila ne prepoznaju) -
    // svako pojavljivanje kljuca u upitu se tretira kao da upit sadrzi i pridruzenu vrednost
    private Map<String, String> userAliases = new HashMap<>();

    // Rucno naucene reci koje UVEK treba prepoznati kao entitet, bez obzira na ML skor - jedan primer za
    // trainEntities() cesto nije dovoljan da nadjaca jaku statisticku pristrasnost (npr. da su reci malim
    // slovom skoro uvek NE-entiteti), pa ovo garantuje efekat teachEntity() poziva
    private Set<String> taughtEntities = new HashSet<>();

    public record TrainingExample(String text, Intent intent) {
    }

    public record EntityTrainingExample(String text, List<String> entityTokens) {
    }

    // Verzija ugradjenog korpusa za trening namere (vidi IntentCorpus) kojim je ovaj model vec treniran; stariji
    // sacuvani modeli ovo polje nemaju (deserijalizuje se kao 0) pa se pri sledecem pokretanju dotrenira
    private int intentCorpusVersion = 0;

    public int getIntentCorpusVersion() {
        return intentCorpusVersion;
    }

    // Otisak lekcija iz dnevnika ucenja od kojih je model namere napravljen (vidi Learner.signature/rebuildIntent) - kad se
    // razlikuje od trenutnog dnevnika, model se pravi iznova; stariji modeli nemaju polje (null = bez lekcija)
    private String lessonsSignature;

    public String getLessonsSignature() {
        return lessonsSignature;
    }

    public void setLessonsSignature(String signature) {
        lessonsSignature = signature;
    }

    // Ponovo trenira klasifikator namere od nule nad datim primerima (entiteti, aliasi i naucene reci se ne diraju)
    public void retrainIntent(List<TrainingExample> examples, int corpusVersion) {
        wordCountsByIntent.clear();
        totalWordsByIntent.clear();
        exampleCountByIntent.clear();
        intentVocabulary = null;
        train(examples);
        intentCorpusVersion = corpusVersion;
    }

    // ---- Obelezja (Zorka 1.7) ----------------------------------------------------------------------------------------
    // Koja obelezja model koristi - cuva se uz model, pa stariji modeli (0 = samo pojedinacne reci i obelezja entiteta iz
    // Zorke 1.4) rade kao i pre, a novi model se trenira i koristi sa bogatijim skupom. Obelezja se mogu birati
    // pojedinacno (bitovi) da bi se izmerio doprinos svakog (vidi FeatureExperiment u testovima / README).
    public static final int INTENT_BIGRAMS = 1;     // parovi susednih reci: "vise_od", "na_ime", "u_excel"
    public static final int INTENT_STEMS = 2;       // koren reci (prvih 5 slova): "napravi/napravim/napraviti" -> "^napra"
    public static final int ENTITY_NEXT = 4;        // sledeca rec - izmereno, ne pomaze (README 7b), nije u Zorki 1.7
    public static final int ENTITY_SUFFIX = 8;      // zavrsetak reci (2 i 3 slova) - padez: "Beogradu", "Petrovića"
    public static final int ENTITY_SHAPE = 16;      // oblik reci: cifre, duzina - izmereno, uz zavrsetke reci ne dodaje nista, nije u Zorki 1.7
    public static final int FEATURES_ZORKA_1_7 = INTENT_BIGRAMS | INTENT_STEMS | ENTITY_SUFFIX;
    // vektori reci trenirani nad tekstom projekta (vidi WordVectors, VectorTrainer): kolona po znacenju ("zarada" -> Plata)
    public static final int SEMANTIC_VECTORS = 32;
    public static final int FEATURES_ZORKA_1_8 = FEATURES_ZORKA_1_7 | SEMANTIC_VECTORS;
    // analiticka pitanja uz kontekst podataka (vidi Analytics, DataContext): brojanje, procenti, izracunate mere, grupe, rang liste
    public static final int ANALYTICS = 64;
    public static final int FEATURES_ZORKA_1_9 = FEATURES_ZORKA_1_8 | ANALYTICS;
    // znacenje kolona bilo koje tabele iz naziva i vrednosti + opsti recnik (vidi ColumnSense, context/znacenja.tsv)
    public static final int AUTO_CONTEXT = 128;
    public static final int FEATURES_ZORKA_2_0 = FEATURES_ZORKA_1_9 | AUTO_CONTEXT;

    private int featureSet = 0;

    public int getFeatureSet() {
        return featureSet;
    }

    // Menja skup obelezja - model posle toga MORA ponovo da se istrenira (retrainIntent/retrainEntities), jer stari
    // brojaci odgovaraju starim obelezjima
    public void setFeatureSet(int features) {
        featureSet = features;
        intentVocabulary = null;
    }

    private boolean has(int feature) {
        return (featureSet & feature) != 0;
    }

    // Vektori reci ako ih model koristi (Zorka 1.8), inace null - tada se kolone traze samo po recima, padezima i sinonimima
    WordVectors semanticVectors() {
        return has(SEMANTIC_VECTORS) ? WordVectors.bundled() : null;
    }

    // ---- Analiticka pitanja i kontekst podataka (Zorka 1.9) ---------------------------------------------------------

    boolean analyticsEnabled() {
        return has(ANALYTICS);
    }

    // Zorka 2.0: tabela bez paketa konteksta dobija pojmove izvedene iz naziva i vrednosti kolona
    boolean autoContextEnabled() {
        return has(ANALYTICS) && has(AUTO_CONTEXT);
    }

    Analytics analytics() {
        return analytics;
    }

    // Da li bi pitanje bilo odgovoreno kao analiticko (brojanje, procenat, grupe, sortiranje...) - prozor ga tada
    // vodi kao AGGREGATE_QUERY, a ne kao izjavu koja dodaje red u tabelu
    public boolean isAnalyticQuery(DocumentData data, String query) {
        return analyticsEnabled() && analytics.isAnalytic(data, query);
    }

    public DataContext dataContext() {
        return analytics.context();
    }

    // Drugi izvor naucenog konteksta (testovi koriste privremeni fajl umesto kontekst.tsv)
    public void setDataContext(DataContext context) {
        analytics.setContext(context);
    }

    // Kolona o kojoj je bilo reci u prethodnom analitickom pitanju (kontekst razgovora), ili null
    public String conversationSubject() {
        return analytics.lastSubject();
    }

    public void forgetConversation() {
        analytics.forgetConversation();
    }

    private static final java.util.regex.Pattern CONTEXT_STATEMENT = java.util.regex.Pattern.compile(
            "^\\s*(.+?)\\s+(?:je|su|znači|znaci|označava|oznacava|predstavlja)\\s+(.+?)\\s*[.!]?\\s*$",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    // Izjava koja uci kontekst ("lista_3 je Dragan Djilas", "izlaznost je glasali_biraci / upisani_biraci"): jedna strana
    // je brojna kolona ucitane tabele (ili kolicnik dve), druga ime/pojam. Vraca poruku za korisnika, ili null kad
    // recenica nije takva izjava (tada se obradjuje kao i do sada). Uci se samo u Zorki 1.9 i novijim.
    public String learnContextStatement(DocumentData data, String input) {
        if (!analyticsEnabled() || data == null || input == null || input.contains("?")) {
            return null;
        }
        java.util.regex.Matcher m = CONTEXT_STATEMENT.matcher(input);
        if (!m.matches()) {
            return null;
        }
        for (String[] sides : List.of(new String[]{m.group(1), m.group(2)}, new String[]{m.group(2), m.group(1)})) {
            String columnSide = sides[0].trim();
            String nameSide = sides[1].trim().replaceAll("^[\"„“”']+|[\"„“”']+$", "");
            if (nameSide.isEmpty() || !nameSide.matches(".*\\p{L}.*") || nameSide.split("\\s+").length > 6
                    || nameSide.contains("/")) {
                continue;
            }
            for (TableData table : data.getTables()) {
                List<String> headers = table.getHeaders();
                if (headers == null || numericHeader(table, nameSide) != null) {
                    continue;
                }
                String[] ratio = columnSide.split("\\s*/\\s*");
                try {
                    if (ratio.length == 2) {
                        String num = numericHeader(table, ratio[0]);
                        String den = numericHeader(table, ratio[1]);
                        if (num != null && den != null) {
                            dataContext().learn(DataContext.Kind.MERA, nameSide, num + " / " + den);
                            return "Zapamtio sam: „" + nameSide + "” = " + num + " / " + den + " (u procentima).";
                        }
                    } else {
                        String col = numericHeader(table, columnSide);
                        if (col != null) {
                            dataContext().learn(DataContext.Kind.NAZIV, nameSide, col);
                            return "Zapamtio sam: „" + nameSide + "” je kolona " + col + ".";
                        }
                    }
                } catch (IOException e) {
                    return "Nisam uspeo da zapamtim (" + e.getMessage() + ").";
                }
            }
        }
        return null;
    }

    // Naziv brojne kolone tabele koji je TACNO ovaj tekst ("lista_1", "lista 1", "Upisani biraci"), ili null
    private static String numericHeader(TableData table, String text) {
        String key = DataContext.headerKey(text);
        if (key.isEmpty()) {
            return null;
        }
        for (int c = 0; c < table.getHeaders().size(); c++) {
            if (DataContext.headerKey(table.getHeaders().get(c)).equals(key)) {
                int filled = 0;
                int numeric = 0;
                for (List<String> row : table.getRows()) {
                    String v = c < row.size() ? row.get(c) : "";
                    if (v != null && !v.isBlank()) {
                        filled++;
                        if (utils.NumberParser.parse(v, false) != null) {
                            numeric++;
                        }
                    }
                }
                return filled > 0 && numeric >= filled * 0.95 ? table.getHeaders().get(c) : null;
            }
        }
        return null;
    }

    // Tokeni za klasifikaciju namere: cirilica->latinica, bez dijakritika, mala slova - "Napravi uplatnicu",
    // "napravi uplatnicu" i "НАПРАВИ УПЛАТНИЦУ" su isti primer
    private List<String> intentTokens(String text) {
        return tokenizer.tokenize(grammarUtils.normalizeForMatch(text == null ? "" : text.replace('_', ' ')).toLowerCase(Locale.ROOT));
    }

    // Obelezja za nameru: reci, pa (zavisno od featureSet) parovi susednih reci i koreni reci. Par reci nosi kontekst
    // koji pojedinacna rec nema ("u excel" je odrediste izvoza, "excel" sam moze biti i ime kolone ili fajla).
    private List<String> intentFeatures(String text) {
        List<String> tokens = intentTokens(text);
        if (featureSet == 0) {
            return tokens;
        }
        List<String> features = new ArrayList<>(tokens);
        if (has(INTENT_BIGRAMS)) {
            for (int i = 0; i + 1 < tokens.size(); i++) {
                features.add(tokens.get(i) + "_" + tokens.get(i + 1));
            }
        }
        if (has(INTENT_STEMS)) {
            for (String t : tokens) {
                if (t.length() >= 6 && t.chars().allMatch(Character::isLetter)) {
                    features.add("^" + t.substring(0, 5));
                }
            }
        }
        return features;
    }

    // Skup svih obelezja koje je klasifikator namere video (kesira se; brise se pri svakom treningu)
    private transient Set<String> intentVocabulary;

    private Set<String> intentVocabulary() {
        Set<String> vocabulary = intentVocabulary;
        if (vocabulary == null) {
            vocabulary = new HashSet<>();
            for (Map<String, Integer> counts : wordCountsByIntent.values()) {
                vocabulary.addAll(counts.keySet());
            }
            intentVocabulary = vocabulary;
        }
        return vocabulary;
    }

    public void train(List<TrainingExample> examples) {
        intentVocabulary = null;
        for (TrainingExample example : examples) {
            Map<String, Integer> counts = wordCountsByIntent.computeIfAbsent(example.intent(), i -> new HashMap<>());
            for (String token : intentFeatures(example.text())) {
                counts.merge(token, 1, Integer::sum);
                totalWordsByIntent.merge(example.intent(), 1, Integer::sum);
            }
            exampleCountByIntent.merge(example.intent(), 1, Integer::sum);
        }
        trained = true;
    }

    public void trainEntities(List<EntityTrainingExample> examples) {
        ensureEntityStateInitialized();

        for (EntityTrainingExample example : examples) {
            Set<String> entityTokensLower = new HashSet<>();
            for (String entityToken : example.entityTokens()) {
                entityTokensLower.add(entityToken.toLowerCase(Locale.ROOT));
            }

            List<String> tokens = tokenizer.tokenize(example.text());
            for (int i = 0; i < tokens.size(); i++) {
                String token = tokens.get(i);
                boolean isEntity = entityTokensLower.contains(token.toLowerCase(Locale.ROOT));
                String prevToken = i > 0 ? tokens.get(i - 1) : null;

                for (String feature : tokenFeatures(token, i == 0, prevToken, i + 1 < tokens.size() ? tokens.get(i + 1) : null)) {
                    Map<String, Integer> counts = entityFeatureCounts.computeIfAbsent(isEntity, k -> new HashMap<>());
                    counts.merge(feature, 1, Integer::sum);
                    entityFeatureTotals.merge(isEntity, 1, Integer::sum);
                }
                entityExampleCounts.merge(isEntity, 1, Integer::sum);
            }
        }
        entityModelTrained = true;
    }

    public boolean isEntityModelTrained() {
        return entityModelTrained;
    }

    // Rucno uci model da je data rec (ili viserecna fraza, npr. ime i prezime) entitet. Dodaje je i u ML
    // trening (da bi model bolje generalizovao na SLICNE buduce reci), ali pravi efekat garantuje taughtEntities
    // skup ispod - jedan ML primer cesto nije dovoljan da nadjaca jaku statisticku pristrasnost (npr. da su
    // reci malim slovom skoro uvek NE-entiteti). Fraza se razdvaja na pojedinacne reci jer extractEntities
    // klasifikuje token po token, ne celu frazu odjednom.
    public void teachEntity(String phrase) {
        ensureAliasesInitialized();
        List<String> words = tokenizer.tokenize(phrase);
        if (words.isEmpty()) {
            return;
        }
        trainEntities(List.of(new EntityTrainingExample("Pronadji podatke o " + phrase, words)));
        for (String word : words) {
            taughtEntities.add(word.toLowerCase(Locale.ROOT));
        }
    }

    // Karantin za SAMOSTALNO naucene reci (Zorka 1.7): rec koju je asistent sam pokupio iz popunjenog polja (vidi
    // AppWindow.teachNameLikeWords) postaje trajni entitet tek kad se vidi QUARANTINE_SIGHTINGS puta - jednom upisana
    // "Škola" ili "Ulica" tako ne postaje zauvek "ime". /nauci (teachEntity) i dalje uci odmah.
    public static final int QUARANTINE_SIGHTINGS = 3;

    private Map<String, Integer> pendingEntities = new HashMap<>();

    // Belezi jos jedno vidjenje reci; vraca true kad je upravo prebacena iz karantina u naucene entitete
    public boolean observeEntity(String word) {
        ensureAliasesInitialized();
        String key = word.toLowerCase(Locale.ROOT);
        if (taughtEntities.contains(key)) {
            return false;
        }
        int seen = pendingEntities.merge(key, 1, Integer::sum);
        if (seen >= QUARANTINE_SIGHTINGS) {
            pendingEntities.remove(key);
            teachEntity(word);
            return true;
        }
        return false;
    }

    // Reci u karantinu i koliko puta su vidjene
    public Map<String, Integer> getPendingEntities() {
        ensureAliasesInitialized();
        return Collections.unmodifiableMap(pendingEntities);
    }

    // Rucno dodaje alias/sinonim: svaki naredni upit koji sadrzi 'alias' ce se ponasati kao da sadrzi i
    // 'canonicalValue' (npr. nadimak -> pravo ime, ili sinonim koji gramaticka pravila ne pokrivaju)
    public void addAlias(String alias, String canonicalValue) {
        ensureAliasesInitialized();
        userAliases.put(alias, canonicalValue);
    }

    public Map<String, String> getAliases() {
        ensureAliasesInitialized();
        return userAliases;
    }

    private void ensureAliasesInitialized() {
        if (userAliases == null) {
            userAliases = new HashMap<>();
        }
        if (taughtEntities == null) {
            taughtEntities = new HashSet<>();
        }
        if (pendingEntities == null) {
            pendingEntities = new HashMap<>();
        }
    }

    // "prev" (prethodna rec) hvata da reci odmah iza predloga koji obicno uvode mesto/osobu ("iz", "u", "od"...)
    // cesce jesu entitet, bez obzira na veliko slovo - time se prepoznaje i mesto napisano malim slovom
    // ("izdvoj sve iz beograda"), dok je ranije "cap" bio skoro jedini signal pa je takva rec bila progledana
    // Zorka 1.7 (featureSet): i SLEDECA rec (ime stoji ispred prezimena, mesto ispred "u excel"...) i ZAVRSETAK reci -
    // u srpskom zavrsetak nosi padez ("-u" mesto u lokativu, "-ića"/"-ovića" prezime u genitivu), pa model prepoznaje
    // i rec koju nikad nije video, samo po tome kako se zavrsava
    private List<String> tokenFeatures(String token, boolean isFirstWord, String prevToken, String nextToken) {
        boolean capitalized = !token.isEmpty() && Character.isUpperCase(token.charAt(0));
        String prev = prevToken == null ? "<START>" : prevToken.toLowerCase(Locale.ROOT);
        String lower = token.toLowerCase(Locale.ROOT);
        List<String> features = new ArrayList<>(List.of(
                "word=" + lower,
                "cap=" + capitalized,
                "first=" + isFirstWord,
                "prev=" + prev
        ));
        if (has(ENTITY_NEXT)) {
            features.add("next=" + (nextToken == null ? "<END>" : grammarUtils.normalizeForMatch(nextToken).toLowerCase(Locale.ROOT)));
        }
        if (has(ENTITY_SUFFIX)) {
            String folded = grammarUtils.normalizeForMatch(lower);
            if (folded.length() >= 4) {
                features.add("suf2=" + folded.substring(folded.length() - 2));
                features.add("suf3=" + folded.substring(folded.length() - 3));
            }
        }
        if (has(ENTITY_SHAPE)) {
            features.add("digit=" + token.chars().anyMatch(Character::isDigit));
            features.add("len=" + Math.min(token.length(), 8) / 3);
        }
        return features;
    }

    private void ensureEntityStateInitialized() {
        if (entityFeatureCounts == null) {
            entityFeatureCounts = new HashMap<>();
        }
        if (entityFeatureTotals == null) {
            entityFeatureTotals = new HashMap<>();
        }
        if (entityExampleCounts == null) {
            entityExampleCounts = new HashMap<>();
        }
    }

    // Cuva model u sopstvenom formatu (vidi ModelFile): samo brojevi i tekst, verzija formata i kontrolni zbir
    public void save(String path) throws IOException {
        if (!trained) {
            throw new IllegalStateException("Model nije treniran - nema stanje za cuvanje.");
        }
        ModelFile.save(this, java.nio.file.Path.of(path));
    }

    // Ucitava model u novom formatu, ili stari .bin (Java serijalizacija) kroz filter dozvoljenih klasa - vidi ModelFile
    public static AIModel load(String path) throws IOException {
        return ModelFile.load(java.nio.file.Path.of(path));
    }

    // Nezavisna kopija modela (isti format kao save/load, samo u memoriji) - Learner na njoj prvo isproba novu
    // lekciju, pa je pravi model uci tek ako kopija nije postala losija na regresionom skupu
    public AIModel copy() {
        try {
            return ModelFile.fromBytes(ModelFile.toBytes(this), "kopija");
        } catch (IOException e) {
            throw new IllegalStateException("Kopiranje modela nije uspelo", e);
        }
    }

    // ---- Sadrzaj sacuvanog modela (Faza 2): redosled polja je deo formata - novo polje ide NA KRAJ, uz novu verziju
    // ModelFile.FORMAT_VERSION i podrazumevanu vrednost kad se cita stariji format ----------------------------------

    void writeState(DataOutputStream out) throws IOException {
        ensureAliasesInitialized();
        ensureEntityStateInitialized();
        out.writeInt(featureSet);
        out.writeBoolean(trained);
        out.writeBoolean(entityModelTrained);
        out.writeInt(intentCorpusVersion);
        out.writeInt(entityCorpusVersion);
        ModelFile.writeString(out, lessonsSignature);
        // namera: brojaci reci po nameri, ukupno reci, broj primera
        java.util.TreeMap<String, Intent> intents = new java.util.TreeMap<>();
        wordCountsByIntent.keySet().forEach(i -> intents.put(i.name(), i));
        totalWordsByIntent.keySet().forEach(i -> intents.put(i.name(), i));
        exampleCountByIntent.keySet().forEach(i -> intents.put(i.name(), i));
        out.writeInt(intents.size());
        for (Intent i : intents.values()) {
            ModelFile.writeString(out, i.name());
            out.writeBoolean(wordCountsByIntent.containsKey(i));
            ModelFile.writeCounts(out, wordCountsByIntent.get(i));
            out.writeBoolean(totalWordsByIntent.containsKey(i));
            out.writeInt(totalWordsByIntent.getOrDefault(i, 0));
            out.writeBoolean(exampleCountByIntent.containsKey(i));
            out.writeInt(exampleCountByIntent.getOrDefault(i, 0));
        }
        // entiteti: isto za ENTITET (true) i NIJE-ENTITET (false)
        for (boolean label : new boolean[]{false, true}) {
            out.writeBoolean(entityFeatureCounts.containsKey(label));
            ModelFile.writeCounts(out, entityFeatureCounts.get(label));
            out.writeBoolean(entityFeatureTotals.containsKey(label));
            out.writeInt(entityFeatureTotals.getOrDefault(label, 0));
            out.writeBoolean(entityExampleCounts.containsKey(label));
            out.writeInt(entityExampleCounts.getOrDefault(label, 0));
        }
        ModelFile.writeStrings(out, userAliases);
        ModelFile.writeSet(out, taughtEntities);
        ModelFile.writeCounts(out, pendingEntities);
    }

    static AIModel readState(DataInputStream in, int formatVersion) throws IOException {
        AIModel m = new AIModel();
        m.featureSet = in.readInt();
        m.trained = in.readBoolean();
        m.entityModelTrained = in.readBoolean();
        m.intentCorpusVersion = in.readInt();
        m.entityCorpusVersion = in.readInt();
        m.lessonsSignature = ModelFile.readString(in);
        int intents = ModelFile.readCount(in);
        for (int k = 0; k < intents; k++) {
            String name = ModelFile.readString(in);
            boolean hasCounts = in.readBoolean();
            Map<String, Integer> counts = new HashMap<>();
            ModelFile.readCounts(in, counts);
            boolean hasTotal = in.readBoolean();
            int total = in.readInt();
            boolean hasExamples = in.readBoolean();
            int examples = in.readInt();
            Intent intent;
            try {
                intent = Intent.valueOf(name);
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new ModelFile.ModelFormatException("Nepoznata namera u modelu: " + name);
            }
            if (hasCounts) {
                m.wordCountsByIntent.put(intent, counts);
            }
            if (hasTotal) {
                m.totalWordsByIntent.put(intent, total);
            }
            if (hasExamples) {
                m.exampleCountByIntent.put(intent, examples);
            }
        }
        for (boolean label : new boolean[]{false, true}) {
            boolean hasCounts = in.readBoolean();
            Map<String, Integer> counts = new HashMap<>();
            ModelFile.readCounts(in, counts);
            if (hasCounts) {
                m.entityFeatureCounts.put(label, counts);
            }
            boolean hasTotal = in.readBoolean();
            int total = in.readInt();
            if (hasTotal) {
                m.entityFeatureTotals.put(label, total);
            }
            boolean hasExamples = in.readBoolean();
            int examples = in.readInt();
            if (hasExamples) {
                m.entityExampleCounts.put(label, examples);
            }
        }
        ModelFile.readStrings(in, m.userAliases);
        ModelFile.readSet(in, m.taughtEntities);
        ModelFile.readCounts(in, m.pendingEntities);
        return m;
    }

    // Namera kakvu korisnik vidi: agregatna rec (prosek/zbir/najveca...) je nedvosmislen znak AGGREGATE_QUERY bez obzira
    // na klasifikator (isto pravilo kao u prozoru), inace odlucuje klasifikator
    public Intent predictIntent(String userRequest) {
        return hasAggregateWord(userRequest) ? Intent.AGGREGATE_QUERY : classify(userRequest);
    }

    @Override
    public Intent classify(String userRequest) {
        IntentScores scores = scoreIntents(userRequest);
        // Zorka 1.8: kad je Naive Bayes nesiguran, odlucuje znacenje - vecina najslicnijih recenica korpusa
        if (has(SEMANTIC_VECTORS) && scores.confidence() < Learner.CONFIDENCE_THRESHOLD) {
            SemanticIntent semantic = semanticIntent();
            Intent voted = semantic == null ? null : semantic.vote(userRequest);
            if (voted != null) {
                return voted;
            }
        }
        return scores.best();
    }

    // Indeks recenica korpusa po znacenju - pravi se pri prvoj upotrebi (~0,1 s), ne cuva se uz model
    private transient volatile SemanticIntent semanticIntent;

    private SemanticIntent semanticIntent() {
        SemanticIntent s = semanticIntent;
        if (s == null) {
            WordVectors vectors = WordVectors.bundled();
            if (vectors == null) {
                return null;
            }
            s = new SemanticIntent(vectors, IntentCorpus.examples());
            semanticIntent = s;
        }
        return s;
    }

    // Verovatnoca svake namere (normalizovani Naive Bayes skorovi), od najverovatnije; known = koliko reci/obelezja upita
    // je model uopste video - upit bez ijedne poznate reci nema na cemu da zasnuje odluku
    public record IntentScores(List<Intent> ranked, List<Double> probabilities, int known) {
        public Intent best() {
            return ranked.get(0);
        }

        public double confidence() {
            return probabilities.get(0);
        }

        // Razlika verovatnoca prve i druge namere - mala razlika znaci da model "okleva" izmedju dve
        public double margin() {
            return probabilities.size() < 2 ? 1.0 : probabilities.get(0) - probabilities.get(1);
        }
    }

    public IntentScores scoreIntents(String userRequest) {
        if (!trained) {
            throw new IllegalStateException("Model nije treniran - pozovi train() pre klasifikacije.");
        }

        int totalExamples = exampleCountByIntent.values().stream().mapToInt(Integer::intValue).sum();
        Set<String> vocabulary = intentVocabulary();
        int vocabSize = vocabulary.size();
        // Reci koje model nikad nije video (imena, nazivi ustanova...) se ne racunaju - inace bi klasu sa MANJE reci u
        // treningu (cija je verovatnoca nepoznate reci veca) favorizovale bez ikakvog razloga
        List<String> tokens = intentFeatures(userRequest).stream().filter(vocabulary::contains).toList();

        Intent[] intents = Intent.values();
        double[] scores = new double[intents.length];
        double max = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < intents.length; k++) {
            Intent intent = intents[k];
            double score = Math.log(exampleCountByIntent.getOrDefault(intent, 0) / (double) totalExamples + 1e-9);
            Map<String, Integer> counts = wordCountsByIntent.getOrDefault(intent, Map.of());
            int totalWords = totalWordsByIntent.getOrDefault(intent, 0);

            for (String token : tokens) {
                int count = counts.getOrDefault(token, 0);
                score += Math.log((count + 1.0) / (totalWords + vocabSize));
            }
            scores[k] = score;
            max = Math.max(max, score);
        }

        double sum = 0;
        double[] probs = new double[intents.length];
        for (int k = 0; k < intents.length; k++) {
            probs[k] = Math.exp(scores[k] - max);
            sum += probs[k];
        }
        Integer[] order = new Integer[intents.length];
        for (int k = 0; k < order.length; k++) {
            order[k] = k;
        }
        // stabilno sortiranje: kod istog skora pobedjuje namera koja je ranije u Intent.values() (isto kao do sada)
        Arrays.sort(order, (a, b) -> Double.compare(scores[b], scores[a]));
        List<Intent> ranked = new ArrayList<>();
        List<Double> probabilities = new ArrayList<>();
        for (int k : order) {
            ranked.add(intents[k]);
            probabilities.add(probs[k] / sum);
        }
        return new IntentScores(ranked, probabilities, tokens.size());
    }

    @Override
    public List<String> extractEntities(String request) {
        ensureEntityStateInitialized();
        ensureAliasesInitialized();
        if (!entityModelTrained) {
            return extractEntitiesHeuristic(request);
        }

        List<String> entities = new ArrayList<>();
        int totalExamples = entityExampleCounts.values().stream().mapToInt(Integer::intValue).sum();
        int vocabSize = (int) entityFeatureCounts.values().stream()
                .flatMap(counts -> counts.keySet().stream())
                .distinct()
                .count();

        List<String> tokens = tokenizer.tokenize(request);
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (token.length() <= 1) {
                continue;
            }

            // Rucno naucena rec (teachEntity) se UVEK racuna kao entitet, bez obzira na ML skor
            if (taughtEntities.contains(token.toLowerCase(Locale.ROOT))) {
                entities.add(token);
                continue;
            }

            String prevToken = i > 0 ? tokens.get(i - 1) : null;
            List<String> features = tokenFeatures(token, i == 0, prevToken, i + 1 < tokens.size() ? tokens.get(i + 1) : null);

            boolean bestLabel = false;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (boolean label : List.of(Boolean.TRUE, Boolean.FALSE)) {
                double score = Math.log(entityExampleCounts.getOrDefault(label, 0) / (double) totalExamples + 1e-9);
                Map<String, Integer> counts = entityFeatureCounts.getOrDefault(label, Map.of());
                int totalFeatures = entityFeatureTotals.getOrDefault(label, 0);

                for (String feature : features) {
                    int count = counts.getOrDefault(feature, 0);
                    score += Math.log((count + 1.0) / (totalFeatures + vocabSize));
                }

                if (score > bestScore) {
                    bestScore = score;
                    bestLabel = label;
                }
            }

            if (bestLabel) {
                entities.add(token);
            }
        }

        // Model uci da je PRVA rec recenice skoro nikad entitet (recenice pocinju glagolom: "Popuni...", "Dodaj..."),
        // pa "Marko Markovic je iz Beograda" izgubi "Marko". Ako recenica pocinje velikim slovom, sledeca rec je
        // prepoznata kao entitet (prezime) takodje velikim slovom, a prva rec u treningu nikad nije viđena kao
        // NE-entitet (za razliku od glagola), racuna se i prva rec.
        if (tokens.size() >= 2) {
            String first = tokens.get(0);
            String second = tokens.get(1);
            String firstLower = first.toLowerCase(Locale.ROOT);
            if (first.length() > 1 && Character.isUpperCase(first.charAt(0)) && !entities.contains(first)
                    && second.length() > 1 && Character.isUpperCase(second.charAt(0)) && entities.contains(second)
                    && entityFeatureCounts.getOrDefault(false, Map.of()).getOrDefault("word=" + firstLower, 0) == 0
                    && !isKnownCommandWord(firstLower)) {
                entities.add(0, first);
            }
        }

        return entities;
    }

    private static final Set<String> COMMAND_WORDS = Set.of("popuni", "ispuni", "dodaj", "nadji", "pronadji", "prikazi",
            "pokazi", "izlistaj", "izvuci", "unesi", "upisi", "napravi", "kreiraj", "izbroji", "izracunaj", "sabiraj",
            "molim", "hocu", "zelim", "trebam", "treba", "potrebno", "nalog", "obrazac", "sablon", "formular");

    // Glagol/rec komande na pocetku recenice ("Popuni...", "Dodaj...", "Molim...") ne moze biti ime osobe. Namerno
    // fiksna lista + zavrsetci zapovednog nacina (-aj, -uj), a NE vokabular klasifikatora namere: on se uci iz
    // svakog unetog upita, pa bi vremenom sadrzao i sva imena koja je korisnik ikad ukucao.
    private boolean isKnownCommandWord(String lowerWord) {
        String folded = grammarUtils.foldDiacritics(lowerWord);
        return COMMAND_WORDS.contains(folded) || folded.endsWith("aj") || folded.endsWith("uj");
    }

    // Rezervna heuristika (velika pocetna slova) dok extractEntities model nije treniran
    private List<String> extractEntitiesHeuristic(String request) {
        List<String> entities = new ArrayList<>();
        for (String token : tokenizer.tokenize(request)) {
            boolean taught = taughtEntities.contains(token.toLowerCase(Locale.ROOT));
            if (token.length() > 1 && (taught || Character.isUpperCase(token.charAt(0)))) {
                entities.add(token);
            }
        }
        return entities;
    }

    @Override
    public String search(DocumentData data, String query) {
        return tableQuery.findRelevantContent(data, query);
    }

    @Override
    public String extract(DocumentData data, String request) {
        return tableQuery.findRelevantContent(data, request);
    }

    // Vraca sve kolone/vrednosti PRVOG reda koji zadovoljava upit - korisno za popunjavanje formulara za
    // JEDNU osobu. Za popunjavanje za vise osoba odjednom (npr. "za sve iz Beograda") koristi extractAllFields.
    public Map<String, String> extractFields(DocumentData data, String request) {
        List<Map<String, String>> all = formFields.extractAllFields(data, request);
        return all.isEmpty() ? Map.of() : all.get(0);
    }

    // Rezultat pokusaja popunjavanja Excel podataka iz recenice: azurirana tabela (SVE kolone/redovi, sa
    // primenjenim izmenama), da li je dodat nov red (umesto popunjavanja postojeceg), koje su tacno
    // vrednosti upisane (header -> vrednost) i koje su NOVE kolone dodate (ako ih ima) - korisno za poruku
    // korisniku o tome sta je zapravo uradjeno
    public record FillOutcome(List<String> headers, List<List<String>> rows, boolean appendedNewRow,
                               Map<String, String> appliedChanges, List<String> addedColumns, int tableIndex) {}

    // Da li upit trazi agregat (najveca/najmanja/prosecna/zbir) - to je pitanje o podacima, a ne popunjavanje obrasca
    // Fraza od 2+ reci koja se pojavljuje unutar neke celije baze (istim redosledom) - to je vrednost iz baze, ne ukucana vrednost
    public boolean anyCellContainsPhrase(DocumentData data, String phrase) {
        List<String> words = valueMatcher.wordList(phrase);
        if (words.size() < 2) {
            return false;
        }
        for (TableData table : data.getTables()) {
            for (List<String> row : table.getRows()) {
                for (String cell : row) {
                    if (cell != null && cell.length() >= phrase.length() - 2 && valueMatcher.indexOfPhrase(valueMatcher.wordList(cell), words) >= 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // Da li upit trazi agregat (najveca/najmanja/prosecna/zbir) - to je pitanje o podacima, a ne popunjavanje obrasca
    public boolean hasAggregateWord(String query) {
        return tableQuery.parseAggregate(query) != null;
    }

    // Reci upita koje ne govore nista o sadrzaju dokumenta (upitne reci, glagoli komande, cesti veznici)
    private static final Set<String> NON_CONTENT_WORDS = Set.of("koliko", "kolika", "koliki", "kolike", "kako", "kada",
            "zasto", "molim", "hocu", "zelim", "trebam", "mozes", "mozete", "napisi", "napravi", "reci", "kazi", "daj",
            "prikazi", "pokazi", "nadji", "pronadji", "izvuci", "ovde", "sada", "neki", "neku", "nesto", "ovaj", "ova",
            "ovo", "taj", "tog", "toga", "meni", "tebi", "sebe", "jedan", "jednu", "sve", "svih", "svi");

    // Da li upit pominje BILO STA iz ucitanog dokumenta: vrednost neke celije, naziv (ili delimican naziv) kolone,
    // "Kolona = Vrednost", ili sadrzajnu rec (4+ slova) iz teksta dokumenta. Kad nista od toga nije slucaj, prazan
    // rezultat ne znaci "nema takvih podataka" nego da upit uopste nije o dokumentu (npr. "napisi mi pesmu").
    public boolean referencesData(DocumentData data, String query) {
        if (data == null || query == null || query.isBlank()) {
            return false;
        }
        for (TableData table : data.getTables()) {
            List<String> headers = table.getHeaders();
            List<List<String>> rows = table.getRows();
            if (!tableQuery.buildValueFilters(query, rows).isEmpty() || !tableQuery.explicitColumnFilters(query, headers, rows).isEmpty()) {
                return true;
            }
            for (String header : headers) {
                if (valueMatcher.queryMatchesValue(query, header)) {
                    return true;
                }
            }
            if (!HeaderResolver.resolve(query, headers, rows, c -> true, semanticVectors()).isEmpty()) {
                return true;
            }
        }
        if (data.getText() != null && !data.getText().isBlank()) {
            Set<String> textWords = valueMatcher.wordSet(data.getText());
            for (String w : valueMatcher.wordList(query)) {
                if (w.length() >= 4 && !NON_CONTENT_WORDS.contains(w) && !FormFieldMatcher.QUESTION_WORDS.contains(w) && textWords.contains(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final Set<String> FILL_COMMAND_WORDS = Set.of("popuni", "ispuni", "napravi", "kreiraj", "izradi",
            "generisi", "pripremi", "izdaj", "stampaj");

    // Rec komande za pravljenje/popunjavanje obrasca na pocetku recenice ("Popuni...", "Napravi uplatnicu...")
    public boolean startsWithFillCommand(String request) {
        List<String> words = valueMatcher.wordList(request == null ? "" : request);
        return !words.isEmpty() && FILL_COMMAND_WORDS.contains(words.get(0));
    }

    // Da li upit pominje dati termin - isto padezno/pismo-tolerantno poklapanje kao i ostatak modela.
    // Koristi se npr. da se proveri da li korisnikov zahtev uopste pominje naziv ucitanog sablona formulara,
    // pre nego sto se pokrene popunjavanje (da obicno "prikazi..." pitanje ne bi slucajno pravilo fajlove).
    public boolean mentionsTerm(String query, String term) {
        // "Nalog_Za_Uplatu" (ime fajla ukucano doslovno) treba da se poklopi kao "nalog za uplatu"
        return valueMatcher.queryMatchesValue(query == null ? null : query.replace('_', ' '), term);
    }

    // Isto sto i filterRows, ali vraca STRUKTURIRANE podatke (zaglavlja + redovi, samo relevantne/koriscene
    // kolone) umesto spojenog teksta - koristi se za izvoz u Excel (GUI nudi izbor cet/Excel posle EXTRACT_INFORMATION upita)
    public ExtractionTable extractForExport(DocumentData data, String query) {
        TableQuery.TableExtraction extraction = tableQuery.computeExtraction(data, query);
        return extraction == null ? null : new ExtractionTable(extraction.headers(), extraction.rows());
    }

    public record ExtractionTable(List<String> headers, List<List<String>> rows) {}

    // ---- Javni ulaz za delove izdvojene u druge klase (TableQuery, TableEditor, FormFieldMatcher) ------------------

    // Tumacenje poslednjeg upita (vidi TableQuery.lastInterpretation)
    public ParsedQuery lastInterpretation() {
        return tableQuery.lastInterpretation();
    }

    public void clearLastInterpretation() {
        tableQuery.clearLastInterpretation();
    }

    // Kako bi upit bio protumacen nad datim podacima (uslovi, opseg, agregat, kolone) - namera i odrediste ostaju prazni
    public ParsedQuery interpret(DocumentData data, String query) {
        return tableQuery.interpret(data, query);
    }

    public FillOutcome fillFromStatement(DocumentData data, String request) {
        return tableEditor.fillFromStatement(data, request);
    }

    public List<Map<String, String>> extractAllFields(DocumentData data, String request) {
        return formFields.extractAllFields(data, request);
    }

    public List<Map<String, String>> extractEveryRow(DocumentData data) {
        return formFields.extractEveryRow(data);
    }

    public String matchField(String fieldLabel, Map<String, String> knownValues) {
        return formFields.matchField(fieldLabel, knownValues);
    }

    // Puno ime osobe iz reda (vidi TableJoiner)
    String fullNameOf(Map<String, String> row) {
        return formFields.fullNameOf(row);
    }
}
