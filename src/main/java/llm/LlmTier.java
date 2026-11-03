package llm;

//Novi modeli zasnovani na Qwen-u (Apache 2.0): isti Zorka 2.0 motor + lokalni jezicki model koji razume slobodno
//napisana pitanja i pretvara ih u komandu za tabelu (vidi TableCommand). Racuna uvek Papirco, nikad jezicki model.
//Fajl modela (.gguf) se cuva u llm/models/ pod nazivom iz tabele ispod (folder llm je pored programa, a u
//instaliranoj aplikaciji u %LOCALAPPDATA%\Papirco\llm - vidi utils.AppPaths).
//made by: @seemovitch

import java.util.Locale;

public enum LlmTier {

    // documents: sazetak i pitanja o tekstu Word/PDF dokumenta (Zorka 3.0, vidi DocumentAssistant)
    // advanced: slozeni zahtevi, poredjenje vise fajlova, pisanje teksta iz podataka (Zorka MEGA, vidi MegaAssistant)
    HUGO_MINI("Hugo mini", "hugo-mini.gguf", "Qwen3 1.7B (ili 0.6B)", 4, 4096, false, false),
    ZORKA_3("Zorka 3.0", "zorka-3.0.gguf", "Qwen3 4B", 8, 8192, true, false),
    ZORKA_MEGA("Zorka MEGA", "zorka-mega.gguf", "Qwen3 8B", 16, 8192, true, true);

    private final String displayName;
    private final String fileName;
    private final String baseModel;
    private final int minRamGb;
    private final int contextTokens;
    private final boolean documents;
    private final boolean advanced;

    LlmTier(String displayName, String fileName, String baseModel, int minRamGb, int contextTokens, boolean documents,
            boolean advanced) {
        this.displayName = displayName;
        this.fileName = fileName;
        this.baseModel = baseModel;
        this.minRamGb = minRamGb;
        this.contextTokens = contextTokens;
        this.documents = documents;
        this.advanced = advanced;
    }

    public boolean advanced() {
        return advanced;
    }

    public boolean documents() {
        return documents;
    }

    public String displayName() {
        return displayName;
    }

    public String fileName() {
        return fileName;
    }

    public String baseModel() {
        return baseModel;
    }

    public int minRamGb() {
        return minRamGb;
    }

    public int contextTokens() {
        return contextTokens;
    }

    // Naziv u meniju modela: "Hugo mini (Qwen, 4 GB RAM)"
    public String menuLabel() {
        return displayName + " (Qwen, " + minRamGb + " GB RAM)";
    }

    // Prepoznaje i naziv i oznaku iz menija; null za klasicne modele (Zorka 1.0 - 2.0)
    public static LlmTier fromName(String name) {
        if (name == null) {
            return null;
        }
        String n = name.trim().toLowerCase(Locale.ROOT);
        for (LlmTier t : values()) {
            if (n.equals(t.displayName.toLowerCase(Locale.ROOT)) || n.equals(t.menuLabel().toLowerCase(Locale.ROOT))) {
                return t;
            }
        }
        return null;
    }
}
