package agent;

//Treniran Naive Bayes model za klasifikaciju namere i entitete, koji takodje koristi ostale template interfejse
//made by: @seemovitch

import extraction.InfoExtractor;
import model.DocumentData;
import model.TableData;
import utils.NameNormalizer;
import utils.NumberParser;
import utils.grammarUtils;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AIModel implements IntentClassifier, EntityExtractor, QuerryProcessor, InfoExtractor, Serializable {

    private static final long serialVersionUID = 1L;

    private static final Pattern RANGE_BETWEEN = Pattern.compile("izmedju\\s+(\\d+(?:[.,]\\d+)?)\\s+i\\s+(\\d+(?:[.,]\\d+)?)", Pattern.CASE_INSENSITIVE);
    // "vise od"/"preko"/"iznad" pokrivaju fiksne fraze; "ve[ćc]\w* ... od" pokriva komparativ prideva
    // ("veca od", "vecom od", "veci od"...) koji se slaze po rodu/padezu sa imenicom uz koju stoji - red reci
    // moze biti i "platom vecom od" I "vecom platom od" (pridev pre ili posle imenice), a izmedju moze stajati
    // i vise od jedne reci (npr. slozena imenicka fraza "vecom mesecnom platom od") - zato do 3 opcione reci
    private static final Pattern RANGE_MORE_THAN = Pattern.compile("(?:vise od|preko|iznad|ve[ćc]\\w*\\s+(?:\\w+\\s+){0,3}od)\\s+(\\d+(?:[.,]\\d+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANGE_LESS_THAN = Pattern.compile("(?:manje od|ispod|manj\\w*\\s+(?:\\w+\\s+){0,3}od)\\s+(\\d+(?:[.,]\\d+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGATION = Pattern.compile("\\b(nije|nisu)\\b", Pattern.CASE_INSENSITIVE);
    // "najve[ćc]a/najveci/..." i "maksimalna/maksimum" za MAX; "najmanj[ai]/..." i "minimalna/minimum" za MIN;
    // "prose[cč]na/prosek/..." za AVERAGE - pokrivaju i cirilicno-normalizovanu latinicu i ASCII bez dijakritika
    private static final Pattern MAX_PATTERN = Pattern.compile("najve[ćc]\\w*|maksimaln\\w*|maksimum\\w*", Pattern.CASE_INSENSITIVE);
    private static final Pattern MIN_PATTERN = Pattern.compile("najmanj\\w*|minimaln\\w*|minimum\\w*", Pattern.CASE_INSENSITIVE);
    private static final Pattern AVERAGE_PATTERN = Pattern.compile("prose[cč]n\\w*|prosek\\w*", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUM_PATTERN = Pattern.compile("zbir\\w*|sabir\\w*|\\bsum[aeu]\\b", Pattern.CASE_INSENSITIVE);
    // Bilo koji broj pomenut u recenici (npr. "plata 250000", "sa platom od 300000") - koristi se pri
    // popunjavanju Excel podataka da se broj vezuje za eksplicitno pomenutu numericku kolonu
    private static final Pattern NUMBER_TOKEN = Pattern.compile("\\d+(?:[.,]\\d+)?");

    private final Tokenizer tokenizer = new Tokenizer();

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

    // "vece od X" / "manje od X" su STROGO (X se ne racuna), "izmedju X i Y" je zatvoren interval
    private record RangeCondition(Double min, Double max, boolean minExclusive, boolean maxExclusive) {
    }

    private enum Aggregate {
        MAX, MIN, AVERAGE, SUM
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

    public void save(String path) throws IOException {
        if (!trained) {
            throw new IllegalStateException("Model nije treniran - nema stanje za cuvanje.");
        }
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(path))) {
            out.writeObject(this);
        }
    }

    public static AIModel load(String path) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(path))) {
            return (AIModel) in.readObject();
        }
    }

    // Nezavisna kopija modela (ista serijalizacija kao save/load, samo u memoriji) - Learner na njoj prvo isproba novu
    // lekciju, pa je pravi model uci tek ako kopija nije postala losija na regresionom skupu
    public AIModel copy() {
        try {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(this);
            }
            try (ObjectInputStream in = new ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
                return (AIModel) in.readObject();
            }
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalStateException("Kopiranje modela nije uspelo", e);
        }
    }

    // Namera kakvu korisnik vidi: agregatna rec (prosek/zbir/najveca...) je nedvosmislen znak AGGREGATE_QUERY bez obzira
    // na klasifikator (isto pravilo kao u prozoru), inace odlucuje klasifikator
    public Intent predictIntent(String userRequest) {
        return hasAggregateWord(userRequest) ? Intent.AGGREGATE_QUERY : classify(userRequest);
    }

    @Override
    public Intent classify(String userRequest) {
        return scoreIntents(userRequest).best();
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
        return findRelevantContent(data, query);
    }

    @Override
    public String extract(DocumentData data, String request) {
        return findRelevantContent(data, request);
    }

    private String findRelevantContent(DocumentData data, String query) {
        String rowMatch = filterRows(data, query);
        if (rowMatch != null) {
            return rowMatch;
        }

        String headerMatch = extractByHeader(data, query);
        if (headerMatch != null) {
            return headerMatch;
        }

        List<String> queryTokens = tokenizer.tokenize(query.toLowerCase(Locale.ROOT));

        String best = null;
        long bestOverlap = 0;

        if (data.getText() != null) {
            for (String line : data.getText().split("\\r?\\n")) {
                long overlap = countOverlap(line, queryTokens);
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    best = line.trim();
                }
            }
        }

        for (TableData table : data.getTables()) {
            for (List<String> row : table.getRows()) {
                String rowText = String.join(" ", row);
                long overlap = countOverlap(rowText, queryTokens);
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    best = rowText.trim();
                }
            }
        }

        return best;
    }

    // Prepoznaje "izmedju X i Y" kao jedan uslov, ili "vise od X" i "manje od Y" kao DVA ODVOJENA uslova
    // koji se kombinuju u jedan opseg kad se oba pojave u istom upitu (npr. "vise od 100000 i manje od 300000")
    // Ove kljucne reci (opseg/negacija/agregat) su pisane latinicom bez dijakritika - upit se za prepoznavanje reci
    // svodi na isti oblik (cirilica -> latinica, pa bez dijakritika), da bi "više od", "vise od" i "више од", kao i
    // "između"/"izmedju"/"између", radili identicno
    private static String forKeywordMatch(String query) {
        return grammarUtils.normalizeForMatch(query);
    }

    private RangeCondition parseRange(String rawQuery) {
        String query = forKeywordMatch(rawQuery);
        Matcher between = RANGE_BETWEEN.matcher(query);
        if (between.find()) {
            return new RangeCondition(parseNumber(between.group(1)), parseNumber(between.group(2)), false, false);
        }

        Double min = null;
        Double max = null;
        Matcher moreThan = RANGE_MORE_THAN.matcher(query);
        if (moreThan.find()) {
            min = parseNumber(moreThan.group(1));
        }
        Matcher lessThan = RANGE_LESS_THAN.matcher(query);
        if (lessThan.find()) {
            max = parseNumber(lessThan.group(1));
        }

        return (min != null || max != null) ? new RangeCondition(min, max, true, true) : null;
    }

    // Upit bez izraza opsega ("vece od 10000", "izmedju 3 i 5"): brojevi iz opsega nisu vrednosti celija za filtriranje
    // (inace bi "veca od 10000" trazila i red sa TACNO 10000, pa bi se uslovi medjusobno iskljucili)
    // Izraz opsega se trazi u normalizovanom obliku ("više od", "између"); upit bez izraza opsega se vraca nepromenjen,
    // a sa njim normalizovan (ostatak pretrage ionako poredi normalizovane reci)
    private String withoutRangePhrases(String query) {
        String normalized = forKeywordMatch(query);
        String q = RANGE_BETWEEN.matcher(normalized).replaceAll(" ");
        q = RANGE_MORE_THAN.matcher(q).replaceAll(" ");
        q = RANGE_LESS_THAN.matcher(q).replaceAll(" ");
        return q.equals(normalized) ? query : q;
    }

    // "objekat visokogradnje visine preko 50 m" - "preko 50" je deo VREDNOSTI celije, a ne uslov opsega
    private static final Pattern RANGE_WORD_IN_VALUE = Pattern.compile("(?iu)\\b(?:vise|vece|manje|preko|ispod|iznad|izmedju)(?:\\s+od)?\\s+\\p{N}");

    private boolean rangeIsPartOfValue(DocumentData data, String query) {
        if (parseRange(query) == null) {
            return false;
        }
        for (TableData table : data.getTables()) {
            for (String value : buildValueFilters(query, table.getRows()).values()) {
                if (RANGE_WORD_IN_VALUE.matcher(grammarUtils.normalizeForMatch(value)).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    // Negacija se trazi u upitu prevedenom na latinicu, ali SA dijakriticima: bez njih bi lokativ "u Nišu" postao "u nisu"
    // i upit bi se tumacio kao "ko NISU iz Niša". Za isti slucaj otkucan bez dijakritika ("u Nisu"), "nisu"/"nije" odmah
    // iza predloga nije glagol nego mesto, pa se ne racuna kao negacija.
    private static final Set<String> NEGATION_BLOCKING_PREPOSITIONS = Set.of("u", "iz", "od", "do", "za", "kod", "ka", "prema", "po", "na");

    private boolean isNegated(String query) {
        String text = grammarUtils.cyrToLat(query == null ? "" : query);
        Matcher m = NEGATION.matcher(text);
        while (m.find()) {
            String before = text.substring(0, m.start()).trim();
            String prevWord = before.isEmpty() ? "" : before.substring(before.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT);
            if (!NEGATION_BLOCKING_PREPOSITIONS.contains(prevWord)) {
                return true;
            }
        }
        return false;
    }

    // Prepoznaje "najveca"/"maksimalna" (MAX), "najmanja"/"minimalna" (MIN) ili "prosecna"/"prosek" (AVERAGE).
    // Ako bi upit nekim slucajem pomenuo vise od jednog, prioritet je MAX pa MIN pa AVERAGE (retko se mesaju).
    private Aggregate parseAggregate(String rawQuery) {
        String query = forKeywordMatch(rawQuery);
        if (MAX_PATTERN.matcher(query).find()) {
            return Aggregate.MAX;
        }
        if (MIN_PATTERN.matcher(query).find()) {
            return Aggregate.MIN;
        }
        if (AVERAGE_PATTERN.matcher(query).find()) {
            return Aggregate.AVERAGE;
        }
        if (SUM_PATTERN.matcher(query).find()) {
            return Aggregate.SUM;
        }
        return null;
    }

    // Zbir brojne kolone preko datih redova (prazne/neparsive celije se preskacu); null ako nema nijednog broja
    private Double sumOf(List<List<String>> rows, int col) {
        double sum = 0;
        boolean any = false;
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value != null) {
                sum += value;
                any = true;
            }
        }
        return any ? sum : null;
    }

    // Prosek brojne kolone preko datih redova (prazne/neparsive celije se preskacu)
    private Double averageOf(List<List<String>> rows, int col) {
        double sum = 0;
        int count = 0;
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value != null) {
                sum += value;
                count++;
            }
        }
        return count == 0 ? null : sum / count;
    }

    // Vraca SVE redove koji dele najvecu (ili najmanju) vrednost u datoj brojnoj koloni - ne samo prvi,
    // jer vise osoba moze da deli isti ekstrem (npr. istu najvecu platu)
    private List<List<String>> extremeRows(List<List<String>> rows, int col, boolean max) {
        Double best = null;
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value == null) {
                continue;
            }
            if (best == null || (max && value > best) || (!max && value < best)) {
                best = value;
            }
        }
        if (best == null) {
            return List.of();
        }

        List<List<String>> extremes = new ArrayList<>();
        for (List<String> row : rows) {
            Double value = col < row.size() ? parseNumber(row.get(col)) : null;
            if (value != null && value.equals(best)) {
                extremes.add(row);
            }
        }
        return extremes;
    }

    // Formatira broj bez suvisnih decimala kad je ceo (npr. prosek 234000.0 -> "234000", 234000.5 ostaje)
    private String formatNumber(double value) {
        if (value == Math.floor(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.format(Locale.ROOT, "%.2f", value);
    }

    // Kolona je "boolean-like" ako sve njene popunjene vrednosti pripadaju skupu {Da, Ne}
    private boolean isBooleanColumn(List<List<String>> rows, int col) {
        boolean sawValue = false;
        for (List<String> row : rows) {
            if (col >= row.size() || row.get(col).isBlank()) {
                continue;
            }
            String v = row.get(col).trim();
            if (!v.equalsIgnoreCase("da") && !v.equalsIgnoreCase("ne")) {
                return false;
            }
            sawValue = true;
        }
        return sawValue;
    }

    // Vraca sve kolone/vrednosti PRVOG reda koji zadovoljava upit - korisno za popunjavanje formulara za
    // JEDNU osobu. Za popunjavanje za vise osoba odjednom (npr. "za sve iz Beograda") koristi extractAllFields.
    public Map<String, String> extractFields(DocumentData data, String request) {
        List<Map<String, String>> all = extractAllFields(data, request);
        return all.isEmpty() ? Map.of() : all.get(0);
    }

    // Vraca kolone/vrednosti SVAKOG reda koji zadovoljava upit (vrednosti, opseg, negacija - isti mehanizam
    // kao filterRows), kao listu mapa header->vrednost - jedna mapa po osobi/redu.
    public List<Map<String, String>> extractAllFields(DocumentData data, String request) {
        boolean rangeInValue = rangeIsPartOfValue(data, request);
        RangeCondition range = rangeInValue ? null : parseRange(request);
        boolean negated = isNegated(request);
        List<Map<String, String>> results = new ArrayList<>();

        for (TableData table : data.getTables()) {
            List<String> headers = table.getHeaders();
            List<List<String>> rows = table.getRows();

            String valueQuery = rangeInValue ? request : withoutRangePhrases(request);
            Map<Integer, String> filters = dropHeaderEchoFilters(dropSubsumedFilters(
                    resolveSameValueConflicts(buildValueFilters(valueQuery, rows), headers, rows, valueQuery)), headers);
            filters.putAll(explicitColumnFilters(valueQuery, headers, rows));
            List<Map<Integer, String>> groups = negated ? List.of(filters)
                    : orAcrossSameValueColumns(buildFilterGroups(valueQuery, headers, rows, filters), rows, negated);
            if (groups.size() > 1) {
                filters = unionOfGroups(groups);
            }
            Map<Integer, String> fixedFilters = buildBooleanFilter(request, headers, rows, filters, negated);
            List<ClauseCondition> clauses = negated ? buildClauseConditions(request, headers, rows) : null;
            if (clauses != null) {
                filters = new LinkedHashMap<>();
                fixedFilters = new LinkedHashMap<>();
                for (ClauseCondition cc : clauses) {
                    cc.filters().forEach(filters::putIfAbsent);
                    cc.fixed().forEach(fixedFilters::putIfAbsent);
                }
            }

            Set<Integer> usedCols = new HashSet<>(filters.keySet());
            usedCols.addAll(fixedFilters.keySet());

            int rangeCol = -1;
            if (range != null) {
                rangeCol = findExplicitOrNumericColumn(headers, rows, request, usedCols);
                if (rangeCol == -1) {
                    continue;
                }
            }

            // "za najvecu uplatu" / "najmanji iznos": obrazac za red(ove) sa ekstremnom vrednoscu brojne kolone
            Aggregate aggregate = parseAggregate(request);
            int aggregateCol = -1;
            if (aggregate == Aggregate.MAX || aggregate == Aggregate.MIN) {
                aggregateCol = findExplicitOrNumericColumn(headers, rows, request, usedCols);
                if (aggregateCol == -1) {
                    continue;
                }
            }

            // Bez ijednog prepoznatog uslova (nema pronadjenu vrednost, boolean header, niti opseg), upit
            // ne kaze nista o tome sta treba filtrirati - vraca SVAKI red bi bilo pogresno (npr. slucaj kad
            // se viserecna vrednost poput "Novi Sad" ne prepozna u deklinisanom obliku "Novog Sada")
            if (filters.isEmpty() && fixedFilters.isEmpty() && rangeCol == -1 && aggregateCol == -1) {
                continue;
            }

            List<List<String>> matched = new ArrayList<>();
            for (List<String> row : rows) {
                boolean valuesOk = clauses != null ? rowMatchesClauses(row, clauses)
                        : rowMatchesAnyGroup(row, groups, negated) && rowMatchesFilters(row, fixedFilters, false);
                if (valuesOk && rowMatchesRange(row, rangeCol, range)) {
                    matched.add(row);
                }
            }
            if (aggregateCol != -1) {
                matched = extremeRows(matched, aggregateCol, aggregate == Aggregate.MAX);
            }

            for (List<String> row : matched) {
                Map<String, String> fields = new LinkedHashMap<>();
                for (int c = 0; c < headers.size() && c < row.size(); c++) {
                    fields.put(headers.get(c), row.get(c));
                }
                results.add(fields);
            }
        }

        return results;
    }

    private static final Set<String> QUESTION_WORDS = Set.of("ko", "koji", "koja", "koje", "koga", "kome", "kim", "koju",
            "kojoj", "kojih", "kojim", "koliko", "kolika", "koliki", "kolike", "sta", "gde", "kada", "kako", "zasto",
            "ciji", "cija", "cije", "da", "li", "dal", "odakle", "kuda", "pokazi", "prikazi", "nadji", "izlistaj");

    // Pitanje ili trazenje podataka: ima upitnik ILI pocinje upitnom recju ("Ko...", "Koliko...", "Da li...")
    // ili glagolom traženja ("Prikaži...", "Nadji...")
    private boolean looksLikeQuestion(String request) {
        if (request == null) {
            return false;
        }
        if (request.contains("?")) {
            return true;
        }
        List<String> words = wordList(request);
        return !words.isEmpty() && QUESTION_WORDS.contains(words.get(0));
    }

    // Rezultat pokusaja popunjavanja Excel podataka iz recenice: azurirana tabela (SVE kolone/redovi, sa
    // primenjenim izmenama), da li je dodat nov red (umesto popunjavanja postojeceg), koje su tacno
    // vrednosti upisane (header -> vrednost) i koje su NOVE kolone dodate (ako ih ima) - korisno za poruku
    // korisniku o tome sta je zapravo uradjeno
    public record FillOutcome(List<String> headers, List<List<String>> rows, boolean appendedNewRow,
                               Map<String, String> appliedChanges, List<String> addedColumns, int tableIndex) {}

    // Iz recenice (npr. "Marko Markovic je iz Beograda", "Dodaj Petra Petrovica sa platom 220000") pokusava
    // da popuni PRAZNE celije postojeceg reda ako prepozna na koju se osobu odnosi (isto poklapanje vrednosti
    // kao filterRows, plus ime/prezime preko NB entity-ekstraktora, plus eksplicitno "Kolona = Vrednost"),
    // ili da doda NOV red na kraju tabele ako nijedan postojeci red ne odgovara. Ako "Kolona = Vrednost"
    // pominje kolonu koja jos ne postoji, ona se DODAJE na kraj tabele (prazna za sve ostale redove).
    // Nikad ne pregazuje vec upisanu vrednost. Vraca null ako recenica nije dovoljno informativna.
    public FillOutcome fillFromStatement(DocumentData data, String request) {
        // Pitanje ("Ko je iz Beograda a nije zaposlen?") nije izjava sa novim podacima - inace bi se u tabelu
        // upisao nov red (npr. Ime = "Beograda") i napravio fajl na Desktopu
        // Isto vazi za naredbu za popunjavanje obrasca ("Napravi uplatnicu za ... ID = 1"): to nije izjava sa novim
        // podacima, pa ni "=" u njoj ne sme da napravi kolonu ili red
        if (looksLikeQuestion(request) || startsWithFillCommand(request)) {
            return null;
        }
        List<String> entities = extractEntities(request);
        Map<String, String> explicitAssignments = extractExplicitAssignments(request);

        List<TableData> tables = data.getTables();
        for (int tableIndex = 0; tableIndex < tables.size(); tableIndex++) {
            TableData table = tables.get(tableIndex);
            List<String> headers = new ArrayList<>(table.getHeaders());
            List<List<String>> rows = new ArrayList<>();
            for (List<String> row : table.getRows()) {
                rows.add(new ArrayList<>(row));
            }

            Map<Integer, String> valueMatches = buildValueFilters(request, table.getRows());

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
                    if (isFullNameHeader(headers.get(c))) {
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
                    if (rowMatchesFilters(rows.get(r), identity, false)) {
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
                return new FillOutcome(headers, rows, false, applied, addedColumns, tableIndex);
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
            return new FillOutcome(headers, rows, true, applied, addedColumns, tableIndex);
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
                ? wordList(header).indexOf("prezime") == 0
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
        int col = findColumnBySuffix(text, headers);
        if (col != -1) {
            return headers.get(col);
        }
        return wordList(text).size() <= 3 ? text : null;
    }

    private int findColumnBySuffix(String text, List<String> headers) {
        List<String> words = wordList(text);
        for (int k = Math.min(3, words.size()); k >= 1; k--) {
            String suffix = String.join(" ", words.subList(words.size() - k, words.size()));
            for (int c = 0; c < headers.size(); c++) {
                if (String.join(" ", wordList(headers.get(c))).equals(suffix)) {
                    return c;
                }
            }
        }
        return -1;
    }

    private static final Pattern EXPLICIT_EQUALS = Pattern.compile("([\\p{L}\\p{N}_ ]+?)\\s*=\\s*([^,;=?]+)");

    // "Napravi uplatnicu za korisnika sa ID = 1": "Kolona = Vrednost" gde kolona POSTOJI i neki red ima tu vrednost
    // znaci pretragu tog reda (a ne upis) - vrednosti od jednog znaka inace nikad ne bi bile prepoznate kao filter
    private Map<Integer, String> explicitColumnFilters(String query, List<String> headers, List<List<String>> rows) {
        Map<Integer, String> result = new LinkedHashMap<>();
        Matcher m = EXPLICIT_EQUALS.matcher(query);
        while (m.find()) {
            int col = findColumnBySuffix(m.group(1), headers);
            String value = m.group(2).trim();
            if (col == -1 || value.isEmpty()) {
                continue;
            }
            Double wanted = parseNumber(value);
            for (List<String> row : rows) {
                if (col >= row.size() || row.get(col).isBlank()) {
                    continue;
                }
                String cell = row.get(col).trim();
                Double cellNumber = wanted == null ? null : parseNumber(cell);
                boolean same = cell.equalsIgnoreCase(value)
                        || grammarUtils.normalizeForMatch(cell).equalsIgnoreCase(grammarUtils.normalizeForMatch(value))
                        || (wanted != null && cellNumber != null && wanted.doubleValue() == cellNumber.doubleValue());
                if (same) {
                    result.put(col, row.get(col));
                    break;
                }
            }
        }

        // Bez "=": "ID 5", "id: 5", "poziv na broj 731262-13" - naziv kolone, pa vrednost koja TACNO postoji u toj
        // koloni (ako vrednosti nema u koloni, reci se ne tumace kao uslov)
        String normalizedQuery = grammarUtils.normalizeForMatch(query).toLowerCase(Locale.ROOT);
        for (int c = 0; c < headers.size(); c++) {
            List<String> headerWords = wordList(headers.get(c));
            if (headerWords.isEmpty() || result.containsKey(c)) {
                continue;
            }
            Pattern p = Pattern.compile("(?<![\\p{L}\\p{N}])" + String.join("\\s+", headerWords.stream().map(Pattern::quote).toList())
                    + "\\s*[:=]?\\s*([\\p{L}\\p{N}](?:[\\p{L}\\p{N}\\-/.]*[\\p{L}\\p{N}])?)");
            Matcher hm = p.matcher(normalizedQuery);
            while (hm.find()) {
                String cell = matchingCell(rows, c, hm.group(1));
                if (cell != null) {
                    result.put(c, cell);
                    break;
                }
            }
        }
        return result;
    }

    // Prva celija kolone koja je jednaka vrednosti (bez obzira na velika slova/dijakritike, ili numericki isto), ili null
    private String matchingCell(List<List<String>> rows, int col, String value) {
        Double wanted = parseNumber(value);
        for (List<String> row : rows) {
            if (col >= row.size() || row.get(col).isBlank()) {
                continue;
            }
            String cell = row.get(col).trim();
            Double cellNumber = wanted == null ? null : parseNumber(cell);
            if (grammarUtils.normalizeForMatch(cell).equalsIgnoreCase(grammarUtils.normalizeForMatch(value))
                    || (wanted != null && cellNumber != null && wanted.doubleValue() == cellNumber.doubleValue())) {
                return row.get(col);
            }
        }
        return null;
    }

    // Da li upit trazi agregat (najveca/najmanja/prosecna/zbir) - to je pitanje o podacima, a ne popunjavanje obrasca
    // Fraza od 2+ reci koja se pojavljuje unutar neke celije baze (istim redosledom) - to je vrednost iz baze, ne ukucana vrednost
    public boolean anyCellContainsPhrase(DocumentData data, String phrase) {
        List<String> words = wordList(phrase);
        if (words.size() < 2) {
            return false;
        }
        for (TableData table : data.getTables()) {
            for (List<String> row : table.getRows()) {
                for (String cell : row) {
                    if (cell != null && cell.length() >= phrase.length() - 2 && indexOfPhrase(wordList(cell), words) >= 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public boolean hasAggregateWord(String query) {
        return parseAggregate(query) != null;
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
            if (!buildValueFilters(query, rows).isEmpty() || !explicitColumnFilters(query, headers, rows).isEmpty()) {
                return true;
            }
            for (String header : headers) {
                if (queryMatchesValue(query, header)) {
                    return true;
                }
            }
            if (!HeaderResolver.resolve(query, headers, rows, c -> true).isEmpty()) {
                return true;
            }
        }
        if (data.getText() != null && !data.getText().isBlank()) {
            Set<String> textWords = wordSet(data.getText());
            for (String w : wordList(query)) {
                if (w.length() >= 4 && !NON_CONTENT_WORDS.contains(w) && !QUESTION_WORDS.contains(w) && textWords.contains(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    // Svaki red (prve neprazne tabele) kao mapa header -> vrednost - za "sve uplate" bez ikakvog dodatnog uslova
    public List<Map<String, String>> extractEveryRow(DocumentData data) {
        List<Map<String, String>> all = new ArrayList<>();
        for (TableData table : data.getTables()) {
            List<String> headers = table.getHeaders();
            for (List<String> row : table.getRows()) {
                Map<String, String> fields = new LinkedHashMap<>();
                for (int c = 0; c < headers.size() && c < row.size(); c++) {
                    fields.put(headers.get(c), row.get(c));
                }
                all.add(fields);
            }
            if (!all.isEmpty()) {
                break;
            }
        }
        return all;
    }

    private static final Set<String> FILL_COMMAND_WORDS = Set.of("popuni", "ispuni", "napravi", "kreiraj", "izradi",
            "generisi", "pripremi", "izdaj", "stampaj");

    // Rec komande za pravljenje/popunjavanje obrasca na pocetku recenice ("Popuni...", "Napravi uplatnicu...")
    public boolean startsWithFillCommand(String request) {
        List<String> words = wordList(request == null ? "" : request);
        return !words.isEmpty() && FILL_COMMAND_WORDS.contains(words.get(0));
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
            if (isNumericColumn(rows, c) && queryMatchesValue(request, headers.get(c))) {
                result.put(c, numbers.get(numIdx));
                numIdx++;
            }
        }
        return result;
    }

    // Da li upit pominje dati termin - isto padezno/pismo-tolerantno poklapanje kao i ostatak modela.
    // Koristi se npr. da se proveri da li korisnikov zahtev uopste pominje naziv ucitanog sablona formulara,
    // pre nego sto se pokrene popunjavanje (da obicno "prikazi..." pitanje ne bi slucajno pravilo fajlove).
    public boolean mentionsTerm(String query, String term) {
        // "Nalog_Za_Uplatu" (ime fajla ukucano doslovno) treba da se poklopi kao "nalog za uplatu"
        return queryMatchesValue(query == null ? null : query.replace('_', ' '), term);
    }

    // Grupe reci koje predstavljaju isti pojam iako nemaju zajednicki koren (npr. "iz"/"odakle" i "grad") -
    // koriste se samo kao rezerva kada direktno (gramaticko) poklapanje ne nadje nista, da bi labela formulara
    // koja opisno pominje pojam (npr. "koji je iz ___") ipak mogla da se poveze sa odgovarajucim headerom
    private static final List<List<String>> FIELD_SYNONYMS = List.of(
            List.of("grad", "mesto", "odakle", "iz"),
            List.of("ime", "prezime", "radnik")
    );

    private enum NameKind { FIRST, LAST, FULL }

    private static final Set<String> IME_WORDS = Set.of("ime", "imena", "imenu", "imenom");
    private static final Set<String> PREZIME_WORDS = Set.of("prezime", "prezimena", "prezimenu", "prezimenom");
    private static final Set<String> ROLE_WORDS = Set.of("radnik", "radnica", "zaposleni", "zaposlena", "ucenik", "ucenica",
            "student", "studentkinja", "polaznik", "polaznica", "kandidat", "kandidatkinja", "klijent", "korisnik", "osoba");
    private static final Set<String> FAMILY_WORDS = Set.of("oca", "majke", "roditelja", "supruga", "supruge", "deteta",
            "brata", "sestre", "staratelja");
    private static final Set<String> RELATION_WORDS = Set.of("oca", "majke", "roditelja", "supruga", "supruge", "deteta",
            "brata", "sestre", "staratelja", "kontakt", "adresa", "adrese", "broj", "datum", "mesto");

    // "Ime" -> FIRST, "Prezime" -> LAST, labela koja pominje i ime i prezime ("Ime i prezime", "Prezime i ime",
    // "Ime i prezime podnosioca") -> FULL; sve ostalo (npr. "Ime oca", "Grad") nije polje imena osobe (null)
    private NameKind nameKindOf(String label) {
        List<String> words = new ArrayList<>();
        for (String w : wordList(label)) {
            if (!LABEL_STOPWORDS.contains(w)) {
                words.add(w);
            }
        }
        boolean ime = words.stream().anyMatch(IME_WORDS::contains);
        boolean prezime = words.stream().anyMatch(PREZIME_WORDS::contains);
        if (ime && prezime) {
            return NameKind.FULL;
        }
        // Naslov polja koji imenuje OSOBU ("Radnik meseca", "Student", "Polaznik kursa") - ovde ide njeno ime i prezime,
        // osim kad labela govori o nekom njenom srodniku ("Ime oca")
        boolean role = words.stream().anyMatch(ROLE_WORDS::contains);
        if (role && !ime && !prezime && words.stream().noneMatch(RELATION_WORDS::contains)) {
            return NameKind.FULL;
        }
        boolean pure = !words.isEmpty() && words.stream().allMatch(w -> IME_WORDS.contains(w) || PREZIME_WORDS.contains(w));
        if (pure) {
            return ime ? NameKind.FIRST : NameKind.LAST;
        }
        return null;
    }

    // Kolona sa TACNO recju "ime"/"prezime" u headeru, ili kolona sa spojenim imenom ("Puno ime", "Ime i prezime")
    private boolean isFullNameHeader(String header) {
        List<String> w = wordList(header);
        return w.stream().anyMatch(IME_WORDS::contains)
                && (w.stream().anyMatch(PREZIME_WORDS::contains) || w.contains("puno") || w.contains("celo") || w.contains("kompletno"));
    }

    private boolean hasNameColumns(Map<String, String> knownValues) {
        for (String header : knownValues.keySet()) {
            List<String> w = wordList(header);
            if (isFullNameHeader(header) || w.equals(List.of("ime")) || w.equals(List.of("prezime"))) {
                return true;
            }
        }
        return false;
    }

    // Polje imena u sablonu: spaja razdvojene kolone Ime + Prezime ("Ime i prezime" -> "Luka Jovanovic", "Prezime i
    // ime" -> "Jovanovic Luka"), ili razdvaja jednu spojenu kolonu ("Puno ime") na ime i prezime za polja "Ime" i
    // "Prezime". Vraca null ako polje nije polje imena, baza nema kolone za ime, ili trazeni deo ne postoji.
    private String matchNameField(String fieldLabel, Map<String, String> knownValues) {
        NameKind kind = nameKindOf(fieldLabel);
        if (kind == null) {
            return null;
        }
        String first = null;
        String last = null;
        String full = null;
        String fullHeader = null;
        for (Map.Entry<String, String> e : knownValues.entrySet()) {
            List<String> w = wordList(e.getKey());
            if (w.equals(List.of("ime"))) {
                first = e.getValue();
            } else if (w.equals(List.of("prezime"))) {
                last = e.getValue();
            } else if (isFullNameHeader(e.getKey()) && full == null) {
                full = e.getValue();
                fullHeader = String.join(" ", w);
            }
        }
        if ((first == null || first.isBlank()) && (last == null || last.isBlank()) && full != null && !full.isBlank()) {
            String[] parts = splitFullName(full.trim(), fullHeader);
            first = parts[0];
            last = parts[1];
        }
        first = first == null || first.isBlank() ? null : first.trim();
        last = last == null || last.isBlank() ? null : last.trim();

        switch (kind) {
            case FIRST:
                return first;
            case LAST:
                return last;
            default:
                List<String> labelWords = wordList(fieldLabel);
                int imeAt = indexOfAny(labelWords, IME_WORDS);
                int prezimeAt = indexOfAny(labelWords, PREZIME_WORDS);
                boolean surnameFirst = prezimeAt >= 0 && prezimeAt < imeAt;
                List<String> parts = new ArrayList<>();
                if (surnameFirst) {
                    if (last != null) parts.add(last);
                    if (first != null) parts.add(first);
                } else {
                    if (first != null) parts.add(first);
                    if (last != null) parts.add(last);
                }
                return parts.isEmpty() ? null : String.join(" ", parts);
        }
    }

    // Kanonicno puno ime ("Ime Prezime") za jedan red opisan kao mapa header->vrednost - radi bez obzira da li
    // tabela ima odvojene kolone Ime/Prezime ili jednu spojenu kolonu ("Ime i prezime", "Puno ime"...); null ako
    // red/tabela nema nijednu prepoznatljivu kolonu imena. Koristi se za spajanje (JOIN) tabela po identitetu
    // osobe kada je ista osoba upisana u vise razlicitih tabela (vidi TableJoiner).
    String fullNameOf(Map<String, String> knownValues) {
        return matchNameField("Ime i prezime", knownValues);
    }

    private int indexOfAny(List<String> words, Set<String> targets) {
        for (int i = 0; i < words.size(); i++) {
            if (targets.contains(words.get(i))) {
                return i;
            }
        }
        return -1;
    }

    // "Luka Jovanovic" -> {Luka, Jovanovic}; "Jovanovic Luka" -> {Luka, Jovanovic}. Redosled se odredjuje po tome
    // koja je rec poznato ime (header cesto laze: "Prezime i ime" sa vrednostima "Luka Jovanovic"), a tek ako ni
    // jedna nije poznata - po redosledu u headeru.
    private String[] splitFullName(String full, String header) {
        String[] tokens = full.split("\\s+");
        if (tokens.length < 2) {
            return new String[]{full, null};
        }
        boolean nameFirst;
        if (NameNormalizer.isKnownFirstName(tokens[0])) {
            nameFirst = true;
        } else if (NameNormalizer.isKnownFirstName(tokens[tokens.length - 1])) {
            nameFirst = false;
        } else {
            nameFirst = header == null || !header.startsWith("prezime");
        }
        if (nameFirst) {
            int firstCount = tokens.length > 2 && NameNormalizer.isKnownFirstName(tokens[1]) ? 2 : 1;
            return new String[]{String.join(" ", Arrays.copyOfRange(tokens, 0, firstCount)),
                    String.join(" ", Arrays.copyOfRange(tokens, firstCount, tokens.length))};
        }
        return new String[]{String.join(" ", Arrays.copyOfRange(tokens, 1, tokens.length)), tokens[0]};
    }

    private static final Set<String> LABEL_STOPWORDS = Set.of("i", "ili", "je", "su", "sam", "u", "na", "za", "od", "do",
            "sa", "se", "li", "koji", "koja", "koje", "ko", "ovde", "ovo", "to", "da", "kod");

    // Sinonimi smeju da povezu labelu sa headerom samo ako labela ne govori NISTA drugo osim tog pojma
    // ("koji je iz" ~ grad). Labela sa dodatnim znacenjem ("mesto i datum prijema") nema odgovarajuci header samo
    // zato sto sadrzi rec "mesto" - polje se tada preskace.
    private boolean labelOnlyAbout(String fieldLabel, List<String> group) {
        for (String word : wordList(fieldLabel)) {
            if (LABEL_STOPWORDS.contains(word)) {
                continue;
            }
            if (group.stream().noneMatch(g -> matchesSingleValue(word, g))) {
                return false;
            }
        }
        return true;
    }

    // Trazi vrednost za dato polje formulara (npr. "ради у фирми") medju vec poznatim vrednostima
    // (header -> vrednost jedne osobe), koristeci isto padeznо/pismo-tolerantno poklapanje kao i ostatak modela.
    // Ako to ne nadje nista, pokusava preko FIELD_SYNONYMS (npr. "който је из" ~ "град").
    public String matchField(String fieldLabel, Map<String, String> knownValues) {
        if (fieldLabel == null || fieldLabel.isBlank() || knownValues == null) {
            return null;
        }
        // "Ime oca", "Prezime majke": polje o srodniku osobe, a ne o njoj samoj - moze da se popuni SAMO kolonom koja
        // isto govori o tom srodniku ("Ime oca"), nikako imenom same osobe
        List<String> labelWords = wordList(fieldLabel);
        boolean namesSomeone = labelWords.stream().anyMatch(w -> IME_WORDS.contains(w) || PREZIME_WORDS.contains(w));
        List<String> family = labelWords.stream().filter(FAMILY_WORDS::contains).toList();
        if (namesSomeone && !family.isEmpty()) {
            for (Map.Entry<String, String> entry : knownValues.entrySet()) {
                if (wordList(entry.getKey()).stream().anyMatch(family::contains) && queryMatchesValue(fieldLabel, entry.getKey())) {
                    return entry.getValue();
                }
            }
            return null;
        }

        String nameValue = matchNameField(fieldLabel, knownValues);
        if (nameValue != null) {
            return nameValue;
        }
        // Polje "Ime"/"Prezime"/"Ime i prezime" a baza ima kolone za ime/prezime, ali nema trazeni deo (npr. nema
        // prezimena): ne sme da padne na sinonime (ime~prezime) i dobije pogresnu vrednost - preskace se
        if (nameKindOf(fieldLabel) != null && hasNameColumns(knownValues)) {
            return null;
        }
        for (Map.Entry<String, String> entry : knownValues.entrySet()) {
            if (queryMatchesValue(fieldLabel, entry.getKey())) {
                return entry.getValue();
            }
        }

        String normalizedLabel = grammarUtils.normalizeForMatch(fieldLabel);
        for (List<String> group : FIELD_SYNONYMS) {
            boolean labelInGroup = group.stream().anyMatch(word -> matchesSingleValue(normalizedLabel, word));
            if (!labelInGroup || !labelOnlyAbout(fieldLabel, group)) {
                continue;
            }
            for (Map.Entry<String, String> entry : knownValues.entrySet()) {
                String normalizedHeader = grammarUtils.normalizeForMatch(entry.getKey());
                boolean headerInGroup = group.stream().anyMatch(word -> matchesSingleValue(normalizedHeader, word));
                if (headerInGroup) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    // "Ime"/"prezime" header (cirilica/latinica, oba pisma) - kolone koje treba UVEK prikazati u odgovoru
    // izvlacenja informacija, cak i kad su iskoriscene kao filter (vidi computeExtraction)
    private boolean isNameHeader(String header) {
        String normalized = grammarUtils.normalizeForMatch(header).trim();
        return normalized.equalsIgnoreCase("ime") || normalized.equalsIgnoreCase("prezime");
    }

    // Ako prompt sadrzi vrednost(i) celija (npr. "Beograd", ili "Beograd" i "Da" zajedno), brojni opseg
    // (npr. "vise od X"), agregat (najveca/najmanja/prosecna vrednost) i/ili negaciju ("nije"/"nisu"),
    // filtrira redove po SVIM pronadjenim uslovima odjednom (AND) i vraca trazene kolone. Kolona
    // eksplicitno pomenuta u prompt-u se UVEK prikazuje, cak i ako je istovremeno koriscena kao filter.
    private String filterRows(DocumentData data, String query) {
        TableExtraction extraction = computeExtraction(data, query);
        if (extraction == null) {
            return null;
        }

        if (extraction.aggregateLabel() != null) {
            return extraction.aggregateLabel() + " (" + extraction.headers().get(0) + "): " + extraction.rows().get(0).get(0);
        }

        List<String> matches = new ArrayList<>();
        for (List<String> row : extraction.rows()) {
            List<String> parts = new ArrayList<>();
            for (int c = 0; c < extraction.headers().size(); c++) {
                parts.add(extraction.headers().get(c) + ": " + row.get(c));
            }
            matches.add(String.join(", ", parts));
        }
        return matches.isEmpty() ? null : String.join("; ", matches);
    }

    // Isto sto i filterRows, ali vraca STRUKTURIRANE podatke (zaglavlja + redovi, samo relevantne/koriscene
    // kolone) umesto spojenog teksta - koristi se za izvoz u Excel (GUI nudi izbor cet/Excel posle EXTRACT_INFORMATION upita)
    public ExtractionTable extractForExport(DocumentData data, String query) {
        TableExtraction extraction = computeExtraction(data, query);
        return extraction == null ? null : new ExtractionTable(extraction.headers(), extraction.rows());
    }

    public record ExtractionTable(List<String> headers, List<List<String>> rows) {}

    // aggregateLabel je "Prosek"/"Zbir" kad je rezultat jedan izracunat broj (agregat preko svih redova), inace null
    private record TableExtraction(List<String> headers, List<List<String>> rows, String aggregateLabel) {}

    // Plan upita nad JEDNOM tabelom: sve sto je razumljeno iz prompta (filteri, opseg, agregat, kolone za prikaz), pre
    // citanja ijednog reda. computeExtraction = planTable (tumacenje) pa executePlan (izvrsavanje) - tumacenje se tako
    // moze prikazati korisniku i upisati u dnevnik ucenja kao ParsedQuery (vidi toParsedQuery)
    private record TablePlan(int tableIndex, Map<Integer, String> filters, List<Map<Integer, String>> groups,
                             Map<Integer, String> fixedFilters, List<ClauseCondition> clauses, boolean negated,
                             RangeCondition range, int rangeCol, Aggregate aggregate, int aggregateCol,
                             List<Integer> outputCols) {}

    // Tumacenje PRVOG upita koji je prosao kroz computeExtraction posle clearLastInterpretation(): plan tabele koja je dala
    // rezultat, inace prazno; null dok nijedan upit nije prosao tuda. Prvi upit je uvek cela recenica - kasniji pozivi
    // za pojedinacne entitete (AIInfoExtractor pada na njih kad cela recenica ne nadje nista) ga ne prepisuju, pa
    // odgovor nadjen tim zaobilaznim putem nije predstavljen kao da je recenica tako protumacena. Ne cuva se uz model.
    private transient volatile ParsedQuery lastInterpretation;

    public ParsedQuery lastInterpretation() {
        return lastInterpretation;
    }

    public void clearLastInterpretation() {
        lastInterpretation = null;
    }

    // Kako bi upit bio protumacen nad datim podacima (uslovi, opseg, agregat, kolone) - namera i odrediste ostaju prazni
    public ParsedQuery interpret(DocumentData data, String query) {
        lastInterpretation = null;
        computeExtraction(data, query);
        ParsedQuery parsed = lastInterpretation;
        return parsed == null ? ParsedQuery.EMPTY : parsed;
    }

    private TableExtraction computeExtraction(DocumentData data, String query) {
        boolean rangeInValue = rangeIsPartOfValue(data, query);
        RangeCondition range = rangeInValue ? null : parseRange(query);
        boolean negated = isNegated(query);
        Aggregate aggregate = parseAggregate(query);

        for (int t = 0; t < data.getTables().size(); t++) {
            TableData table = data.getTables().get(t);
            TablePlan plan = planTable(t, table, query, rangeInValue, range, negated, aggregate);
            if (plan == null) {
                continue;
            }
            TableExtraction result = executePlan(table, plan);
            if (result != null) {
                if (lastInterpretation == null) {
                    lastInterpretation = toParsedQuery(data, plan);
                }
                return result;
            }
        }
        if (lastInterpretation == null) {
            lastInterpretation = ParsedQuery.EMPTY;
        }
        return null;
    }

    // Tumacenje upita nad jednom tabelom; null ako tabela nema nista sto upit trazi (nema filtera, opsega ni agregata,
    // ili nema kolone za opseg/agregat)
    private TablePlan planTable(int tableIndex, TableData table, String query, boolean rangeInValue, RangeCondition range,
                                boolean negated, Aggregate aggregate) {
        List<String> headers = table.getHeaders();
        List<List<String>> rows = table.getRows();

        String valueQuery = rangeInValue ? query : withoutRangePhrases(query);
        Map<Integer, String> filters = dropHeaderEchoFilters(dropSubsumedFilters(
                resolveSameValueConflicts(buildValueFilters(valueQuery, rows), headers, rows, valueQuery)), headers);
        filters.putAll(explicitColumnFilters(valueQuery, headers, rows));
        List<Map<Integer, String>> groups = negated ? List.of(filters)
                : orAcrossSameValueColumns(buildFilterGroups(valueQuery, headers, rows, filters), rows, negated);
        if (groups.size() > 1) {
            filters = unionOfGroups(groups);
        }
        Map<Integer, String> fixedFilters = buildBooleanFilter(query, headers, rows, filters, negated);
        List<ClauseCondition> clauses = negated ? buildClauseConditions(query, headers, rows) : null;
        if (clauses != null) {
            filters = new LinkedHashMap<>();
            fixedFilters = new LinkedHashMap<>();
            for (ClauseCondition cc : clauses) {
                cc.filters().forEach(filters::putIfAbsent);
                cc.fixed().forEach(fixedFilters::putIfAbsent);
            }
        }

        Set<Integer> usedCols = new HashSet<>(filters.keySet());
        usedCols.addAll(fixedFilters.keySet());

        int rangeCol = -1;
        if (range != null) {
            rangeCol = findExplicitOrNumericColumn(headers, rows, query, usedCols);
            if (rangeCol == -1) {
                return null;
            }
            // Namerno se NE dodaje u usedCols: za razliku od fiksnog filtera (gde je vrednost ista za
            // svaki red, pa je suvisno ponavljati), brojna vrednost opsega se RAZLIKUJE po redu i zato
            // je korisno prikazati je - inace korisnik ne moze da proveri da li je rezultat stvarno u opsegu
        }

        int aggregateCol = -1;
        if (aggregate != null) {
            aggregateCol = findExplicitOrNumericColumn(headers, rows, query, usedCols);
            if (aggregateCol == -1) {
                return null;
            }
        }

        if (filters.isEmpty() && fixedFilters.isEmpty() && rangeCol == -1 && aggregate == null) {
            return null;
        }

        // Eksplicitno pomenuta kolona se uvek prikazuje - OSIM ako je pomenuta samo da bi pokrenula
        // implicitan boolean filter (fixedFilters), jer tu njena sopstvena vrednost nije ono sto se trazi
        // Rec headera koja stoji SAMO unutar trazene vrednosti ne racuna se kao pominjanje kolone ("stari grad"
        // ne trazi kolonu "grad")
        String headerQuery = withoutFilterValues(query, filters);
        List<Integer> outputCols = new ArrayList<>();
        for (int c = 0; c < headers.size(); c++) {
            if (!fixedFilters.containsKey(c) && queryMatchesValue(headerQuery, headers.get(c))) {
                outputCols.add(c);
            }
        }
        // Nepotpun naziv kolone ("budzet", "telefon direktora") - pokusaj sa delimicnim poklapanjem i sinonimima
        if (outputCols.isEmpty() && aggregate == null) {
            final Map<Integer, String> filterCols = filters;
            final Map<Integer, String> fixedCols = fixedFilters;
            outputCols.addAll(HeaderResolver.resolve(headerQuery, headers, rows,
                    c -> !filterCols.containsKey(c) && !fixedCols.containsKey(c)));
        }

        // Ako su SVE eksplicitno pomenute kolone ujedno i kolone po kojima se filtrira (npr. upit samo
        // trazi "iz mesne zajednice Dorćol", bez pominjanja bilo cega drugog) ILI kolona po kojoj se
        // trazi ekstrem (npr. "ko ima najvecu platu" pominje samo "platu"), prikaz bi bio beskoristan -
        // ista vrednost ponovljena za svaki red, bez imena i ostalih podataka. U tom slucaju se dodaju
        // i sve ostale kolone, isto kao kad nijedna nije eksplicitno pomenuta.
        Set<Integer> nonInformativeCols = new HashSet<>(filters.keySet());
        if (aggregate == Aggregate.MAX || aggregate == Aggregate.MIN) {
            nonInformativeCols.add(aggregateCol);
        }
        if (range != null) {
            nonInformativeCols.add(rangeCol);
        }
        boolean onlyFilterColumnsMentioned = !outputCols.isEmpty() && nonInformativeCols.containsAll(outputCols);
        if (outputCols.isEmpty() || onlyFilterColumnsMentioned) {
            // Ime/prezime se UVEK prikazuju kad se pada u "prikazi sve" - i kad su iskoriscene kao filter
            // (npr. "sve informacije o Marku Markovicu" trazi TACNO tu osobu preko imena, pa izostavljanje
            // imena iz odgovora ne bi imalo smisla, za razliku od npr. grada koji ostaje isti za sve redove)
            for (int c = 0; c < headers.size(); c++) {
                if ((!usedCols.contains(c) || isNameHeader(headers.get(c))) && !outputCols.contains(c)) {
                    outputCols.add(c);
                }
            }
            Collections.sort(outputCols);
        }

        return new TablePlan(tableIndex, filters, groups, fixedFilters, clauses, negated, range, rangeCol,
                aggregate, aggregateCol, outputCols);
    }

    // Izvrsava plan nad redovima tabele; null ako nijedan red ne zadovoljava uslove
    private TableExtraction executePlan(TableData table, TablePlan plan) {
        List<String> headers = table.getHeaders();
        List<List<String>> rows = table.getRows();
        Aggregate aggregate = plan.aggregate();
        int aggregateCol = plan.aggregateCol();

        // Kandidat-redovi koji zadovoljavaju vrednosne filtere, boolean filtere i opseg (jos bez agregata)
        List<List<String>> candidateRows = new ArrayList<>();
        for (List<String> row : rows) {
            boolean valuesOk = plan.clauses() != null ? rowMatchesClauses(row, plan.clauses())
                    : rowMatchesAnyGroup(row, plan.groups(), plan.negated()) && rowMatchesFilters(row, plan.fixedFilters(), false);
            if (valuesOk && rowMatchesRange(row, plan.rangeCol(), plan.range())) {
                candidateRows.add(row);
            }
        }
        if (candidateRows.isEmpty()) {
            return null;
        }

        // Prosek nije vezan za jedan red - racuna se preko svih kandidata i vraca kao jedan broj
        if (aggregate == Aggregate.AVERAGE) {
            Double avg = averageOf(candidateRows, aggregateCol);
            return avg == null ? null
                    : new TableExtraction(List.of(headers.get(aggregateCol)), List.of(List.of(formatNumber(avg))), "Prosek");
        }

        if (aggregate == Aggregate.SUM) {
            Double total = sumOf(candidateRows, aggregateCol);
            return total == null ? null
                    : new TableExtraction(List.of(headers.get(aggregateCol)), List.of(List.of(formatNumber(total))), "Zbir");
        }

        // Najveca/najmanja vrednost - suzava kandidate na red(ove) sa tom ekstremnom vrednoscu
        if (aggregate == Aggregate.MAX || aggregate == Aggregate.MIN) {
            candidateRows = extremeRows(candidateRows, aggregateCol, aggregate == Aggregate.MAX);
            if (candidateRows.isEmpty()) {
                return null;
            }
        }

        List<String> outHeaders = new ArrayList<>();
        for (int c : plan.outputCols()) {
            outHeaders.add(headers.get(c));
        }

        List<List<String>> outRows = new ArrayList<>();
        for (List<String> row : candidateRows) {
            List<String> values = new ArrayList<>();
            for (int c : plan.outputCols()) {
                values.add(c < row.size() ? row.get(c) : "");
            }
            outRows.add(values);
        }

        return outRows.isEmpty() ? null : new TableExtraction(outHeaders, outRows, null);
    }

    // Plan -> tumacenje sa nazivima kolona umesto indeksa (za prikaz i dnevnik ucenja)
    private ParsedQuery toParsedQuery(DocumentData data, TablePlan plan) {
        List<String> headers = data.getTables().get(plan.tableIndex()).getHeaders();
        List<ParsedQuery.Condition> conditions = new ArrayList<>();
        if (plan.clauses() != null) {
            for (ClauseCondition cc : plan.clauses()) {
                cc.filters().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, cc.negated())));
                cc.fixed().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, false)));
            }
        } else {
            plan.filters().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, plan.negated())));
            plan.fixedFilters().forEach((c, v) -> conditions.add(new ParsedQuery.Condition(header(headers, c), v, false)));
        }
        RangeCondition r = plan.range();
        ParsedQuery.Range range = r == null || plan.rangeCol() < 0 ? null
                : new ParsedQuery.Range(header(headers, plan.rangeCol()), r.min(), r.max(), !r.minExclusive() && !r.maxExclusive());
        ParsedQuery.Aggregate aggregate = plan.aggregate() == null ? null : ParsedQuery.Aggregate.valueOf(plan.aggregate().name());
        String aggregateColumn = plan.aggregateCol() < 0 ? null : header(headers, plan.aggregateCol());
        List<String> columns = plan.outputCols().stream().map(c -> header(headers, c)).toList();
        return new ParsedQuery(null, aggregate, aggregateColumn, conditions, range, columns, null);
    }

    private static String header(List<String> headers, int col) {
        return col >= 0 && col < headers.size() ? headers.get(col) : "kolona " + (col + 1);
    }

    // Po jedna vrednost po koloni - visestruke pronadjene vrednosti se kombinuju sa AND.
    // Kada je upit negiran ("nije"/"nisu"), ove vrednosti se tumace kao NIJE JEDNAKO umesto JEDNAKO.
    // Ako u istoj koloni odgovara vise celija, bira se NAJJACE poklapanje (sve reci celije se pojavljuju kao
    // cele reci u upitu) pre prvog koje je poklopljeno samo preko tolerancije (padez/prefiks) - inace bi npr.
    // ime "Stefan" (prefiks od "Stefanovic") ili "Nikola" (od "Nikolic") pobedilo pravo ime iz upita.
    private Map<Integer, String> buildValueFilters(String query, List<List<String>> rows) {
        Map<Integer, String> filters = new LinkedHashMap<>();
        Map<Integer, Integer> strengths = new HashMap<>();
        List<String> queryList = withoutConjunctionDa(wordList(query));
        Set<String> queryWords = new HashSet<>(queryList);
        for (List<String> row : rows) {
            for (int c = 0; c < row.size(); c++) {
                String cell = row.get(c);
                if (cell == null || cell.trim().length() <= 1) {
                    continue;
                }
                int best = strengths.getOrDefault(c, 0);
                // Jako poklapanje (sve reci celije prisutne u upitu) uvek pobedjuje slabo (samo tolerancija za
                // padeze/prefiks); medju jakim se bira celija sa VISE reci ("Vozd Karadjordje" pre "Karadjordje"),
                // a pri istom broju reci ostaje prva pronadjena
                int strength = strongScore(queryWords, queryList, cell);
                if (strength == 0) {
                    if (best > 0 || !queryMatchesValue(query, cell) || !weakAdjacent(queryList, cell)) {
                        continue;
                    }
                    strength = 1;
                }
                if (strength > best) {
                    strengths.put(c, strength);
                    filters.put(c, cell);
                }
            }
        }
        return filters;
    }

    private static final Set<String> MODAL_BEFORE_DA = Set.of("li", "hocu", "zelim", "zelis", "zelimo", "bih", "mozes", "mozete", "molim", "trebam", "treba", "trebaju", "moram", "mora");

    // "mozes li DA napravis", "hocu DA": veznik "da", a ne vrednost Da (kolona Da/Ne)
    private List<String> withoutConjunctionDa(List<String> words) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            if (words.get(i).equals("da") && ((i > 0 && MODAL_BEFORE_DA.contains(words.get(i - 1))) || (i + 1 < words.size() && words.get(i + 1).equals("li")))) {
                continue;
            }
            out.add(words.get(i));
        }
        return out;
    }

    // Reci teksta (bez dijakritika, malim slovima, bez interpunkcije/donjih crta) - za proveru "cele reci"
    private Set<String> wordSet(String text) {
        Set<String> words = new HashSet<>();
        for (String w : grammarUtils.normalizeForMatch(text).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) {
                words.add(w);
            }
        }
        return words;
    }

    // "Jako" poklapanje: svaka rec celije se u upitu pojavljuje ili doslovno ili u nekom svom PRAVOM padeznom obliku
    // (npr. "Luka" -> "Luku", "Petar" -> "Petra", "Nikolic" -> "Nikolica") - a ne samo kao prefiks neke druge reci
    // 0 = celija se ne poklapa "jako"; inace 100 + veca vrednost sto celija ima vise reci (pa vise slova)
    private int strongScore(Set<String> queryWords, List<String> queryList, String cell) {
        if (!allWordsPresent(queryWords, cell) || !wordsAdjacent(queryList, cell)) {
            return 0;
        }
        // datum/broj sa vise delova ("05.07.2025." nije "07.05.2025."): delovi moraju doci istim redosledom
        if (cell.matches("[\\p{N}\\s.,/:\\-]+") && wordList(cell).size() > 1 && indexOfPhrase(queryList, wordList(cell)) < 0) {
            return 0;
        }
        // iste reci istim redosledom kao u upitu ("Vredne ruke" nije "Ruke vredne") - blagi prioritet
        int orderBonus = wordList(cell).size() > 1 && indexOfPhrase(queryList, wordList(cell)) >= 0 ? 1 : 0;
        return 100 + 50 * wordSet(cell).size() + Math.min(cell.length(), 49) + orderBonus;
    }

    // Reci viserecne celije ("Novi Sad") moraju stajati JEDNA UZ DRUGU u upitu (u bilo kom redosledu - "Jovanovic Luka"),
    // inace "napravi novi nalog ... sad" pogresno trazi grad Novi Sad
    private boolean wordsAdjacent(List<String> queryList, String cell) {
        List<String> cellWords = new ArrayList<>(new java.util.LinkedHashSet<>(wordList(cell)));
        if (cellWords.size() < 2) {
            return true;
        }
        List<List<Integer>> positions = new ArrayList<>();
        for (String w : cellWords) {
            Set<String> forms = caseForms(w);
            List<Integer> at = new ArrayList<>();
            for (int i = 0; i < queryList.size() && at.size() < 6; i++) {
                String q = queryList.get(i);
                if (q.equals(w) || forms.contains(q)) {
                    at.add(i);
                }
            }
            if (at.isEmpty()) {
                return false;
            }
            positions.add(at);
        }
        return minSpan(positions, 0, Integer.MAX_VALUE, Integer.MIN_VALUE) <= cellWords.size();
    }

    // Isto za "slabo" poklapanje (tolerancija prefiksa: "Beogradskom" ~ "Beograd"): reci viserecne celije opet moraju
    // stajati jedna uz drugu
    private boolean weakAdjacent(List<String> queryList, String cell) {
        List<String> cellWords = new ArrayList<>(new java.util.LinkedHashSet<>(wordList(cell)));
        if (cellWords.size() < 2) {
            return true;
        }
        List<List<Integer>> positions = new ArrayList<>();
        for (String w : cellWords) {
            String stem = w.length() > 4 ? w.substring(0, w.length() - 2) : w;
            Set<String> forms = caseForms(w);
            List<Integer> at = new ArrayList<>();
            for (int i = 0; i < queryList.size() && at.size() < 6; i++) {
                String q = queryList.get(i);
                if (q.equals(w) || forms.contains(q) || q.startsWith(stem)) {
                    at.add(i);
                }
            }
            if (at.isEmpty()) {
                return false;
            }
            positions.add(at);
        }
        return minSpan(positions, 0, Integer.MAX_VALUE, Integer.MIN_VALUE) <= cellWords.size();
    }

    // Najmanji raspon [najmanji indeks, najveci indeks] koji sadrzi po jednu poziciju svake reci (pretraga sa vracanjem)
    // Dve razlicite reci celije ne mogu da se poklope sa ISTOM reci upita ("Mihajlo Mihajlovic" nije "Mihajlovic")
    private int minSpan(List<List<Integer>> positions, int idx, int lo, int hi) {
        return minSpan(positions, idx, lo, hi, new HashSet<>());
    }

    private int minSpan(List<List<Integer>> positions, int idx, int lo, int hi, Set<Integer> used) {
        if (idx == positions.size()) {
            return hi - lo + 1;
        }
        int best = Integer.MAX_VALUE;
        for (int p : positions.get(idx)) {
            if (!used.add(p)) {
                continue;
            }
            best = Math.min(best, minSpan(positions, idx + 1, Math.min(lo, p), Math.max(hi, p), used));
            used.remove(p);
        }
        return best;
    }

    // Filter cije su reci sadrzane u JEDNOM DUZEM filteru se izbacuje: "Univerzitet u Beogradu" (naziv primaoca) vec
    // znaci i "Beogradu", pa grad Beograd ne sme da postane dodatan uslov ("sve uplate za Univerzitet u Beogradu")
    private Map<Integer, String> dropSubsumedFilters(Map<Integer, String> filters) {
        Map<Integer, String> result = new LinkedHashMap<>(filters);
        for (Map.Entry<Integer, String> longer : filters.entrySet()) {
            List<String> longWords = wordList(longer.getValue());
            for (Map.Entry<Integer, String> shorter : filters.entrySet()) {
                if (longer.getKey().equals(shorter.getKey())) {
                    continue;
                }
                List<String> shortWords = wordList(shorter.getValue());
                if (longWords.size() > shortWords.size() && wordsContainedIn(shortWords, longWords)) {
                    result.remove(shorter.getKey());
                }
            }
        }
        return result;
    }

    // "Skolska uprava Cacak" kao filter je samo ime kolone + mesto koje je vec navedeno u drugom filteru ("OS Stefan Nemanja Cacak") -
    // upit tada trazi KOLONU, ne red sa tom vrednoscu
    private Map<Integer, String> dropHeaderEchoFilters(Map<Integer, String> filters, List<String> headers) {
        Map<Integer, String> result = new LinkedHashMap<>(filters);
        for (Map.Entry<Integer, String> f : filters.entrySet()) {
            if (f.getKey() >= headers.size()) {
                continue;
            }
            Set<String> headerWords = wordSet(headers.get(f.getKey()).replace('_', ' '));
            List<String> rest = new ArrayList<>();
            int echoed = 0;
            for (String w : wordList(f.getValue())) {
                if (headerWords.contains(w)) {
                    echoed++;
                } else {
                    rest.add(w);
                }
            }
            if (echoed == 0 || rest.isEmpty()) {
                continue;
            }
            for (Map.Entry<Integer, String> other : filters.entrySet()) {
                if (!other.getKey().equals(f.getKey()) && wordsContainedIn(rest, wordList(other.getValue()))) {
                    result.remove(f.getKey());
                    break;
                }
            }
        }
        return result;
    }

    private boolean wordsContainedIn(List<String> small, List<String> big) {
        for (String w : small) {
            Set<String> forms = caseForms(w);
            boolean found = false;
            for (String b : big) {
                if (b.equals(w) || forms.contains(b)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return !small.isEmpty();
    }

    private boolean allWordsPresent(Set<String> queryWords, String cell) {
        Set<String> cellWords = wordSet(cell);
        if (cellWords.isEmpty()) {
            return false;
        }
        for (String w : cellWords) {
            boolean present = queryWords.contains(w);
            for (String form : caseForms(w)) {
                if (present) {
                    break;
                }
                present = queryWords.contains(form);
            }
            if (!present) {
                return false;
            }
        }
        return true;
    }

    // Verovatni padezni oblici jedne (vec normalizovane, bez dijakritika) reci - imena, prezimena i mesta.
    // Samo za procenu JACINE poklapanja u buildValueFilters, ne za samo poklapanje.
    private Set<String> caseForms(String w) {
        Set<String> forms = new HashSet<>();
        if (w.length() < 3) {
            return forms;
        }
        String stem = w.substring(0, w.length() - 1);
        char last = w.charAt(w.length() - 1);
        if (last == 'a') {
            for (String e : new String[]{"u", "i", "e", "om", "o"}) {
                forms.add(stem + e);
            }
        } else if (last == 'o') {
            for (String e : new String[]{"u", "a", "om"}) {
                forms.add(stem + e);
            }
        } else if (last == 'i') {
            for (String e : new String[]{"og", "om", "oga", "omu"}) {
                forms.add(stem + e);
            }
        } else if ("eu".indexOf(last) < 0) {
            for (String e : new String[]{"a", "u", "om", "e", "em", "ov"}) {
                forms.add(w + e);
            }
            // nepostojano "a" (Petar -> Petra, Obrenovac -> Obrenovca)
            if (w.length() > 3 && (w.endsWith("ar") || w.endsWith("ac"))) {
                String dropped = w.substring(0, w.length() - 2) + last;
                for (String e : new String[]{"a", "u", "om", "e", "em"}) {
                    forms.add(dropped + e);
                    // Sabac -> Sapca/Sapcu (ozvucenje se gubi ispred "c")
                    int before = dropped.length() - 2;
                    int voiced = w.endsWith("ac") && before >= 0 ? "bdgz".indexOf(dropped.charAt(before)) : -1;
                    if (voiced >= 0) {
                        forms.add(dropped.substring(0, before) + "ptks".charAt(voiced) + dropped.substring(before + 1) + e);
                    }
                }
            }
        }
        return forms;
    }

    // Ista vrednost moze da se poklopi u VISE kolona (skola koja se zove "Stari grad" u opstini "Stari grad"): tada
    // se kolona bira po reci koja u upitu stoji tik ispred te vrednosti ("u opstini Stari grad" -> opstina, "skole
    // Stari grad" -> naziv skole). Ako nijedna od nekoliko prethodnih reci ne odgovara headeru tacno jedne od tih
    // kolona, ostaje stari nacin (svi filteri odjednom, tj. presek).
    private static final Set<String> PLACE_PREPOSITIONS = Set.of("u", "iz", "na", "kod", "oko", "pored", "blizu");

    private Map<Integer, String> resolveSameValueConflicts(Map<Integer, String> filters, List<String> headers,
                                                             List<List<String>> rows, String query) {
        if (filters.size() < 2) {
            return filters;
        }
        Map<String, List<Integer>> byValue = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> e : filters.entrySet()) {
            byValue.computeIfAbsent(String.join(" ", wordList(e.getValue())), k -> new ArrayList<>()).add(e.getKey());
        }
        List<String> queryWords = wordList(query);
        Map<Integer, String> result = new LinkedHashMap<>(filters);
        for (List<Integer> cols : byValue.values()) {
            if (cols.size() < 2) {
                continue;
            }
            List<String> valueWords = wordList(filters.get(cols.get(0)));
            int start = indexOfPhrase(queryWords, valueWords);
            for (int i = start - 1; start > 0 && i >= 0 && i >= start - 3; i--) {
                // "u Starom gradu" / "iz Novog Sada" - rec pre vrednosti je predlog mesta, ne header: tada se
                // uzima kolona po kojoj se ISTA vrednost ponavlja bar 3 puta cesce (grupa, npr. opstina) od
                // druge (npr. naziv skole); ako nema jasne razlike, ostaje presek svih filtera
                if (PLACE_PREPOSITIONS.contains(queryWords.get(i))) {
                    Map<Integer, Integer> counts = new HashMap<>();
                    for (int c : cols) {
                        int n = 0;
                        for (List<String> row : rows) {
                            if (c < row.size() && filters.get(c).equalsIgnoreCase(row.get(c))) {
                                n++;
                            }
                        }
                        counts.put(c, n);
                    }
                    List<Integer> ranked = new ArrayList<>(cols);
                    ranked.sort((x, y) -> counts.get(y) - counts.get(x));
                    if (counts.get(ranked.get(0)) >= 3 * counts.get(ranked.get(1))) {
                        for (int c : cols) {
                            if (c != ranked.get(0)) {
                                result.remove(c);
                            }
                        }
                    }
                    break;
                }
                List<Integer> hits = new ArrayList<>();
                for (int c : cols) {
                    if (c < headers.size() && wordMatchesHeader(queryWords.get(i), headers.get(c))) {
                        hits.add(c);
                    }
                }
                if (hits.size() == 1) {
                    for (int c : cols) {
                        if (c != hits.get(0)) {
                            result.remove(c);
                        }
                    }
                    break;
                }
                if (hits.size() > 1) {
                    break;
                }
            }
        }
        // Ista vrednost u vise kolona bez ikakvog nagovestaja koja je (grad i gradska opstina "Pozarevac"): ako redovi jedne
        // kolone OBUHVATAJU redove svih ostalih, upit znaci tu, sirsu kolonu - inace bi presek suzio rezultat
        for (List<Integer> cols : byValue.values()) {
            List<Integer> left = new ArrayList<>();
            for (int c : cols) {
                if (result.containsKey(c)) {
                    left.add(c);
                }
            }
            if (left.size() < 2) {
                continue;
            }
            Map<Integer, Set<Integer>> rowSets = new HashMap<>();
            for (int c : left) {
                Set<Integer> set = new HashSet<>();
                for (int r = 0; r < rows.size(); r++) {
                    if (c < rows.get(r).size() && filters.get(c).equalsIgnoreCase(rows.get(r).get(c))) {
                        set.add(r);
                    }
                }
                rowSets.put(c, set);
            }
            int widest = left.get(0);
            for (int c : left) {
                if (rowSets.get(c).size() > rowSets.get(widest).size()) {
                    widest = c;
                }
            }
            boolean covers = true;
            for (int c : left) {
                covers &= rowSets.get(widest).containsAll(rowSets.get(c));
            }
            if (covers) {
                for (int c : left) {
                    if (c != widest) {
                        result.remove(c);
                    }
                }
            }
        }
        return result;
    }

    // Upit bez reci trazenih vrednosti (npr. "koje skole su u opstini stari grad" -> "koje skole su u opstini"),
    // normalizovan i sa recima razdvojenim razmakom
    private String withoutFilterValues(String query, Map<Integer, String> filters) {
        List<String> words = wordList(query);
        for (String value : filters.values()) {
            List<String> valueWords = wordList(value);
            int idx = indexOfPhrase(words, valueWords);
            if (idx >= 0) {
                words.subList(idx, idx + valueWords.size()).clear();
            }
        }
        return String.join(" ", words);
    }

    // Uredjena lista reci (normalizovano, malim slovima) - isto kao wordSet, ali sa zadrzanim redosledom
    private List<String> wordList(String text) {
        List<String> words = new ArrayList<>();
        for (String w : grammarUtils.normalizeForMatch(text).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) {
                words.add(w);
            }
        }
        return words;
    }

    // Pozicija prve reci niza reci vrednosti u upitu (rec upita sme biti i padezni oblik), ili -1
    private int indexOfPhrase(List<String> queryWords, List<String> valueWords) {
        if (valueWords.isEmpty()) {
            return -1;
        }
        for (int i = 0; i + valueWords.size() <= queryWords.size(); i++) {
            boolean all = true;
            for (int j = 0; j < valueWords.size() && all; j++) {
                String q = queryWords.get(i + j);
                String v = valueWords.get(j);
                all = q.equals(v) || caseForms(v).contains(q) || (v.length() >= 3 && q.startsWith(v));
            }
            if (all) {
                return i;
            }
        }
        return -1;
    }

    // Rec upita "opstini"/"skole" odgovara jednoj od reci headera "opština"/"naziv škole" (isti pocetak od bar 4 slova)
    private boolean wordMatchesHeader(String queryWord, String header) {
        for (String hw : wordList(header)) {
            if (queryWord.equals(hw)) {
                return true;
            }
            int common = 0;
            while (common < queryWord.length() && common < hw.length() && queryWord.charAt(common) == hw.charAt(common)) {
                common++;
            }
            if (common >= 4 && common >= Math.min(queryWord.length(), hw.length()) - 2) {
                return true;
            }
        }
        return false;
    }

    // Uslovi jedne klauzule upita: vrednosni filteri (invertuju se ako je klauzula negirana) i fiksni Da/Ne filteri
    private record ClauseCondition(Map<Integer, String> filters, Map<Integer, String> fixed, boolean negated) {}

    // "Ko je iz Beograda a nije zaposlen?" - negacija vazi samo za KLAUZULU u kojoj stoji (klauzule razdvajaju
    // zarez, tacka-zarez, "a" i "ali"), a ne za ceo upit: Grad = Beograd, Zaposlen = Ne. Vraca null kad upit ima
    // samo jednu klauzulu ili sve/nijednu klauzulu negiranu - tada ostaje stari, globalni nacin (isti rezultat).
    private List<ClauseCondition> buildClauseConditions(String query, List<String> headers, List<List<String>> rows) {
        List<String> clauses = new ArrayList<>();
        for (String part : query.split("(?iu)\\s*(?:[,;]|(?<![\\p{L}\\p{N}])(?:a|ali)(?![\\p{L}\\p{N}]))\\s*")) {
            if (!part.isBlank()) {
                clauses.add(part);
            }
        }
        if (clauses.size() < 2) {
            return null;
        }
        int negatedCount = 0;
        for (String clause : clauses) {
            if (isNegated(clause)) {
                negatedCount++;
            }
        }
        if (negatedCount == 0 || negatedCount == clauses.size()) {
            return null;
        }

        List<ClauseCondition> conditions = new ArrayList<>();
        for (String clause : clauses) {
            boolean negated = isNegated(clause);
            Map<Integer, String> filters = buildValueFilters(clause, rows);
            Map<Integer, String> fixed = buildBooleanFilter(clause, headers, rows, filters, negated);
            if (!filters.isEmpty() || !fixed.isEmpty()) {
                conditions.add(new ClauseCondition(filters, fixed, negated));
            }
        }
        return conditions.isEmpty() ? null : conditions;
    }

    private boolean rowMatchesClauses(List<String> row, List<ClauseCondition> clauses) {
        for (ClauseCondition c : clauses) {
            if (!rowMatchesFilters(row, c.filters(), c.negated()) || !rowMatchesFilters(row, c.fixed(), false)) {
                return false;
            }
        }
        return true;
    }

    // Da/Ne kolona ciji je header pomenut (npr. "zaposlen") se tretira kao implicitan filter:
    // "nije zaposlen" -> Ne, "zaposlen" -> Da. Ova vrednost se NE invertuje ponovo (negacija je vec iskoriscena).
    private Map<Integer, String> buildBooleanFilter(String query, List<String> headers, List<List<String>> rows,
                                                      Map<Integer, String> valueFilters, boolean negated) {
        Map<Integer, String> fixedFilters = new LinkedHashMap<>();
        for (int c = 0; c < headers.size(); c++) {
            if (!valueFilters.containsKey(c) && queryMatchesValue(query, headers.get(c)) && isBooleanColumn(rows, c)) {
                fixedFilters.put(c, negated ? "Ne" : "Da");
                break;
            }
        }
        return fixedFilters;
    }

    // Deli upit na delove po "i", "te", "ili", zarezu i tacka-zarezu - ali "i" unutar naziva iz baze ("Vez i cipka",
    // "Kralj Petar I") nije razdvajac
    private static final Pattern QUERY_TOKEN = Pattern.compile("[\\p{L}\\p{N}]+|[,;]");
    private static final Pattern SEPARATOR_WORD = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])(?:i|te|ili)(?![\\p{L}\\p{N}])");
    private static final Map<List<List<String>>, List<List<String>>> separatorValueCache = new java.util.WeakHashMap<>();

    private List<List<String>> valuesWithSeparatorWords(List<List<String>> rows) {
        synchronized (separatorValueCache) {
            List<List<String>> cached = separatorValueCache.get(rows);
            if (cached != null) {
                return cached;
            }
        }
        Set<List<String>> found = new java.util.LinkedHashSet<>();
        for (List<String> row : rows) {
            for (String cell : row) {
                if (cell != null && cell.length() < 100 && SEPARATOR_WORD.matcher(grammarUtils.normalizeForMatch(cell)).find()) {
                    List<String> words = wordList(cell);
                    if (words.size() > 2) {
                        found.add(words);
                    }
                }
            }
        }
        List<List<String>> result = new ArrayList<>(found);
        synchronized (separatorValueCache) {
            separatorValueCache.put(rows, result);
        }
        return result;
    }

    private List<String> splitAtSeparators(String query, List<List<String>> rows, boolean protectValues) {
        List<String> raw = new ArrayList<>();
        List<String> norm = new ArrayList<>();
        Matcher m = QUERY_TOKEN.matcher(query);
        while (m.find()) {
            raw.add(m.group());
            norm.add(grammarUtils.normalizeForMatch(m.group()).toLowerCase(Locale.ROOT));
        }
        boolean[] inValue = new boolean[raw.size()];
        for (List<String> value : protectValues ? valuesWithSeparatorWords(rows) : List.<List<String>>of()) {
            for (int i = 0; i + value.size() <= norm.size(); i++) {
                if (norm.subList(i, i + value.size()).equals(value)) {
                    for (int k = i; k < i + value.size(); k++) {
                        inValue[k] = true;
                    }
                }
            }
        }
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < raw.size(); i++) {
            String n = norm.get(i);
            boolean separator = n.equals(",") || n.equals(";") || (!inValue[i] && (n.equals("i") || n.equals("te") || n.equals("ili")));
            if (separator) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(raw.get(i)).append(' ');
            }
        }
        parts.add(current.toString());
        return parts;
    }
    // "Luka Jovanovic i Milan Stojanovic", "iz Beograda i Nisa": ako delovi upita (odvojeni sa "i", "te", "ili" ili
    // zarezom) traze ISTE kolone sa RAZLICITIM vrednostima, ti uslovi ne mogu vaziti istovremeno za isti red - znaci
    // ILI, pa se vraca po jedna grupa filtera za svaki deo. Inace (npr. "ime Marko i grad Beograd" = I) vraca se
    // samo zajednicki filter, kao i ranije.
    private List<Map<Integer, String>> buildFilterGroups(String query, List<String> headers, List<List<String>> rows,
                                                         Map<Integer, String> combined) {
        List<Map<Integer, String>> protectedGroups = buildFilterGroups(query, headers, rows, combined, true);
        // "Novi Sad i Mladeno..." - "Novi Sad I" je i naziv katastarske opstine: ako tako podeljen upit nista ne nalazi,
        // pokusava se podela na svako "i"
        List<Map<Integer, String>> plainGroups = buildFilterGroups(query, headers, rows, combined, false);
        return groupsWithRows(rows, plainGroups) > groupsWithRows(rows, protectedGroups) ? plainGroups : protectedGroups;
    }

    // Koliko grupa uslova ima bar jedan red koji ih zadovoljava (bolja podela upita ima vise takvih grupa)
    private int groupsWithRows(List<List<String>> rows, List<Map<Integer, String>> groups) {
        if (groups.size() < 2) {
            return rowsMatchAny(rows, groups) ? 1 : 0;
        }
        int n = 0;
        for (Map<Integer, String> group : groups) {
            if (rowsMatchAny(rows, List.of(group))) {
                n++;
            }
        }
        return n;
    }

    private boolean rowsMatchAny(List<List<String>> rows, List<Map<Integer, String>> groups) {
        for (List<String> row : rows) {
            if (rowMatchesAnyGroup(row, groups, false)) {
                return true;
            }
        }
        return false;
    }

    private List<Map<Integer, String>> buildFilterGroups(String query, List<String> headers, List<List<String>> rows,
                                                         Map<Integer, String> combined, boolean protectValues) {
        List<Map<Integer, String>> groups = new ArrayList<>();
        for (String part : splitAtSeparators(query, rows, protectValues)) {
            if (part.isBlank()) {
                continue;
            }
            // isto ciscenje kao za ceo upit: kraca vrednost koja je deo duze ("Omladinski centar" u nazivu) nije uslov
            Map<Integer, String> partFilters = dropHeaderEchoFilters(dropSubsumedFilters(
                    resolveSameValueConflicts(buildValueFilters(part, rows), headers, rows, part)), headers);
            partFilters.putAll(explicitColumnFilters(part, headers, rows));
            if (!partFilters.isEmpty()) {
                groups.add(partFilters);
            }
        }
        if (groups.size() < 2) {
            return List.of(combined);
        }
        for (int i = 0; i < groups.size(); i++) {
            for (int j = i + 1; j < groups.size(); j++) {
                boolean conflict = false;
                for (Map.Entry<Integer, String> e : groups.get(i).entrySet()) {
                    String other = groups.get(j).get(e.getKey());
                    if (other != null && !other.equalsIgnoreCase(e.getValue())) {
                        conflict = true;
                        break;
                    }
                }
                if (!conflict) {
                    return List.of(combined);
                }
            }
        }
        return groups;
    }

    // Ista vrednost u vise kolona (osoba je i uplatilac i blagajnik u razlicitim redovima): ako nijedan red ne zadovoljava
    // SVE te kolone odjednom, znaci da korisnik misli na bilo koju od njih (ILI) - svaka kolona postaje zasebna grupa.
    private List<Map<Integer, String>> orAcrossSameValueColumns(List<Map<Integer, String>> groups, List<List<String>> rows,
                                                                boolean negated) {
        if (negated) {
            return groups;
        }
        List<Map<Integer, String>> result = new ArrayList<>();
        boolean changed = false;
        for (Map<Integer, String> filters : groups) {
            boolean anyRow = false;
            for (List<String> row : rows) {
                if (rowMatchesFilters(row, filters, false)) {
                    anyRow = true;
                    break;
                }
            }
            List<Integer> duplicated = null;
            if (!anyRow) {
                Map<String, List<Integer>> byValue = new LinkedHashMap<>();
                for (Map.Entry<Integer, String> e : filters.entrySet()) {
                    byValue.computeIfAbsent(String.join(" ", wordList(e.getValue())), k -> new ArrayList<>()).add(e.getKey());
                }
                for (List<Integer> cols : byValue.values()) {
                    if (cols.size() > 1) {
                        duplicated = cols;
                        break;
                    }
                }
            }
            if (duplicated == null) {
                result.add(filters);
                continue;
            }
            changed = true;
            for (int keep : duplicated) {
                Map<Integer, String> g = new LinkedHashMap<>(filters);
                for (int c : duplicated) {
                    if (c != keep) {
                        g.remove(c);
                    }
                }
                result.add(g);
            }
        }
        return changed ? result : groups;
    }
    private Map<Integer, String> unionOfGroups(List<Map<Integer, String>> groups) {
        Map<Integer, String> union = new LinkedHashMap<>();
        for (Map<Integer, String> g : groups) {
            for (Map.Entry<Integer, String> e : g.entrySet()) {
                union.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        return union;
    }

    private boolean rowMatchesAnyGroup(List<String> row, List<Map<Integer, String>> groups, boolean negated) {
        for (Map<Integer, String> group : groups) {
            if (rowMatchesFilters(row, group, negated)) {
                return true;
            }
        }
        return false;
    }

    private static String valueKey(String s) {
        return grammarUtils.normalizeForMatch(s == null ? "" : s).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static boolean sameValue(String a, String b) {
        if (a == null || b == null || a.length() < 3 || Math.abs(a.length() - b.length()) > 3) {
            return false;
        }
        return valueKey(a).equals(valueKey(b));
    }

    private boolean rowMatchesFilters(List<String> row, Map<Integer, String> filters, boolean negated) {
        for (Map.Entry<Integer, String> filter : filters.entrySet()) {
            int col = filter.getKey();
            // isto ime sa drugim navodnicima/pismom ("Vredne ruke" / „Вредне руке”) je ista vrednost
            boolean equalsValue = col < row.size() && (filter.getValue().equalsIgnoreCase(row.get(col))
                    || sameValue(filter.getValue(), row.get(col)));
            if (negated ? equalsValue : !equalsValue) {
                return false;
            }
        }
        return true;
    }

    private boolean rowMatchesRange(List<String> row, int rangeCol, RangeCondition range) {
        if (range == null) {
            return true;
        }
        if (rangeCol >= row.size()) {
            return false;
        }
        Double value = parseNumber(row.get(rangeCol));
        if (value == null) {
            return false;
        }
        if (range.min() != null && (range.minExclusive() ? value <= range.min() : value < range.min())) {
            return false;
        }
        return range.max() == null || (range.maxExclusive() ? value < range.max() : value <= range.max());
    }

    // Trazi kolonu eksplicitno pomenutu u prompt-u (osim vec iskoriscenih kolona), a ako je nema,
    // prvu preostalu kolonu ciji su svi popunjeni podaci brojevi
    private int findExplicitOrNumericColumn(List<String> headers, List<List<String>> rows, String query, Set<Integer> excludeCols) {
        // Eksplicitno pomenuta kolona se uzima SAMO ako je i brojna - inace bi npr. "Ime" (pomenuto u istom
        // upitu radi ispisa, ne radi filtriranja) pogresno bilo izabrano kao kolona za brojni opseg
        for (int c = 0; c < headers.size(); c++) {
            if (!excludeCols.contains(c) && queryMatchesValue(query, headers.get(c)) && isNumericColumn(rows, c)) {
                return c;
            }
        }

        // Nepotpun naziv ("budzet", "ukupno") - delimicno poklapanje i sinonimi, samo medju brojnim kolonama
        List<Integer> resolved = HeaderResolver.resolve(query, headers, rows, c -> !excludeCols.contains(c) && isNumericColumn(rows, c));
        if (!resolved.isEmpty()) {
            return resolved.get(0);
        }

        // Bez eksplicitnog pominjanja prvo se traze "pravi" brojni podaci (iznos, plata...), a tek ako ih nema i
        // kolone-identifikatori (ID, postanski broj, sifra, model, poziv na broj...) - inace bi "najveca uplata"
        // vratila red sa najvecim ID-jem umesto najveceg iznosa
        for (int pass = 0; pass < 2; pass++) {
            for (int c = 0; c < headers.size(); c++) {
                if (!excludeCols.contains(c) && isNumericColumn(rows, c) && (pass == 1 || !isIdentifierHeader(headers.get(c)))) {
                    return c;
                }
            }
        }

        return -1;
    }

    private static final Set<String> IDENTIFIER_HEADER_WORDS = Set.of("id", "rbr", "redni", "sifra", "kod", "model",
            "poziv", "postanski", "telefon", "tel", "jmbg", "pib", "zip", "indeks");

    // Header kolone koja nosi oznaku/sifru (ne kolicinu): "ID", "Postanski broj", "Sifra placanja", "Model"...
    private boolean isIdentifierHeader(String header) {
        for (String w : wordList(header)) {
            if (IDENTIFIER_HEADER_WORDS.contains(w)) {
                return true;
            }
        }
        return false;
    }

    // Kolona je "brojna" ako su SVI njeni popunjeni podaci parsivi kao broj (prazne celije se ne racunaju)
    private boolean isNumericColumn(List<List<String>> rows, int col) {
        int total = 0;
        int numeric = 0;
        for (List<String> row : rows) {
            if (col < row.size() && !row.get(col).isBlank()) {
                total++;
                if (parseNumber(row.get(col)) != null) {
                    numeric++;
                }
            }
        }
        return total > 0 && numeric == total;
    }

    // "234,000" i "5,000.00" (Excel/engleski) kao i "5.000,00" i "1.234.567" (srpski) su brojevi - vidi utils.NumberParser.
    // Jedna tacka sa 3 cifre ("1.234") ostaje decimalni broj, jer ga Excel tako ispisuje za vrednost 1.234.
    private Double parseNumber(String value) {
        return NumberParser.parse(value, false);
    }

    // Ako prompt sadrzi ime kolone (headera), vraca samo vrednosti iz te kolone umesto celih redova
    private String extractByHeader(DocumentData data, String query) {
        for (TableData table : data.getTables()) {
            List<String> headers = table.getHeaders();
            for (int col = 0; col < headers.size(); col++) {
                String header = headers.get(col);
                if (!queryMatchesValue(query, header)) {
                    continue;
                }

                List<String> values = new ArrayList<>();
                for (List<String> row : table.getRows()) {
                    if (col < row.size()) {
                        values.add(row.get(col));
                    }
                }
                return header + ": " + String.join(", ", values);
            }
        }

        return null;
    }

    // Poklapa vrednost sa celim upitom preko regex-a sa granicom reci (\b), umesto sirovog "contains":
    // - poklapanje mora poceti na granici reci, sto radi i za viserecne vrednosti (npr. "Novi Sad")
    // - za duze/specificnije vrednosti (4+ karaktera) dozvoljava prefiksno poklapanje (npr. "Beogradu" ~ "Beograd")
    // - za kratke vrednosti (npr. "Da"/"Ne") zahteva citavu rec, da se ne bi slucajno poklopile unutar duze reci (npr. "Dagestana")
    // - dodatno proverava akuzativ ("-a" -> "-u", npr. "Zorka"/"Zorku"), lokativ/dativ ("-a" -> "-i", npr. "Jagodina"/"Jagodini")
    //   i genitiv ("-a" -> "-e", npr. "Jagodina"/"Jagodine") zenskog roda jednine, jer ti nastavci MENJAJU
    //   poslednje slovo umesto da ga samo dodaju
    // - dodatno proverava i "nepostojano a" kod reci na "-ac" (npr. "Obrenovac" -> "Obrenovc-" + u/a/em/i...),
    //   gde padezna promena BRISE to "a" umesto da samo dodaje nastavak na kraj
    // - upit i vrednost se prvo normalizuju (grammarUtils.normalizeForMatch: cirilica->latinica pa skidanje
    //   dijakritika), da bi npr. upit na cirilici ili upit BEZ dijakritika ("opstina", "Cukarica" - cesto se
    //   tako kuca) i dalje poklopio podatke koji dijakritike imaju ("opština", "Čukarica")
    // - za viserecne vrednosti (npr. "mesna zajednica"), ako cela fraza ne poklopi upit, proverava se i
    //   SVAKA REC POJEDINACNO (sa istim padeznim tolerancijama) - jer se u recenici obe reci mogu odvojeno
    //   deklinirati (npr. "mesne zajednice"), pa fraza kao celina vise nije doslovan prefiks originala
    // - dodatno proverava rucno naucene aliase (nauci <nadimak> = <vrednost>): ako je 'value' kanonski oblik
    //   nekog aliasa, upit se proverava i na sam alias (sa istim padeznim tolerancijama, ne samo doslovno)
    private boolean queryMatchesValue(String query, String value) {
        if (value == null || value.isBlank() || query == null) {
            return false;
        }
        String normalizedQuery = grammarUtils.normalizeForMatch(query);
        // "MATICNI_BROJ" (naziv kolone sa donjim crtama) znaci "maticni broj"
        String trimmedValue = grammarUtils.normalizeForMatch(value.replace('_', ' ').trim());

        if (matchesSingleValue(normalizedQuery, trimmedValue)) {
            return true;
        }

        ensureAliasesInitialized();
        for (Map.Entry<String, String> alias : userAliases.entrySet()) {
            if (alias.getKey() == null || alias.getKey().isBlank() || alias.getValue() == null) {
                continue;
            }
            String canonical = grammarUtils.normalizeForMatch(alias.getValue().replace('_', ' ').trim());
            if (canonical.equalsIgnoreCase(trimmedValue)
                    && matchesSingleValue(normalizedQuery, grammarUtils.normalizeForMatch(alias.getKey().trim()))) {
                return true;
            }
        }

        if (trimmedValue.contains(" ")) {
            String[] words = trimmedValue.split("\\s+");
            boolean allWordsMatch = words.length > 0;
            for (String word : words) {
                if (word.length() <= 1 || !matchesSingleValue(normalizedQuery, word)) {
                    allWordsMatch = false;
                    break;
                }
            }
            if (allWordsMatch) {
                return true;
            }
        }

        return false;
    }

    private boolean matchesSingleValue(String normalizedQuery, String trimmedValue) {
        if (matchesExactForm(normalizedQuery, trimmedValue)) {
            return true;
        }
        if (trimmedValue.endsWith("a") && trimmedValue.length() > 1) {
            String stem = trimmedValue.substring(0, trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, stem + "u") || matchesExactForm(normalizedQuery, stem + "i")
                    || matchesExactForm(normalizedQuery, stem + "e") || matchesExactForm(normalizedQuery, stem + "om")) {
                return true;
            }
        }
        if (trimmedValue.endsWith("i") && trimmedValue.length() > 1) {
            // pridevski nastavak muskog roda jednine (npr. "Novi" -> "Novog" u genitivu, "Novom" u
            // lokativu/dativu/instrumentalu), bitno za viserecna imena kao "Novi Sad" gde se prva rec
            // deklinira kao pridev, ne kao imenica (npr. "iz Novog Sada", "u Novom Sadu")
            String stem = trimmedValue.substring(0, trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, stem + "og") || matchesExactForm(normalizedQuery, stem + "om")) {
                return true;
            }
        }
        if (trimmedValue.endsWith("o") && trimmedValue.length() > 1) {
            // srednji rod jednine (npr. "Barajevo" -> "Barajevu" u lokativu/dativu, "Barajeva" u genitivu,
            // "Barajevom" u instrumentalu) - bez ovoga mesta poput "Barajevo"/"Pancevo" ne bi poklopila upit
            // sa predlogom ("u Barajevu", "iz Barajeva")
            String stem = trimmedValue.substring(0, trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, stem + "u") || matchesExactForm(normalizedQuery, stem + "a")
                    || matchesExactForm(normalizedQuery, stem + "om")) {
                return true;
            }
        }
        if (trimmedValue.length() > 3 && trimmedValue.regionMatches(true, trimmedValue.length() - 2, "ac", 0, 2)) {
            String vowelDroppedStem = trimmedValue.substring(0, trimmedValue.length() - 2) + trimmedValue.charAt(trimmedValue.length() - 1);
            if (matchesExactForm(normalizedQuery, vowelDroppedStem)) {
                return true;
            }
            // ozvucenje se gubi ispred "c" (Sabac -> u Sapcu, Vrbac -> Vrpca)
            int before = vowelDroppedStem.length() - 2;
            int voiced = before >= 0 ? "bdgz".indexOf(vowelDroppedStem.charAt(before)) : -1;
            if (voiced >= 0 && matchesExactForm(normalizedQuery,
                    vowelDroppedStem.substring(0, before) + "ptks".charAt(voiced) + vowelDroppedStem.substring(before + 1))) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesExactForm(String query, String form) {
        String quoted = Pattern.quote(form);
        // Prag je 3 (ne 4) da bi kratka mesta poput "Sad" (u "Novi Sad") mogla da se prefiksno poklope sa
        // svojim deklinisanim oblikom ("Sada") - "Da"/"Ne" (2 karaktera) ostaju ispod praga i dalje trazi tacnu rec
        // troslovna vrednost ("kom", "Sad") sme da ima najvise 2 slova nastavka - inace "kom" pogadja "kompetencija"
        String pattern = form.length() > 3 ? "\\b" + quoted : form.length() == 3 ? "\\b" + quoted + "\\p{L}{0,2}\\b" : "\\b" + quoted + "\\b";
        // "Da li ...?" je fiksna upitna konstrukcija ("Is it true that...") - to "Da" ne referise na
        // vrednost celije "Da" (npr. Zaposlen=Da), pa ga tu ne racunamo kao poklapanje
        if (form.equalsIgnoreCase("da")) {
            // "da" posle "mozes li", "hocu", "zelim"... je veznik ("mozes li da napravis"), ne vrednost Da
            pattern = "(?<!\\bli\\s)(?<!\\b(?:hocu|zelim|zelis|zelimo|bih|mozes|mozete|molim|trebam|treba|trebaju|moram|mora)\\s)" + pattern + "(?!\\s+li\\b)";
        }
        // UNICODE_CHARACTER_CLASS - inace \b posmatra samo ASCII slova, pa bi granica reci pogresno pukla
        // na diakritickim slovima koja prezive normalizaciju na latinicu (đ, ć, č, š, ž)
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS).matcher(query).find();
    }

    private long countOverlap(String text, List<String> queryTokens) {
        return tokenizer.tokenize(text.toLowerCase(Locale.ROOT)).stream()
                .filter(queryTokens::contains)
                .count();
    }
}
