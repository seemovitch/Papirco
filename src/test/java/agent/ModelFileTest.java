package agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 2: sopstveni format modela (ModelFile) umesto Java serijalizacije
class ModelFileTest {

    @TempDir
    Path tmp;

    private static AIModel trained() {
        AIModel m = new AIModel();
        m.setFeatureSet(AIModel.FEATURES_ZORKA_2_0);
        m.retrainIntent(IntentCorpus.examplesFor(m), IntentCorpus.VERSION);
        m.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        m.addAlias("bg", "Beograd");
        m.teachEntity("Zemun");
        m.observeEntity("Ritopek");
        m.setLessonsSignature("lekcije-123");
        return m;
    }

    @Test
    void roundTripKeepsEverythingAndIsDeterministic() throws Exception {
        AIModel m = trained();
        Path file = tmp.resolve("m.bin");
        m.save(file.toString());
        AIModel back = AIModel.load(file.toString());
        assertArrayEquals(ModelFile.toBytes(m), ModelFile.toBytes(back), "isti model daje iste bajtove");
        assertEquals(m.getFeatureSet(), back.getFeatureSet());
        assertEquals("lekcije-123", back.getLessonsSignature());
        assertEquals("Beograd", back.getAliases().get("bg"));
        assertEquals(1, back.getPendingEntities().get("ritopek"));
        for (String q : List.of("prosečna plata u Beogradu", "popuni nalog za Marka Petrovića", "Koliko faktura nije plaćeno?")) {
            assertEquals(m.classify(q), back.classify(q), q);
            assertEquals(m.extractEntities(q), back.extractEntities(q), q);
        }
        assertFalse(Files.exists(tmp.resolve("m.bin.tmp")), "privremeni fajl je uklonjen");
    }

    @Test
    void shippedModelsUseTheNewFormat() throws Exception {
        try (var files = Files.list(Path.of("models"))) {
            List<Path> bins = files.filter(p -> p.toString().endsWith(".bin")).toList();
            assertTrue(bins.size() >= 12);
            for (Path p : bins) {
                assertFalse(ModelFile.isLegacy(p), p + " je jos u starom formatu");
                AIModel.load(p.toString());
            }
        }
    }

    @Test
    void damagedTruncatedForeignAndNewerFilesAreRefused() throws Exception {
        byte[] good = ModelFile.toBytes(trained());

        byte[] flipped = good.clone();
        flipped[good.length / 2] ^= 0x01;
        Exception damaged = assertThrows(ModelFile.ModelFormatException.class, () -> ModelFile.fromBytes(flipped, "x.bin"));
        assertTrue(damaged.getMessage().contains("Kontrolni zbir"), damaged.getMessage());

        byte[] truncated = java.util.Arrays.copyOf(good, good.length - 100);
        assertThrows(ModelFile.ModelFormatException.class, () -> ModelFile.fromBytes(truncated, "x.bin"));

        assertThrows(ModelFile.ModelFormatException.class, () -> ModelFile.fromBytes("nije model".getBytes(), "x.bin"));

        byte[] newer = good.clone();
        newer[ModelFile.MAGIC.length + 3] = 99; // verzija formata 99
        Exception future = assertThrows(ModelFile.ModelFormatException.class, () -> ModelFile.fromBytes(newer, "x.bin"));
        assertTrue(future.getMessage().contains("novijom verzijom"), future.getMessage());
    }

    @Test
    void legacyModelsStillLoadButOnlyWithAllowedClasses() throws Exception {
        // stari format (Java serijalizacija) - korisnikov ai-model.bin iz ranijih verzija se i dalje ucitava
        AIModel m = trained();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(m);
        }
        AIModel back = ModelFile.fromBytes(bytes.toByteArray(), "ai-model.bin");
        assertArrayEquals(ModelFile.toBytes(m), ModelFile.toBytes(back));

        // podmetnut fajl sa klasom koja nije deo modela se odbija pre nego sto se objekat napravi
        HashMap<String, Object> payload = new HashMap<>();
        payload.put("x", new ArrayList<>(List.of(new java.util.Date())));
        ByteArrayOutputStream evil = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(evil)) {
            out.writeObject(payload);
        }
        Exception refused = assertThrows(ModelFile.ModelFormatException.class,
                () -> ModelFile.fromBytes(evil.toByteArray(), "podmetnut.bin"));
        assertTrue(refused.getMessage().contains("nedozvoljene"), refused.getMessage());
    }

    @Test
    void copyIsIndependent() {
        AIModel m = trained();
        AIModel c = m.copy();
        c.addAlias("ns", "Novi Sad");
        assertFalse(m.getAliases().containsKey("ns"));
        assertEquals("Beograd", c.getAliases().get("bg"));
    }
}
