package form;

//Poznati PDF sabloni ciji AcroForm/XFA polja imaju besmislena imena (npr. "Z3[0]") - ovde se svakom polju
//dodeljuje citljiva labela (isto sto bi pisalo pored praznine u .docx sablonu), da bi model mogao da poveze
//polje sa kolonom podataka (model.matchField) i da bi Filler znao u koje stvarno polje da upise vrednost
//made by: @seemovitch

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PdfTemplateFields {

    private static final Map<String, Map<String, String>> BY_FILE_NAME = new LinkedHashMap<>();

    static {
        // Nalog za uplatu (Obrazac br. 1) - raspored polja utvrdjen po polozaju svakog polja na stranici
        String page = "topmostSubform[0].Page1[0].";
        Map<String, String> nalog = new LinkedHashMap<>();
        nalog.put("uplatilac", page + "Z3[0]");
        nalog.put("svrha uplate", page + "Z3[1]");
        nalog.put("primalac", page + "Z3[2]");
        nalog.put("šifra plaćanja", page + "Z3[3]");
        nalog.put("valuta", page + "Z3[4]");
        nalog.put("iznos", page + "Z3[5]");
        nalog.put("račun primaoca", page + "Z3[6]");
        nalog.put("model", page + "Z3[7]");
        nalog.put("poziv na broj", page + "Z3[10]");
        nalog.put("mesto i datum prijema", page + "Z3[8]");
        nalog.put("potpis uplatioca", page + "Z3[9]");
        // Na formularu pise "datum valute", ali labela sa recju "valute" bi pogresno poklopila kolonu "Valuta"
        // (RSD bi zavrsio u polju za datum) - zato se koristi "datum placanja"
        nalog.put("datum plaćanja", page + "Z4[0]");
        BY_FILE_NAME.put("nalog_za_uplatu.pdf", nalog);
    }

    // Polja koja se SASTAVLJAJU iz vise kolona baze ({Kolona} = vrednost te kolone, \n = novi red). Red bez ijedne
    // pronadjene kolone se izostavlja; ako nista ne uspe, model pada na obicno poklapanje po labeli.
    private static final Map<String, Map<String, String>> SPECS_BY_FILE_NAME = new LinkedHashMap<>();

    static {
        Map<String, String> nalog = new LinkedHashMap<>();
        nalog.put("uplatilac", "{Ime uplatioca} {Prezime uplatioca}\n{Adresa uplatioca}");
        nalog.put("primalac", "{Naziv primaoca}\n{Adresa primaoca}, {Poštanski broj} {Mesto primaoca}");
        nalog.put("mesto i datum prijema", "{Mesto uplate}, {Datum uplate}");
        nalog.put("datum plaćanja", "{Datum uplate}");
        // "|novac" = srpski format iznosa (5000 -> 5.000,00)
        nalog.put("iznos", "{Iznos|novac}");
        SPECS_BY_FILE_NAME.put("nalog_za_uplatu.pdf", nalog);
    }

    // Drugi nazivi kojima korisnik zove sablon ("uplatnica" umesto "nalog za uplatu") - prompt koji pominje bilo koji
    // od njih se odnosi na ucitani sablon
    private static final Map<String, List<String>> ALIASES_BY_FILE_NAME = new LinkedHashMap<>();

    static {
        ALIASES_BY_FILE_NAME.put("nalog_za_uplatu.pdf", List.of("uplatnica", "uplatni nalog", "nalog za placanje"));
    }

    private PdfTemplateFields() {
    }

    public static List<String> aliasesFor(String fileName) {
        if (fileName == null) {
            return List.of();
        }
        return ALIASES_BY_FILE_NAME.getOrDefault(fileName.toLowerCase(Locale.ROOT), List.of());
    }

    public static Map<String, String> specsFor(String fileName) {
        if (fileName == null) {
            return Map.of();
        }
        return SPECS_BY_FILE_NAME.getOrDefault(fileName.toLowerCase(Locale.ROOT), Map.of());
    }

    // labela -> pravo (fully-qualified) ime PDF polja, po redosledu na formularu; prazna mapa ako sablon nije poznat
    public static Map<String, String> forFile(String fileName) {
        if (fileName == null) {
            return Map.of();
        }
        return BY_FILE_NAME.getOrDefault(fileName.toLowerCase(Locale.ROOT), Map.of());
    }
}
