package agent;

//Odlucuje sta korisnikov prompt znaci kad je ucitan sablon: popuni ga (FILL_TEMPLATE), odgovori na pitanje o podacima
//(ANSWER_QUESTION), izmeni tabelu (EDIT_TABLE) ili nista od toga (OTHER). Ista odluka se koristi u aplikaciji i u
//proveri tacnosti, pa je bez ikakvog UI-ja.
//made by: @seemovitch

import model.DocumentData;
import model.FormTemplate;
import model.TableData;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class PromptRouter {

    public enum Route { FILL_TEMPLATE, ANSWER_QUESTION, EDIT_TABLE, OTHER }

    // Glagoli koji SAMI znace "napravi/popuni obrazac" (pocetak reci, bez dijakritika)
    private static final String[] FILL_STEMS = {"popun", "ispun", "naprav", "kreir", "izrad", "generis", "priprem",
            "sprem", "sastav", "stamp", "odstamp", "isprint", "izdaj", "izdav"};
    private static final Set<String> FILL_EXACT = Set.of("pravi", "pravim", "pravis", "praviti", "pravimo", "pravite");

    // Obicne reci koje pocinju kao glagol popunjavanja ili mu se razlikuju za jedno slovo, a nisu naredba:
    // "popust" (~popun), "sastanak" (~sastav), "izrazi" (~izrad), "izdanje" (~izdaj), "spreman" (pridev od "sprem")
    private static final String[] NOT_FILL_PREFIXES = {"popust", "sastan", "izraz", "izdanj", "spreman", "spremn"};

    // Reci koje imenuju sam obrazac ("obrazac" posebno - nominativ ne pocinje sa "obrasc")
    private static final String[] OBJECT_STEMS = {"uplatnic", "nalog", "naloz", "obrasc", "obrazac", "formular", "sablon"};

    private static final Set<String> QUESTION_START = Set.of("ko", "koji", "koja", "koje", "koga", "kome", "kim", "koju",
            "kojoj", "kojih", "kojim", "kojeg", "kojem", "koliko", "kolika", "koliki", "kolike", "koliku", "sta", "gde",
            "kuda", "kada", "kad", "gdje", "kako", "zasto", "ciji", "cija", "cije", "odakle", "dal", "kakav", "kakva",
            "kakvo", "kakvi", "zar", "postoji", "postoje", "imali", "imal", "jel", "jeli");
    private static final Set<String> INFO_VERBS = Set.of("prikazi", "pokazi", "nadji", "pronadji", "izlistaj", "izvuci",
            "izdvoji", "izdvoj", "izdvojte", "ispisi", "reci", "navedi", "nabroj", "vrati", "potrazi", "pretrazi", "izvadi", "daj",
            "prikazite", "pokazite", "nadjite", "pronadjite", "izlistajte", "izvucite", "navedite", "nabrojte");
    private static final Set<String> EDIT_VERBS = Set.of("dodaj", "dodajte", "unesi", "unesite", "upisi", "upisite",
            "izmeni", "promeni", "azuriraj", "obrisi", "izbrisi", "ukloni", "dopuni", "ubaci", "zameni", "ispravi",
            "postavi");
    private static final Set<String> MODAL = Set.of("mozes", "mozete", "mogao", "mogla", "mogli", "moze", "molim",
            "molimo", "ajde", "hajde", "hocu", "zelim", "trebam", "treba", "trebalo", "potrebno", "bih");

    // Reci koje same ne sadrze uslov pretrage - sluze za prepoznavanje "za sve" bez ikakvog ogranicenja
    private static final Set<String> NEUTRAL_WORDS = Set.of("za", "sve", "svi", "sva", "svih", "sav", "svaku", "svakog",
            "svaki", "uplate", "uplata", "uplatu", "uplatnika", "uplatnike", "uplatioce", "uplatilaca", "redove",
            "red", "osobe", "ljude", "korisnike", "klijente", "zapise", "podatke", "mi", "me", "nam", "molim", "te",
            "hocu", "zelim", "treba", "trebaju", "trebam", "bih", "bi", "da", "li", "mozes", "mozete", "ajde", "hajde",
            "odmah", "sad", "sada", "hitno", "brzo", "iz", "baze", "tabele", "excela", "fajla", "dokumenta", "ih",
            "ga", "je", "svaka", "svakoga", "napravi", "u", "i", "pa", "onda", "svima", "svakoj");

    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final AIModel model;

    public PromptRouter(AIModel model) {
        this.model = model;
    }

    public Route route(DocumentData data, FormTemplate template, String templateName, List<String> aliases, String input) {
        List<String> tokens = tokens(input);
        if (tokens.isEmpty()) {
            return Route.OTHER;
        }
        Set<String> dbWords = dbWords(data);

        // "Dodaj/Unesi/Izmeni..." - izmena tabele, cak i ako pominje obrazac
        if (EDIT_VERBS.contains(tokens.get(0))) {
            return Route.EDIT_TABLE;
        }

        // Glagol koji znaci "napravi/popuni" - obrazac, i kad je recenica u obliku pitanja ("Mozes li da napravis...?")
        boolean fillVerb = tokens.stream().anyMatch(w -> isFillVerb(w, dbWords));
        if (fillVerb) {
            return Route.FILL_TEMPLATE;
        }

        // "Da li...", "Ima li...", "Je li...", "Postoji li..." - druga rec "li" cini recenicu pitanjem
        boolean questionStart = (tokens.size() > 1 && tokens.get(1).equals("li")) || QUESTION_START.contains(tokens.get(0));
        boolean modal = tokens.stream().anyMatch(MODAL::contains);
        boolean mentionsForm = tokens.stream().anyMatch(w -> isFormObject(w, dbWords))
                || (templateName != null && !templateName.isBlank() && model.mentionsTerm(input, templateName))
                || (aliases != null && aliases.stream().anyMatch(a -> model.mentionsTerm(input, a)));
        if (mentionsForm) {
            return questionStart && !modal ? Route.ANSWER_QUESTION : Route.FILL_TEMPLATE;
        }

        // "Daj mi za Luku" (daj = napravi) nije trazenje informacija, za razliku od "Daj mi podatke o Luki";
        // "Zanima me...", "Zelim da znam..." su pitanja
        boolean giveFor = tokens.get(0).equals("daj") && (tokens.stream().limit(4).anyMatch(w -> w.equals("za"))
                || tokens.indexOf("na") >= 0 && tokens.indexOf("na") + 1 < tokens.size() && tokens.get(tokens.indexOf("na") + 1).equals("ime"));
        boolean asks = tokens.contains("zanima") || (tokens.contains("znam") && tokens.contains("da"));
        boolean question = input.trim().endsWith("?") || questionStart || asks
                || (INFO_VERBS.contains(tokens.get(0)) && !giveFor)
                || model.hasAggregateWord(input);

        // Vrednosti polja ukucane u recenici ("iznos 5000, svrha clanarina") - obrazac
        if (!question && !FieldOverrides.find(template, FieldOverrides.toLatin(input)).isEmpty()) {
            return Route.FILL_TEMPLATE;
        }
        // Sama imenica iz baze ("Obrazovni centar Lipa Kragujevac"): sve reci su iz baze, nema glagola ni novih podataka -
        // to je trazenje reda za obrazac, a ne izjava koja dopisuje novi red
        if (!question && tokens.stream().allMatch(dbWords::contains) && !model.extractAllFields(data, input).isEmpty()) {
            return Route.FILL_TEMPLATE;
        }
        // Izjava koja daje NOVE podatke ("Marko Markovic je iz Beograda") - izmena tabele
        if (!question && model.fillFromStatement(data, input) != null) {
            return Route.EDIT_TABLE;
        }
        if (question) {
            return Route.ANSWER_QUESTION;
        }
        // Gola osoba ili uslov ("Luka Jovanovic", "svi iz Beograda") uz ucitan sablon - popuni ga
        if (!model.extractAllFields(data, input).isEmpty()) {
            return Route.FILL_TEMPLATE;
        }
        return Route.OTHER;
    }

    // "Za sve" bez ijednog dodatnog ogranicenja: posle izbacivanja glagola, naziva obrasca i neutralnih reci ne sme da
    // ostane nijedna rec (inace bi "za sve iz Atlantide" popunilo svaki red baze)
    public static boolean requestsEveryRow(String input, FormTemplate template, DocumentData data) {
        List<String> tokens = tokens(input);
        if (tokens.stream().noneMatch(ALL_WORDS::contains)) {
            return false;
        }
        Set<String> db = dbWords(data);
        Set<String> nameWords = new HashSet<>();
        if (template != null && template.getName() != null) {
            nameWords.addAll(tokens(template.getName().replaceAll("(?i)\\.\\w+$", "")));
            for (String nick : template.getNicknames()) {
                nameWords.addAll(tokens(nick));
            }
        }
        for (String w : tokens) {
            if (NEUTRAL_WORDS.contains(w) || nameWords.contains(w) || isFillVerb(w, db) || isFormObject(w, db)
                    || MODAL.contains(w) || w.chars().allMatch(Character::isDigit)) {
                continue;
            }
            return false;
        }
        return true;
    }

    // ---- "Spoji ove dokumente u eksel" (Zorka 1.1: vise popunjenih obrazaca -> jedan Excel) ----------------------------
    // Glagoli koji SAMI znace spajanje; "sastavi"/"kombinuj" su dvosmisleni ("sastavi spisak...") pa traze i rec za vise dokumenata
    private static final String[] MERGE_STEMS = {"spoj", "spaj", "objedin", "ujedin", "sjedin", "zdruz"};
    private static final String[] WEAK_MERGE_STEMS = {"kombinu", "sastav"};
    // "izvuci"/"izvadi" namerno nisu ovde - to su glagoli PRETRAGE ("izvuci podatke iz dokumenta u excel" je izvoz pretrage)
    private static final String[] CONVERT_STEMS = {"pretvor", "prebac", "izvez", "izvoz", "konvert", "sacuvaj", "ubaci",
            "prebaci", "napravi", "kreiraj", "izradi", "generis", "prenesi", "unesi"};
    private static final String[] EXCEL_WORDS = {"excel", "eksel", "ekscel", "exel", "eksl", "excell", "xlsx", "xls"};
    // Reci koje same znace popunjen obrazac
    private static final String[] FORM_DOC_STEMS = {"obrasc", "obraz", "formular", "docx", "word", "vord", "prijav", "zahtev", "uplatnic"};
    // Opste reci za fajl - znace "vise popunjenih obrazaca" samo uz rec za mnozinu/ove ("ove dokumente", "sve prikacene fajlove")
    private static final String[] GENERIC_DOC_STEMS = {"dokument", "fajl", "datotek"};
    private static final Set<String> GROUP_WORDS = Set.of("ove", "ovih", "ova", "ovo", "sve", "svih", "svi", "prikacene",
            "prikacenih", "prikaceni", "popunjene", "popunjenih", "popunjeni", "dva", "dve", "tri", "oba", "obe", "vise");

    // Da li prompt trazi da se vise (vec popunjenih) dokumenata spoji u jedan Excel: glagol spajanja + Excel ("Spoji ove
    // dokumente u eksel", "objedini obrasce u jedan excel"), ili glagol pretvaranja/pravljenja + Excel + popunjeni obrasci
    // ("napravi excel od ovih obrazaca", "prebaci sve ove fajlove u xlsx"). Opsta rec "fajl"/"dokument" bez reci za vise
    // dokumenata ("izvezi sve iz ovog fajla u excel") je izvoz pretrage, ne spajanje. Tolerantno na pismo, padeze i jedno
    // slovo greske u reci "excel". Pitanja ("Da li...?") ne spadaju ovamo.
    public static boolean isMergeFormsRequest(String input) {
        List<String> tokens = tokens(input);
        if (tokens.size() < 2 || tokens.get(0).equals("dodaj")) {
            return false;
        }
        boolean excel = tokens.stream().anyMatch(PromptRouter::isExcelWord);
        if (!excel) {
            return false;
        }
        boolean formDocs = tokens.stream().anyMatch(w -> matchesStem(w, FORM_DOC_STEMS));
        boolean groupOfDocs = false;
        for (int i = 0; i < tokens.size(); i++) {
            if (matchesStem(tokens.get(i), GENERIC_DOC_STEMS)
                    && ((i > 0 && GROUP_WORDS.contains(tokens.get(i - 1))) || (i > 1 && GROUP_WORDS.contains(tokens.get(i - 2))))) {
                groupOfDocs = true;
                break;
            }
        }
        boolean docs = formDocs || groupOfDocs;
        boolean merge = tokens.stream().anyMatch(w -> matchesStem(w, MERGE_STEMS));
        boolean weakMerge = tokens.stream().anyMatch(w -> matchesStem(w, WEAK_MERGE_STEMS));
        boolean convert = tokens.stream().anyMatch(w -> matchesStem(w, CONVERT_STEMS));
        return merge || ((weakMerge || convert) && docs);
    }

    // Pitanje bez glagola popunjavanja ("Koja je šifra artikla X?", "Ko zastupa izvršioca?") - odgovor ide u cet, nikad
    // u fajl na Desktopu, i kad klasifikator namere pogresno kaze "popuni obrazac"
    // "Izdvoj sve iz Beograda", "Prikaži zaposlene u IT": zahtev za prikaz podataka - nikad izjava koja dodaje red
    public static boolean startsWithInfoVerb(String input) {
        List<String> t = tokens(input);
        return !t.isEmpty() && INFO_VERBS.contains(t.get(0));
    }

    public boolean isPlainQuestion(String input) {
        List<String> t = tokens(input);
        if (t.isEmpty()) {
            return false;
        }
        Set<String> none = Set.of();
        if (t.stream().anyMatch(w -> isFillVerb(w, none)) || EDIT_VERBS.contains(t.get(0))
                || resultDestination(input) != ResultDestination.CHAT) {
            return false;
        }
        return input.trim().endsWith("?") || QUESTION_START.contains(t.get(0)) || (t.size() > 1 && t.get(1).equals("li"));
    }

    // Da li prompt uopste trazi nesto sto asistent ume: pitanje o podacima, popunjavanje obrasca, izmenu tabele,
    // spajanje/izvoz, agregat, ili bar pominje ime/mesto (entitet). "Napisi mi pesmu" ili "Zdravo" nisu nista od toga.
    public boolean looksActionable(String input) {
        List<String> t = tokens(input);
        if (t.isEmpty()) {
            return false;
        }
        Set<String> none = Set.of();
        if (EDIT_VERBS.contains(t.get(0)) || INFO_VERBS.contains(t.get(0)) || QUESTION_START.contains(t.get(0))
                || (t.size() > 1 && t.get(1).equals("li"))) {
            return true;
        }
        if (t.stream().anyMatch(w -> isFillVerb(w, none) || isFormObject(w, none))) {
            return true;
        }
        return isMergeFormsRequest(input) || resultDestination(input) != ResultDestination.CHAT
                || model.hasAggregateWord(input) || !model.extractEntities(input).isEmpty();
    }

    // ---- Gde da ide rezultat pretrage: "u cetu" (podrazumevano), "u Excel", "u Word" -----------------------------------
    public enum ResultDestination { CHAT, EXCEL, WORD }

    private static final String[] WORD_WORDS = {"word", "vord", "docx", "dokx"};
    private static final Set<String> CHAT_WORDS = Set.of("cetu", "cet", "cetom", "chatu", "chat", "razgovoru", "ovde", "ekranu");
    private static final Set<String> DEST_PREPOSITIONS = Set.of("u", "kao", "na", "preko", "kroz", "sa");
    private static final Set<String> EXPORT_VERBS = Set.of("izvezi", "izvezite", "eksportuj", "exportuj", "sacuvaj", "sacuvajte", "snimi", "prebaci");

    // Odredište iz prompta: "izdvoj sve iz Beograda u excel" -> EXCEL, "... u word dokument" -> WORD, "... u cetu" ili bez
    // ikakvog odredista -> CHAT. Trazi se predlog ("u", "kao", ...) ili glagol izvoza neposredno ispred imena formata.
    public static ResultDestination resultDestination(String input) {
        List<String> tokens = tokens(input);
        for (int i = 0; i < tokens.size(); i++) {
            String w = tokens.get(i);
            boolean isExcel = isExcelWord(w);
            boolean isWord = Arrays.stream(WORD_WORDS).anyMatch(w::startsWith);
            boolean isChat = CHAT_WORDS.contains(w);
            if (!isExcel && !isWord && !isChat) {
                continue;
            }
            boolean introduced = (i > 0 && DEST_PREPOSITIONS.contains(tokens.get(i - 1)))
                    || (i > 1 && DEST_PREPOSITIONS.contains(tokens.get(i - 2)) && isFiller(tokens.get(i - 1)))
                    || (i > 0 && EXPORT_VERBS.contains(tokens.get(i - 1)));
            if (!introduced && !tokens.stream().anyMatch(EXPORT_VERBS::contains)) {
                continue;
            }
            return isChat ? ResultDestination.CHAT : isExcel ? ResultDestination.EXCEL : ResultDestination.WORD;
        }
        return ResultDestination.CHAT;
    }

    private static boolean isFiller(String w) {
        return w.equals("jedan") || w.equals("jednu") || w.equals("novi") || w.equals("nov") || w.equals("moj") || w.equals("ms");
    }

    // Upit bez dela o odredistu ("u excel", "u word dokument", "u cetu"...) - da se rec "excel" ne trazi kao vrednost u podacima
    public static String stripDestination(String input) {
        return input.replaceAll("(?iu)\\b(izvezi|izvezite|eksportuj|exportuj|sacuvaj|snimi|prebaci)\\b", " ")
                .replaceAll("(?iu)\\b(u|kao|na|preko|kroz)\\s+(jedan\\s+|jednu\\s+|novi\\s+|nov\\s+|ms\\s+)?(excel\\w*|eksel\\w*|ekscel\\w*|exel\\w*|xlsx?|word\\w*|vord\\w*|docx?|cet\\w*|chat\\w*)(\\s+(dokument\\w*|fajl\\w*|tabel\\w*|datotek\\w*))?", " ")
                .replaceAll("\\s{2,}", " ").trim();
    }
    private static boolean isExcelWord(String token) {
        for (String w : EXCEL_WORDS) {
            if (token.startsWith(w) || (token.length() >= 4 && editDistance(token.length() > w.length() + 2 ? token.substring(0, w.length() + 1) : token, w) <= 1)) {
                return true;
            }
        }
        return false;
    }

    private static final Set<String> ALL_WORDS = Set.of("sve", "svi", "sva", "svih", "sav", "svaku", "svakog", "svaki", "svakoga", "svakoj", "svima");

    // Recenica sadrzi "sve"/"svi"/"svaki"... - trazi SVE redove koji zadovoljavaju uslov (a ne jedan)
    public static boolean hasAllWord(String input) {
        return tokens(input).stream().anyMatch(ALL_WORDS::contains);
    }

    static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String norm = grammarUtils.normalizeForMatch(text.replace('_', ' ')).toLowerCase(Locale.ROOT);
        for (String w : NON_WORD.split(norm)) {
            if (!w.isEmpty()) {
                out.add(w);
            }
        }
        return out;
    }

    // Sve reci iz celija baze (imena, prezimena, mesta...) - da "Popovic" ili "Stampar" ne bi bili pomesani sa glagolom
    private static Set<String> dbWords(DocumentData data) {
        Set<String> words = new HashSet<>();
        if (data == null) {
            return words;
        }
        for (TableData table : data.getTables()) {
            for (List<String> row : table.getRows()) {
                for (String cell : row) {
                    if (cell != null && cell.length() > 2 && cell.length() < 80) {
                        words.addAll(tokens(cell));
                    }
                }
            }
        }
        return words;
    }

    static boolean isFillVerb(String token, Set<String> dbWords) {
        if (dbWords.contains(token)) {
            return false;
        }
        if (FILL_EXACT.contains(token)) {
            return true;
        }
        for (String prefix : NOT_FILL_PREFIXES) {
            if (token.startsWith(prefix)) {
                return false;
            }
        }
        return matchesStem(token, FILL_STEMS);
    }

    static boolean isFormObject(String token, Set<String> dbWords) {
        return !dbWords.contains(token) && matchesStem(token, OBJECT_STEMS);
    }

    // Rec pocinje stemom, ili se pocetak reci od najvise jednog slova (umetanje/brisanje/zamena/zamena mesta) razlikuje od
    // stema - "popuny", "napravi" -> "nprvi"... (samo za stemove od 5+ slova i reci od 6+ slova, da kratke reci ne promasuju)
    private static boolean matchesStem(String token, String[] stems) {
        for (String stem : stems) {
            if (token.startsWith(stem)) {
                return true;
            }
        }
        if (token.length() < 6) {
            return false;
        }
        for (String stem : stems) {
            if (stem.length() < 5) {
                continue;
            }
            String head = token.substring(0, Math.min(token.length(), stem.length()));
            if (editDistance(head, stem) <= 1) {
                return true;
            }
        }
        return false;
    }

    // Damerau-Levenshtein (sa zamenom susednih slova), dovoljno za kratke reci
    static int editDistance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }
}
