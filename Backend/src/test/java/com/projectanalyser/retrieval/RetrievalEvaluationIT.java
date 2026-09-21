package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Measures retrieval quality against a fixed question set.
 *
 * <p>Without this, "did that change help?" is unanswerable and every prompt or
 * ranking tweak is superstition (plan.md, Evaluation). The metric is recall@k:
 * of the files an answer genuinely needs, how many made it into the retrieved
 * context. Recall rather than precision because the tool loop can discard an
 * irrelevant chunk at almost no cost, while a file that never arrives is one the
 * model has no reason to go and look for.
 *
 * <p>Run it against a repository this instance has already indexed:
 *
 * <pre>
 *   EVAL_REPOSITORY_ID=1 EVAL_SUITE=self ./gradlew test --tests '*RetrievalEvaluationIT'
 * </pre>
 *
 * It needs the database and the embeddings API, so it is opt-in and skipped
 * everywhere else. It reports rather than gates: the assertion at the end is a
 * floor low enough that only a genuine regression trips it, and the number to
 * watch is the one printed.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "EVAL_REPOSITORY_ID", matches = "\\d+")
class RetrievalEvaluationIT {

    private static final Logger log = LoggerFactory.getLogger(RetrievalEvaluationIT.class);

    /** A floor, not a target. Below this something is broken rather than merely worse. */
    private static final double MINIMUM_RECALL = 0.60;

    private static final int K = 10;

    @Autowired
    private RetrievalService retrieval;

    @Autowired
    private ObjectMapper json;

    private record Question(String text, List<String> expected) {}

    private record Outcome(Question question, List<String> retrieved, double recall) {}

    @Test
    @DisplayName("recall@10 over the fixed question set")
    void measureRecall() throws IOException {
        long repositoryId = Long.parseLong(System.getenv("EVAL_REPOSITORY_ID"));
        String suiteName = System.getenv().getOrDefault("EVAL_SUITE", "self");

        List<Question> questions = load(suiteName);
        assertThat(questions)
                .withFailMessage("No suite named '%s' in eval/retrieval-questions.json", suiteName)
                .isNotEmpty();

        List<Outcome> outcomes = new ArrayList<>(questions.size());
        for (Question question : questions) {
            RetrievalResult result = retrieval.retrieve(repositoryId, question.text(), K);
            List<String> paths = result.chunks().stream().map(ChunkHit::path).distinct().toList();

            long found = question.expected().stream()
                    .filter(expected -> paths.stream().anyMatch(path -> path.endsWith(expected)))
                    .count();
            outcomes.add(new Outcome(question, paths, (double) found / question.expected().size()));
        }

        report(suiteName, outcomes);

        double mean = outcomes.stream().mapToDouble(Outcome::recall).average().orElse(0);
        assertThat(mean)
                .withFailMessage("Mean recall@%d fell to %.2f, below the %.2f floor. "
                                + "Retrieval has regressed - see the per-question breakdown above.",
                        K, mean, MINIMUM_RECALL)
                .isGreaterThanOrEqualTo(MINIMUM_RECALL);
    }

    /**
     * Prints the per-question breakdown, not just the average.
     *
     * A mean on its own says something changed and never says what: two questions
     * collapsing to zero and everything else improving averages out to "fine".
     * The misses are the actionable part.
     */
    private static void report(String suite, List<Outcome> outcomes) {
        double mean = outcomes.stream().mapToDouble(Outcome::recall).average().orElse(0);
        long perfect = outcomes.stream().filter(outcome -> outcome.recall() >= 1.0).count();

        log.info("Retrieval evaluation - suite '{}': mean recall@{} = {} ({}/{} fully covered)",
                suite, K, String.format("%.2f", mean), perfect, outcomes.size());

        outcomes.stream()
                .filter(outcome -> outcome.recall() < 1.0)
                .forEach(outcome -> log.info("  MISS {}  expected {} - retrieved {}",
                        outcome.question().text(),
                        outcome.question().expected(),
                        outcome.retrieved()));
    }

    private List<Question> load(String suiteName) throws IOException {
        try (InputStream stream = new ClassPathResource("eval/retrieval-questions.json").getInputStream()) {
            JsonNode root = json.readTree(stream);
            for (JsonNode suite : root.get("suites")) {
                if (!suite.get("repository").asString().equalsIgnoreCase(suiteName)) {
                    continue;
                }
                List<Question> questions = new ArrayList<>();
                for (JsonNode node : suite.get("questions")) {
                    List<String> expected = new ArrayList<>();
                    node.get("expect").forEach(path -> expected.add(path.asString()));
                    questions.add(new Question(node.get("question").asString(), expected));
                }
                return questions;
            }
        }
        return List.of();
    }
}
