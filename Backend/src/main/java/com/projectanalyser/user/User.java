package com.projectanalyser.user;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "github_id", nullable = false, unique = true)
    private Long githubId;

    @Column(nullable = false)
    private String login;

    private String name;

    @Column(name = "avatar_url")
    private String avatarUrl;

    /**
     * Phase 5 populates this with the AES-GCM encrypted GitHub token, needed for
     * cloning private repositories. Deliberately unused in Phase 0 - the OAuth2
     * access token lives in Spring's in-memory authorized client service for now.
     */
    @Column(name = "access_token_enc")
    private byte[] accessTokenEnc;

    @Column(name = "token_budget_usd", nullable = false)
    private BigDecimal tokenBudgetUsd = new BigDecimal("5.00");

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    protected User() {
        // for JPA
    }

    public User(Long githubId, String login, String name, String avatarUrl) {
        this.githubId = githubId;
        this.login = login;
        this.name = name;
        this.avatarUrl = avatarUrl;
    }

    public void updateProfile(String login, String name, String avatarUrl) {
        this.login = login;
        this.name = name;
        this.avatarUrl = avatarUrl;
    }

    public Long getId() { return id; }
    public Long getGithubId() { return githubId; }
    public String getLogin() { return login; }
    public String getName() { return name; }
    public String getAvatarUrl() { return avatarUrl; }
    public BigDecimal getTokenBudgetUsd() { return tokenBudgetUsd; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
