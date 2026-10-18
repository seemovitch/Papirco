package agent;

//Tokenizuje tekst pre slanja AI modelu (reci/brojevi/interpunkcija kao odvojeni tokeni)
//made by: @seemovitch

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Tokenizer implements Serializable {

    private static final long serialVersionUID = 1L;
    // UNICODE_CHARACTER_CLASS - inace \w je ASCII-only, pa bi diakritička slova (ć,č,đ,š,ž) i cirilica
    // razbijala reci na komade (npr. "Dorćol" -> "Dor","ć","ol") umesto da ostanu jedan token
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\\w+|[^\\w\\s]", Pattern.UNICODE_CHARACTER_CLASS);

    public List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }

        Matcher matcher = TOKEN_PATTERN.matcher(text);
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }

    public int countTokens(String text) {
        return tokenize(text).size();
    }
}
