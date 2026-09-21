package com.projectanalyser.testgen;

import com.projectanalyser.code.SourceFileSummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TestPathResolverTest {

    private final TestPathResolver resolver = new TestPathResolver();

    private static final FrameworkProfile SPRING = profile("java", "Spring Boot", "junit5");
    private static final FrameworkProfile REACT = profile("typescript", "React", "vitest");
    private static final FrameworkProfile DJANGO = profile("python", "Django", "pytest");

    @Test
    @DisplayName("mirrors the project's parallel test tree")
    void learnsMavenLayout() {
        var resolution = resolver.resolve(
                "src/main/java/org/example/owner/OwnerController.java", SPRING,
                List.of(source("src/main/java/org/example/owner/OwnerController.java"),
                        test("src/test/java/org/example/owner/OwnerControllerTests.java")));

        // "Tests", not "Test" - the fixture's existing test is OwnerControllerTests,
        // and matching the project beats matching the more common convention.
        // This is petclinic's actual naming.
        assertThat(resolution.path())
                .isEqualTo("src/test/java/org/example/owner/OwnerControllerTests.java");
        assertThat(resolution.learned()).isTrue();
    }

    @Test
    @DisplayName("picks up a Tests suffix when that is what the project uses")
    void learnsPluralSuffix() {
        // Getting this wrong means the runner's glob does not match and the file
        // is silently never executed - which looks like work that was done.
        var resolution = resolver.resolve(
                "src/main/java/org/example/VetController.java", SPRING,
                List.of(test("src/test/java/org/example/OwnerTests.java"),
                        test("src/test/java/org/example/PetTests.java")));

        assertThat(resolution.path()).endsWith("VetControllerTests.java");
    }

    @Test
    @DisplayName("co-locates when the project co-locates")
    void learnsColocation() {
        var resolution = resolver.resolve(
                "src/components/Button.tsx", REACT,
                List.of(source("src/components/Button.tsx"),
                        test("src/components/Card.test.tsx")));

        assertThat(resolution.path()).isEqualTo("src/components/Button.test.tsx");
        assertThat(resolution.learned()).isTrue();
    }

    @Test
    @DisplayName("prefers .spec over .test when that is the project's naming")
    void learnsSpecNaming() {
        var resolution = resolver.resolve(
                "src/app/user.service.ts", profile("typescript", "Angular", "jasmine"),
                List.of(test("src/app/auth.service.spec.ts"),
                        test("src/app/home.component.spec.ts")));

        assertThat(resolution.path()).isEqualTo("src/app/user.service.spec.ts");
    }

    @Test
    @DisplayName("uses a __tests__ directory when the project does")
    void learnsTestsDirectory() {
        var resolution = resolver.resolve(
                "src/lib/format.ts", REACT,
                List.of(test("src/lib/__tests__/parse.test.ts")));

        assertThat(resolution.path()).isEqualTo("src/lib/__tests__/format.test.ts");
    }

    @Test
    @DisplayName("learns the test_ prefix Python uses, and keeps the sub-path")
    void learnsPythonPrefix() {
        var resolution = resolver.resolve(
                "app/services/billing.py", DJANGO,
                List.of(test("tests/test_accounts.py")));

        // The sub-path is preserved rather than flattened to tests/test_billing.py.
        // Flattening reads closer to this fixture's single root-level test, but it
        // collides the moment two packages hold a file of the same name - and
        // silently overwriting a generated test is worse than a directory the
        // project had not created yet. pytest collects either layout.
        assertThat(resolution.path()).isEqualTo("tests/services/test_billing.py");
    }

    @Test
    @DisplayName("falls back to the ecosystem default when there is nothing to learn from")
    void fallsBackByLanguage() {
        assertThat(resolver.resolve("src/main/java/org/example/Thing.java", SPRING, List.of()).path())
                .isEqualTo("src/test/java/org/example/ThingTest.java");
        assertThat(resolver.resolve("app/billing.py", DJANGO, List.of()).path())
                .isEqualTo("tests/test_billing.py");
        assertThat(resolver.resolve("src/Button.tsx", REACT, List.of()).path())
                .isEqualTo("src/Button.test.tsx");
    }

    @Test
    @DisplayName("Go requires _test.go beside the file, never in a test directory")
    void goIsSpecial() {
        var resolution = resolver.resolve(
                "internal/billing/charge.go", profile("go", "Go", "testing"), List.of());

        assertThat(resolution.path()).isEqualTo("internal/billing/charge_test.go");
    }

    @Test
    @DisplayName("a test in another language teaches nothing about this one")
    void ignoresOtherLanguages() {
        // A Java project with a stray JS test must not conclude that Java tests
        // are co-located and named .test.js.
        var resolution = resolver.resolve(
                "src/main/java/org/example/Thing.java", SPRING,
                List.of(test("web/app.test.js")));

        assertThat(resolution.path()).isEqualTo("src/test/java/org/example/ThingTest.java");
        assertThat(resolution.learned()).isFalse();
    }

    private static FrameworkProfile profile(String language, String framework, String runner) {
        return new FrameworkProfile(language, framework, runner, "", "",
                FrameworkProfile.Confidence.CONFIRMED, List.of());
    }

    private static SourceFileSummary source(String path) {
        return new SourceFileSummary(path.hashCode(), path, "x", 100, 4000, false);
    }

    private static SourceFileSummary test(String path) {
        return new SourceFileSummary(path.hashCode(), path, "x", 100, 4000, true);
    }
}
