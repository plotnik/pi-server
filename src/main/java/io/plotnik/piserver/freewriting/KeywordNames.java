package io.plotnik.piserver.freewriting;

import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.text.Normalizer2;

/** Unicode 15.1 NFKC, full default case folding, then Python-compatible whitespace. */
public final class KeywordNames {
    private KeywordNames() {}

    public static String normalize(String input) {
        if (input == null) throw new IllegalArgumentException("Keyword must not be null");
        String folded = UCharacter.foldCase(Normalizer2.getNFKCInstance().normalize(input), true);
        StringBuilder result = new StringBuilder();
        boolean space = false;
        for (int cp : folded.codePoints().toArray()) {
            if (whitespace(cp)) {
                space = result.length() > 0;
            } else {
                if (space) result.append(' ');
                result.appendCodePoint(cp);
                space = false;
            }
        }
        return result.toString();
    }

    public static String required(String input) {
        String result = normalize(input);
        if (result.isEmpty()) throw new IllegalArgumentException("Keyword must not be empty");
        return result;
    }

    private static boolean whitespace(int cp) {
        return cp >= 0x09 && cp <= 0x0d || cp >= 0x1c && cp <= 0x20
                || cp == 0x85 || cp == 0xa0 || cp == 0x1680 || cp >= 0x2000 && cp <= 0x200a
                || cp == 0x2028 || cp == 0x2029 || cp == 0x202f || cp == 0x205f || cp == 0x3000;
    }
}
