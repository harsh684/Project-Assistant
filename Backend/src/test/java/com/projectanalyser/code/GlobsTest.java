package com.projectanalyser.code;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class GlobsTest {

    @Test
    @DisplayName("* stops at a separator, ** crosses them")
    void starDepth() {
        assertThat(matches("src/*.java", "src/Main.java")).isTrue();
        assertThat(matches("src/*.java", "src/deep/Main.java")).isFalse();
        assertThat(matches("src/**/*.java", "src/deep/nested/Main.java")).isTrue();
    }

    @Test
    @DisplayName("**/ also matches zero directories, which is the case people forget")
    void doubleStarMatchesZeroDirectories() {
        // Without this, "src/**/*.java" would miss a file sitting directly in src,
        // and a path filter would silently exclude the file being asked about.
        assertThat(matches("src/**/*.java", "src/Main.java")).isTrue();
    }

    @Test
    @DisplayName("regex metacharacters in a glob are literals")
    void escapesMetacharacters() {
        assertThat(matches("src/a.b.java", "src/a.b.java")).isTrue();
        assertThat(matches("src/a.b.java", "src/axbxjava")).isFalse();
        assertThat(matches("src/(x).java", "src/(x).java")).isTrue();
    }

    @Test
    @DisplayName("matching is on forward slashes regardless of host platform")
    void normalisesSeparators() {
        assertThat(matches("src\\**\\*.ts", "src/app/main.ts")).isTrue();
    }

    @Test
    @DisplayName("no filter means match everything")
    void nullPatternMatchesAll() {
        assertThat(Globs.compile(null)).isNull();
        assertThat(Globs.compile("  ")).isNull();
        assertThat(Globs.matches(null, "anything/at/all.txt")).isTrue();
    }

    @Test
    void questionMarkMatchesOneNonSeparator() {
        assertThat(matches("src/Ma?n.java", "src/Main.java")).isTrue();
        assertThat(matches("src/Ma?n.java", "src/Ma/n.java")).isFalse();
    }

    private static boolean matches(String glob, String path) {
        Pattern compiled = Globs.compile(glob);
        return Globs.matches(compiled, path);
    }
}
