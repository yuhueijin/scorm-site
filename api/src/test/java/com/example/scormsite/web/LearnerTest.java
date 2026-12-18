package com.example.scormsite.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.example.scormsite.config.AppProperties;

import jakarta.servlet.http.Cookie;

class LearnerTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authDisabledUsesTheLearnerCookie() {
        Learner learner = learner(false, List.of());
        MockHttpServletRequest req = new MockHttpServletRequest();
        assertThat(learner.current(req)).isEqualTo("demo");

        req.setCookies(new Cookie("learner", "E001"));
        assertThat(learner.current(req)).isEqualTo("E001");
        assertThat(learner.displayName(req)).isEqualTo("E001");
        assertThat(learner.canManage("E001")).isTrue();
    }

    @Test
    void authEnabledTakesTheLearnerFromTheTokenNotTheCookie() {
        Learner learner = learner(true, List.of());
        signIn(Map.of("preferred_username", "e001", "name", "王小明"));
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setCookies(new Cookie("learner", "E999"));

        assertThat(learner.current(req)).isEqualTo("e001");
        assertThat(learner.displayName(req)).isEqualTo("王小明");
    }

    @Test
    void missingOrInvalidLearnerClaimIsForbidden() {
        Learner learner = learner(true, List.of());
        signIn(Map.of("email", "someone@example.com"));
        assertThatThrownBy(() -> learner.current(new MockHttpServletRequest()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("preferred_username");

        signIn(Map.of("preferred_username", "有空白 的名字"));
        assertThatThrownBy(() -> learner.current(new MockHttpServletRequest())).isInstanceOf(ApiException.class);
    }

    @Test
    void adminsListLimitsManagementIgnoringCase() {
        assertThat(learner(true, List.of()).canManage("anyone")).isTrue();

        Learner learner = learner(true, List.of("E001", " e002 "));
        assertThat(learner.canManage("e001")).isTrue();
        assertThat(learner.canManage("E002")).isTrue();
        assertThat(learner.canManage("e003")).isFalse();

        signIn(Map.of("preferred_username", "e003"));
        assertThatThrownBy(() -> learner.requireManage(new MockHttpServletRequest()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void enablingAuthRequiresAnIssuer() {
        assertThatThrownBy(() -> new AppProperties.Auth(true, " ", "", "", "", List.of()))
                .hasMessageContaining("AUTH_ISSUER");
        assertThat(new AppProperties.Auth(false, null, null, null, null, null).learnerClaim())
                .isEqualTo("preferred_username");
    }

    private static Learner learner(boolean enabled, List<String> admins) {
        var auth = new AppProperties.Auth(enabled, "https://sso.example.com/realms/test", "", "", "", admins);
        var play = new AppProperties.Play("x".repeat(32), Duration.ofMinutes(30));
        return new Learner(new AppProperties(null, null, 0, play, auth));
    }

    private static void signIn(Map<String, Object> claims) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").claims(c -> c.putAll(claims))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
