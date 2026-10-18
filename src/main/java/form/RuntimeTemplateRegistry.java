package form;

//Sabloni ucitani iz TemplateArchive (korisnicki napravljeni u Uredjivacu sablona) tokom TRENUTNE sesije - za
//razliku od DocxFormTemplates.BY_FILE/PdfTemplateFields (ugradjeni u kod, uvek poznati), ovi su poznati SAMO
//dok je aplikacija pokrenuta i SAMO za fajl koji je upravo ucitan preko AppWindow.loadCustomTemplate. Filler
//(fillDocxBytes/fillPdfBytes) i AppWindow.loadFormFile prvo pitaju ugradjene mape, a ako tu nema odgovora,
//pitaju OVU registraciju - isti kljuc (naziv ekstrahovanog privremenog fajla) koji se koristi na oba mesta.
//made by: @seemovitch

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class RuntimeTemplateRegistry {

    private static final Map<String, DocxFormTemplates.Definition> DOCX_BY_FILE = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, String>> PDF_FIELDS_BY_FILE = new ConcurrentHashMap<>();
    private static final Map<String, java.util.List<String>> NICKNAMES_BY_FILE = new ConcurrentHashMap<>();

    private RuntimeTemplateRegistry() {
    }

    public static void registerDocx(String fileName, DocxFormTemplates.Definition definition, java.util.List<String> nicknames) {
        DOCX_BY_FILE.put(key(fileName), definition);
        NICKNAMES_BY_FILE.put(key(fileName), nicknames);
    }

    public static DocxFormTemplates.Definition docxFor(String fileName) {
        return fileName == null ? null : DOCX_BY_FILE.get(key(fileName));
    }

    // labelToAcroName = prijateljski naziv -> stvarno ime AcroForm polja (vidi CustomTemplateCodec.PdfField)
    public static void registerPdf(String fileName, Map<String, String> labelToAcroName, Map<String, String> specsByLabel, java.util.List<String> nicknames) {
        PDF_FIELDS_BY_FILE.put(key(fileName), labelToAcroName);
        SPECS_BY_FILE.put(key(fileName), specsByLabel);
        NICKNAMES_BY_FILE.put(key(fileName), nicknames);
    }

    public static Map<String, String> pdfFieldsFor(String fileName) {
        return fileName == null ? Map.of() : PDF_FIELDS_BY_FILE.getOrDefault(key(fileName), Map.of());
    }

    private static final Map<String, Map<String, String>> SPECS_BY_FILE = new ConcurrentHashMap<>();

    public static Map<String, String> specsFor(String fileName) {
        if (fileName == null) {
            return Map.of();
        }
        DocxFormTemplates.Definition def = docxFor(fileName);
        if (def != null) {
            return def.specs();
        }
        return SPECS_BY_FILE.getOrDefault(key(fileName), Map.of());
    }

    public static java.util.List<String> nicknamesFor(String fileName) {
        return fileName == null ? java.util.List.of() : NICKNAMES_BY_FILE.getOrDefault(key(fileName), java.util.List.of());
    }

    // Sve registrovane nadimke, za prepoznavanje naziva sablona iz cet poruke (vidi AppWindow.bundledFormMentioned)
    public static Map<String, java.util.List<String>> allNicknames() {
        return Map.copyOf(NICKNAMES_BY_FILE);
    }

    private static String key(String fileName) {
        return fileName.toLowerCase(Locale.ROOT);
    }
}
