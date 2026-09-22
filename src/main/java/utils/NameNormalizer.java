package utils;

//Vraca ime i prezime u NOMINATIVU kad su u recenici napisani u drugom padezu ("Dodaj Petra Petrovica" -> Petar
//Petrovic) - da bi se u tabelu upisalo ime osobe, a ne njegov padezni oblik. Imena koja model ne prepoznaje ostaju
//tacno kako su ukucana.
//made by: @seemovitch

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class NameNormalizer {

    private static final String[] COMMON_FIRST_NAMES = {
            // muska
            "Aleksandar", "Andrej", "Andrija", "Bogdan", "Boris", "Boško", "Branislav", "Bojan", "Dalibor", "Damjan",
            "Danilo", "Darko", "Dejan", "Dragan", "Dragoljub", "Dušan", "Đorđe", "Filip", "Goran", "Igor", "Ilija",
            "Ivan", "Jovan", "Kosta", "Lazar", "Luka", "Marko", "Marijan", "Mihailo", "Milan", "Milenko", "Milić",
            "Miloš", "Milutin", "Miodrag", "Miroslav", "Nebojša", "Nemanja", "Nenad", "Nikola", "Novak", "Obrad",
            "Ognjen", "Pavle", "Petar", "Predrag", "Radomir", "Rade", "Saša", "Slobodan", "Srđan", "Stefan",
            "Stevan", "Uroš", "Vasilije", "Veljko", "Vladimir", "Vojislav", "Vuk", "Zoran", "Žarko", "Željko",
            "Zlatan", "Đura", "Bratislav", "Vukašin", "Mladen", "Momčilo", "Milorad", "Ratko", "Siniša", "Tihomir",
            "Aleksa", "Lav", "Đorđije", "Mirko", "Draško", "Toma", "Tomislav", "Viktor", "Emilijan", "Relja",
            // zenska
            "Ana", "Andjela", "Anđela", "Biljana", "Bojana", "Branka", "Danica", "Dragana", "Dunja", "Gordana",
            "Isidora", "Ivana", "Jasmina", "Jelena", "Jovana", "Katarina", "Kristina", "Ljiljana", "Maja", "Marija",
            "Marina", "Milica", "Milena", "Mirjana", "Nada", "Nataša", "Nevena", "Olivera", "Petra", "Sanja",
            "Sara", "Slavica", "Snežana", "Sofija", "Stanislava", "Svetlana", "Teodora", "Tamara", "Tanja", "Tijana",
            "Vesna", "Violeta", "Zorica", "Jovanka", "Radmila", "Dragica", "Milka", "Mila", "Lena", "Mina", "Lea",
            "Aleksandra", "Sandra", "Ivona", "Dijana", "Emilija", "Nina", "Sonja", "Ema", "Elena", "Iva", "Ruža",
            "Andrijana", "Jelisaveta", "Bosiljka", "Ljubica", "Nikolina", "Draga", "Slađana", "Mirjam", "Kaja"
    };

    private static final Map<String, Set<String>> FORMS = new HashMap<>();
    private static final Set<String> NOMINATIVES = new HashSet<>();

    static {
        for (String name : COMMON_FIRST_NAMES) {
            register(name);
        }
    }

    private NameNormalizer() {
    }

    // Prezime u -ic (Petrovica, Ilicu, Nikolicem) i pridevska prezimena u -ski (Petrovskog): vraca nominativ
    private static final Pattern IC_SURNAME = Pattern.compile("^(.{2,}i[cć])(a|u|em|e)$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SKI_SURNAME = Pattern.compile("^(.{2,}[sščćc]k)(og|oga|om|omu|im)$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    public static String[] toNominative(String first, String last, Collection<String> knownFirstNames) {
        Set<String> extraNominatives = new LinkedHashSet<>();
        Map<String, Set<String>> extraForms = new HashMap<>();
        if (knownFirstNames != null) {
            for (String known : knownFirstNames) {
                if (known != null && known.trim().length() > 1) {
                    extraNominatives.add(key(known));
                    addForms(known.trim(), extraForms);
                }
            }
        }

        String lastNominative = last;
        boolean lastDeclined = false;
        if (last != null) {
            Matcher ic = IC_SURNAME.matcher(last);
            Matcher ski = SKI_SURNAME.matcher(last);
            if (ic.matches()) {
                lastNominative = ic.group(1);
                lastDeclined = true;
            } else if (ski.matches()) {
                lastNominative = ski.group(1) + "i";
                lastDeclined = true;
            }
        }

        String firstNominative = first;
        boolean firstDeclined = false;
        if (first != null) {
            String k = key(first);
            boolean isNominative = NOMINATIVES.contains(k) || extraNominatives.contains(k);
            String fromForms = pickNominative(k, extraForms, lastDeclined);
            // Ako je prezime bilo u padezu (Petrovica), i ime je u istom padezu - "Petra" je tada akuzativ od "Petar",
            // a ne zensko ime Petra. Inace se prepoznato ime u nominativu ne dira.
            if (fromForms != null && (lastDeclined || !isNominative)) {
                firstNominative = fromForms;
                firstDeclined = true;
            }
        }

        // Ime je bilo u padezu, a prezime nema prepoznatljiv nastavak (Bombardera): muski nominativ prezimena bez -a
        if (firstDeclined && !lastDeclined && last != null && last.length() > 3 && last.toLowerCase(Locale.ROOT).endsWith("a")
                && "aeiou".indexOf(Character.toLowerCase(last.charAt(last.length() - 2))) < 0) {
            lastNominative = last.substring(0, last.length() - 1);
        }

        // Ime ukucano bez dijakritika ("Milosa") ostaje bez dijakritika ("Milos") - isti stil kao sto ga korisnik pise
        if (first != null && firstDeclined && first.chars().allMatch(ch -> ch < 128)) {
            firstNominative = grammarUtils.foldDiacritics(firstNominative);
        }

        return new String[]{firstNominative, lastNominative};
    }

    // Kad je vise kandidata ("Aleksandru" = muski Aleksandar ili zensko Aleksandra): prezime u padezu (Simica) znaci
    // muskarca, a prezime u nominativu uz ime u padezu (Simic) znaci zenu - zenska prezimena u -ic se ne menjaju
    private static String pickNominative(String foldedKey, Map<String, Set<String>> extraForms, boolean surnameDeclined) {
        Set<String> candidates = new LinkedHashSet<>();
        Set<String> a = extraForms.get(foldedKey);
        if (a != null) {
            candidates.addAll(a);
        }
        Set<String> b = FORMS.get(foldedKey);
        if (b != null) {
            candidates.addAll(b);
        }
        candidates.removeIf(c -> key(c).equals(foldedKey));
        if (candidates.isEmpty()) {
            return null;
        }
        for (String c : candidates) {
            boolean feminine = c.toLowerCase(Locale.ROOT).endsWith("a");
            if (feminine != surnameDeclined) {
                return c;
            }
        }
        return candidates.iterator().next();
    }

    private static void register(String name) {
        NOMINATIVES.add(key(name));
        addForms(name, FORMS);
    }

    // Da li je rec poznato muško/žensko ime u nominativu (npr. za odredjivanje redosleda u "Jovanovic Luka")
    public static boolean isKnownFirstName(String word) {
        return word != null && NOMINATIVES.contains(key(word));
    }

    private static String key(String s) {
        return grammarUtils.foldDiacritics(s).toLowerCase(Locale.ROOT).trim();
    }

    // Padezni oblici imena (akuzativ/genitiv/dativ/instrumental) -> nominativ, po pravilima za muska i zenska imena
    private static void addForms(String nominative, Map<String, Set<String>> target) {
        String n = nominative;
        String lower = n.toLowerCase(Locale.ROOT);
        String stem;
        String[] endings;
        if (lower.endsWith("a")) {
            stem = n.substring(0, n.length() - 1);
            endings = new String[]{"u", "e", "i", "om", "o"};
            // Luka -> Luci, Olga -> Olgi
            String sl = stem.toLowerCase(Locale.ROOT);
            if (sl.endsWith("k")) {
                put(target, stem.substring(0, stem.length() - 1) + "ci", nominative);
            } else if (sl.endsWith("g")) {
                put(target, stem.substring(0, stem.length() - 1) + "zi", nominative);
            } else if (sl.endsWith("h")) {
                put(target, stem.substring(0, stem.length() - 1) + "si", nominative);
            }
        } else if (lower.endsWith("o")) {
            stem = n.substring(0, n.length() - 1);
            endings = new String[]{"a", "u", "om"};
        } else if (lower.endsWith("e")) {
            stem = n.substring(0, n.length() - 1);
            endings = new String[]{"a", "u", "em"};
        } else {
            stem = n;
            endings = new String[]{"a", "u", "om", "e"};
            // nepostojano "a": Petar -> Petra, Lazar -> Lazra (uz redovno Lazara)
            if (lower.endsWith("ar") && lower.length() > 3) {
                String dropped = n.substring(0, n.length() - 2) + n.charAt(n.length() - 1);
                for (String e : new String[]{"a", "u", "om", "e"}) {
                    put(target, dropped + e, nominative);
                }
            }
        }
        for (String e : endings) {
            put(target, stem + e, nominative);
        }
    }

    private static void put(Map<String, Set<String>> target, String form, String nominative) {
        target.computeIfAbsent(key(form), k -> new LinkedHashSet<>()).add(nominative);
    }
}
