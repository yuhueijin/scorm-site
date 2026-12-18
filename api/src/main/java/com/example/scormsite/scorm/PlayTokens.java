package com.example.scormsite.scorm;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.example.scormsite.config.AppProperties;

/**
 * 播放憑證：證明「這個學員現在可以讀這門課的檔案」。
 * <p>
 * 格式是 base64url(v1|學員|課程 id|學習紀錄 id|到期時間) + "." + base64url(HMAC-SHA256)。
 * <ol>
 * <li>播放頁開始學習後，呼叫 POST /api/attempts/{id}/play-token 取得憑證</li>
 * <li>Next.js 把它設成只在 /scorm-content/{課程 id}/ 生效的 HttpOnly cookie（瀏覽器與課程的 JavaScript 都讀不到）</li>
 * <li>ContentController 每次讀檔都驗證；只有網址、沒有 cookie 就讀不到</li>
 * </ol>
 * 不存資料庫，多台後端只要用同一把金鑰。播放頁每 5 分鐘更新一次，所以有效時間設 30 分鐘就夠。
 */
@Component
public class PlayTokens {

    public static final String COOKIE = "scorm_play";

    private static final String VERSION = "v1";
    private static final String ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    /** 驗證通過的憑證內容。 */
    public record Claims(String learner, long packageId, long attemptId, Instant expiresAt) {
    }

    public record Issued(String token, Instant expiresAt) {
    }

    private final SecretKeySpec key;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    public PlayTokens(AppProperties props) {
        this(props.play().tokenSecret().getBytes(StandardCharsets.UTF_8), props.play().tokenTtl(), Clock.systemUTC());
    }

    PlayTokens(byte[] secret, Duration ttl, Clock clock) {
        this.key = new SecretKeySpec(secret, ALGORITHM);
        this.ttl = ttl;
        this.clock = clock;
    }

    public Issued issue(String learner, long packageId, long attemptId) {
        Instant expiresAt = clock.instant().plus(ttl).truncatedTo(ChronoUnit.SECONDS);
        String payload = String.join("|", VERSION, learner, Long.toString(packageId), Long.toString(attemptId),
                Long.toString(expiresAt.getEpochSecond()));
        String body = ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return new Issued(body + "." + ENCODER.encodeToString(sign(body)), expiresAt);
    }

    /** 簽章正確、還沒到期、而且是這門課的憑證才回傳內容；其他情況都是 empty。 */
    public Optional<Claims> verify(String token, long packageId) {
        if (token == null) {
            return Optional.empty();
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot != token.lastIndexOf('.')) {
            return Optional.empty();
        }
        String body = token.substring(0, dot);
        // 比對編碼後的字串，不是解碼後的 bytes：base64 最後一個字元有沒用到的 bit，
        // 解碼器會忽略它們，比 bytes 的話同一張憑證會有好幾種寫法都通過
        String expected = ENCODER.encodeToString(sign(body));
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                token.substring(dot + 1).getBytes(StandardCharsets.US_ASCII))) {
            return Optional.empty();
        }
        try {
            String[] f = new String(DECODER.decode(body), StandardCharsets.UTF_8).split("\\|", -1);
            if (f.length != 5 || !VERSION.equals(f[0])) {
                return Optional.empty();
            }
            Claims claims = new Claims(f[1], Long.parseLong(f[2]), Long.parseLong(f[3]),
                    Instant.ofEpochSecond(Long.parseLong(f[4])));
            if (claims.packageId() != packageId || !clock.instant().isBefore(claims.expiresAt())) {
                return Optional.empty();
            }
            return Optional.of(claims);
        } catch (IllegalArgumentException e) { // base64 或數字格式不對（NumberFormatException 也是）
            return Optional.empty();
        }
    }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(body.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("無法計算 HMAC", e);
        }
    }
}
