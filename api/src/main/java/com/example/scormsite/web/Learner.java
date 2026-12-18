package com.example.scormsite.web;

import java.util.regex.Pattern;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import com.example.scormsite.config.AppProperties;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 目前的學員。
 *
 * <ul>
 * <li>登入開啟（AUTH_ENABLED=true）：從 access token 的 claim 取學員代號（AUTH_LEARNER_CLAIM，預設 preferred_username）。
 * Keycloak 只負責驗證身分，人員與組織資料之後從其他系統來。</li>
 * <li>登入關閉：用 cookie「learner」選身分（預設 demo），方便測試時看不同人的進度。</li>
 * </ul>
 */
@Component
public class Learner {

    public static final String COOKIE = "learner";
    public static final String DEFAULT = "demo";
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._@-]{1,64}");

    private final AppProperties.Auth auth;

    public Learner(AppProperties props) {
        this.auth = props.auth();
    }

    /** 學員代號（學習紀錄用它區分人）。 */
    public String current(HttpServletRequest req) {
        if (!auth.enabled()) {
            return fromCookie(req);
        }
        Object value = jwt().getClaims().get(auth.learnerClaim());
        if (!(value instanceof String id) || id.isBlank()) {
            throw ApiException.forbidden("登入資訊裡沒有學員代號（claim " + auth.learnerClaim()
                    + "），請確認 AUTH_LEARNER_CLAIM 的設定");
        }
        if (!VALID.matcher(id).matches()) {
            throw ApiException.forbidden("學員代號（claim " + auth.learnerClaim() + "）只能用英數字與 . _ @ -，最多 64 字");
        }
        return id;
    }

    /** 顯示用的名稱：token 的 name，沒有就用學員代號。 */
    public String displayName(HttpServletRequest req) {
        String id = current(req);
        if (!auth.enabled()) {
            return id;
        }
        Object name = jwt().getClaims().get("name");
        return name instanceof String s && !s.isBlank() ? s : id;
    }

    /** 能不能上傳、刪除課程。登入關閉時、或沒設定 AUTH_ADMINS 時，大家都可以。 */
    public boolean canManage(String learnerId) {
        return !auth.enabled() || auth.admins().isEmpty()
                || auth.admins().stream().anyMatch(a -> a.equalsIgnoreCase(learnerId));
    }

    public void requireManage(HttpServletRequest req) {
        if (!canManage(current(req))) {
            throw ApiException.forbidden("沒有管理課程（上傳、刪除）的權限");
        }
    }

    public boolean authEnabled() {
        return auth.enabled();
    }

    private static Jwt jwt() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.getPrincipal() instanceof Jwt jwt) {
            return jwt;
        }
        // SecurityConfig 已經要求 /api/** 要登入，不會走到這裡
        throw new IllegalStateException("沒有登入資訊");
    }

    private static String fromCookie(HttpServletRequest req) {
        Cookie[] cookies = req.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (COOKIE.equals(c.getName())) {
                    if (!VALID.matcher(c.getValue()).matches()) {
                        throw ApiException.badRequest("學員代號只能用英數字與 . _ @ -，最多 64 字");
                    }
                    return c.getValue();
                }
            }
        }
        return DEFAULT;
    }
}
