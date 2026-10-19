package agent;

import agent.AIModel.TrainingExample;
import agent.IntentClassifier.Intent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

// Namera po ZNACENJU (Zorka 1.8): recenica je prosek vektora svojih reci, a namera je ona koju ima vecina od K
// najslicnijih recenica iz ugradjenog korpusa. Koristi se samo kad je Naive Bayes nesiguran (vidi AIModel.classify) -
// izmereno: unakrsna provera nad korpusom 91,2% -> 92,4%, zlatni skup 47/50 -> 48/50 (README, odeljak 7d).
final class SemanticIntent {

    static final int K = 5;

    private final WordVectors vectors;
    private final List<Intent> intents = new ArrayList<>();
    private final List<float[]> sentenceVectors = new ArrayList<>();

    SemanticIntent(WordVectors vectors, List<TrainingExample> examples) {
        this.vectors = vectors;
        for (TrainingExample e : examples) {
            float[] v = sentence(e.text());
            if (v != null) {
                intents.add(e.intent());
                sentenceVectors.add(v);
            }
        }
    }

    // Prosek vektora reci (3+ slova), normalizovan; null ako nijedna rec nema vektor
    float[] sentence(String text) {
        float[] sum = new float[vectors.dimension()];
        int n = 0;
        for (String w : WordVectors.key(text).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() < 3) {
                continue;
            }
            float[] x = vectors.vector(w);
            if (x == null) {
                continue;
            }
            for (int d = 0; d < sum.length; d++) {
                sum[d] += x[d];
            }
            n++;
        }
        return n == 0 ? null : WordVectors.normalize(sum);
    }

    // Namera vecine od K najslicnijih recenica korpusa; null ako recenica nema nijednu poznatu rec
    Intent vote(String text) {
        float[] x = sentence(text);
        if (x == null) {
            return null;
        }
        double[] best = new double[K];
        Intent[] who = new Intent[K];
        Arrays.fill(best, Double.NEGATIVE_INFINITY);
        for (int i = 0; i < sentenceVectors.size(); i++) {
            double s = WordVectors.dot(x, sentenceVectors.get(i));
            for (int k = 0; k < K; k++) {
                if (s > best[k]) {
                    for (int j = K - 1; j > k; j--) {
                        best[j] = best[j - 1];
                        who[j] = who[j - 1];
                    }
                    best[k] = s;
                    who[k] = intents.get(i);
                    break;
                }
            }
        }
        Map<Intent, Integer> votes = new EnumMap<>(Intent.class);
        for (Intent i : who) {
            if (i != null) {
                votes.merge(i, 1, Integer::sum);
            }
        }
        return votes.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }
}
