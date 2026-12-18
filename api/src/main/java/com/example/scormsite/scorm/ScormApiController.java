package com.example.scormsite.scorm;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.example.scormsite.config.AppProperties;
import com.example.scormsite.scorm.AttemptService.Launch;
import com.example.scormsite.scorm.Views.PackageDetail;
import com.example.scormsite.scorm.Views.PackageSummary;
import com.example.scormsite.web.ApiException;
import com.example.scormsite.web.Learner;

import jakarta.servlet.http.HttpServletRequest;

/**
 * <pre>
 * GET    /api/packages                      課程列表（含目前學員的進度）
 * POST   /api/packages                      上傳 SCORM zip（multipart：file，title 可省略）
 * GET    /api/packages/{id}                 課程內容與每個 SCO 的進度
 * DELETE /api/packages/{id}                 刪除課程（含 MinIO 檔案與學習紀錄）
 * GET    /api/scos/{scoId}/attempt          開始學習：取得學習紀錄與初始 cmi
 * POST   /api/attempts/{attemptId}/commit   進度回存（scorm-again 送來的 {seq, kind, cmi}）
 * </pre>
 */
@RestController
class ScormApiController {

    private final PackageService packages;
    private final AttemptService attempts;
    private final AppProperties props;

    ScormApiController(PackageService packages, AttemptService attempts, AppProperties props) {
        this.packages = packages;
        this.attempts = attempts;
        this.props = props;
    }

    @GetMapping("/api/packages")
    List<PackageSummary> list(HttpServletRequest req) {
        return packages.list(Learner.current(req));
    }

    @PostMapping(value = "/api/packages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<PackageDetail> upload(@RequestParam("file") MultipartFile file,
            @RequestParam(name = "title", required = false) String title, HttpServletRequest req) throws IOException {
        PackageDetail created = packages.upload(file, title, Learner.current(req));
        return ResponseEntity.created(URI.create("/api/packages/" + created.id())).body(created);
    }

    @GetMapping("/api/packages/{id}")
    PackageDetail get(@PathVariable long id, HttpServletRequest req) {
        return packages.detail(id, Learner.current(req));
    }

    @DeleteMapping("/api/packages/{id}")
    ResponseEntity<Void> delete(@PathVariable long id) {
        packages.delete(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/scos/{scoId}/attempt")
    ResponseEntity<Launch> open(@PathVariable long scoId, HttpServletRequest req) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(attempts.open(scoId, Learner.current(req)));
    }

    /** 平常是 scorm-again 的同步 XHR（application/json）；課程呼叫 Terminate 或關頁時是 sendBeacon（text/plain）。 */
    @PostMapping("/api/attempts/{attemptId}/commit")
    Map<String, Object> commit(@PathVariable long attemptId, HttpServletRequest req) throws IOException {
        byte[] body = req.getInputStream().readNBytes(props.maxCommitBytes() + 1);
        if (body.length > props.maxCommitBytes()) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "進度資料超過 " + props.maxCommitBytes() + " bytes");
        }
        return attempts.commit(attemptId, Learner.current(req), body);
    }
}
