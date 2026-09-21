package com.projectanalyser.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param frontendUrl where to send the browser after a successful GitHub login.
 *                    Must be absolute: the OAuth callback arrives through the
 *                    dev proxy, so a relative target is absolutised against the
 *                    backend's own host and the browser lands on an API server
 *                    that serves no pages.
 * @param authMode    {@link AuthMode#NONE} turns authentication off entirely.
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(String frontendUrl, AuthMode authMode) {

    public enum AuthMode {
        /** Real GitHub OAuth2. The only mode fit to be reachable by anyone else. */
        GITHUB,

        /**
         * No authentication at all. Every request is treated as a single local
         * developer account, and CSRF is off.
         *
         * <p>For working on the features rather than on the login flow. Named
         * NONE rather than something reassuring like "dev" or "local" so that
         * nobody reads it in a config file and assumes it is merely a relaxed
         * variant of the real thing. It is not: it grants every caller full
         * access to every repository the account owns.
         */
        NONE
    }

    public boolean authDisabled() {
        return authMode == AuthMode.NONE;
    }
}
