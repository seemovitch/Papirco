package llm;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 5: preuzimanje modela - nastavak posle prekida, provera SHA-256, otkazivanje, bezbedno raspakivanje, preporuka
class DownloaderTest {

    @TempDir
    Path tmp;

    private HttpServer server;
    private final byte[] data = new byte[3 * 1024 * 1024 + 123];
    private final AtomicInteger cutAfter = new AtomicInteger(-1); // prvi odgovor se prekine posle ovoliko bajtova
    private final AtomicInteger rangeRequests = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        new Random(7).nextBytes(data);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/model.gguf", ex -> {
            String range = ex.getRequestHeaders().getFirst("Range");
            int from = 0;
            if (range != null) {
                rangeRequests.incrementAndGet();
                from = Integer.parseInt(range.replaceAll("bytes=(\\d+)-", "$1"));
                ex.getResponseHeaders().add("Content-Range", "bytes " + from + "-" + (data.length - 1) + "/" + data.length);
                ex.sendResponseHeaders(206, data.length - from);
            } else {
                ex.sendResponseHeaders(200, data.length);
            }
            try (OutputStream out = ex.getResponseBody()) {
                int cut = cutAfter.getAndSet(-1);
                int end = cut >= 0 ? Math.min(data.length, from + cut) : data.length;
                out.write(data, from, end - from);
            } catch (IOException ignored) {
                // klijent je prekinuo
            }
        });
        // polovina, pa 4 s tisine (veza "stala")
        server.createContext("/stall.gguf", ex -> {
            ex.sendResponseHeaders(200, data.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(data, 0, data.length / 2);
                out.flush();
                Thread.sleep(4000);
                out.write(data, data.length / 2, data.length - data.length / 2);
            } catch (IOException | InterruptedException ignored) {
                // klijent je zatvorio vezu
            }
        });
        // sporo ali bez prekida: 20 delova sa pauzom (ukupno duze od dozvoljenog zastoja)
        server.createContext("/drip.gguf", ex -> {
            ex.sendResponseHeaders(200, data.length);
            try (OutputStream out = ex.getResponseBody()) {
                int step = data.length / 20 + 1;
                for (int off = 0; off < data.length; off += step) {
                    out.write(data, off, Math.min(step, data.length - off));
                    out.flush();
                    Thread.sleep(150);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    @Test
    void stalledConnectionIsClosedAndThePartIsKept() throws IOException {
        Path target = tmp.resolve("stall.gguf");
        ModelCatalog.Item it = new ModelCatalog.Item("test", "http://127.0.0.1:" + server.getAddress().getPort() + "/stall.gguf",
                data.length, realSha());
        IOException e = assertThrows(IOException.class, () -> new Downloader(2).download(it, target, null, new AtomicBoolean()));
        assertTrue(e.getMessage().contains("stala"), e.getMessage());
        assertTrue(Files.size(tmp.resolve("stall.gguf.part")) > 0);
    }

    // Greska nadjena pravim preuzimanjem (1,8 GB): ukupno vremensko ogranicenje je prekidalo svako dugo preuzimanje
    @Test
    void slowButSteadyDownloadIsNeverCutOff() throws IOException {
        Path target = tmp.resolve("drip.gguf");
        ModelCatalog.Item it = new ModelCatalog.Item("test", "http://127.0.0.1:" + server.getAddress().getPort() + "/drip.gguf",
                data.length, realSha());
        long t0 = System.nanoTime();
        new Downloader(2).download(it, target, null, new AtomicBoolean());
        assertTrue(System.nanoTime() - t0 > 2_500_000_000L, "trajalo je duze od dozvoljenog zastoja");
        assertArrayEquals(data, Files.readAllBytes(target));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private ModelCatalog.Item item(String sha) {
        return new ModelCatalog.Item("test model", "http://127.0.0.1:" + server.getAddress().getPort() + "/model.gguf", data.length, sha);
    }

    private String realSha() throws IOException {
        Path f = tmp.resolve("ref.bin");
        Files.write(f, data);
        return Downloader.sha256(f);
    }

    @Test
    void downloadIsVerifiedAndOnlyThenGetsItsName() throws IOException {
        Path target = tmp.resolve("models").resolve("hugo-mini.gguf");
        long[] last = {0};
        new Downloader().download(item(realSha()), target, (done, all) -> last[0] = done, new AtomicBoolean());
        assertArrayEquals(data, Files.readAllBytes(target));
        assertEquals(data.length, last[0]);
        assertFalse(Files.exists(target.resolveSibling("hugo-mini.gguf.part")));
    }

    @Test
    void wrongChecksumIsRejectedAndDeleted() throws IOException {
        Path target = tmp.resolve("bad.gguf");
        IOException e = assertThrows(IOException.class,
                () -> new Downloader().download(item("00".repeat(32)), target, null, new AtomicBoolean()));
        assertTrue(e.getMessage().contains("SHA-256"), e.getMessage());
        assertFalse(Files.exists(target));
        assertFalse(Files.exists(tmp.resolve("bad.gguf.part")));
    }

    @Test
    void interruptedDownloadContinuesWhereItStopped() throws IOException {
        Path target = tmp.resolve("resume.gguf");
        cutAfter.set(1024 * 1024);
        // prvi pokusaj: server prekine posle 1 MB -> nepotpun fajl, .part ostaje
        assertThrows(IOException.class, () -> new Downloader().download(item(realSha()), target, null, new AtomicBoolean()));
        assertEquals(1024 * 1024, Files.size(tmp.resolve("resume.gguf.part")));
        // drugi pokusaj trazi samo ostatak (Range) i dobija ispravan fajl
        new Downloader().download(item(realSha()), target, null, new AtomicBoolean());
        assertEquals(1, rangeRequests.get());
        assertArrayEquals(data, Files.readAllBytes(target));
    }

    @Test
    void cancelStopsAndKeepsThePartForLater() throws IOException {
        Path target = tmp.resolve("cancel.gguf");
        AtomicBoolean cancel = new AtomicBoolean();
        assertThrows(CancellationException.class, () -> new Downloader().download(item(realSha()), target,
                (done, all) -> cancel.set(true), cancel));
        assertFalse(Files.exists(target));
        assertTrue(Files.exists(tmp.resolve("cancel.gguf.part")));
    }

    @Test
    void archiveCannotWriteOutsideItsFolder() throws IOException {
        Path good = tmp.resolve("good.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(good))) {
            z.putNextEntry(new ZipEntry("llama-server.exe"));
            z.write(new byte[]{1, 2, 3});
            z.putNextEntry(new ZipEntry("sub/ggml.dll"));
            z.write(new byte[]{4});
        }
        Path dir = tmp.resolve("llm");
        Downloader.unzip(good, dir);
        assertTrue(Files.exists(dir.resolve("llama-server.exe")) && Files.exists(dir.resolve("sub/ggml.dll")));

        Path evil = tmp.resolve("evil.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(evil))) {
            z.putNextEntry(new ZipEntry("../izvan.txt"));
            z.write(new byte[]{9});
        }
        assertThrows(IOException.class, () -> Downloader.unzip(evil, dir));
        assertFalse(Files.exists(tmp.resolve("izvan.txt")));
    }

    @Test
    void hardwareRecommendation() {
        List<Hardware.Gpu> gpus = Hardware.parseDevices("Available devices:\n  Vulkan0: NVIDIA GeForce RTX 3060 Ti (8238 MiB, 7466 MiB free)\n");
        assertEquals(1, gpus.size());
        assertEquals("NVIDIA GeForce RTX 3060 Ti", gpus.get(0).name());
        assertEquals(LlmTier.ZORKA_MEGA, Hardware.recommend(new Hardware.Info(16 * 1024, gpus, true)));
        assertEquals(LlmTier.ZORKA_3, Hardware.recommend(new Hardware.Info(16 * 1024,
                List.of(new Hardware.Gpu("GTX 1650", 4096, 3900)), true)));
        assertEquals(LlmTier.HUGO_MINI, Hardware.recommend(new Hardware.Info(16 * 1024, List.of(), true)));
        assertNull(Hardware.recommend(new Hardware.Info(2 * 1024, List.of(), true)));
        assertEquals("16 GB RAM, NVIDIA GeForce RTX 3060 Ti (8 GB)", Hardware.describe(new Hardware.Info(16 * 1024, gpus, true)));
        assertEquals("8 GB RAM, bez grafičke kartice", Hardware.describe(new Hardware.Info(8 * 1024, List.of(), true)));
    }

    // Kad su modeli vec preuzeti na ovom racunaru (folder llm/), njihov SHA-256 mora biti onaj iz kataloga
    @Test
    void catalogChecksumsMatchDownloadedModels() throws IOException {
        int checked = 0;
        for (LlmTier t : LlmTier.values()) {
            Path f = Path.of("llm", "models", t.fileName());
            if (Files.isRegularFile(f) && Files.size(f) == ModelCatalog.model(t).size()) {
                assertEquals(ModelCatalog.model(t).sha256(), Downloader.sha256(f), t.displayName());
                checked++;
            }
        }
        Assumptions.assumeTrue(checked > 0, "nijedan model nije preuzet na ovom racunaru");
    }
}
