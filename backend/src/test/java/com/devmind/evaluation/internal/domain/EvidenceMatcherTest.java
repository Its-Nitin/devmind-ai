package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.devmind.evaluation.internal.domain.Dataset.Expected;
import org.junit.jupiter.api.Test;

class EvidenceMatcherTest {

    private static final String PATH = "src/main/java/org/acme/rest/OwnerRestControllerV1.java";
    private static final String KEY = "org.acme.rest.OwnerRestControllerV1#getOwner(Integer)";

    @Test
    void matchesBySymbolWhenTheLinesDiffer() {
        Expected expected = new Expected(PATH, "OwnerRestControllerV1#getOwner(Integer)", "89-97");

        assertThat(EvidenceMatcher.matches(expected, PATH, KEY, 200, 210)).isTrue();
    }

    @Test
    void matchesByOverlappingLinesWhenTheSymbolDiffers() {
        Expected expected = new Expected(PATH, "OwnerRestControllerV1#getOwner(Integer)", "89-97");

        // A type's header chunk spans the whole class, so it overlaps the method's lines
        assertThat(EvidenceMatcher.matches(expected, PATH, "org.acme.rest.OwnerRestControllerV1", 1, 300))
                .isTrue();
        assertThat(EvidenceMatcher.matches(expected, PATH, null, 97, 120)).isTrue();
        assertThat(EvidenceMatcher.matches(expected, PATH, null, 98, 120)).isFalse();
    }

    @Test
    void needsTheSamePath() {
        Expected expected = new Expected(PATH, "OwnerRestControllerV1#getOwner(Integer)", "89-97");

        assertThat(EvidenceMatcher.matches(expected, "src/main/java/Other.java", KEY, 89, 97))
                .isFalse();
    }

    @Test
    void matchesAPathAloneWithoutSymbolOrLines() {
        Expected expected = new Expected("src/main/resources/application.properties", null, null);

        assertThat(EvidenceMatcher.matches(expected, "src/main/resources/application.properties", null, 1, 60))
                .isTrue();
    }

    @Test
    void matchesSymbolKeysWithTheirPackageAndIgnoresWhitespace() {
        assertThat(EvidenceMatcher.symbolMatches("Owner#find(Integer, String)", "org.acme.Owner#find(Integer,String)"))
                .isTrue();
        assertThat(EvidenceMatcher.symbolMatches("Owner", "org.acme.Owner")).isTrue();
        assertThat(EvidenceMatcher.symbolMatches("Owner", "Owner")).isTrue();
        assertThat(EvidenceMatcher.symbolMatches("Outer.Inner#run()", "org.acme.Outer.Inner#run()"))
                .isTrue();
        // a different class that merely ends the same way, a member of the class, an overload
        assertThat(EvidenceMatcher.symbolMatches("Owner", "org.acme.PetOwner")).isFalse();
        assertThat(EvidenceMatcher.symbolMatches("Owner", "org.acme.Owner#getName()"))
                .isFalse();
        assertThat(EvidenceMatcher.symbolMatches("Owner#find(Integer)", "org.acme.Owner#find(String)"))
                .isFalse();
        assertThat(EvidenceMatcher.symbolMatches("Owner", null)).isFalse();
    }

    @Test
    void parsesLineRangesAndSingleLines() {
        assertThat(LineRange.parse("89-97")).isEqualTo(new LineRange(89, 97));
        assertThat(LineRange.parse(" 62 ")).isEqualTo(new LineRange(62, 62));
        assertThatIllegalArgumentException().isThrownBy(() -> LineRange.parse("97-89"));
        assertThatIllegalArgumentException().isThrownBy(() -> LineRange.parse("0-3"));
        assertThatIllegalArgumentException().isThrownBy(() -> LineRange.parse("12-"));
        assertThatIllegalArgumentException().isThrownBy(() -> LineRange.parse("lines 3"));
    }
}
