package agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

// Trening vektora reci (Zorka 1.8) - sopstvena implementacija objavljene metode, bez spoljnih podataka i biblioteka:
//  - skip-gram sa negativnim uzorkovanjem (Mikolov i dr., 2013, "Distributed Representations of Words and Phrases"):
//    za svaku rec model uci da predvidi reci oko nje (prozor), a nasumicne reci iz recnika da NE predvidi;
//  - delovi reci (Bojanowski i dr., 2017, "Enriching Word Vectors with Subword Information"): rec je zbir svog vektora
//    i vektora svojih n-grama slova (3-5), pa padezni oblici i greske u kucanju dele vecinu vektora sa osnovnom reci.
// Tekst za trening je SAMO iz ovog projekta: ugradjeni korpus upita (IntentCorpus, EntityCorpus) i domenski tekst
// (resources/training/domain-text.txt). Zlatni skupovi se NE koriste. Trening je deterministican (fiksno seme), pa isti
// tekst uvek daje isti fajl.
//
// Podesavanja su izabrana na razvojnom skupu parova reci (srodni / nesrodni, AUC 0,985), ne na zlatnom skupu kolona.
// Pokretanje: java agent.VectorTrainer src/main/resources/vectors/papirco-vectors.bin
public final class VectorTrainer {

    public static final int DIM = Integer.getInteger("vec.dim", 48);
    static final int MIN_N = Integer.getInteger("vec.minN", 3);
    static final int MAX_N = Integer.getInteger("vec.maxN", 5);
    static final int BUCKETS = 1 << 14;
    static final int WINDOW = Integer.getInteger("vec.window", 4);
    static final int NEGATIVES = 5;
    static final int EPOCHS = Integer.getInteger("vec.epochs", 12);
    static final double LEARNING_RATE = 0.05;
    static final double SUBSAMPLE = 1e-3;
    // udeo vektora same reci u njenom predstavljanju (ostatak su n-grami); bez ovoga, sa ~15 n-grama po reci, slicnost bi
    // zavisila skoro samo od slova ("zarada" ~ "prerada"), a ne od konteksta
    static final double WORD_WEIGHT = Double.parseDouble(System.getProperty("vec.wordWeight", "0.3"));
    // domenski tekst je mali (~2000 reci) prema korpusu upita (~52000) - ponavlja se da bi imao uticaja
    static final int DOMAIN_REPEAT = Integer.getInteger("vec.domainRepeat", 10);
    // oduzimanje srednjeg vektora posle treninga (Mu i Viswanath, 2018) - bez njega su sve slicnosti visoke i bliske
    static final boolean CENTER = Boolean.parseBoolean(System.getProperty("vec.center", "true"));
    static final long SEED = 20261019L;

    private VectorTrainer() {
    }

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args.length > 0 ? args[0] : "src/main/resources/vectors/papirco-vectors.bin");
        long start = System.currentTimeMillis();
        List<List<String>> sentences = corpus();
        WordVectors vectors = train(sentences, new Random(SEED));
        Files.createDirectories(out.toAbsolutePath().getParent());
        try (OutputStream os = Files.newOutputStream(out)) {
            vectors.write(os);
        }
        long tokens = sentences.stream().mapToLong(List::size).sum();
        System.out.printf("Recenica: %d, reci u tekstu: %d, recnik: %d, dimenzija: %d, vreme: %d ms -> %s (%d KB)%n",
                sentences.size(), tokens, vectors.vocabularySize(), DIM, System.currentTimeMillis() - start, out,
                Files.size(out) / 1024);
    }

    // Tekst za trening: upiti iz korpusa namere i entiteta + domenski tekst (bez zlatnih skupova)
    static List<List<String>> corpus() throws IOException {
        List<String> lines = new ArrayList<>();
        IntentCorpus.examples().forEach(e -> lines.add(e.text()));
        EntityCorpus.examples().forEach(e -> lines.add(e.text()));
        try (InputStream in = VectorTrainer.class.getResourceAsStream("/training/domain-text.txt")) {
            if (in != null) {
                new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                        .filter(l -> !l.isBlank() && !l.startsWith("#")).forEach(l -> {
                            for (int r = 0; r < DOMAIN_REPEAT; r++) {
                                lines.add(l);
                            }
                        });
            }
        }
        List<List<String>> sentences = new ArrayList<>();
        for (String line : lines) {
            List<String> words = new ArrayList<>();
            for (String w : WordVectors.key(line).split("[^\\p{L}\\p{N}]+")) {
                if (!w.isEmpty() && w.chars().anyMatch(Character::isLetter)) {
                    words.add(w);
                }
            }
            if (words.size() > 1) {
                sentences.add(words);
            }
        }
        return sentences;
    }

    static WordVectors train(List<List<String>> sentences, Random random) {
        // recnik i ucestanosti
        Map<String, Integer> index = new HashMap<>();
        List<String> vocab = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        long total = 0;
        for (List<String> s : sentences) {
            for (String w : s) {
                Integer id = index.get(w);
                if (id == null) {
                    id = vocab.size();
                    index.put(w, id);
                    vocab.add(w);
                    counts.add(0);
                }
                counts.set(id, counts.get(id) + 1);
                total++;
            }
        }
        int v = vocab.size();
        // ulazni vektori: reci [0, v) i kante n-grama [v, v + BUCKETS); izlazni (kontekst) vektori po reci
        float[][] input = new float[v + BUCKETS][DIM];
        float[][] output = new float[v][DIM];
        for (float[] row : input) {
            for (int d = 0; d < DIM; d++) {
                row[d] = (float) ((random.nextDouble() - 0.5) / DIM);
            }
        }
        int[][] subwords = new int[v][];
        for (int i = 0; i < v; i++) {
            List<String> grams = WordVectors.ngrams(vocab.get(i), MIN_N, MAX_N);
            subwords[i] = new int[grams.size() + 1];
            subwords[i][0] = i;
            for (int g = 0; g < grams.size(); g++) {
                subwords[i][g + 1] = v + WordVectors.bucket(grams.get(g), BUCKETS);
            }
        }
        // tabela za negativno uzorkovanje: ucestanost^0.75
        int tableSize = 1_000_000;
        int[] table = new int[tableSize];
        double z = 0;
        for (int c : counts) {
            z += Math.pow(c, 0.75);
        }
        int pos = 0;
        double acc = 0;
        for (int i = 0; i < v && pos < tableSize; i++) {
            acc += Math.pow(counts.get(i), 0.75) / z;
            while (pos < tableSize && pos < acc * tableSize) {
                table[pos++] = i;
            }
        }
        while (pos < tableSize) {
            table[pos++] = v - 1;
        }

        long steps = (long) EPOCHS * total;
        long done = 0;
        float[] hidden = new float[DIM];
        float[] grad = new float[DIM];
        for (int epoch = 0; epoch < EPOCHS; epoch++) {
            for (List<String> s : sentences) {
                // ceste reci ("je", "za", "iz") se proredjuju - nose malo znacenja, a dominirale bi treningom
                List<Integer> ids = new ArrayList<>();
                for (String w : s) {
                    int id = index.get(w);
                    double f = counts.get(id) / (double) total;
                    double keep = (Math.sqrt(f / SUBSAMPLE) + 1) * SUBSAMPLE / f;
                    if (keep >= 1 || random.nextDouble() < keep) {
                        ids.add(id);
                    }
                }
                for (int p = 0; p < ids.size(); p++) {
                    double lr = LEARNING_RATE * Math.max(0.0001, 1 - done / (double) steps);
                    done++;
                    int center = ids.get(p);
                    int[] parts = subwords[center];
                    java.util.Arrays.fill(hidden, 0);
                    for (int k = 0; k < parts.length; k++) {
                        double weight = partWeight(k, parts.length);
                        for (int d = 0; d < DIM; d++) {
                            hidden[d] += (float) (weight * input[parts[k]][d]);
                        }
                    }
                    int window = 1 + random.nextInt(WINDOW);
                    for (int q = Math.max(0, p - window); q <= Math.min(ids.size() - 1, p + window); q++) {
                        if (q == p) {
                            continue;
                        }
                        java.util.Arrays.fill(grad, 0);
                        for (int n = 0; n <= NEGATIVES; n++) {
                            int target = n == 0 ? ids.get(q) : table[random.nextInt(tableSize)];
                            if (n > 0 && target == ids.get(q)) {
                                continue;
                            }
                            float[] out = output[target];
                            double score = WordVectors.dot(hidden, out);
                            double sigmoid = 1 / (1 + Math.exp(-Math.max(-8, Math.min(8, score))));
                            double g = lr * ((n == 0 ? 1 : 0) - sigmoid);
                            for (int d = 0; d < DIM; d++) {
                                grad[d] += (float) (g * out[d]);
                                out[d] += (float) (g * hidden[d]);
                            }
                        }
                        for (int k = 0; k < parts.length; k++) {
                            double weight = partWeight(k, parts.length);
                            for (int d = 0; d < DIM; d++) {
                                input[parts[k]][d] += (float) (weight * grad[d]);
                            }
                        }
                    }
                }
            }
        }

        // konacan vektor reci = isti ponderisani zbir kao u treningu (rec + njeni n-grami), pa centriran i normalizovan
        float[][] raw = new float[v][DIM];
        float[] mean = new float[DIM];
        for (int i = 0; i < v; i++) {
            int[] parts = subwords[i];
            for (int k = 0; k < parts.length; k++) {
                double weight = partWeight(k, parts.length);
                for (int d = 0; d < DIM; d++) {
                    raw[i][d] += (float) (weight * input[parts[k]][d]);
                }
            }
            for (int d = 0; d < DIM; d++) {
                mean[d] += raw[i][d] / v;
            }
        }
        if (!CENTER) {
            java.util.Arrays.fill(mean, 0);
        }
        Map<String, float[]> words = new HashMap<>();
        for (int i = 0; i < v; i++) {
            for (int d = 0; d < DIM; d++) {
                raw[i][d] -= mean[d];
            }
            words.put(vocab.get(i), WordVectors.normalize(raw[i]));
        }
        float[][] buckets = new float[BUCKETS][];
        for (int b = 0; b < BUCKETS; b++) {
            buckets[b] = input[v + b];
        }
        return new WordVectors(DIM, MIN_N, MAX_N, buckets, words, mean);
    }

    // Tezina dela reci: [0] je sama rec, ostalo su njeni n-grami (podjednako)
    static double partWeight(int k, int parts) {
        if (parts == 1) {
            return 1;
        }
        return k == 0 ? WORD_WEIGHT : (1 - WORD_WEIGHT) / (parts - 1);
    }
}
