package com.projectanalyser.user;

import com.projectanalyser.common.error.ApplicationException;
import com.projectanalyser.config.AppProperties;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;

/**
 * Resolves the local user row behind a request.
 *
 * Controllers deal in domain users, not OAuth attribute maps; keeping the
 * translation here means the attribute key "id" appears exactly once in the
 * codebase instead of in every controller - and it is why turning
 * authentication off is a change to one class rather than to every endpoint.
 */
@Component
public class CurrentUser {

    /**
     * The account every request runs as when authentication is disabled.
     *
     * A fixed id, so the same row is reused across restarts and whatever it owns
     * stays owned by it. Outside GitHub's real id space, so it can never collide
     * with a genuine account if the mode is switched back.
     */
    private static final long LOCAL_DEV_GITHUB_ID = 999_001L;
    private static final String LOCAL_DEV_LOGIN = "local-dev";
    private static final String LOCAL_DEV_NAME = "Local Developer";

    private static class UnauthenticatedException extends ApplicationException {
        UnauthenticatedException() {
            super(HttpStatus.UNAUTHORIZED, "Not signed in.");
        }
    }

    private final UserRepository users;
    private final AppProperties properties;

    public CurrentUser(UserRepository users, AppProperties properties) {
        this.users = users;
        this.properties = properties;
    }

    public User require(OAuth2User principal) {
        if (properties.authDisabled()) {
            // The principal is ignored entirely - there is never one to inspect.
            return localDeveloper();
        }
        if (principal == null) {
            throw new UnauthenticatedException();
        }
        Number githubId = principal.getAttribute("id");
        if (githubId == null) {
            throw new UnauthenticatedException();
        }
        return users.findByGithubId(githubId.longValue())
                .orElseThrow(UnauthenticatedException::new);
    }

    public Long requireId(OAuth2User principal) {
        return require(principal).getId();
    }

    /**
     * Finds or creates the local developer account.
     *
     * Provisioned on demand rather than by a migration, so a fresh database
     * works with no manual step and a deleted row heals itself. The profile is
     * corrected if it drifts, so the UI names this account honestly instead of
     * showing whatever placeholder happened to hold the id first.
     */
    private User localDeveloper() {
        User user = users.findByGithubId(LOCAL_DEV_GITHUB_ID)
                .orElseGet(() -> users.save(
                        new User(LOCAL_DEV_GITHUB_ID, LOCAL_DEV_LOGIN, LOCAL_DEV_NAME, null)));

        if (!LOCAL_DEV_LOGIN.equals(user.getLogin())) {
            user.updateProfile(LOCAL_DEV_LOGIN, LOCAL_DEV_NAME, null);
            users.save(user);
        }
        return user;
    }
}
