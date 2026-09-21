package com.projectanalyser.user;

import com.projectanalyser.config.AppProperties;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class MeController {

    private final CurrentUser currentUser;
    private final AppProperties properties;

    public MeController(CurrentUser currentUser, AppProperties properties) {
        this.currentUser = currentUser;
        this.properties = properties;
    }

    /**
     * @param authDisabled lets the SPA hide controls that cannot work - signing
     *                     out of a session that does not exist strands the user
     *                     on a login screen whose only button starts an OAuth
     *                     flow the server is no longer serving
     */
    public record MeResponse(Long id, String login, String name, String avatarUrl, boolean authDisabled) {}

    /**
     * Resolved through {@link CurrentUser} rather than by reading the principal
     * here, so this endpoint keeps working when there is no principal to read.
     * A missing session raises 401 from there, which the global handler maps.
     */
    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal OAuth2User principal) {
        User user = currentUser.require(principal);
        return new MeResponse(user.getId(), user.getLogin(), user.getName(),
                user.getAvatarUrl(), properties.authDisabled());
    }

    /**
     * Resolving CsrfToken as a handler argument forces the token to be generated
     * and the XSRF-TOKEN cookie to be written. The SPA calls this once on boot so
     * that its first mutating request already has a token to echo back.
     *
     * Returns 204 when CSRF is switched off with authentication, so the SPA's
     * boot sequence does not need to know which mode the server is in.
     */
    @GetMapping("/csrf")
    public ResponseEntity<CsrfToken> csrf(@Nullable CsrfToken token) {
        // Null when the CSRF filter is not in the chain at all. 204 rather than
        // an error: there is no token because none is needed, which is a
        // perfectly good answer to "give me a token".
        return token == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(token);
    }
}
