package com.example.scormsite.scorm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import com.example.scormsite.config.AppProperties;

class PlayTokensTest {

    private static final byte[] SECRET = "test-secret-test-secret-test-secret!".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");

    private final MutableClock clock = new MutableClock(NOW);
    private final PlayTokens tokens = new PlayTokens(SECRET, Duration.ofMinutes(30), clock);

    @Test
    void 簽發的憑證在同一門課驗證通過() {
        PlayTokens.Issued issued = tokens.issue("E001", 6, 8);

        assertThat(issued.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
        assertThat(tokens.verify(issued.token(), 6)).hasValueSatisfying(c -> {
            assertThat(c.learner()).isEqualTo("E001");
            assertThat(c.packageId()).isEqualTo(6);
            assertThat(c.attemptId()).isEqualTo(8);
        });
    }

    @Test
    void 別門課的憑證不能用() {
        String token = tokens.issue("E001", 6, 8).token();

        assertThat(tokens.verify(token, 60)).isEmpty();
        assertThat(tokens.verify(token, 7)).isEmpty();
    }

    @Test
    void 到期就不能用() {
        String token = tokens.issue("E001", 6, 8).token();

        clock.now = NOW.plus(Duration.ofMinutes(29));
        assertThat(tokens.verify(token, 6)).isPresent();
        clock.now = NOW.plus(Duration.ofMinutes(30));
        assertThat(tokens.verify(token, 6)).isEmpty();
    }

    @Test
    void 改過內容或簽章就不能用() {
        String token = tokens.issue("E001", 6, 8).token();
        String body = token.substring(0, token.indexOf('.'));
        String signature = token.substring(token.indexOf('.') + 1);

        // 把課程 id 改成 7，簽章沿用原本的
        String payload = new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8).replace("|6|", "|7|");
        String forged = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        assertThat(tokens.verify(forged + "." + signature, 7)).isEmpty();

        // 簽章的最後一個字元換成任何其他字元都不行（base64 最後一個字元有沒用到的 bit，解碼後可能一樣）
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        String head = body + "." + signature.substring(0, signature.length() - 1);
        char last = signature.charAt(signature.length() - 1);
        for (char c : alphabet.toCharArray()) {
            if (c != last) {
                assertThat(tokens.verify(head + c, 6)).as("最後一個字元換成 %s", c).isEmpty();
            }
        }
        // 簽章中間改一個字
        char mid = signature.charAt(10);
        String changed = body + "." + signature.substring(0, 10) + (mid == 'A' ? 'B' : 'A') + signature.substring(11);
        assertThat(tokens.verify(changed, 6)).isEmpty();
    }

    @Test
    void 別的金鑰簽的不能用() {
        PlayTokens other = new PlayTokens("another-secret-another-secret-12345".getBytes(StandardCharsets.UTF_8),
                Duration.ofMinutes(30), clock);

        assertThat(tokens.verify(other.issue("E001", 6, 8).token(), 6)).isEmpty();
    }

    @Test
    void 格式不對的值都不能用() {
        assertThat(tokens.verify(null, 6)).isEmpty();
        assertThat(tokens.verify("", 6)).isEmpty();
        assertThat(tokens.verify("abc", 6)).isEmpty();
        assertThat(tokens.verify(".abc", 6)).isEmpty();
        assertThat(tokens.verify("a.b.c", 6)).isEmpty();
        assertThat(tokens.verify("!!!.@@@", 6)).isEmpty();
    }

    @Test
    void 金鑰太短就不能啟動() {
        assertThatThrownBy(() -> new AppProperties.Play("too-short", Duration.ofMinutes(30)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PLAY_TOKEN_SECRET");
    }

    private static final class MutableClock extends Clock {

        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}
