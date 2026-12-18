package com.example.scormsite.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record AppProperties(S3 s3, Upload upload, int maxCommitBytes, Play play, Auth auth) {

    public record S3(String endpoint, String accessKey, String secretKey, String bucket, String region,
            boolean createBucket) {
    }

    public record Upload(int maxEntries, long maxUncompressedBytes, int parallelPuts) {
    }

    /** 播放憑證：tokenSecret 是 HMAC 金鑰（多台後端要用同一把），tokenTtl 是憑證的有效時間。 */
    public record Play(String tokenSecret, Duration tokenTtl) {

        public Play {
            if (tokenSecret == null || tokenSecret.length() < 32) {
                throw new IllegalArgumentException("app.play.token-secret（環境變數 PLAY_TOKEN_SECRET）至少要 32 個字元");
            }
            if (tokenTtl == null || tokenTtl.isNegative() || tokenTtl.isZero()) {
                throw new IllegalArgumentException("app.play.token-ttl 要大於 0");
            }
        }
    }

    /**
     * 登入（OIDC）。
     *
     * @param enabled           false：不驗證 token，學員身分用 cookie「learner」（測試階段用，接不上 Keycloak 時也能跑）
     * @param issuer            OIDC 的 issuer，跟 token 裡的 iss 完全一樣，例如 https://sso.example.com/realms/xxx
     * @param issuerInternalUrl 後端連 issuer 的另一個位址；只有本機 docker（瀏覽器與容器用不同網址連 Keycloak）需要
     * @param audience          有設就要求 token 的 aud 包含它
     * @param learnerClaim      學員代號放在 token 的哪個 claim
     * @param admins            可以上傳、刪除課程的學員代號；空的就是登入的人都可以
     */
    public record Auth(boolean enabled, String issuer, String issuerInternalUrl, String audience,
            String learnerClaim, List<String> admins) {

        public Auth {
            issuer = trim(issuer);
            issuerInternalUrl = trim(issuerInternalUrl);
            audience = trim(audience);
            learnerClaim = trim(learnerClaim).isEmpty() ? "preferred_username" : trim(learnerClaim);
            admins = admins == null ? List.of()
                    : admins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
            if (enabled && issuer.isEmpty()) {
                throw new IllegalArgumentException("開啟登入（AUTH_ENABLED=true）時要設定 AUTH_ISSUER");
            }
        }

        private static String trim(String s) {
            return s == null ? "" : s.trim();
        }
    }
}
