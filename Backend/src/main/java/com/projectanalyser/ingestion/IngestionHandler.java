package com.projectanalyser.ingestion;

import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.index.EmbeddingClient;
import com.projectanalyser.index.IndexStore;
import com.projectanalyser.ingestion.parser.ParsedFile;
import com.projectanalyser.ingestion.parser.SourceParser;
import com.projectanalyser.jobs.JobContext;
import com.projectanalyser.jobs.JobHandler;
import com.projectanalyser.jobs.JobType;
import com.projectanalyser.repository.GitHubRepoRef;
import com.projectanalyser.repository.RepoStatus;
import com.projectanalyser.repository.SourceRepository;
import com.projectanalyser.repository.SourceRepositoryStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a GitHub URL into a searchable index.
 *
 * Pipeline: resolve → clone → scan → parse → persist → embed → map.
 *
 * The method is deliberately not transactional. It runs for minutes, and holding
 * a database transaction open for that long would pin a connection and block
 * vacuum; each step commits through its own store instead. Idempotency comes
 * from clearing the repository's index up front, so a retry starts clean.
 */
@Component
public class IngestionHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(IngestionHandler.class);

    private final SourceRepositoryStore repositories;
    private final GitHubClient gitHub;
    private final GitCloneService git;
    private final FileScanner scanner;
    private final SourceParser parser;
    private final IndexStore index;
    private final EmbeddingClient embeddings;
    private final RepoMapBuilder repoMapBuilder;
    private final IngestionProperties properties;
    private final RepositoryStateWriter state;

    public IngestionHandler(SourceRepositoryStore repositories,
                            GitHubClient gitHub,
                            GitCloneService git,
                            FileScanner scanner,
                            SourceParser parser,
                            IndexStore index,
                            EmbeddingClient embeddings,
                            RepoMapBuilder repoMapBuilder,
                            IngestionProperties properties,
                            RepositoryStateWriter state) {
        this.repositories = repositories;
        this.gitHub = gitHub;
        this.git = git;
        this.scanner = scanner;
        this.parser = parser;
        this.index = index;
        this.embeddings = embeddings;
        this.repoMapBuilder = repoMapBuilder;
        this.properties = properties;
        this.state = state;
    }

    @Override
    public JobType type() {
        return JobType.INGEST_REPOSITORY;
    }

    @Override
    public void handle(JobContext context) throws Exception {
        long repositoryId = requireRepositoryId(context);
        SourceRepository repository = repositories.findById(repositoryId)
                .orElseThrow(() -> NotFoundException.repository(repositoryId));
        GitHubRepoRef ref = GitHubRepoRef.parse(repository.getFullName());

        Path checkout = null;
        try {
            // --- resolve -----------------------------------------------------
            context.progress("resolving", 2);
            GitHubClient.RepoMetadata metadata = gitHub.fetchMetadata(ref, null);
            state.applyMetadata(repositoryId, metadata);

            if (metadata.isPrivate()) {
                // Cloning a private repository needs the user's stored GitHub
                // token, which is not persisted yet. Failing clearly beats
                // failing later inside git with an authentication error.
                throw new IllegalStateException(
                        "Private repositories are not supported yet - encrypted token storage is required first.");
            }
            if (metadata.sizeKb() > properties.maxRepoSizeKb()) {
                // Checked before cloning, not after: the whole point is to avoid
                // pulling gigabytes onto disk to then reject it.
                throw new IllegalStateException("Repository is %d MB, over the %d MB limit."
                        .formatted(metadata.sizeKb() / 1024, properties.maxRepoSizeKb() / 1024));
            }

            // --- clone -------------------------------------------------------
            state.setStatus(repositoryId, RepoStatus.CLONING);
            context.progress("cloning", 8);
            GitCloneService.Checkout cloned = git.shallowClone(
                    ref, metadata.defaultBranch(), null, repositoryId);
            checkout = cloned.path();

            // --- scan --------------------------------------------------------
            state.setStatus(repositoryId, RepoStatus.FILTERING);
            context.progress("scanning files", 22);
            FileScanner.ScanResult scan = scanner.scan(checkout);
            if (scan.files().isEmpty()) {
                throw new IllegalStateException(
                        "No indexable source files were found. The repository may contain only assets or generated output.");
            }

            // --- parse and persist -------------------------------------------
            state.setStatus(repositoryId, RepoStatus.PARSING);
            context.progress("parsing", 30);
            index.clear(repositoryId);
            Map<String, Long> fileIds = index.saveFiles(repositoryId, scan.files());

            Map<String, ParsedFile> parsedByPath = new LinkedHashMap<>(scan.files().size());
            Map<String, List<String>> importsByPath = new LinkedHashMap<>();
            List<Long> chunkIds = new ArrayList<>();
            List<String> chunkTexts = new ArrayList<>();

            int processed = 0;
            for (ScannedFile file : scan.files()) {
                ParsedFile parsed = parser.parse(file);
                parsedByPath.put(file.relativePath(), parsed);
                importsByPath.put(file.relativePath(), parsed.imports());

                Long fileId = fileIds.get(file.relativePath());
                index.saveSymbols(repositoryId, fileId, parsed.symbols());
                chunkIds.addAll(index.saveChunks(repositoryId, fileId, parsed.chunks()));
                parsed.chunks().forEach(chunk -> chunkTexts.add(chunk.content()));

                if (++processed % 25 == 0) {
                    context.progress("parsing %d/%d".formatted(processed, scan.files().size()),
                            30 + (int) (25.0 * processed / scan.files().size()));
                }
            }

            int linked = index.linkChunksToSymbols(repositoryId);
            int edges = index.saveImportEdges(repositoryId, fileIds, importsByPath);
            log.info("Repository {}: {} chunks linked to symbols, {} import edges",
                    repository.getFullName(), linked, edges);

            // --- embed -------------------------------------------------------
            //
            // The longest step by far on a free embeddings account, because it is
            // paced against a per-minute token budget rather than limited by
            // bandwidth. Progress is reported per batch: without it the bar sits
            // at 60% for several minutes, which is indistinguishable from a hung
            // job and is the point at which people kill it and report a bug.
            state.setStatus(repositoryId, RepoStatus.EMBEDDING);
            int totalChunks = chunkTexts.size();
            context.progress("embedding %d chunks".formatted(totalChunks), 60);

            List<float[]> vectors = embeddings.embedDocuments(chunkTexts, embedded ->
                    context.progress("embedding %d/%d chunks".formatted(embedded, totalChunks),
                            60 + (int) (30.0 * embedded / Math.max(1, totalChunks))));
            index.attachEmbeddings(chunkIds, vectors);

            // --- repository map ----------------------------------------------
            context.progress("building repository map", 92);
            RepoMapBuilder.RepoMap map = repoMapBuilder.build(repository.getFullName(), parsedByPath);
            if (map.truncated()) {
                log.info("Repository map for {} was truncated to fit the {} token budget",
                        repository.getFullName(), properties.repoMapTokenBudget());
            }

            int totalLoc = scan.files().stream().mapToInt(ScannedFile::loc).sum();
            state.markReady(repositoryId, cloned.headSha(), scan.files().size(), totalLoc, map, scan.skippedSummary());
            context.progress("done", 100);

            log.info("Indexed {} at {}: {} files, {} LOC, {} chunks",
                    repository.getFullName(), cloned.headSha(), scan.files().size(), totalLoc, chunkIds.size());

        } catch (Exception ex) {
            state.markFailed(repositoryId, ex.getMessage());
            throw ex;
        } finally {
            if (checkout != null) {
                git.cleanUp(checkout);
            }
        }
    }

    private static long requireRepositoryId(JobContext context) {
        Long id = context.repositoryId();
        if (id == null) {
            throw new IllegalStateException("Ingestion job " + context.jobId() + " has no repository");
        }
        return id;
    }

}
