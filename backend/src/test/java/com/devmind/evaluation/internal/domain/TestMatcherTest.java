package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.evaluation.internal.domain.TestMatcher.Match;
import com.devmind.evaluation.internal.domain.TestMatcher.Recommendation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TestMatcherTest {

    private static final String BASE = "com.x.AbstractServiceTests";
    private static final String JPA = "com.x.ServiceJpaTests";
    private static final String JDBC = "com.x.ServiceJdbcTests";
    private static final Map<String, Set<String>> SUPERCLASSES = Map.of(JPA, Set.of(BASE), JDBC, Set.of(BASE));

    private static Recommendation method(String key, String confidence) {
        return new Recommendation(key, false, confidence);
    }

    @Test
    void matchesAMethodByClassAndNameIgnoringParameters() {
        // Given
        Recommendation exact = method("com.x.OwnerTests#findsOwner()", "HIGH");

        // When
        Match match = TestMatcher.match(
                List.of(exact), Set.of("com.x.OwnerTests#findsOwner", "com.x.OwnerTests#other"), Map.of());

        // Then
        assertThat(match.coveredFailing()).containsExactly("com.x.OwnerTests#findsOwner");
        assertThat(match.hits()).containsExactly(exact);
        assertThat(match.coveredClasses()).containsExactly("com.x.OwnerTests");
    }

    @Test
    void aClassLevelRecommendationCoversEveryMethodOfItsClass() {
        // When
        Match match = TestMatcher.match(
                List.of(new Recommendation("com.x.OwnerTests", true, "LOW")),
                Set.of("com.x.OwnerTests#a", "com.x.OwnerTests#b", "com.x.PetTests#c"),
                Map.of());

        // Then
        assertThat(match.coveredFailing()).containsExactlyInAnyOrder("com.x.OwnerTests#a", "com.x.OwnerTests#b");
        assertThat(match.failingClasses()).containsExactlyInAnyOrder("com.x.OwnerTests", "com.x.PetTests");
        assertThat(match.coveredClasses()).containsExactly("com.x.OwnerTests");
    }

    @Test
    void anAbstractBaseMethodCoversTheSameMethodInEverySubclass() {
        // Given: the method is declared in the base; Surefire reports it under each concrete class
        Recommendation inherited = method(BASE + "#shouldFindOwners()", "HIGH");

        // When
        Match match = TestMatcher.match(
                List.of(inherited),
                Set.of(JPA + "#shouldFindOwners", JDBC + "#shouldFindOwners", JDBC + "#shouldFindPets"),
                SUPERCLASSES);

        // Then
        assertThat(match.coveredFailing())
                .containsExactlyInAnyOrder(JPA + "#shouldFindOwners", JDBC + "#shouldFindOwners");
        assertThat(match.coveredClasses()).containsExactlyInAnyOrder(JPA, JDBC);
    }

    @Test
    void aSubclassRecommendationDoesNotCoverItsSiblings() {
        // When
        Match match = TestMatcher.match(
                List.of(method(JPA + "#shouldFindOwners()", "HIGH")),
                Set.of(JPA + "#shouldFindOwners", JDBC + "#shouldFindOwners"),
                SUPERCLASSES);

        // Then
        assertThat(match.coveredFailing()).containsExactly(JPA + "#shouldFindOwners");
    }

    @Test
    void comparesNestedClassesAsTheIndexWritesThem() {
        // When
        Match match = TestMatcher.match(
                List.of(method("com.x.OwnerTests.Paging#firstPage()", "MEDIUM")),
                Set.of("com.x.OwnerTests$Paging#firstPage"),
                Map.of());

        // Then
        assertThat(match.coveredFailing()).containsExactly("com.x.OwnerTests$Paging#firstPage");
    }

    @Test
    void aRecommendationThatCoversNothingIsNoHit() {
        // When
        Match match = TestMatcher.match(
                List.of(method("com.x.PetTests#adds()", "LOW")), Set.of("com.x.OwnerTests#finds"), Map.of());

        // Then
        assertThat(match.hits()).isEmpty();
        assertThat(match.coveredFailing()).isEmpty();
        assertThat(match.coveredClasses()).isEmpty();
    }
}
