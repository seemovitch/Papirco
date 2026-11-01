package agent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

// Format sacuvanog modela (Faza 2 - pripreme za komercijalnu upotrebu). Ranije je model cuvan Java serijalizacijom
// (ObjectOutputStream): ucitavanje takvog fajla moze da napravi BILO KOJI objekat iz classpath-a, pa podmetnut .bin
// moze da izvrsi kod. Sada fajl sadrzi samo brojeve i tekst, a citac zna tacno sta ocekuje:
//
//   "PAPIRCO-ZORKA" (13 bajtova) | verzija formata (int) | duzina sadrzaja (long) | sadrzaj | SHA-256 sadrzaja (32 bajta)
//
// - verzija formata: noviji fajl od onoga sto program ume da procita daje jasnu poruku, ne pogresan model;
// - SHA-256: ostecen ili skracen fajl (prekinuto snimanje, los disk) se odbija umesto da se ucita napola;
// - ogranicenja velicine (fajl, tekst, broj stavki): fajl ne moze da zatrazi gigabajte memorije;
// - mape se pisu sortirane, pa isti model uvek daje iste bajtove (git ne vidi lazne izmene).
//
// Stari .bin fajlovi (Java serijalizacija) se i dalje citaju radi prelaska, ali kroz filter koji dozvoljava samo klase
// od kojih je model zaista sastavljen (AIModel, Tokenizer, Intent, HashMap, HashSet, String, Integer, Boolean).
public final class ModelFile {

    static final byte[] MAGIC = "PAPIRCO-ZORKA".getBytes(StandardCharsets.US_ASCII);
    public static final int FORMAT_VERSION = 1;

    static final long MAX_FILE_BYTES = 256L * 1024 * 1024;
    static final int MAX_STRING_BYTES = 1024 * 1024;
    static final int MAX_ENTRIES = 10_000_000;

    private static final byte[] JAVA_SERIALIZATION = {(byte) 0xAC, (byte) 0xED};

    private ModelFile() {
    }

    public static final class ModelFormatException extends IOException {
        public ModelFormatException(String message) {
            super(message);
        }
    }

    // ---- snimanje ------------------------------------------------------------------------------------------------

    public static void save(AIModel model, Path path) throws IOException {
        byte[] bytes = toBytes(model);
        // prvo u privremeni fajl, pa zamena - prekinuto snimanje ne ostavlja polovican model
        Path parent = path.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        Files.write(tmp, bytes);
        try {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static byte[] toBytes(AIModel model) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            model.writeState(out);
        }
        byte[] content = payload.toByteArray();
        ByteArrayOutputStream file = new ByteArrayOutputStream(content.length + 64);
        try (DataOutputStream out = new DataOutputStream(file)) {
            out.write(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeLong(content.length);
            out.write(content);
            out.write(sha256(content));
        }
        return file.toByteArray();
    }

    // ---- ucitavanje ----------------------------------------------------------------------------------------------

    public static AIModel load(Path path) throws IOException {
        long size = Files.size(path);
        if (size > MAX_FILE_BYTES) {
            throw new ModelFormatException("Fajl modela je prevelik (" + size + " bajtova): " + path.getFileName());
        }
        return fromBytes(Files.readAllBytes(path), path.getFileName().toString());
    }

    static AIModel fromBytes(byte[] bytes, String name) throws IOException {
        if (bytes.length >= 2 && bytes[0] == JAVA_SERIALIZATION[0] && bytes[1] == JAVA_SERIALIZATION[1]) {
            return loadLegacy(new ByteArrayInputStream(bytes), name);
        }
        if (bytes.length < MAGIC.length + 12 + 32 || !Arrays.equals(Arrays.copyOf(bytes, MAGIC.length), MAGIC)) {
            throw new ModelFormatException("Fajl nije model Papirco/Zorka: " + name);
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes, MAGIC.length, bytes.length - MAGIC.length));
        int version = in.readInt();
        if (version > FORMAT_VERSION) {
            throw new ModelFormatException("Model " + name + " je napravljen novijom verzijom programa (format " + version
                    + ", ovaj program ume do " + FORMAT_VERSION + ") - instaliraj noviju verziju.");
        }
        long length = in.readLong();
        int headerEnd = MAGIC.length + 12;
        if (length < 0 || length != bytes.length - headerEnd - 32L) {
            throw new ModelFormatException("Fajl modela je ostecen ili skracen: " + name);
        }
        byte[] content = Arrays.copyOfRange(bytes, headerEnd, headerEnd + (int) length);
        byte[] stored = Arrays.copyOfRange(bytes, headerEnd + (int) length, bytes.length);
        if (!MessageDigest.isEqual(stored, sha256(content))) {
            throw new ModelFormatException("Kontrolni zbir modela se ne slaze (fajl je ostecen ili menjan): " + name);
        }
        DataInputStream data = new DataInputStream(new ByteArrayInputStream(content));
        AIModel model = AIModel.readState(data, version);
        if (data.available() > 0) {
            throw new ModelFormatException("Visak podataka na kraju modela: " + name);
        }
        return model;
    }

    // Da li fajl koristi stari format (Java serijalizacija) - za prelazak arhive na novi format
    public static boolean isLegacy(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] head = in.readNBytes(2);
            return head.length == 2 && head[0] == JAVA_SERIALIZATION[0] && head[1] == JAVA_SERIALIZATION[1];
        }
    }

    // Klase od kojih je sastavljen stari model - sve ostalo se odbija pre nego sto se napravi
    static final ObjectInputFilter LEGACY_FILTER = ObjectInputFilter.Config.createFilter(
            // izmereno nad svim isporucenim modelima: dubina 4, do ~14.000 referenci, niz do 8.192 - granice su sa
            // velikom rezervom za naucene modele korisnika, ali ne puste fajl da zatrazi gigabajte memorije
            "maxdepth=10;maxrefs=10000000;maxbytes=" + MAX_FILE_BYTES + ";maxarray=16777216;"
                    + "agent.AIModel;agent.Tokenizer;agent.IntentClassifier$Intent;java.lang.Enum;"
                    + "java.util.HashMap;java.util.Map$Entry;java.util.HashSet;java.lang.String;java.lang.Integer;"
                    + "java.lang.Number;java.lang.Boolean;!*");

    private static AIModel loadLegacy(InputStream raw, String name) throws IOException {
        try (ObjectInputStream in = new ObjectInputStream(raw)) {
            in.setObjectInputFilter(LEGACY_FILTER);
            Object o = in.readObject();
            if (!(o instanceof AIModel model)) {
                throw new ModelFormatException("Fajl nije model Papirco/Zorka: " + name);
            }
            return model;
        } catch (ClassNotFoundException | java.io.InvalidClassException e) {
            throw new ModelFormatException("Stari model " + name + " sadrzi nedozvoljene podatke i nije ucitan ("
                    + e.getMessage() + ")");
        }
    }

    // ---- delovi sadrzaja (koristi AIModel.writeState/readState) ------------------------------------------------------

    static void writeString(DataOutputStream out, String s) throws IOException {
        if (s == null) {
            out.writeInt(-1);
            return;
        }
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        if (b.length > MAX_STRING_BYTES) {
            throw new IOException("Predugacak tekst u modelu (" + b.length + " bajtova)");
        }
        out.writeInt(b.length);
        out.write(b);
    }

    static String readString(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n == -1) {
            return null;
        }
        if (n < 0 || n > MAX_STRING_BYTES) {
            throw new ModelFormatException("Neispravna duzina teksta u modelu: " + n);
        }
        return new String(in.readNBytes(n), StandardCharsets.UTF_8);
    }

    static int readCount(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_ENTRIES) {
            throw new ModelFormatException("Neispravan broj stavki u modelu: " + n);
        }
        return n;
    }

    static void writeCounts(DataOutputStream out, Map<String, Integer> map) throws IOException {
        Map<String, Integer> sorted = map == null ? Map.of() : new TreeMap<>(map);
        out.writeInt(sorted.size());
        for (Map.Entry<String, Integer> e : sorted.entrySet()) {
            writeString(out, e.getKey());
            out.writeInt(e.getValue() == null ? 0 : e.getValue());
        }
    }

    static void readCounts(DataInputStream in, Map<String, Integer> into) throws IOException {
        int n = readCount(in);
        for (int i = 0; i < n; i++) {
            into.put(readString(in), in.readInt());
        }
    }

    static void writeStrings(DataOutputStream out, Map<String, String> map) throws IOException {
        Map<String, String> sorted = map == null ? Map.of() : new TreeMap<>(map);
        out.writeInt(sorted.size());
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            writeString(out, e.getKey());
            writeString(out, e.getValue());
        }
    }

    static void readStrings(DataInputStream in, Map<String, String> into) throws IOException {
        int n = readCount(in);
        for (int i = 0; i < n; i++) {
            into.put(readString(in), readString(in));
        }
    }

    static void writeSet(DataOutputStream out, Set<String> set) throws IOException {
        Set<String> sorted = set == null ? Set.of() : new TreeSet<>(set);
        out.writeInt(sorted.size());
        for (String s : sorted) {
            writeString(out, s);
        }
    }

    static void readSet(DataInputStream in, Set<String> into) throws IOException {
        int n = readCount(in);
        for (int i = 0; i < n; i++) {
            into.add(readString(in));
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 nije dostupan", e);
        }
    }
}
