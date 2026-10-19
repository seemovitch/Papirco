package agent;

import utils.grammarUtils;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Vektori reci (Zorka 1.8): svaka rec je tacka u prostoru od nekoliko desetina dimenzija, a reci slicnog znacenja su
// blizu ("zarada" ~ "plata", "prebivaliste" ~ "adresa"). Trenirani SAMO nad tekstom ovog projekta (vidi VectorTrainer),
// metodom skip-gram sa negativnim uzorkovanjem (Mikolov i dr., 2013) i delovima reci (n-grami slova, Bojanowski i dr.,
// 2017) - zato i oblik koji nije bio u treningu ("zaradu", "prebivalistu", "mejlom") dobija vektor iz svojih delova.
// Format fajla: magic, dim, minN, maxN, broj kanti, broj reci, srednji vektor, reci sa vektorima, vektori kanti (float16).
public final class WordVectors {

    private static final int MAGIC = 0x50415056; // "PAPV"
    static final String RESOURCE = "/vectors/papirco-vectors.bin";

    private final int dim;
    private final int minN;
    private final int maxN;
    private final float[][] buckets;
    private final Map<String, float[]> words;
    // srednji vektor recnika (oduzima se i od vektora nepoznate reci, isto kao od poznatih pri treningu)
    private final float[] mean;

    WordVectors(int dim, int minN, int maxN, float[][] buckets, Map<String, float[]> words, float[] mean) {
        this.mean = mean;
        this.dim = dim;
        this.minN = minN;
        this.maxN = maxN;
        this.buckets = buckets;
        this.words = words;
    }

    public int dimension() {
        return dim;
    }

    public int vocabularySize() {
        return words.size();
    }

    // Isti oblik reci kao u treningu: cirilica -> latinica, bez dijakritika, mala slova
    static String key(String word) {
        return grammarUtils.normalizeForMatch(word == null ? "" : word).toLowerCase(Locale.ROOT);
    }

    // n-grami slova reci obelezene granicama: "<plata>" -> "<pl", "pla", ..., "ta>" (3-5 slova)
    static List<String> ngrams(String key, int minN, int maxN) {
        String w = "<" + key + ">";
        List<String> out = new ArrayList<>();
        for (int n = minN; n <= maxN; n++) {
            for (int i = 0; i + n <= w.length(); i++) {
                out.add(w.substring(i, i + n));
            }
        }
        return out;
    }

    // FNV-1a hes n-grama u kantu (isti kao u treningu)
    static int bucket(String ngram, int buckets) {
        int h = 0x811c9dc5;
        for (int i = 0; i < ngram.length(); i++) {
            h ^= ngram.charAt(i);
            h *= 0x01000193;
        }
        return Math.floorMod(h, buckets);
    }

    // Normalizovan vektor reci, ili null ako rec nije poznata ni po delovima
    public float[] vector(String word) {
        String key = key(word);
        if (key.isEmpty()) {
            return null;
        }
        float[] known = words.get(key);
        if (known != null) {
            return known;
        }
        float[] v = new float[dim];
        int n = 0;
        for (String g : ngrams(key, minN, maxN)) {
            float[] b = buckets[bucket(g, buckets.length)];
            for (int d = 0; d < dim; d++) {
                v[d] += b[d];
            }
            n++;
        }
        if (n == 0) {
            return null;
        }
        for (int d = 0; d < dim; d++) {
            v[d] = v[d] / n - mean[d];
        }
        return normalize(v);
    }

    // Kosinusna slicnost dve reci (-1..1), 0 ako neka nema vektor
    public double similarity(String a, String b) {
        float[] x = vector(a);
        float[] y = vector(b);
        return x == null || y == null ? 0 : dot(x, y);
    }

    static double dot(float[] x, float[] y) {
        double s = 0;
        for (int d = 0; d < x.length; d++) {
            s += x[d] * y[d];
        }
        return s;
    }

    static float[] normalize(float[] v) {
        double norm = Math.sqrt(dot(v, v));
        if (norm == 0) {
            return v;
        }
        for (int d = 0; d < v.length; d++) {
            v[d] /= (float) norm;
        }
        return v;
    }

    // Najslicnije poznate reci (za proveru i za README)
    public List<Map.Entry<String, Double>> nearest(String word, int k) {
        float[] v = vector(word);
        List<Map.Entry<String, Double>> all = new ArrayList<>();
        if (v == null) {
            return all;
        }
        String self = key(word);
        for (Map.Entry<String, float[]> e : words.entrySet()) {
            if (!e.getKey().equals(self)) {
                all.add(Map.entry(e.getKey(), dot(v, e.getValue())));
            }
        }
        all.sort((p, q) -> Double.compare(q.getValue(), p.getValue()));
        return all.subList(0, Math.min(k, all.size()));
    }

    public void write(OutputStream raw) throws IOException {
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw));
        out.writeInt(MAGIC);
        out.writeInt(dim);
        out.writeInt(minN);
        out.writeInt(maxN);
        out.writeInt(buckets.length);
        out.writeInt(words.size());
        writeVector(out, mean);
        List<String> keys = new ArrayList<>(words.keySet());
        keys.sort(null);
        for (String k : keys) {
            out.writeUTF(k);
            writeVector(out, words.get(k));
        }
        for (float[] b : buckets) {
            writeVector(out, b);
        }
        out.flush();
    }

    public static WordVectors read(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(raw));
        if (in.readInt() != MAGIC) {
            throw new IOException("Nije fajl vektora reci");
        }
        int dim = in.readInt();
        int minN = in.readInt();
        int maxN = in.readInt();
        int bucketCount = in.readInt();
        int wordCount = in.readInt();
        float[] mean = readVector(in, dim);
        Map<String, float[]> words = new HashMap<>(wordCount * 2);
        for (int i = 0; i < wordCount; i++) {
            words.put(in.readUTF(), readVector(in, dim));
        }
        float[][] buckets = new float[bucketCount][];
        for (int i = 0; i < bucketCount; i++) {
            buckets[i] = readVector(in, dim);
        }
        return new WordVectors(dim, minN, maxN, buckets, words, mean);
    }

    private static void writeVector(DataOutputStream out, float[] v) throws IOException {
        for (float f : v) {
            out.writeShort(Float.floatToFloat16(f));
        }
    }

    private static float[] readVector(DataInputStream in, int dim) throws IOException {
        float[] v = new float[dim];
        for (int d = 0; d < dim; d++) {
            v[d] = Float.float16ToFloat(in.readShort());
        }
        return v;
    }

    private static volatile WordVectors bundled;
    private static volatile boolean bundledLoaded;

    // Vektori koji se isporucuju uz aplikaciju (resources/vectors), ucitani jednom; null ako fajl ne postoji
    public static WordVectors bundled() {
        if (!bundledLoaded) {
            synchronized (WordVectors.class) {
                if (!bundledLoaded) {
                    try (InputStream in = WordVectors.class.getResourceAsStream(RESOURCE)) {
                        bundled = in == null ? null : read(in);
                    } catch (IOException e) {
                        bundled = null;
                    }
                    bundledLoaded = true;
                }
            }
        }
        return bundled;
    }
}
