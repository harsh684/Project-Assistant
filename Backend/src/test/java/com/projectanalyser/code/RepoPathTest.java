package com.projectanalyser.code;

import com.projectanalyser.common.error.BadRequestException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Path validation is the security boundary the tool surface rests on, so this
 * suite is written adversarially: every case is something an injected
 * instruction in a repository file might get the model to ask for.
 */
class RepoPathTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "../secrets.env",
            "src/../../etc/passwd",
            "src/main/../../../../../../etc/shadow",
            "/etc/passwd",
            "//server/share/file.txt",
            "C:/Windows/System32/config",
            "c:\\Windows\\win.ini",
            "..\\..\\.env"
    })
    @DisplayName("rejects anything that could name a file outside the repository")
    void rejectsEscapes(String hostile) {
        assertThatThrownBy(() -> RepoPath.of(hostile))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("rejects a NUL byte, which some filesystems truncate at")
    void rejectsNulByte() {
        assertThatThrownBy(() -> RepoPath.of("src/Main.java\u0000.png"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("rejects an empty or blank path rather than defaulting to the root")
    void rejectsBlank() {
        assertThatThrownBy(() -> RepoPath.of("   ")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> RepoPath.of(null)).isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("normalises the forms a model actually emits")
    void normalises() {
        assertThat(RepoPath.of("./src/main/Foo.java").value()).isEqualTo("src/main/Foo.java");
        assertThat(RepoPath.of("src\\main\\Foo.java").value()).isEqualTo("src/main/Foo.java");
        assertThat(RepoPath.of("src//main///Foo.java").value()).isEqualTo("src/main/Foo.java");
        assertThat(RepoPath.of("  src/main/Foo.java  ").value()).isEqualTo("src/main/Foo.java");
    }

    @Test
    @DisplayName("a dot in a filename is not a traversal segment")
    void allowsDottedNames() {
        assertThat(RepoPath.of("config/.eslintrc.json").value()).isEqualTo("config/.eslintrc.json");
        assertThat(RepoPath.of("a..b/file.txt").value()).isEqualTo("a..b/file.txt");
    }

    @Test
    @DisplayName("the empty directory means the repository root, and only there")
    void directoryAllowsRoot() {
        assertThat(RepoPath.directory(null)).isEmpty();
        assertThat(RepoPath.directory("")).isEmpty();
        assertThat(RepoPath.directory(".")).isEmpty();
        assertThat(RepoPath.directory("src/main")).isEqualTo("src/main/");
        assertThatThrownBy(() -> RepoPath.directory("../etc")).isInstanceOf(BadRequestException.class);
    }

    @Test
    void extension() {
        assertThat(RepoPath.of("src/Main.JAVA").extension()).isEqualTo("java");
        assertThat(RepoPath.of("Makefile").extension()).isEmpty();
        assertThat(RepoPath.of("src.dir/Makefile").extension()).isEmpty();
    }
}
