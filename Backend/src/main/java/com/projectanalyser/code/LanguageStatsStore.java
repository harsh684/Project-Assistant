package com.projectanalyser.code;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Language mix per repository, by lines of code.
 *
 * One grouped query for every repository being listed rather than one per card.
 * A list endpoint that issues a query per row is the classic N+1, and it is
 * worth avoiding here even at five repositories because it is the shape that
 * quietly becomes a problem rather than an obviously wrong thing anyone would
 * notice.
 */
@Repository
public class LanguageStatsStore {

    /** One row per repository/language pair, already summed. */
    private record Row(long repositoryId, String language, long loc) {}

    private final JdbcClient jdbc;

    public LanguageStatsStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Map<Long, List<LanguageShare>> forRepositories(Collection<Long> repositoryIds) {
        if (repositoryIds.isEmpty()) {
            return Map.of();
        }
        List<Row> rows = jdbc.sql("""
                        SELECT repository_id, COALESCE(language, 'other') AS language, SUM(loc) AS loc
                          FROM source_files
                         WHERE repository_id IN (:ids)
                         GROUP BY repository_id, COALESCE(language, 'other')
                         ORDER BY repository_id, SUM(loc) DESC
                        """)
                .param("ids", repositoryIds)
                .query((rs, rowNum) -> new Row(
                        rs.getLong("repository_id"), rs.getString("language"), rs.getLong("loc")))
                .list();

        Map<Long, Long> totals = new LinkedHashMap<>();
        rows.forEach(row -> totals.merge(row.repositoryId(), row.loc(), Long::sum));

        Map<Long, List<LanguageShare>> byRepository = new LinkedHashMap<>();
        for (Row row : rows) {
            long total = totals.getOrDefault(row.repositoryId(), 0L);
            if (total == 0) {
                continue;
            }
            byRepository.computeIfAbsent(row.repositoryId(), key -> new java.util.ArrayList<>())
                    .add(new LanguageShare(row.language(), Math.round(100.0 * row.loc() / total)));
        }
        return byRepository;
    }
}
