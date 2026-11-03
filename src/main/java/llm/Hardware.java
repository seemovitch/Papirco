package llm;

//Koji novi model odgovara ovom racunaru: RAM (iz JVM-a) i graficke kartice (llama-server --list-devices, Vulkan - radi
//za NVIDIA, AMD i Intel). Preporuka po izmerenom (vidi README 7m): MEGA (Qwen3 8B) zauzima ~5,4 GB graficke memorije i bez
//kartice je desetinama puta sporija; Zorka 3.0 (4B) ~3 GB; Hugo mini (1.7B) radi i samo na procesoru.
//made by: @seemovitch

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Hardware {

    public record Gpu(String name, long totalMiB, long freeMiB) {
    }

    public record Info(long ramMiB, List<Gpu> gpus, boolean gpusKnown) {
        public long bestVramMiB() {
            return gpus.stream().mapToLong(Gpu::totalMiB).max().orElse(0);
        }
    }

    static final long MEGA_VRAM_MIB = 7000;
    static final long ZORKA3_VRAM_MIB = 3500;

    // "  Vulkan0: NVIDIA GeForce RTX 3060 Ti (8238 MiB, 7466 MiB free)"
    private static final Pattern DEVICE = Pattern.compile("^\\s*\\w+\\d+:\\s+(.+?)\\s+\\((\\d+) MiB, (\\d+) MiB free\\)\\s*$");

    private Hardware() {
    }

    public static Info detect(LlmServer server) {
        long ram = 0;
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            ram = os.getTotalMemorySize() / (1024 * 1024);
        }
        if (!Files.isRegularFile(server.executable())) {
            return new Info(ram, List.of(), false);
        }
        try {
            Process p = new ProcessBuilder(server.executable().toAbsolutePath().toString(), "--list-devices")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
            return new Info(ram, parseDevices(out), true);
        } catch (IOException e) {
            return new Info(ram, List.of(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Info(ram, List.of(), false);
        }
    }

    static List<Gpu> parseDevices(String output) {
        List<Gpu> gpus = new ArrayList<>();
        for (String line : output.split("\\R")) {
            Matcher m = DEVICE.matcher(line);
            if (m.matches()) {
                gpus.add(new Gpu(m.group(1), Long.parseLong(m.group(2)), Long.parseLong(m.group(3))));
            }
        }
        return gpus;
    }

    // Najjaci model koji ce na ovom racunaru raditi brzo (null - ni Hugo mini, premalo RAM-a)
    public static LlmTier recommend(Info info) {
        long vram = info.bestVramMiB();
        if (vram >= MEGA_VRAM_MIB && info.ramMiB() >= 8 * 1024) {
            return LlmTier.ZORKA_MEGA;
        }
        if (vram >= ZORKA3_VRAM_MIB && info.ramMiB() >= 6 * 1024) {
            return LlmTier.ZORKA_3;
        }
        return info.ramMiB() == 0 || info.ramMiB() >= 4 * 1024 ? LlmTier.HUGO_MINI : null;
    }

    // "16 GB RAM, NVIDIA GeForce RTX 3060 Ti (8 GB)" / "8 GB RAM, bez grafičke kartice"
    public static String describe(Info info) {
        String ram = info.ramMiB() > 0 ? Math.round(info.ramMiB() / 1024.0) + " GB RAM" : "RAM nepoznat";
        if (!info.gpusKnown()) {
            return ram;
        }
        if (info.gpus().isEmpty()) {
            return ram + ", bez grafičke kartice";
        }
        Gpu g = info.gpus().stream().max(java.util.Comparator.comparingLong(Gpu::totalMiB)).get();
        return ram + ", " + g.name() + " (" + Math.round(g.totalMiB() / 1024.0) + " GB)";
    }
}
