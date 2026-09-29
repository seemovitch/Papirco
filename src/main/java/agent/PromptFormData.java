package agent;

//Popunjavanje obrasca SAMO iz podataka ukucanih u prompt (Zorka 1.2): "Popuni uplatnicu sa sledecim podacima: Milica
//Vucicevic, Sarenik BB, Ivanjica; svrha uplate = Za karijer centar; primalac = ...; iznos = 300". Ova klasa radi dva posla
//koje FieldOverrides ne radi: (1) popravlja slovne greske u nazivima polja ("svhra uplate" -> "svrha uplate") i
//(2) prepoznaje uvodni deo BEZ naziva polja (ime, adresa, mesto) kao vrednost prvog polja obrasca koje trazi osobu
//(npr. uplatilac). Same vrednosti polja i dalje cita FieldOverrides.
//made by: @seemovitch

import model.FormTemplate;
import utils.grammarUtils;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PromptFormData {

    // Sta je izvuceno iz prompta: prompt sa ispravljenim nazivima polja + (ako postoji) vrednost uvodnog dela bez naziva
    public record Parsed(String input, String leadLabel, String leadValue) {
    }

    // "... sa sledecim podacima:", "podaci:", "sa podacima:" - posle ovoga slede vrednosti
    private static final Pattern INTRO = Pattern.compile("(?iu)(?:sledec\\p{L}*\\s+)?(?:podac\\p{L}*|podatk\\p{L}*)\\s*:\\s*");
    // "naziv polja = vrednost" (ili "naziv polja: vrednost") na pocetku segmenta (posle ";", novog reda ili pocetka)
    private static final Pattern LABEL_BEFORE_EQUALS = Pattern.compile("(?u)(^|[;\\n])(\\s*)([\\p{L}][\\p{L} ]{1,30}?)(\\s*[=:])");

    private PromptFormData() {
    }

    // Da li prompt izgleda kao "popuni obrazac ovim podacima": glagol popunjavanja + uvod "podacima:" ili bar dve "polje = vrednost"
    public static boolean looksLikeTypedFill(String input) {
        if (input == null) {
            return false;
        }
        boolean fillVerb = PromptRouter.tokens(input).stream().anyMatch(w -> PromptRouter.isFillVerb(w, new HashSet<>()));
        if (!fillVerb) {
            return false;
        }
        // "polje = vrednost" ili "polje: vrednost" - slovo neposredno ispred znaka (vreme tipa 12:30 se ne racuna)
        Matcher pairs = Pattern.compile("(?u)\\p{L}\\s*[=:]\\s*\\S").matcher(input);
        int count = 0;
        while (pairs.find()) {
            count++;
        }
        boolean intro = INTRO.matcher(input).find();
        // uvod "podacima:" je i sam jedan ":" - pa uz uvod treba bar jos dva para, bez uvoda bar tri
        return intro ? count >= 3 : count >= 3;
    }

    // Prompt sadrzi uvod "sa sledecim podacima:" - korisnik izricito daje sve podatke (baza se ne trazi)
    public static boolean hasIntro(String input) {
        return input != null && INTRO.matcher(input).find();
    }

    public static Parsed parse(FormTemplate template, String input) {
        String repaired = repairLabels(template, input);
        String leadLabel = null;
        String leadValue = null;

        Matcher intro = INTRO.matcher(repaired);
        if (intro.find()) {
            String rest = repaired.substring(intro.end());
            // uvodni deo traje do prvog ";" ili do prvog "polje ="
            int end = rest.length();
            int semi = rest.indexOf(';');
            if (semi >= 0) {
                end = semi;
            }
            Matcher lab = LABEL_BEFORE_EQUALS.matcher(rest);
            if (lab.find() && lab.start(3) < end) {
                end = lab.start(3);
            }
            String lead = rest.substring(0, end).trim();
            if (!lead.isEmpty() && !lead.contains("=")) {
                leadLabel = personField(template);
                String[] parts = lead.split("\\s*,\\s*", 2);
                leadValue = parts.length > 1 && !parts[1].isBlank() ? parts[0].trim() + "\n" + parts[1].trim() : parts[0].trim();
                // uvodni deo se izbacuje iz prompta da FieldOverrides/pretraga ne tumace njegove reci
                repaired = repaired.substring(0, intro.start()) + " " + rest.substring(Math.min(rest.length(), end));
            }
        }
        return new Parsed(repaired, leadLabel, leadValue);
    }

    // Reci koje ukazuju da naziv polja govori o OSOBI koja podnosi/trazi/potpisuje (a ne o ustanovi, datumu...) -
    // koristi se da se kod NEPOZNATOG obrasca pogodi koje od otkrivenih polja je "identitet" (za uvodni deo bez
    // naziva polja), umesto da se uvek uzima PRVO polje (prvo polje cesto NIJE ime osobe - npr. "Naziv ustanove
    // koja je raspisala konkurs" ide PRE "Ime i prezime kandidata" u pravim konkursnim formularima)
    private static final String[] IDENTITY_WORDS = {"ime", "prezime", "podnosilac", "podnosioc", "podnositelj",
            "kandidat", "molilac", "trazilac", "trazioc", "aplikant", "prijavlj", "uplatilac", "korisnik"};

    // Pogadja koje od DETEKTOVANIH polja (bez unapred pripremljene mape) najverovatnije predstavlja identitet osobe -
    // ono cija normalizovana labela sadrzi NAJVISE reci iz IDENTITY_WORDS; ako nijedno ne pogodi, vraca PRVO polje
    // (kao i do sada) - bezbedna podrazumevana vrednost kad tekst labela ne daje nikakav signal.
    public static String guessIdentityField(List<String> fields) {
        String best = null;
        int bestScore = 0;
        for (String field : fields) {
            String norm = grammarUtils.normalizeForMatch(field).toLowerCase(Locale.ROOT);
            int score = 0;
            for (String w : IDENTITY_WORDS) {
                if (norm.contains(w)) {
                    score++;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = field;
            }
        }
        return best != null ? best : (fields.isEmpty() ? null : fields.get(0));
    }

    // Polje kome pripada osoba iz uvodnog dela: prvo polje koje sablon oznacava kao "trazi osobu" (uplatilac, ime i prezime...)
    private static String personField(FormTemplate template) {
        for (String field : template.getFields()) {
            if (template.getLookupLabels().contains(field)) {
                return field;
            }
        }
        return template.getFields().isEmpty() ? "uplatilac" : template.getFields().get(0);
    }

    // "svhra uplate = X" -> "svrha uplate = X": naziv ispred "=" koji nije poznat se zamenjuje najslicnijim nazivom polja
    // (razlika od najvise jednog slova po reci - umetanje, brisanje, zamena ili zamena susednih slova)
    static String repairLabels(FormTemplate template, String input) {
        Matcher m = LABEL_BEFORE_EQUALS.matcher(input);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            String written = m.group(3).trim();
            String replacement = bestAlias(template, written);
            out.append(input, last, m.start(3));
            out.append(replacement != null ? replacement : m.group(3));
            last = m.end(3);
        }
        out.append(input.substring(last));
        return out.toString();
    }

    private static String bestAlias(FormTemplate template, String written) {
        String w = fold(written);
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String label : template.getFields()) {
            for (String alias : template.getFieldAliases().getOrDefault(label, List.of())) {
                String a = fold(alias);
                if (a.equals(w)) {
                    return null;
                }
                int d = wordwiseDistance(w, a);
                if (d < bestDistance) {
                    bestDistance = d;
                    best = alias;
                }
            }
        }
        return best != null && bestDistance <= 1 ? best : null;
    }

    // Isti broj reci, zbir razlika po recima (svaka rec od 4+ slova sme da se razlikuje za jedno slovo)
    private static int wordwiseDistance(String a, String b) {
        String[] wa = a.split("\\s+");
        String[] wb = b.split("\\s+");
        if (wa.length != wb.length) {
            return Integer.MAX_VALUE;
        }
        int total = 0;
        for (int i = 0; i < wa.length; i++) {
            int d = PromptRouter.editDistance(wa[i], wb[i]);
            if (d > 0 && wa[i].length() < 4) {
                return Integer.MAX_VALUE;
            }
            total += d;
        }
        return total;
    }

    private static String fold(String s) {
        return grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }
}
