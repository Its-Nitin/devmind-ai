package com.devmind.retrieval.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.retrieval.internal.domain.QueryAnalyzer.Analysis;
import java.util.List;
import org.junit.jupiter.api.Test;

class QueryAnalyzerTest {

    @Test
    void findsTokensThatLookLikeCodeAndIgnoresProse() {
        // When
        Analysis analysis = QueryAnalyzer.analyze(
                "Where does OwnerService call findOwnerById, ROLE_ checks or Owner#getPets? See e.g. the README.",
                "",
                List.of(),
                3,
                8);

        // Then
        assertThat(analysis.identifierTokens())
                .containsExactly("OwnerService", "findOwnerById", "ROLE_", "Owner#getPets", "README");
    }

    @Test
    void treatsDottedNamesAsIdentifiersOnlyWithACapitalizedPart() {
        // When
        Analysis analysis =
                QueryAnalyzer.analyze("Is ClinicService.savePet set in application.properties?", "", List.of(), 3, 8);

        // Then
        assertThat(analysis.identifierTokens()).containsExactly("ClinicService.savePet");
    }

    @Test
    void appendsTheSplitIdentifiersToTheLexicalText() {
        // When
        Analysis analysis = QueryAnalyzer.analyze("Who calls findOwnerById?", "find owner by id", List.of(), 3, 8);

        // Then
        assertThat(analysis.lexicalText()).isEqualTo("Who calls findOwnerById? find owner by id");
        assertThat(analysis.orTerms()).containsExactly("who", "calls", "findownerbyid", "find", "owner", "by", "id");
    }

    @Test
    void leavesStopWordsOutOfTheOrTermsOnly() {
        // When
        Analysis analysis = QueryAnalyzer.analyze(
                "What does the findOwnerById method do?",
                "find owner by id",
                List.of("what", "does", "the", "do", "by"),
                3,
                8);

        // Then: the AND text keeps every word
        assertThat(analysis.orTerms()).containsExactly("findownerbyid", "method", "find", "owner", "id");
        assertThat(analysis.lexicalText()).isEqualTo("What does the findOwnerById method do? find owner by id");
    }

    @Test
    void keepsTheQuestionAloneWhenNothingSplits() {
        // When
        Analysis analysis = QueryAnalyzer.analyze("how are visits validated", " ", List.of(), 3, 8);

        // Then
        assertThat(analysis.lexicalText()).isEqualTo("how are visits validated");
    }

    @Test
    void looksUpCompoundTokensWholeAndByTheirParts() {
        // When
        Analysis analysis =
                QueryAnalyzer.analyze("What does Owner#getPets return to ClinicService.savePet?", "", List.of(), 3, 8);

        // Then
        assertThat(analysis.symbolTerms())
                .containsExactly(
                        "Owner#getPets", "Owner", "getPets", "ClinicService.savePet", "ClinicService", "savePet");
    }

    @Test
    void looksUpAShortQuestionWholeWithoutItsPunctuation() {
        // When
        Analysis analysis = QueryAnalyzer.analyze("  owner service? ", "", List.of(), 3, 8);

        // Then
        assertThat(analysis.identifierTokens()).isEmpty();
        assertThat(analysis.symbolTerms()).containsExactly("owner service");
    }

    @Test
    void doesNotLookUpALongQuestionWhole() {
        // When
        Analysis analysis = QueryAnalyzer.analyze("how are new visits validated", "", List.of(), 3, 8);

        // Then
        assertThat(analysis.symbolTerms()).isEmpty();
    }

    @Test
    void capsTheSymbolTerms() {
        // When
        Analysis analysis = QueryAnalyzer.analyze("AaB BbC CcD DdE", "", List.of(), 1, 2);

        // Then
        assertThat(analysis.identifierTokens()).hasSize(4);
        assertThat(analysis.symbolTerms()).containsExactly("AaB", "BbC");
    }

    @Test
    void listsEachTokenAndTermOnce() {
        // When
        Analysis analysis =
                QueryAnalyzer.analyze("OwnerService and OwnerService again, owner OWNER", "", List.of(), 1, 8);

        // Then
        assertThat(analysis.identifierTokens()).containsExactly("OwnerService", "OWNER");
        assertThat(analysis.orTerms()).containsExactly("ownerservice", "and", "again", "owner");
    }
}
