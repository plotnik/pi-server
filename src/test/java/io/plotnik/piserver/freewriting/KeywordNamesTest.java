package io.plotnik.piserver.freewriting;

import com.ibm.icu.lang.UCharacter;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KeywordNamesTest {
    @Test void matchesContractAndUnicodeVersion() {
        assertEquals("15.1.0.0", UCharacter.getUnicodeVersion().toString());
        assertEquals("москва a strasse σ", KeywordNames.normalize("  МОСКВА\n\u0085 Ａ Straße  ς "));
        assertEquals("σσσ ffi k 1", KeywordNames.normalize("Σσς ﬃ K ①"));
        assertEquals("\uFEFF", KeywordNames.normalize("\uFEFF"));
        assertEquals("𐐨", KeywordNames.normalize("𐐀"));
        for (int cp : new int[]{9,10,11,12,13,28,29,30,31,32,0x85,0xa0,0x1680,0x2000,0x2001,0x2002,0x2003,0x2004,0x2005,0x2006,0x2007,0x2008,0x2009,0x200a,0x2028,0x2029,0x202f,0x205f,0x3000}) {
            String ws = Character.toString(cp);
            assertEquals("a b",KeywordNames.normalize(ws+"A"+ws+ws+"B"+ws));
        }
    }
}
