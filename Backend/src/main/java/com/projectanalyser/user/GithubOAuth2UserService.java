package com.projectanalyser.user;

import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Upserts a local user row on every GitHub login, then hands the standard
 * OAuth2User back to Spring Security unchanged. Keeping the principal as-is
 * means nothing downstream has to know about this class.
 */
@Service
public class GithubOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    private final DefaultOAuth2UserService delegate = new DefaultOAuth2UserService();
    private final UserRepository users;

    public GithubOAuth2UserService(UserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional
    public OAuth2User loadUser(OAuth2UserRequest request) throws OAuth2AuthenticationException {
        OAuth2User oauthUser = delegate.loadUser(request);

        Number rawId = oauthUser.getAttribute("id");
        if (rawId == null) {
            throw new OAuth2AuthenticationException("GitHub user response contained no id");
        }
        long githubId = rawId.longValue();
        String login = oauthUser.getAttribute("login");
        String name = oauthUser.getAttribute("name");
        String avatarUrl = oauthUser.getAttribute("avatar_url");

        users.findByGithubId(githubId)
                .map(existing -> {
                    existing.updateProfile(login, name, avatarUrl);
                    return existing;
                })
                .orElseGet(() -> users.save(new User(githubId, login, name, avatarUrl)));

        return oauthUser;
    }
}
