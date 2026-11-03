package llm;

import com.sun.net.httpserver.HttpServer;
import model.DocumentData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Faza 1 (Qwen): ceo put pitanje -> lazni llama.cpp server (isti HTTP oblik) -> komanda -> tacan odgovor
class LlmAssistantTest {

    @TempDir
    Path tmp;

    private HttpServer fake;
    private final Deque<String> replies = new ConcurrentLinkedDeque<>();
    private final List<String> requests = new ArrayList<>();

    @BeforeEach
    void startFakeServer() throws IOException {
        fake = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fake.createContext("/health", ex -> send(ex, 200, "{\"status\":\"ok\"}"));
        fake.createContext("/v1/chat/completions", ex -> {
            synchronized (requests) {
                requests.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            }
            String content = replies.isEmpty() ? "{\"operacija\":\"nepoznato\"}" : replies.poll();
            send(ex, 200, Json.write(Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant", "content", content))))));
        });
        fake.start();
        System.setProperty("papirco.llm.url", "http://127.0.0.1:" + fake.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        System.clearProperty("papirco.llm.url");
        fake.stop(0);
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(b);
        }
    }

    private LlmAssistant assistant() throws IOException {
        LlmServer server = new LlmServer(tmp);
        server.start(LlmTier.HUGO_MINI);
        return new LlmAssistant(server, new LlmClient(Duration.ofSeconds(5)));
    }

    private static DocumentData data() {
        return new DocumentData(List.of(CommandExecutorTest.employees()), "");
    }

    @Test
    void questionBecomesCommandAndPapircoComputesTheAnswer() throws IOException {
        replies.add("{\"operacija\":\"prosek\",\"kolona\":\"Plata\",\"uslovi\":[{\"kolona\":\"Grad\",\"odnos\":\"=\","
                + "\"vrednost\":\"Beograd\"}],\"grupisi_po\":\"\",\"redosled\":\"\",\"limit\":0}");
        LlmAssistant.Result r = assistant().answer(data(), "kolko u proseku zaradjuju ljudi iz bg-a");
        assertNotNull(r);
        assertTrue(r.answer().text().contains("90.000"), r.answer().text());

        String request = requests.get(0);
        // kolone zakljucane semom, iskljuceno razmisljanje, opis tabele i primeri u uputstvu
        assertTrue(request.contains("\"json_schema\""), request);
        assertTrue(request.contains("\"enum\":[\"\",\"Ime\",\"Grad\",\"Plata\",\"Godine\"]"), request);
        assertTrue(request.contains("\"enable_thinking\":false"), request);
        assertTrue(request.contains("Plata (broj)") && request.contains("Grad (tekst)"), request);
        assertTrue(request.contains("/no_think"), request);
    }

    @Test
    void badAnswerIsRetriedOnceWithTheReason() throws IOException {
        replies.add("ovo nije json");
        replies.add("{\"operacija\":\"broj\",\"kolona\":\"\",\"uslovi\":[],\"grupisi_po\":\"Grad\",\"redosled\":\"\",\"limit\":0}");
        LlmAssistant.Result r = assistant().answer(data(), "kolko ih ima po gradovima");
        assertNotNull(r);
        assertTrue(r.answer().text().contains("Beograd: 3"), r.answer().text());
        assertEquals(2, requests.size());
        assertTrue(requests.get(1).contains("Prethodna komanda nije dobra"), requests.get(1));
    }

    @Test
    void notUnderstoodOrTwiceWrongGivesNoAnswer() throws IOException {
        replies.add("{\"operacija\":\"nepoznato\",\"kolona\":\"\",\"uslovi\":[],\"grupisi_po\":\"\",\"redosled\":\"\",\"limit\":0}");
        assertNull(assistant().answer(data(), "napiši mi pesmu"));
        replies.add("{\"operacija\":\"prosek\",\"kolona\":\"Ime\",\"uslovi\":[]}");
        replies.add("{\"operacija\":\"prosek\",\"kolona\":\"Visina\",\"uslovi\":[]}");
        // "Ime" nije brojcana kolona (drugi pokusaj dobija razlog), pa nepostojeca kolona -> nema odgovora, ne izmisljen broj
        assertNull(assistant().answer(data(), "prosek imena"));
        assertTrue(requests.get(2).contains("nije brojčana"), requests.get(2));
    }

    @Test
    void serverThatIsNotRunningIsAnErrorNotAWrongAnswer() {
        System.clearProperty("papirco.llm.url");
        LlmServer server = new LlmServer(tmp);
        assertFalse(server.available(LlmTier.ZORKA_3));
        String missing = server.missingDescription(LlmTier.ZORKA_3);
        assertTrue(missing.contains("llama-server") && missing.contains("zorka-3.0.gguf"), missing);
        assertThrows(IOException.class, () -> server.start(LlmTier.ZORKA_3));
        LlmAssistant a = new LlmAssistant(server, new LlmClient(Duration.ofSeconds(1)));
        assertThrows(IOException.class, () -> a.answer(data(), "prosek plata"));
    }

    @Test
    void rewriteForZorkaKeepsTheActionAndSeesTheFormFields() throws IOException {
        replies.add("{\"akcija\":\"pitanje\",\"zahtev\":\"Kolika je prosečna Plata za Beograd?\"}");
        LlmAssistant.Rewrite rw = assistant().rewrite(data(), null, null, "kolko zaradjuju u bg");
        assertEquals("pitanje", rw.action());
        assertEquals("Kolika je prosečna Plata za Beograd?", rw.request());
        assertFalse(rw.unknown());
        assertTrue(requests.get(0).contains("Grad (tekst), sve vrednosti: Beograd, Novi Sad, Niš"), requests.get(0));

        replies.add("{\"akcija\":\"popuni_obrazac\",\"zahtev\":\"Popuni uplatnicu sa sledećim podacima: Uplatilac = Ana\"}");
        LlmAssistant.Rewrite form = assistant().rewrite(data(), "Nalog za uplatu", List.of("Uplatilac", "Iznos"), "popuni za anu");
        assertEquals("popuni_obrazac", form.action());
        assertTrue(requests.get(1).contains("Učitan obrazac: Nalog za uplatu, polja: Uplatilac, Iznos"), requests.get(1));

        replies.add("{\"akcija\":\"nepoznato\",\"zahtev\":\"\"}");
        assertTrue(assistant().rewrite(data(), null, null, "napravi kafu").unknown());
    }

    @Test
    void tierNamesAndMenuLabels() {
        assertEquals(LlmTier.HUGO_MINI, LlmTier.fromName("Hugo mini"));
        assertEquals(LlmTier.ZORKA_MEGA, LlmTier.fromName(LlmTier.ZORKA_MEGA.menuLabel()));
        assertNull(LlmTier.fromName("Zorka 2.0"));
    }
}
