package llm;

//Preuzimanje llama.cpp servera i Qwen modela iz aplikacije:
//  - fajl se skida u <ime>.part; prekinuto preuzimanje se nastavlja od mesta gde je stalo (HTTP Range)
//  - posle preuzimanja se proveravaju tacna velicina i SHA-256 (ModelCatalog) - neispravan fajl se brise, nikad se ne
//    koristi; tek ispravan dobija pravo ime
//  - otkazivanje (cancel) zaustavlja preuzimanje, a .part ostaje za nastavak
//  - arhiva llama.cpp se raspakuje u folder llm/ uz zastitu od putanja koje bi izasle iz foldera ("../")
//made by: @seemovitch

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class Downloader {

    // napredak: koliko je preuzeto od ukupno (bajtovi), za traku napretka
    public interface Progress {
        void update(long done, long total);
    }

    // koliko sekundi bez ijednog bajta znaci da je veza stala
    private final int stallSeconds;

    public Downloader() {
        this(60);
    }

    Downloader(int stallSeconds) {
        this.stallSeconds = stallSeconds;
    }

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    public void download(ModelCatalog.Item item, Path target, Progress progress, AtomicBoolean cancel) throws IOException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path part = target.resolveSibling(target.getFileName() + ".part");
        long have = Files.exists(part) ? Files.size(part) : 0;
        if (have > item.size()) {
            Files.delete(part);
            have = 0;
        }
        if (have < item.size()) {
            // bez ukupnog vremenskog ogranicenja: HttpRequest.timeout vazi i za citanje tela, pa bi prekinuo svako preuzimanje
            // duze od tog vremena (izmereno: 1,8 GB prekinuto posle 2 min); zastoj mreze hvata STALL_SECONDS ispod
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(item.url())).GET();
            if (have > 0) {
                req.header("Range", "bytes=" + have + "-");
            }
            HttpResponse<InputStream> r;
            try {
                r = http.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("preuzimanje je prekinuto", e);
            }
            boolean resumed = r.statusCode() == 206;
            if (r.statusCode() != 200 && !resumed) {
                r.body().close();
                throw new IOException("server je vratio " + r.statusCode() + " za " + item.label());
            }
            if (!resumed) {
                have = 0; // server ne podrzava nastavak - krece se iznova
            }
            InputStream body = r.body();
            // zastoj: ako STALL_SECONDS ne stigne nijedan bajt, veza se zatvara (citanje tada baci gresku, .part ostaje)
            java.util.concurrent.atomic.AtomicLong lastByte = new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
            java.util.concurrent.atomic.AtomicBoolean stalled = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.concurrent.ScheduledExecutorService watchdog = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(t -> {
                Thread th = new Thread(t, "papirco-download-watchdog");
                th.setDaemon(true);
                return th;
            });
            watchdog.scheduleAtFixedRate(() -> {
                if (System.nanoTime() - lastByte.get() > Duration.ofSeconds(stallSeconds).toNanos()) {
                    stalled.set(true);
                    try {
                        body.close();
                    } catch (IOException ignored) {
                        // zatvaranje je samo da se citanje probudi
                    }
                }
            }, 1, 1, java.util.concurrent.TimeUnit.SECONDS);
            try (InputStream in = body;
                 OutputStream out = Files.newOutputStream(part, StandardOpenOption.CREATE,
                         resumed ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING)) {
                byte[] buf = new byte[1 << 16];
                long done = have;
                long lastReport = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    lastByte.set(System.nanoTime());
                    if (cancel != null && cancel.get()) {
                        throw new CancellationException("preuzimanje otkazano");
                    }
                    out.write(buf, 0, n);
                    done += n;
                    if (progress != null && done - lastReport >= (1 << 20)) {
                        progress.update(done, item.size());
                        lastReport = done;
                    }
                }
            } catch (IOException e) {
                if (stalled.get()) {
                    throw new IOException(item.label() + ": veza je stala (" + stallSeconds + " s bez podataka) - pokušaj ponovo, "
                            + "preuzimanje se nastavlja od istog mesta", e);
                }
                throw new IOException(item.label() + ": preuzimanje je prekinuto (" + e.getMessage() + ") - pokušaj ponovo, "
                        + "nastavlja se od istog mesta", e);
            } finally {
                watchdog.shutdownNow();
            }
        }
        long size = Files.size(part);
        if (size != item.size()) {
            throw new IOException(item.label() + ": preuzeto " + size + " od " + item.size() + " bajtova - pokušaj ponovo");
        }
        if (progress != null) {
            progress.update(size, item.size());
        }
        String sha = sha256(part);
        if (!sha.equalsIgnoreCase(item.sha256())) {
            Files.deleteIfExists(part);
            throw new IOException(item.label() + ": fajl nije ispravan (SHA-256 se ne poklapa) - obrisan je, pokušaj ponovo");
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    static String sha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    md.update(buf, 0, n);
                }
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    // Raspakuje zip u folder; unos koji bi izasao iz foldera ("../x", apsolutna putanja) se odbija
    public static void unzip(Path zip, Path dir) throws IOException {
        Path root = dir.toAbsolutePath().normalize();
        Files.createDirectories(root);
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                Path out = root.resolve(e.getName()).normalize();
                if (!out.startsWith(root)) {
                    throw new IOException("neispravna putanja u arhivi: " + e.getName());
                }
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // Sve sto nedostaje za dati model: llama.cpp server (arhiva -> raspakovano u llm/) i .gguf model
    // includeModel=false: samo server (posle njega prozor proveri racunar pre velikog preuzimanja)
    public void install(LlmServer server, LlmTier tier, Progress progress, AtomicBoolean cancel, java.util.function.Consumer<String> status,
                        boolean includeModel) throws IOException {
        if (!Files.isRegularFile(server.executable())) {
            status.accept("Preuzimam " + ModelCatalog.LLAMA_SERVER.label() + " (" + ModelCatalog.size(ModelCatalog.LLAMA_SERVER.size()) + ")…");
            Path zip = server.directory().resolve("llama-server.zip");
            download(ModelCatalog.LLAMA_SERVER, zip, progress, cancel);
            unzip(zip, server.directory());
            Files.deleteIfExists(zip);
        }
        if (includeModel && !Files.isRegularFile(server.modelFile(tier))) {
            ModelCatalog.Item model = ModelCatalog.model(tier);
            status.accept("Preuzimam " + tier.displayName() + " - " + model.label() + " (" + ModelCatalog.size(model.size()) + ")…");
            download(model, server.modelFile(tier), progress, cancel);
        }
    }
}
