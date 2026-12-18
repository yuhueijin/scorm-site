package com.example.scormsite.scorm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;

import com.example.scormsite.config.OpenApiConfig;
import com.example.scormsite.web.ApiException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * 課程檔案：GET /scorm-content/{packageId}/{套件內路徑}，從 MinIO 串流回去。
 * <p>
 * 這個路徑要跟播放頁同網域（由 Next.js 轉送，或正式環境由 ingress 直接導到後端），
 * 課程才找得到上層視窗的 SCORM API。支援單一 Range，影片、音檔可以拖拉進度。
 */
@RestController
class ContentController {

    private static final Pattern SINGLE_RANGE = Pattern.compile("^bytes=(\\d*)-(\\d*)$");

    private final PackageService packages;
    private final S3Client s3;
    private final String bucket;

    ContentController(PackageService packages, S3Client s3, PackageStorage storage) {
        this.packages = packages;
        this.s3 = s3;
        this.bucket = storage.bucket();
    }

    @Tag(name = OpenApiConfig.TAG_CONTENT)
    @Operation(summary = "課程檔案", description = """
            `{packageId}` 後面接套件裡的路徑（相對於套件根目錄，中文與空白要 URL 編碼），\
            例如 `/scorm-content/6/shared/launchpage.html`。從 MinIO 串流回去。

            這個路徑要跟播放頁同網域，課程才找得到上層視窗的 SCORM API。\
            支援單一 Range（影片、音檔可以拖拉進度），回應帶 ETag、Last-Modified，瀏覽器快取 1 小時。

            Swagger UI 的 Try it out 沒辦法填 `**` 的部分，請直接在瀏覽器開網址。""")
    @Parameter(in = ParameterIn.HEADER, name = HttpHeaders.RANGE, description = "只取一段，例如 `bytes=0-1023`",
            schema = @Schema(type = "string"))
    @ApiResponse(responseCode = "200", description = "整個檔案", content = @Content(mediaType = "*/*",
            schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "206", description = "Range 指定的那一段", content = @Content(mediaType = "*/*",
            schema = @Schema(type = "string", format = "binary")),
            headers = @Header(name = HttpHeaders.CONTENT_RANGE, description = "例如 `bytes 0-1023/52341`"))
    @ApiResponse(responseCode = "400", description = "路徑不合法（`..`、絕對路徑等）")
    @ApiResponse(responseCode = "404", description = "找不到課程或檔案")
    @ApiResponse(responseCode = "416", description = "Range 超出檔案大小；沒有內容，`Content-Range` 是 `bytes */檔案大小`",
            content = @Content)
    @GetMapping("/scorm-content/{packageId}/**")
    void content(@Parameter(description = "課程 id") @PathVariable long packageId, HttpServletRequest req,
            HttpServletResponse res) throws IOException {
        String prefix = "/scorm-content/" + packageId + "/";
        String uri = req.getRequestURI();
        if (!uri.startsWith(prefix)) {
            throw ApiException.notFound("找不到檔案");
        }
        String path;
        try {
            path = UriUtils.decode(uri.substring(prefix.length()), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("路徑編碼不對");
        }
        if (!SafePath.isSafe(path)) {
            throw ApiException.badRequest("不合法的路徑");
        }
        if (!packages.isReady(packageId)) {
            throw ApiException.notFound("找不到課程 " + packageId);
        }
        stream(PackageStorage.contentKey(packageId, path), req.getHeader(HttpHeaders.RANGE), res);
    }

    private void stream(String key, String range, HttpServletResponse res) throws IOException {
        boolean partial = range != null && SINGLE_RANGE.matcher(range).matches() && !range.equals("bytes=-");
        var get = GetObjectRequest.builder().bucket(bucket).key(key);
        if (partial) {
            get.range(range);
        }
        ResponseInputStream<GetObjectResponse> in;
        try {
            in = s3.getObject(get.build());
        } catch (NoSuchKeyException e) {
            throw ApiException.notFound("找不到檔案");
        } catch (S3Exception e) {
            if (e.statusCode() == 416) {
                long size = s3.headObject(b -> b.bucket(bucket).key(key)).contentLength();
                res.setStatus(416);
                res.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + size);
                return;
            }
            throw e;
        }
        try (in) {
            GetObjectResponse o = in.response();
            boolean is206 = partial && o.contentRange() != null;
            res.setStatus(is206 ? 206 : 200);
            res.setContentType(o.contentType());
            res.setContentLengthLong(o.contentLength());
            res.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
            if (is206) {
                res.setHeader(HttpHeaders.CONTENT_RANGE, o.contentRange());
            }
            if (o.eTag() != null) {
                res.setHeader(HttpHeaders.ETAG, o.eTag());
            }
            if (o.lastModified() != null) {
                res.setDateHeader(HttpHeaders.LAST_MODIFIED, o.lastModified().toEpochMilli());
            }
            // 套件上傳後內容不會變（重新上傳是新的 id），可以放心讓瀏覽器快取
            res.setHeader(HttpHeaders.CACHE_CONTROL, "private, max-age=3600");
            res.setHeader("X-Content-Type-Options", "nosniff");
            // 只有同網域的播放頁能把課程放進 iframe
            res.setHeader("Content-Security-Policy", "frame-ancestors 'self'");
            try {
                in.transferTo(res.getOutputStream());
            } catch (IOException clientGone) {
                in.abort(); // 使用者拖拉影片或關頁，不用把剩下的讀完
            }
        }
    }
}
