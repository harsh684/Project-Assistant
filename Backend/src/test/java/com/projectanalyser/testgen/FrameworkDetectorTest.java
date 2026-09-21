package com.projectanalyser.testgen;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.code.SourceFileSummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Detection across the ecosystems this is meant to support.
 *
 * The manifests below are trimmed but real in shape - the dependency keys are
 * spelled as the actual tools spell them, because that is the whole basis of
 * the match and a paraphrased fixture would test nothing.
 */
class FrameworkDetectorTest {

    private FrameworkDetector detectorWith(List<SourceFileContent> files) {
        CodeQueryStore code = mock(CodeQueryStore.class);
        when(code.allFileContents(anyLong(), anyInt())).thenReturn(files);
        when(code.listFiles(anyLong())).thenReturn(List.of());
        return new FrameworkDetector(code);
    }

    private static SourceFileContent file(String path, String content) {
        return new SourceFileContent(path.hashCode(), path, "x", 10, false, content);
    }

    /* ------------------------------------------------------------------ JVM */

    @Test
    @DisplayName("Spring Boot from a Maven pom, with JUnit 5")
    void springBootMaven() {
        var profile = detectorWith(List.of(file("pom.xml", """
                <project><dependencies>
                  <dependency><groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-web</artifactId></dependency>
                  <dependency><groupId>org.junit.jupiter</groupId>
                    <artifactId>junit-jupiter</artifactId></dependency>
                </dependencies></project>
                """))).detect(1L, "src/main/java/com/example/OwnerController.java");

        assertThat(profile.framework()).isEqualTo("Spring Boot");
        assertThat(profile.testFramework()).isEqualTo("junit5");
        assertThat(profile.conventions()).contains("@WebMvcTest");
    }

    @Test
    @DisplayName("a plain Maven project is Java, not Spring Boot")
    void plainMaven() {
        var profile = detectorWith(List.of(file("pom.xml",
                "<project><dependencies><dependency><artifactId>guava</artifactId>"
                        + "</dependency></dependencies></project>")))
                .detect(1L, "src/main/java/com/example/Thing.java");

        assertThat(profile.framework()).isEqualTo("Java");
    }

    /* ------------------------------------------------------- JS ecosystem */

    @Test
    @DisplayName("React Native wins over React, which it also declares")
    void reactNativeBeatsReact() {
        // The ordering trap: React Native projects depend on react too, and
        // matching the more general rule first gives them web conventions and
        // tests that call document.querySelector on a phone.
        var profile = detectorWith(List.of(file("package.json", """
                { "dependencies": { "react": "18.2.0", "react-native": "0.73.0" },
                  "devDependencies": { "jest": "29.0.0" } }
                """))).detect(1L, "src/screens/Home.tsx");

        assertThat(profile.framework()).isEqualTo("React Native");
        assertThat(profile.conventions()).contains("@testing-library/react-native");
    }

    @Test
    @DisplayName("Next.js wins over React")
    void nextBeatsReact() {
        var profile = detectorWith(List.of(file("package.json",
                "{ \"dependencies\": { \"react\": \"18\", \"next\": \"14\" } }")))
                .detect(1L, "app/page.tsx");

        assertThat(profile.framework()).isEqualTo("Next.js");
    }

    @Test
    @DisplayName("React on vitest is detected as vitest, not assumed to be jest")
    void reactPicksTheRealRunner() {
        // Guessing the runner from the framework produces a file that does not run.
        var profile = detectorWith(List.of(file("package.json", """
                { "dependencies": { "react": "18.2.0" },
                  "devDependencies": { "vitest": "1.2.0", "@testing-library/react": "14.0.0" } }
                """))).detect(1L, "src/components/Button.tsx");

        assertThat(profile.framework()).isEqualTo("React");
        assertThat(profile.testFramework()).isEqualTo("vitest");
    }

    @Test
    @DisplayName("Angular, Vue and NestJS are each recognised")
    void otherJsFrameworks() {
        assertThat(detectorWith(List.of(file("package.json",
                "{ \"dependencies\": { \"@angular/core\": \"17\" }, "
                        + "\"devDependencies\": { \"jasmine-core\": \"5\" } }")))
                .detect(1L, "src/app/user.service.ts").framework()).isEqualTo("Angular");

        assertThat(detectorWith(List.of(file("package.json",
                "{ \"dependencies\": { \"vue\": \"3.4\" }, \"devDependencies\": { \"vitest\": \"1\" } }")))
                .detect(1L, "src/components/Card.vue").framework()).isEqualTo("Vue");

        assertThat(detectorWith(List.of(file("package.json",
                "{ \"dependencies\": { \"@nestjs/core\": \"10\" } }")))
                .detect(1L, "src/users/users.service.ts").framework()).isEqualTo("NestJS");
    }

    /* --------------------------------------------------------------- Python */

    @Test
    @DisplayName("Django, FastAPI and Flask are told apart")
    void pythonFrameworks() {
        assertThat(detectorWith(List.of(file("requirements.txt", "Django==5.0\npytest==8.0")))
                .detect(1L, "app/views.py").framework()).isEqualTo("Django");

        assertThat(detectorWith(List.of(file("requirements.txt", "fastapi==0.110\nuvicorn")))
                .detect(1L, "app/main.py").framework()).isEqualTo("FastAPI");

        assertThat(detectorWith(List.of(file("requirements.txt", "Flask==3.0")))
                .detect(1L, "app/routes.py").framework()).isEqualTo("Flask");
    }

    @Test
    @DisplayName("FastAPI conventions mention dependency_overrides, not patching")
    void fastApiConventionsAreSpecific() {
        // The detail that separates a test a FastAPI maintainer accepts from one
        // that monkeypatches its way around the framework's own hook.
        var profile = detectorWith(List.of(file("pyproject.toml", "[project]\ndependencies=[\"fastapi\"]")))
                .detect(1L, "app/main.py");

        assertThat(profile.conventions()).contains("dependency_overrides");
    }

    /* ------------------------------------------------------- .NET, PHP, Go */

    @Test
    @DisplayName("ASP.NET Core and its runner")
    void dotnet() {
        var profile = detectorWith(List.of(file("src/Api/Api.csproj", """
                <Project Sdk="Microsoft.NET.Sdk.Web">
                  <ItemGroup><PackageReference Include="xunit" Version="2.6.0" /></ItemGroup>
                </Project>
                """))).detect(1L, "src/Api/Controllers/UserController.cs");

        assertThat(profile.framework()).isEqualTo("ASP.NET Core");
        assertThat(profile.testFramework()).isEqualTo("xunit");
    }

    @Test
    @DisplayName("Laravel, with Pest preferred when the project has it")
    void laravel() {
        var profile = detectorWith(List.of(file("composer.json", """
                { "require": { "laravel/framework": "^11.0" },
                  "require-dev": { "pestphp/pest": "^2.0" } }
                """))).detect(1L, "app/Services/BillingService.php");

        assertThat(profile.framework()).isEqualTo("Laravel");
        assertThat(profile.testFramework()).isEqualTo("pest");
        assertThat(profile.conventions()).contains("RefreshDatabase");
    }

    @Test
    @DisplayName("Go needs no manifest dependency, only a module")
    void go() {
        var profile = detectorWith(List.of(file("go.mod", "module github.com/example/svc\n\ngo 1.22")))
                .detect(1L, "internal/billing/charge.go");

        assertThat(profile.framework()).isEqualTo("Go");
        assertThat(profile.conventions()).contains("table-driven");
    }

    /* ------------------------------------------------------------ monorepo */

    @Test
    @DisplayName("in a monorepo, the nearest manifest governs")
    void monorepoPicksTheNearestManifest() {
        // A Spring service and a React app in one repository must not be handed
        // each other's conventions.
        List<SourceFileContent> files = List.of(
                file("services/api/pom.xml",
                        "<project><dependencies><dependency><artifactId>spring-boot-starter</artifactId>"
                                + "</dependency></dependencies></project>"),
                file("web/package.json",
                        "{ \"dependencies\": { \"react\": \"18\" }, \"devDependencies\": { \"vitest\": \"1\" } }"));

        assertThat(detectorWith(files).detect(1L, "web/src/App.tsx").framework())
                .isEqualTo("React");
        assertThat(detectorWith(files).detect(1L, "services/api/src/main/java/A.java").framework())
                .isEqualTo("Spring Boot");
    }

    /* -------------------------------------------------------- degradation */

    @Test
    @DisplayName("no manifest falls back to the language, and says it guessed")
    void guessesFromExtension() {
        var profile = detectorWith(List.of(file("README.md", "# hello")))
                .detect(1L, "scripts/tool.py");

        assertThat(profile.confidence()).isEqualTo(FrameworkProfile.Confidence.GUESSED);
        assertThat(profile.language()).isEqualTo("python");
        assertThat(profile.isUsable()).isTrue();
    }

    @Test
    @DisplayName("an unrecognised language is refused rather than guessed at")
    void refusesTheUnknown() {
        var profile = detectorWith(List.of(file("README.md", "# hello")))
                .detect(1L, "data/model.xyz");

        assertThat(profile.isUsable()).isFalse();
    }

    @Test
    @DisplayName("existing tests raise confidence from declared to confirmed")
    void existingTestsConfirm() {
        CodeQueryStore code = mock(CodeQueryStore.class);
        when(code.allFileContents(anyLong(), anyInt())).thenReturn(List.of(file("pom.xml",
                "<project><dependencies><dependency><artifactId>spring-boot-starter</artifactId>"
                        + "</dependency></dependencies></project>")));
        when(code.listFiles(anyLong())).thenReturn(List.of(
                new SourceFileSummary(1, "src/test/java/AThing.java", "java", 30, 900, true)));

        var profile = new FrameworkDetector(code).detect(1L, "src/main/java/A.java");

        assertThat(profile.confidence()).isEqualTo(FrameworkProfile.Confidence.CONFIRMED);
        assertThat(profile.evidence()).anyMatch(e -> e.contains("existing tests"));
    }
}
