package com.projectanalyser.repository;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "repositories")
public class SourceRepository {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    private String description;

    @Column(name = "default_branch")
    private String defaultBranch;

    @Column(name = "clone_url")
    private String cloneUrl;

    @Column(name = "is_private", nullable = false)
    private boolean isPrivate;

    @Column(name = "size_kb")
    private Integer sizeKb;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RepoStatus status = RepoStatus.PENDING;

    @Column(name = "indexed_sha")
    private String indexedSha;

    @Column(name = "file_count")
    private Integer fileCount;

    @Column(name = "total_loc")
    private Integer totalLoc;

    @Column(name = "repo_map")
    private String repoMap;

    @Column(name = "repo_map_tokens")
    private Integer repoMapTokens;

    /** Human-readable note about what the filter excluded, surfaced in the UI. */
    @Column(name = "skipped_summary")
    private String skippedSummary;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "last_indexed_at")
    private OffsetDateTime lastIndexedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected SourceRepository() {
        // for JPA
    }

    public SourceRepository(Long ownerId, GitHubRepoRef ref) {
        this.ownerId = ownerId;
        this.fullName = ref.fullName();
        this.cloneUrl = ref.httpsCloneUrl();
    }

    public void applyRemoteMetadata(String description, String defaultBranch,
                                    boolean isPrivate, Integer sizeKb) {
        this.description = description;
        this.defaultBranch = defaultBranch;
        this.isPrivate = isPrivate;
        this.sizeKb = sizeKb;
    }

    public void markIndexing(RepoStatus status) {
        this.status = status;
        this.errorMessage = null;
    }

    public void markReady(String sha, int fileCount, int totalLoc,
                          String repoMap, int repoMapTokens, String skippedSummary) {
        this.status = RepoStatus.READY;
        this.indexedSha = sha;
        this.fileCount = fileCount;
        this.totalLoc = totalLoc;
        this.repoMap = repoMap;
        this.repoMapTokens = repoMapTokens;
        this.skippedSummary = skippedSummary;
        this.lastIndexedAt = OffsetDateTime.now();
        this.errorMessage = null;
    }

    public void markFailed(String message) {
        this.status = RepoStatus.FAILED;
        this.errorMessage = message;
    }

    public Long getId() { return id; }
    public Long getOwnerId() { return ownerId; }
    public String getFullName() { return fullName; }
    public String getDescription() { return description; }
    public String getDefaultBranch() { return defaultBranch; }
    public String getCloneUrl() { return cloneUrl; }
    public boolean isPrivate() { return isPrivate; }
    public Integer getSizeKb() { return sizeKb; }
    public RepoStatus getStatus() { return status; }
    public String getIndexedSha() { return indexedSha; }
    public Integer getFileCount() { return fileCount; }
    public Integer getTotalLoc() { return totalLoc; }
    public String getRepoMap() { return repoMap; }
    public Integer getRepoMapTokens() { return repoMapTokens; }
    public String getSkippedSummary() { return skippedSummary; }
    public String getErrorMessage() { return errorMessage; }
    public OffsetDateTime getLastIndexedAt() { return lastIndexedAt; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
