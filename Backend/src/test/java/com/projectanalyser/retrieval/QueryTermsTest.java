package com.projectanalyser.retrieval;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QueryTermsTest {

    @Test
    @DisplayName("picks out code-shaped words and leaves prose alone")
    void identifiers() {
        List<String> terms = QueryTerms.identifiers(
                "How does OwnerController handle findByLastName when the repository is empty?", 8);

        assertThat(terms).contains("OwnerController", "findByLastName");
        assertThat(terms).doesNotContain("does", "handle", "when", "empty");
    }

    @Test
    @DisplayName("a quoted term is taken as a literal even when it looks like prose")
    void quotedTermsWin() {
        assertThat(QueryTerms.identifiers("where is `owner` set?", 8)).contains("owner");
    }

    @Test
    @DisplayName("a qualified name contributes its last segment, which is what the symbols table stores")
    void qualifiedNamesReduceToMember() {
        assertThat(QueryTerms.identifiers("explain `Owner.findByLastName`", 8))
                .contains("findByLastName");
    }

    @Test
    void respectsTheLimit() {
        assertThat(QueryTerms.identifiers(
                "AlphaOne BetaTwo GammaThree DeltaFour EpsilonFive ZetaSix", 3)).hasSize(3);
    }

    /* ------------------------------------------------------ literal extraction */

    @Test
    @DisplayName("finds the longest run a match must contain")
    void longestLiteral() {
        assertThat(QueryTerms.longestLiteral("class\\s+OwnerController")).isEqualTo("OwnerController");
        assertThat(QueryTerms.longestLiteral("SQLGrammarException")).isEqualTo("SQLGrammarException");
    }

    @Test
    @DisplayName("a quantified character is dropped, because it may occur zero times")
    void dropsQuantifiedCharacter() {
        // /colou?r/ matches "color", so "colou" is not required - but "colo" is,
        // and narrowing on it is still sound.
        assertThat(QueryTerms.longestLiteral("colou?r")).isEqualTo("colo");
        assertThat(QueryTerms.longestLiteral("transactional*Manager")).isEqualTo("transactiona");
        assertThat(QueryTerms.longestLiteral("versionX{0,3}")).isEqualTo("version");
    }

    @Test
    @DisplayName("a top-level alternation requires nothing, so narrowing is abandoned")
    void alternationDisablesNarrowing() {
        // The bug this guards: narrowing /findByName|findById/ on "findByName"
        // silently excludes every file that only contains findById, and the search
        // reports success having missed half the matches.
        assertThat(QueryTerms.longestLiteral("findByName|findById")).isNull();
        assertThat(QueryTerms.longestLiteral("a|b|c")).isNull();
    }

    @Test
    @DisplayName("text outside a group is still required when the alternation is inside one")
    void keepsLiteralsOutsideAGroup() {
        assertThat(QueryTerms.longestLiteral("findBy(Name|Id)")).isEqualTo("findBy");
    }

    @Test
    @DisplayName("a literal inside a group is ignored - it may be optional or alternated")
    void ignoresGroupContents() {
        assertThat(QueryTerms.longestLiteral("(optionalPrefix)?x")).isNull();
    }

    @Test
    @DisplayName("returns null rather than a useless one or two characters")
    void refusesShortLiterals() {
        assertThat(QueryTerms.longestLiteral("[A-Z]+")).isNull();
        assertThat(QueryTerms.longestLiteral(".*")).isNull();
        assertThat(QueryTerms.longestLiteral("ab")).isNull();
    }

    @Test
    @DisplayName("a plus keeps its character, because one occurrence is still required")
    void plusKeepsItsCharacter() {
        assertThat(QueryTerms.longestLiteral("Exception\\s+at")).isEqualTo("Exception");
    }
}
