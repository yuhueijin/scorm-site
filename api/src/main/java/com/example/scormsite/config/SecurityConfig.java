package com.example.scormsite.config;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 登入驗證（OIDC，例如 Keycloak）。
 *
 * <ul>
 * <li>AUTH_ENABLED=false：不驗證，所有請求都放行，學員身分用 cookie「learner」（見 {@code web.Learner}）。</li>
 * <li>AUTH_ENABLED=true：{@code /api/**} 要帶 {@code Authorization: Bearer <access token>}，由 Next.js 在伺服器端加上。
 * {@code /scorm-content/**} 不看 token，靠播放憑證（{@code PlayTokens}）。</li>
 * </ul>
 *
 * Keycloak 連不上時不能讓後端起不來：OIDC 設定與公鑰都是第一次有請求進來才去拿，拿不到就回 503，下一個請求再試。
 */
@Configuration
class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, AppProperties props) throws Exception {
        AppProperties.Auth auth = props.auth();
        http.csrf(c -> c.disable()) // 不用 cookie 驗證身分；跨站的寫入由 SameOriginFilter 擋
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable())
                .requestCache(r -> r.disable())
                // 不加 Spring Security 預設的回應標頭：X-Frame-Options 會擋掉 iframe 裡的課程，
                // Cache-Control 會蓋掉課程檔案的快取設定（ETag / 304）
                .headers(h -> h.disable());

        if (!auth.enabled()) {
            log.warn("登入驗證已關閉（AUTH_ENABLED=false）：學員身分用 cookie learner，任何人都能上傳、刪除課程");
            http.authorizeHttpRequests(a -> a.anyRequest().permitAll());
            return http.build();
        }

        log.info("登入驗證已開啟：issuer={}，學員代號取自 claim {}，可管理課程：{}", auth.issuer(), auth.learnerClaim(),
                auth.admins().isEmpty() ? "所有登入的人" : String.join(", ", auth.admins()));
        AuthenticationEntryPoint entryPoint = new ProblemEntryPoint();
        http.authorizeHttpRequests(a -> a
                        .requestMatchers("/api/**").authenticated()
                        // 其他：/scorm-content（播放憑證）、/actuator/health、API 文件、/error
                        .anyRequest().permitAll())
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.decoder(new LazyJwtDecoder(auth)))
                        .authenticationEntryPoint(entryPoint))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint))
                .addFilterBefore(new AuthUnavailableFilter(), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /**
     * 第一次驗 token 時才去讀 OIDC 設定（{@code /.well-known/openid-configuration}）與公鑰，
     * 失敗不記住，下一個請求再試。公鑰由 Nimbus 快取，Keycloak 換金鑰時會自動重抓。
     */
    static final class LazyJwtDecoder implements JwtDecoder {

        private final AppProperties.Auth auth;
        private volatile JwtDecoder delegate;

        LazyJwtDecoder(AppProperties.Auth auth) {
            this.auth = auth;
        }

        @Override
        public Jwt decode(String token) throws JwtException {
            JwtDecoder d = delegate;
            if (d == null) {
                synchronized (this) {
                    if (delegate == null) {
                        try {
                            delegate = create();
                        } catch (RuntimeException e) {
                            throw new JwtException("無法取得 OIDC 設定（" + auth.issuer() + "）：" + e.getMessage(), e);
                        }
                    }
                    d = delegate;
                }
            }
            return d.decode(token);
        }

        private JwtDecoder create() {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(HTTP_TIMEOUT);
            factory.setReadTimeout(HTTP_TIMEOUT);
            RestTemplate rest = new RestTemplate(factory);

            String base = auth.issuerInternalUrl().isEmpty() ? auth.issuer() : auth.issuerInternalUrl();
            Map<?, ?> config = rest.getForObject(stripSlash(base) + "/.well-known/openid-configuration", Map.class);
            if (config == null || !auth.issuer().equals(config.get("issuer"))) {
                throw new IllegalStateException("OIDC 設定裡的 issuer 是 " + (config == null ? null : config.get("issuer"))
                        + "，跟 AUTH_ISSUER 不一樣");
            }
            String jwkSetUri = toInternal(String.valueOf(config.get("jwks_uri")));

            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).restOperations(rest).build();
            List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
            validators.add(JwtValidators.createDefaultWithIssuer(auth.issuer())); // 簽章以外：iss、exp、nbf
            if (!auth.audience().isEmpty()) {
                validators.add(new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                        aud -> aud != null && aud.contains(auth.audience())));
            }
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
            log.info("已讀取 OIDC 設定，公鑰位址 {}", jwkSetUri);
            return decoder;
        }

        /** 本機 docker：OIDC 設定裡的網址是瀏覽器用的（localhost），換成容器內連得到的位址。 */
        private String toInternal(String url) {
            if (auth.issuerInternalUrl().isEmpty()) {
                return url;
            }
            String publicOrigin = origin(auth.issuer());
            return url.startsWith(publicOrigin) ? origin(auth.issuerInternalUrl()) + url.substring(publicOrigin.length())
                    : url;
        }

        private static String origin(String url) {
            URI u = URI.create(url);
            return u.getScheme() + "://" + u.getRawAuthority();
        }

        private static String stripSlash(String s) {
            return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
        }
    }

    /** 沒登入或 token 無效：401，內容照其他錯誤一樣用 ProblemDetail。 */
    static final class ProblemEntryPoint implements AuthenticationEntryPoint {

        private final BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();

        @Override
        public void commence(HttpServletRequest req, HttpServletResponse res, AuthenticationException ex)
                throws IOException {
            bearer.commence(req, res, ex); // 狀態碼與 WWW-Authenticate 標頭
            String detail = ex instanceof InvalidBearerTokenException ? "登入資訊無效或已過期，請重新登入" : "請先登入";
            writeProblem(res, res.getStatus(), res.getStatus() == 403 ? "Forbidden" : "Unauthorized", detail);
        }
    }

    /** 驗 token 時連不上 OIDC（Keycloak）：回 503，不要變成 500。 */
    static final class AuthUnavailableFilter extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            try {
                chain.doFilter(req, res);
            } catch (AuthenticationServiceException e) {
                log.warn("驗證 token 失敗，登入服務可能連不上：{}", e.getMessage());
                if (!res.isCommitted()) {
                    res.reset();
                    writeProblem(res, 503, "Service Unavailable", "登入服務（OIDC）暫時連不上，請稍後再試");
                }
            }
        }
    }

    static void writeProblem(HttpServletResponse res, int status, String title, String detail) throws IOException {
        res.setStatus(status);
        res.setContentType("application/problem+json");
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        // detail 都是這裡寫死的中文，沒有要跳脫的字元
        res.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\"}");
    }
}
