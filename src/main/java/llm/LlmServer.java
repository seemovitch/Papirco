package llm;

//Pokrece i gasi lokalni llama.cpp server (llama-server, MIT licenca) sa izabranim Qwen modelom (.gguf, Apache 2.0).
//Sve radi na ovom racunaru: server slusa samo na 127.0.0.1, na slobodnom portu, i gasi se kad se Papirco zatvori.
//
//Fajlovi (folder llm/ pored projekta, odnosno %LOCALAPPDATA%\Papirco\llm u instaliranoj aplikaciji):
//  llm/llama-server.exe (+ njegovi .dll fajlovi iz istog arhiva)
//  llm/models/hugo-mini.gguf, zorka-3.0.gguf, zorka-mega.gguf  (vidi LlmTier)
//Za razvoj moze i vec pokrenut server: PAPIRCO_LLM_URL=http://127.0.0.1:8080 (promenljiva okruzenja ili
//-Dpapirco.llm.url=...) - tada se nista ne pokrece, samo se koristi taj server.
//made by: @seemovitch

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class LlmServer {

    // Prvo ucitavanje velikog modela sa sporog diska ume da potraje
    static final Duration START_TIMEOUT = Duration.ofMinutes(5);

    private final Path dir;
    private Process process;
    private LlmTier runningTier;
    private String baseUrl;
    private Thread shutdownHook;

    public LlmServer() {
        this(utils.AppPaths.of("llm"));
    }

    public LlmServer(Path dir) {
        this.dir = dir;
    }

    public Path directory() {
        return dir;
    }

    public Path executable() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        return dir.resolve(windows ? "llama-server.exe" : "llama-server");
    }

    public Path modelFile(LlmTier tier) {
        return dir.resolve("models").resolve(tier.fileName());
    }

    public static boolean externalServerConfigured() {
        return externalUrl() != null;
    }

    static String externalUrl() {
        String url = System.getProperty("papirco.llm.url");
        if (url == null || url.isBlank()) {
            url = System.getenv("PAPIRCO_LLM_URL");
        }
        return url == null || url.isBlank() ? null : url.trim().replaceAll("/+$", "");
    }

    public boolean available(LlmTier tier) {
        return externalUrl() != null || Files.isRegularFile(executable()) && Files.isRegularFile(modelFile(tier));
    }

    // Sta nedostaje i gde treba da stoji (poruka za korisnika)
    public String missingDescription(LlmTier tier) {
        List<String> missing = new ArrayList<>();
        if (!Files.isRegularFile(executable())) {
            missing.add("llama.cpp server: " + executable() + " (sa GitHub stranice ggml-org/llama.cpp, odeljak Releases: "
                    + "arhiva „llama-…-bin-win-vulkan-x64.zip” - koristi grafičku karticu kad je ima (NVIDIA, AMD, Intel), inače procesor - raspakuj ceo sadržaj u " + dir + ")");
        }
        if (!Files.isRegularFile(modelFile(tier))) {
            missing.add("model: " + modelFile(tier) + " (" + tier.baseModel() + " u GGUF formatu, npr. Q4_K_M, sa Hugging Face "
                    + "stranice Qwen - sačuvaj ga pod tačno ovim imenom; licenca mora biti Apache 2.0)");
        }
        return tier.displayName() + " još nije instaliran. Nedostaje:\n• " + String.join("\n• ", missing);
    }

    public synchronized boolean running(LlmTier tier) {
        return baseUrl != null && tier == runningTier && (process == null || process.isAlive());
    }

    public synchronized String baseUrl() {
        return baseUrl;
    }

    // Pokrece server za dati model (gasi prethodni ako je bio drugi) i ceka da ucita model; vraca adresu servera
    public synchronized String start(LlmTier tier) throws IOException {
        if (running(tier)) {
            return baseUrl;
        }
        stop();
        String external = externalUrl();
        if (external != null) {
            waitUntilHealthy(external, null);
            baseUrl = external;
            runningTier = tier;
            return baseUrl;
        }
        if (!available(tier)) {
            throw new IOException(missingDescription(tier));
        }
        int port = freePort();
        Path log = utils.AppPaths.of("logs").resolve("llama-server.log");
        Files.createDirectories(log.getParent());
        // apsolutne putanje: server radi u folderu llm/, pa bi relativna putanja modela pokazivala na pogresno mesto
        List<String> cmd = new ArrayList<>(List.of(executable().toAbsolutePath().toString(),
                "-m", modelFile(tier).toAbsolutePath().toString(),
                "--host", "127.0.0.1", "--port", String.valueOf(port),
                "-c", String.valueOf(tier.contextTokens()),
                "--jinja"));
        ProcessBuilder pb = new ProcessBuilder(cmd)
                .directory(dir.toAbsolutePath().toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.to(log.toFile()));
        process = pb.start();
        if (shutdownHook == null) {
            shutdownHook = new Thread(this::stop, "papirco-llm-stop");
            Runtime.getRuntime().addShutdownHook(shutdownHook);
        }
        String url = "http://127.0.0.1:" + port;
        try {
            waitUntilHealthy(url, process);
        } catch (IOException e) {
            stop();
            throw new IOException(e.getMessage() + " - detalji u " + log, e);
        }
        baseUrl = url;
        runningTier = tier;
        utils.AppLog.info("Qwen server pokrenut: " + tier.displayName() + " na " + url);
        return baseUrl;
    }

    // Brzina modela (reci/tokena u sekundi) iz kratkog probnog zahteva - posle pokretanja, da korisnik zna da li model
    // radi na grafickoj kartici. Izmereno (Qwen3 8B): RTX 3060 Ti ~65 tok/s, samo procesor (Ryzen 5 3500X) ~3,7 tok/s.
    // null kad brzina nije poznata
    public Double measureSpeed() {
        String url = baseUrl();
        if (url == null) {
            return null;
        }
        String body = "{\"model\":\"papirco\",\"messages\":[{\"role\":\"user\",\"content\":\"Napiši jednu kratku rečenicu o Beogradu. /no_think\"}],"
                + "\"temperature\":0,\"max_tokens\":24,\"chat_template_kwargs\":{\"enable_thinking\":false}}";
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url + "/v1/chat/completions"))
                    .timeout(Duration.ofSeconds(120)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            java.util.Map<String, Object> timings = Json.asMap(Json.asMap(Json.parse(r.body())).get("timings"));
            Object tps = timings == null ? null : timings.get("predicted_per_second");
            return tps instanceof Number n ? n.doubleValue() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    public synchronized void stop() {
        if (process != null) {
            process.destroy();
            try {
                if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            }
            process = null;
        }
        baseUrl = null;
        runningTier = null;
    }

    // llama-server odgovara na /health sa 503 dok ucitava model, pa 200 kad je spreman
    static void waitUntilHealthy(String url, Process proc) throws IOException {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        // spoljni (vec pokrenut) server se ne ceka 5 minuta
        long deadline = System.nanoTime() + (proc == null ? Duration.ofSeconds(10) : START_TIMEOUT).toNanos();
        String last = "nema odgovora";
        while (System.nanoTime() < deadline) {
            if (proc != null && !proc.isAlive()) {
                throw new IOException("llama.cpp server se ugasio pri pokretanju (izlazni kod " + proc.exitValue() + ")");
            }
            try {
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url + "/health"))
                        .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (r.statusCode() == 200) {
                    return;
                }
                last = "status " + r.statusCode();
            } catch (IOException e) {
                last = e.getClass().getSimpleName();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("prekinuto čekanje na llama.cpp server", e);
            }
            try {
                Thread.sleep(proc == null ? 200 : 500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("prekinuto čekanje na llama.cpp server", e);
            }
        }
        throw new IOException("llama.cpp server nije spreman (" + last + ") na " + url);
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }
}
