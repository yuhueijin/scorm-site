package com.example.scormsite.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record AppProperties(S3 s3, Upload upload, int maxCommitBytes, Play play) {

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
}
