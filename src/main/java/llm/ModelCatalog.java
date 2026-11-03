package llm;

//Sta se preuzima za nove modele - samo sa zvanicnih stranica, uz tacnu velicinu i SHA-256 (fajl koji se ne poklopi se
//odbacuje). Vrednosti su proverene: SHA-256 modela je isti kao X-Linked-ETag na Hugging Face i kao kod vec preuzetih
//fajlova; za llama.cpp izracunat nad zvanicnim arhivom izdanja b12069.
//  llama.cpp (MIT)  - github.com/ggml-org/llama.cpp, izdanje b12069, Windows Vulkan (graficka kartica, a bez nje procesor)
//  Qwen3 (Apache 2.0) - huggingface.co/Qwen/Qwen3-{1.7B,4B,8B}-GGUF
//made by: @seemovitch

public final class ModelCatalog {

    public record Item(String label, String url, long size, String sha256) {
    }

    public static final Item LLAMA_SERVER = new Item("llama.cpp server (b12069, Vulkan)",
            "https://github.com/ggml-org/llama.cpp/releases/download/b12069/llama-b12069-bin-win-vulkan-x64.zip",
            37_554_286L, "e1b1c4e5481fe88e3f49f97908b53bb7699ad8aa3f6332a58f944e7a8f068b33");

    private ModelCatalog() {
    }

    public static Item model(LlmTier tier) {
        return switch (tier) {
            case HUGO_MINI -> new Item("Qwen3-1.7B (Q8_0)",
                    "https://huggingface.co/Qwen/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q8_0.gguf",
                    1_834_426_016L, "061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a");
            case ZORKA_3 -> new Item("Qwen3-4B (Q4_K_M)",
                    "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
                    2_497_280_256L, "7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5");
            case ZORKA_MEGA -> new Item("Qwen3-8B (Q4_K_M)",
                    "https://huggingface.co/Qwen/Qwen3-8B-GGUF/resolve/main/Qwen3-8B-Q4_K_M.gguf",
                    5_027_783_488L, "d98cdcbd03e17ce47681435b5150e34c1417f50b5c0019dd560e4882c5745785");
        };
    }

    // "1,8 GB", "37,6 MB"
    public static String size(long bytes) {
        if (bytes >= 1_000_000_000L) {
            return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9).replace('.', ',');
        }
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6).replace('.', ',');
    }
}
