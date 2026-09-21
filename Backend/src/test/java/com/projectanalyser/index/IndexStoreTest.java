package com.projectanalyser.index;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IndexStoreTest {

    @Test
    @DisplayName("a dotted module specifier resolves to its last segment, not its package")
    void dottedModuleSpecifier() {
        // The bug this guards: taking everything before the last dot yields
        // "org.springframework.samples.petclinic.owner", which is a package and
        // matches no filename - so every Java and Python import resolved to
        // nothing and the import graph came out empty.
        assertThat(IndexStore.candidateNames("org.springframework.samples.petclinic.owner.Owner"))
                .contains("Owner");
        assertThat(IndexStore.candidateNames("app.models.user")).contains("user");
    }

    @Test
    @DisplayName("a path specifier has its file extension stripped")
    void pathSpecifier() {
        assertThat(IndexStore.candidateNames("./owner/OwnerService.js")).contains("OwnerService");
        assertThat(IndexStore.candidateNames("../lib/parse.ts")).contains("parse");
        assertThat(IndexStore.candidateNames("components/Button")).containsExactly("Button");
    }

    @Test
    @DisplayName("an ambiguous specifier offers both readings rather than guessing")
    void ambiguousSpecifier() {
        // "utils.helpers" is a Python module and a JS file with equal plausibility.
        assertThat(IndexStore.candidateNames("utils.helpers"))
                .containsExactlyInAnyOrder("helpers", "utils");
    }

    @Test
    @DisplayName("a multi-segment package is not offered as a filename")
    void doesNotOfferPackages() {
        assertThat(IndexStore.candidateNames("org.example.Owner"))
                .containsExactly("Owner");
    }

    @Test
    @DisplayName("a wildcard import names a package, so it contributes nothing")
    void wildcardImport() {
        assertThat(IndexStore.candidateNames("java.util.*")).doesNotContain("*");
    }

    @Test
    void handlesEmptyAndWindowsSeparators() {
        assertThat(IndexStore.candidateNames(null)).isEmpty();
        assertThat(IndexStore.candidateNames("  ")).isEmpty();
        assertThat(IndexStore.candidateNames("lib\\deep\\Thing.java")).contains("Thing");
    }
}
