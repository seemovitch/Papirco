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

        // Priznanica: kolone baze 06_priznanica_DKP_taksa_i_posebne_usluge.xlsx - svaka kolona odgovara jednom polju
        // formulara (nazivi kolona se porede bez razlike izmedju "_" i razmaka). Prazna celija ostavlja polje praznim;
        // iznosi se ispisuju u formatu 47,50, a UKUPNO sa valutom ("66,74 GBP").
        Map<String, String> priznanica = new LinkedHashMap<>();
        priznanica.put("DKP Republike Srbije", "{DKP_REPUBLIKE_SRBIJE}");
        priznanica.put("broj", "{BROJ}");
        priznanica.put("datum", "{DATUM}");
        priznanica.put("ime i prezime", "{IME_I_PREZIME}");
        priznanica.put("konzularna usluga", "{KONZULARNA_USLUGA}");
        priznanica.put("tarifni broj, odeljak A", "{ODELJAK_A_TAR_BR}");
        priznanica.put("iznos, odeljak A", "{ODELJAK_A_IZNOS|novac}");
        priznanica.put("tarifni broj, odeljak B", "{ODELJAK_B_TAR_BR}");
        priznanica.put("iznos, odeljak B", "{ODELJAK_B_IZNOS|novac}");
        priznanica.put("član 10, tačka", "{CLAN_10_TACKA}");
        priznanica.put("iznos, član 10", "{CLAN_10_IZNOS|novac}");
        priznanica.put("član 11, tačka", "{CLAN_11_TACKA}");
        priznanica.put("iznos, član 11", "{CLAN_11_IZNOS|novac}");
        priznanica.put("ukupno", "{UKUPNO_SA_VALUTOM}");
        priznanica.put("potpis službenog lica", "{SLUZBENO_LICE}");
        SPECS_BY_FILE_NAME.put("priznanica_republicka_taksa_i_troskovi_posebne_usluge.pdf", priznanica);
    }

    // Drugi nazivi kojima korisnik zove sablon ("uplatnica" umesto "nalog za uplatu") - prompt koji pominje bilo koji
    // od njih se odnosi na ucitani sablon
    private static final Map<String, List<String>> ALIASES_BY_FILE_NAME = new LinkedHashMap<>();

    static {
        ALIASES_BY_FILE_NAME.put("nalog_za_uplatu.pdf", List.of("uplatnica", "uplatni nalog", "nalog za placanje"));
        ALIASES_BY_FILE_NAME.put("priznanica_republicka_taksa_i_troskovi_posebne_usluge.pdf",
                List.of("priznanica", "potvrda o placenoj taksi", "priznanica o placenoj taksi"));
    }

    static {
        // Priznanica o placenoj republickoj administrativnoj taksi i troskovima za posebne usluge (Obrazac br. 2, DKP
        // Republike Srbije) - 15 polja "TextField1[n]"; redosled labela je redosled citanja formulara odozgo nadole
        String field = "topmostSubform[0].Page1[0].TextField1[";
        Map<String, String> priznanica = new LinkedHashMap<>();
        priznanica.put("DKP Republike Srbije", field + "0]");
        priznanica.put("broj", field + "1]");
        priznanica.put("datum", field + "2]");
        priznanica.put("ime i prezime", field + "3]");
        priznanica.put("konzularna usluga", field + "4]");
        priznanica.put("tarifni broj, odeljak A", field + "11]");
        priznanica.put("iznos, odeljak A", field + "5]");
        priznanica.put("tarifni broj, odeljak B", field + "12]");
        priznanica.put("iznos, odeljak B", field + "6]");
        priznanica.put("član 10, tačka", field + "13]");
        priznanica.put("iznos, član 10", field + "7]");
        priznanica.put("član 11, tačka", field + "14]");
        priznanica.put("iznos, član 11", field + "8]");
        priznanica.put("ukupno", field + "9]");
        priznanica.put("potpis službenog lica", field + "10]");
        BY_FILE_NAME.put("priznanica_republicka_taksa_i_troskovi_posebne_usluge.pdf", priznanica);
    }

    // Nazivi kojima korisnik zove POLJA u recenici (mala slova, bez dijakritika; padezni nastavci se tolerisu) - da bi
    // se vrednosti mogle ukucati direktno: "iznos 5000, svrha clanarina, racun 160-123456789-12"
    private static final Map<String, Map<String, List<String>>> FIELD_ALIASES_BY_FILE_NAME = new LinkedHashMap<>();
    // Polja cija ukucana vrednost moze biti i kljuc za pretragu baze ("za uplatioca Luku Jovanovica")
    private static final Map<String, java.util.Set<String>> LOOKUP_LABELS_BY_FILE_NAME = new LinkedHashMap<>();

    static {
        Map<String, List<String>> f = new LinkedHashMap<>();
        f.put("uplatilac", List.of("uplatilac", "uplatioc", "platilac", "platioc"));
        f.put("svrha uplate", List.of("svrha uplate", "svrha", "razlog uplate", "opis uplate"));
        f.put("primalac", List.of("primalac", "primaoc", "naziv primaoca"));
        f.put("šifra plaćanja", List.of("sifra placanja", "sifra"));
        f.put("valuta", List.of("valuta"));
        f.put("iznos", List.of("iznos", "suma", "svota"));
        f.put("račun primaoca", List.of("racun primaoca", "tekuci racun", "ziro racun", "racun"));
        f.put("model", List.of("model"));
        f.put("poziv na broj", List.of("poziv na broj", "poziv"));
        f.put("mesto i datum prijema", List.of("mesto i datum prijema", "mesto i datum", "mesto prijema"));
        f.put("datum plaćanja", List.of("datum placanja", "datum valute"));
        f.put("potpis uplatioca", List.of("potpis uplatioca", "potpis"));
        FIELD_ALIASES_BY_FILE_NAME.put("nalog_za_uplatu.pdf", f);
        // "za uplatioca Luku Jovanovica", "za primaoca Univerzitet u Beogradu", "za poziv na broj 731262-13", "za racun ..."
        // nisu ukucane vrednosti nego pretraga baze (uz predlog "za"/"na ime")
        LOOKUP_LABELS_BY_FILE_NAME.put("nalog_za_uplatu.pdf", java.util.Set.of("uplatilac", "primalac", "poziv na broj", "račun primaoca"));

        // Priznanica: nazivi polja u recenici ("tarifni broj a 12, iznos a 3000, ukupno 5000")
        String priznanicaFile = "priznanica_republicka_taksa_i_troskovi_posebne_usluge.pdf";
        Map<String, List<String>> p = new LinkedHashMap<>();
        p.put("DKP Republike Srbije", List.of("dkp republike srbije", "dkp", "predstavnistvo", "konzulat", "ambasada"));
        p.put("broj", List.of("broj priznanice", "broj"));
        p.put("datum", List.of("datum priznanice", "datum"));
        p.put("ime i prezime", List.of("ime i prezime", "ime", "platilac"));
        p.put("konzularna usluga", List.of("konzularna usluga", "konzularnu uslugu", "konzularne usluge", "usluga"));
        p.put("tarifni broj, odeljak A", List.of("tarifni broj odeljak a", "tarifni broj a", "tar br a", "odeljak a"));
        p.put("iznos, odeljak A", List.of("iznos odeljak a", "iznos a", "republicka taksa a", "taksa a"));
        p.put("tarifni broj, odeljak B", List.of("tarifni broj odeljak b", "tarifni broj b", "tar br b", "odeljak b"));
        p.put("iznos, odeljak B", List.of("iznos odeljak b", "iznos b", "republicka taksa b", "taksa b"));
        p.put("član 10, tačka", List.of("tacka clan 10", "clan 10 tacka", "tacka 10"));
        p.put("iznos, član 10", List.of("iznos clan 10", "iznos 10", "clan 10 iznos"));
        p.put("član 11, tačka", List.of("tacka clan 11", "clan 11 tacka", "tacka 11"));
        p.put("iznos, član 11", List.of("iznos clan 11", "iznos 11", "clan 11 iznos"));
        p.put("ukupno", List.of("ukupan iznos", "ukupna suma", "ukupno"));
        p.put("potpis službenog lica", List.of("potpis sluzbenog lica", "potpis sluzbenika"));
        FIELD_ALIASES_BY_FILE_NAME.put(priznanicaFile, p);
        LOOKUP_LABELS_BY_FILE_NAME.put(priznanicaFile, java.util.Set.of("ime i prezime"));
    }

    public static Map<String, List<String>> fieldAliasesFor(String fileName) {
        if (fileName == null) {
            return Map.of();
        }
        Map<String, List<String>> known = FIELD_ALIASES_BY_FILE_NAME.get(fileName.toLowerCase(Locale.ROOT));
        return known != null ? known : DocxFormTemplates.fieldAliasesFor(fileName);
    }

    public static java.util.Set<String> lookupLabelsFor(String fileName) {
        if (fileName == null) {
            return java.util.Set.of();
        }
        java.util.Set<String> known = LOOKUP_LABELS_BY_FILE_NAME.get(fileName.toLowerCase(Locale.ROOT));
        return known != null ? known : DocxFormTemplates.lookupLabelsFor(fileName);
    }

    private PdfTemplateFields() {
    }

    public static List<String> aliasesFor(String fileName) {
        if (fileName == null) {
            return List.of();
        }
        List<String> known = ALIASES_BY_FILE_NAME.get(fileName.toLowerCase(Locale.ROOT));
        return known != null ? known : DocxFormTemplates.aliasesFor(fileName);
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
