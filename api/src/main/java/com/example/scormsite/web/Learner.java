package com.example.scormsite.web;

import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 目前的學員。這個網站還沒接登入，先用 cookie「learner」選身分（預設 demo），方便看不同人的進度。
 * 接 Keycloak 之後改成從 access token 取 AD 帳號、再對應到工號，這個類別是唯一要換的地方。
 */
public final class Learner {

    public static final String COOKIE = "learner";
    public static final String DEFAULT = "demo";
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._@-]{1,64}");

    private Learner() {
    }

    public static String current(HttpServletRequest req) {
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
