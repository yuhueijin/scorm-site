package com.example.scormsite.web;

import java.io.IOException;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 擋跨站的寫入請求：瀏覽器送出的 POST/PUT/DELETE 會帶 Sec-Fetch-Site，不是同網域就拒絕。
 * 進度回存用 sendBeacon（text/plain）不會觸發 CORS 預檢，靠這個檢查才擋得住別的網站偽造。
 * Next.js 伺服器端呼叫不帶這個標頭，照常放行。
 */
@Component
class SameOriginFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final Set<String> ALLOWED_SITES = Set.of("same-origin", "none");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String site = req.getHeader("Sec-Fetch-Site");
        if (!SAFE_METHODS.contains(req.getMethod()) && site != null && !ALLOWED_SITES.contains(site)) {
            res.setStatus(HttpStatus.FORBIDDEN.value());
            res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            res.setCharacterEncoding("UTF-8");
            res.getWriter().write("{\"status\":403,\"title\":\"Forbidden\",\"detail\":\"不接受跨站的寫入請求\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
