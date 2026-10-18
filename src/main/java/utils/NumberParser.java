package utils;

//Citanje broja iz teksta celije/prompta bez obzira na format: "5000", "5,000.00" (Excel/engleski), "5.000,00" (srpski),
//"1.234.567", "12 500". Jedno mesto za ovo pravilo, da se pretraga (AIModel) i upis u Excel obrazac (Filler) ne razilaze.
//made by: @seemovitch

import java.util.regex.Pattern;

public final class NumberParser {

    private static final Pattern SPACE_GROUPED = Pattern.compile("-?\\d{1,3}( \\d{3})+([.,]\\d+)?");
    private static final Pattern ONLY_NUMBER_CHARS = Pattern.compile("-?[\\d.,]*\\d");

    private NumberParser() {
    }

    // singleDotGroupIsThousands: "12.500" (jedna tacka, iza nje tacno 3 cifre) je 12500 (srpsko kucanje) umesto 12.5.
    // Za podatke iz baze ostaje false - Excel (DataFormatter) decimalnu vrednost 1.234 ispisuje bas kao "1.234".
    // Vraca null ako tekst nije broj.
    public static Double parse(String raw, boolean singleDotGroupIsThousands) {
        if (raw == null) {
            return null;
        }
        String s = raw.strip().replace(' ', ' ');
        if (SPACE_GROUPED.matcher(s).matches()) {
            s = s.replace(" ", "");
        }
        if (!ONLY_NUMBER_CHARS.matcher(s).matches()) {
            return null;
        }
        int dots = count(s, '.');
        int commas = count(s, ',');
        String intPart;
        String fracPart = "";
        if (dots > 0 && commas > 0) {
            // oba znaka: poslednji je decimalni, drugi deli hiljade ("5.000,00", "5,000.00")
            char decimal = s.lastIndexOf('.') > s.lastIndexOf(',') ? '.' : ',';
            char group = decimal == '.' ? ',' : '.';
            if (count(s, decimal) != 1) {
                return null;
            }
            int at = s.lastIndexOf(decimal);
            intPart = s.substring(0, at);
            fracPart = s.substring(at + 1);
            if (!isGrouped(intPart, group)) {
                return null;
            }
            intPart = intPart.replace(String.valueOf(group), "");
        } else if (dots + commas == 0) {
            intPart = s;
        } else {
            char sep = dots > 0 ? '.' : ',';
            boolean grouped = isGrouped(s, sep);
            if (dots + commas > 1) {
                if (!grouped) {
                    return null;
                }
                intPart = s.replace(String.valueOf(sep), "");
            } else if (grouped && (sep == ',' || singleDotGroupIsThousands)) {
                intPart = s.replace(String.valueOf(sep), "");
            } else {
                int at = s.indexOf(sep);
                intPart = s.substring(0, at);
                fracPart = s.substring(at + 1);
            }
        }
        if (intPart.isEmpty() || intPart.equals("-")) {
            intPart = intPart + "0";
        }
        try {
            return Double.parseDouble(fracPart.isEmpty() ? intPart : intPart + "." + fracPart);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // "-1.234.567" sa sep='.' - prva grupa 1-3 cifre, svaka sledeca tacno 3
    private static boolean isGrouped(String s, char sep) {
        String q = Pattern.quote(String.valueOf(sep));
        return s.matches("-?\\d{1,3}(" + q + "\\d{3})+");
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }
}
