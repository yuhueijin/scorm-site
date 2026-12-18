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
import com.example.scormsite.config.OpenApiConfig;
import com.example.scormsite.scorm.AttemptService.CommitResult;
import com.example.scormsite.scorm.AttemptService.Launch;
import com.example.scormsite.scorm.AttemptService.PlayToken;
import com.example.scormsite.scorm.Views.Me;
import com.example.scormsite.scorm.Views.PackageDetail;
import com.example.scormsite.scorm.Views.PackageSummary;
import com.example.scormsite.web.ApiException;
import com.example.scormsite.web.Learner;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

/**
 * <pre>
 * GET    /api/me                            目前的使用者（學員代號、名稱、能不能管理課程）
 * GET    /api/packages                      課程列表（含目前學員的進度）
 * POST   /api/packages                      上傳 SCORM zip（multipart：file，title 可省略）
 * GET    /api/packages/{id}                 課程內容與每個 SCO 的進度
 * DELETE /api/packages/{id}                 刪除課程（含 MinIO 檔案與學習紀錄）
 * GET    /api/scos/{scoId}/attempt          開始學習：取得學習紀錄與初始 cmi
 * POST   /api/attempts/{attemptId}/play-token  取得播放憑證（讀課程檔案用，Next.js 設成 cookie）
 * POST   /api/attempts/{attemptId}/commit   進度回存（scorm-again 送來的 {seq, kind, cmi}）
 * </pre>
 * 登入開啟（AUTH_ENABLED=true）時，都要帶 Authorization: Bearer &lt;access token&gt;（見 SecurityConfig）。
 * 說明文件在 /swagger-ui.html。
 */
@RestController
class ScormApiController {

    private final PackageService packages;
    private final AttemptService attempts;
    private final AppProperties props;
    private final Learner learner;

    ScormApiController(PackageService packages, AttemptService attempts, AppProperties props, Learner learner) {
        this.packages = packages;
        this.attempts = attempts;
        this.props = props;
        this.learner = learner;
    }

    @Tag(name = OpenApiConfig.TAG_USER)
    @Operation(summary = "目前的使用者", description = """
            登入開啟時從 access token 取學員代號（`AUTH_LEARNER_CLAIM`）與名稱（`name`）；\
            登入關閉時是 cookie `learner` 指定的學員。`canManage` 表示能不能上傳、刪除課程（`AUTH_ADMINS`）。""")
    @ApiResponse(responseCode = "200", description = "目前的使用者")
    @GetMapping("/api/me")
    Me me(HttpServletRequest req) {
        String id = learner.current(req);
        return new Me(id, learner.displayName(req), learner.canManage(id), learner.authEnabled());
    }

    @Tag(name = OpenApiConfig.TAG_PACKAGES)
    @Operation(summary = "課程列表", description = "所有上傳完成的課程，新的在前，含目前學員在每門課開始過、完成的單元數。")
    @GetMapping("/api/packages")
    List<PackageSummary> list(HttpServletRequest req) {
        return packages.list(learner.current(req));
    }

    @Tag(name = OpenApiConfig.TAG_PACKAGES)
    @Operation(summary = "上傳 SCORM 套件", description = """
            上傳 SCORM 1.2 或 2004 的 zip。後端解開 zip、讀 `imsmanifest.xml`，把檔案放進 MinIO 後才回應，\
            大套件要等一下。`imsmanifest.xml` 不在根目錄時，以最淺的那一個所在的資料夾當根目錄。

            回應的 `Location` 標頭是新課程的網址。""")
    @ApiResponse(responseCode = "201", description = "上傳完成")
    @ApiResponse(responseCode = "400", description = "沒有收到檔案")
    @ApiResponse(responseCode = "403", description = "沒有管理課程的權限，或跨站請求")
    @ApiResponse(responseCode = "413", description = "超過上傳大小上限（預設 2 GB，`UPLOAD_MAX_SIZE`）")
    @ApiResponse(responseCode = "422", description = """
            不是有效的 SCORM 套件：不是 zip、沒有或有好幾個 `imsmanifest.xml`、判斷不出版本、進入頁不在 zip 裡、\
            檔名不安全、超過檔案數（20,000）或解壓後大小（4 GB）上限""")
    @PostMapping(value = "/api/packages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<PackageDetail> upload(
            @Parameter(description = "SCORM 套件（zip）") @RequestParam("file") MultipartFile file,
            @Parameter(description = "課程名稱；省略就用 manifest 裡的名稱")
            @RequestParam(name = "title", required = false) String title,
            HttpServletRequest req) throws IOException {
        learner.requireManage(req);
        PackageDetail created = packages.upload(file, title, learner.current(req));
        return ResponseEntity.created(URI.create("/api/packages/" + created.id())).body(created);
    }

    @Tag(name = OpenApiConfig.TAG_PACKAGES)
    @Operation(summary = "課程內容", description = "課程資訊與每個單元（SCO），含目前學員在每個單元的進度。")
    @ApiResponse(responseCode = "200", description = "課程內容")
    @ApiResponse(responseCode = "404", description = "找不到課程")
    @GetMapping("/api/packages/{id}")
    PackageDetail get(@Parameter(description = "課程 id") @PathVariable long id, HttpServletRequest req) {
        return packages.detail(id, learner.current(req));
    }

    @Tag(name = OpenApiConfig.TAG_PACKAGES)
    @Operation(summary = "刪除課程", description = "連同 MinIO 裡的檔案與所有學員的學習紀錄一起刪掉，無法復原。")
    @ApiResponse(responseCode = "204", description = "已刪除")
    @ApiResponse(responseCode = "403", description = "沒有管理課程的權限，或跨站請求")
    @ApiResponse(responseCode = "404", description = "找不到課程")
    @DeleteMapping("/api/packages/{id}")
    ResponseEntity<Void> delete(@Parameter(description = "課程 id") @PathVariable long id, HttpServletRequest req) {
        learner.requireManage(req);
        packages.delete(id);
        return ResponseEntity.noContent().build();
    }

    @Tag(name = OpenApiConfig.TAG_LEARNING)
    @Operation(summary = "開始學習", description = """
            取得目前學員在這個單元的學習紀錄，第一次開就建立一筆。回傳的 `cmi` 是上次存的資料，\
            加上 LMS 要提供給課程的欄位：學員代號與名稱、`entry`（第一次是 `ab-initio`，上次 `exit=suspend` 是 `resume`）、\
            `credit`、`mode`，以及 manifest 的及格分數、時間限制、`launch_data` 等。

            每人每個單元只有一筆學習紀錄，重開會接著上次的進度。""")
    @ApiResponse(responseCode = "200", description = "學習紀錄與初始 cmi")
    @ApiResponse(responseCode = "404", description = "找不到這個單元")
    @GetMapping("/api/scos/{scoId}/attempt")
    ResponseEntity<Launch> open(@Parameter(description = "單元（SCO）id") @PathVariable long scoId,
            HttpServletRequest req) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(attempts.open(scoId, learner.current(req)));
    }

    @Tag(name = OpenApiConfig.TAG_LEARNING)
    @Operation(summary = "取得播放憑證", description = """
            讀課程檔案（`/scorm-content/{packageId}/…`）要帶的憑證，30 分鐘到期。學習紀錄必須是目前學員的。

            正常流程不會把憑證交給瀏覽器：播放頁呼叫 Next.js 的同名路徑，Next.js 轉呼叫這裡，\
            再把 `token` 設成 `HttpOnly`、`SameSite=Strict`、Path 是 `contentPath` 的 cookie `scorm_play`。\
            播放中每 5 分鐘呼叫一次來更新。""")
    @ApiResponse(responseCode = "200", description = "播放憑證")
    @ApiResponse(responseCode = "403", description = "這筆學習紀錄不是目前學員的，或是跨站請求")
    @ApiResponse(responseCode = "404", description = "找不到這筆學習紀錄")
    @PostMapping("/api/attempts/{attemptId}/play-token")
    ResponseEntity<PlayToken> playToken(
            @Parameter(description = "學習紀錄 id（開始學習時拿到的 `attemptId`）") @PathVariable long attemptId,
            HttpServletRequest req) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(attempts.playToken(attemptId, learner.current(req)));
    }

    /** 平常是 scorm-again 的同步 XHR（application/json）；課程呼叫 Terminate 或關頁時是 sendBeacon（text/plain）。 */
    @Tag(name = OpenApiConfig.TAG_LEARNING)
    @Operation(summary = "進度回存", description = """
            整包覆蓋這筆學習紀錄的 cmi，並更新完成狀態、分數、累計時間。`seq` 比已存的大才套用；\
            比較舊的（例如關頁時晚到的請求）略過，但一樣回成功。

            平常是 scorm-again 的同步 XHR（`application/json`）；課程呼叫 Terminate 或關頁時是 sendBeacon，\
            Content-Type 是 `text/plain`，內容一樣是 JSON。上限 1 MB（`app.max-commit-bytes`）。""",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommitRequest.class),
                    examples = @ExampleObject(name = "SCORM 1.2", value = """
                            {"seq": 3, "kind": "commit", "cmi": {"core": {"lesson_location": "2",
                              "lesson_status": "incomplete", "score": {"raw": "", "min": "", "max": ""},
                              "exit": "", "session_time": "00:01:30"}, "suspend_data": ""}}"""))))
    @ApiResponse(responseCode = "200", description = "已收到（序號較舊而略過也回成功）")
    @ApiResponse(responseCode = "400", description = "不是 JSON，或缺少 `seq`、`cmi`")
    @ApiResponse(responseCode = "403", description = "這筆學習紀錄不是目前學員的，或是跨站請求")
    @ApiResponse(responseCode = "404", description = "找不到這筆學習紀錄")
    @ApiResponse(responseCode = "413", description = "超過 1 MB")
    @PostMapping("/api/attempts/{attemptId}/commit")
    CommitResult commit(@Parameter(description = "學習紀錄 id（開始學習時拿到的 `attemptId`）") @PathVariable long attemptId,
            HttpServletRequest req) throws IOException {
        byte[] body = req.getInputStream().readNBytes(props.maxCommitBytes() + 1);
        if (body.length > props.maxCommitBytes()) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "進度資料超過 " + props.maxCommitBytes() + " bytes");
        }
        return attempts.commit(attemptId, learner.current(req), body);
    }

    /** 進度回存的 body，只給文件用；實際是讀原始 bytes 再解析，text/plain 的 sendBeacon 才收得到。 */
    @Schema(name = "CommitRequest", description = "進度回存的內容")
    record CommitRequest(
            @Schema(description = "遞增的序號，從開始學習時的 `commitSeq` 往上編", example = "3",
                    requiredMode = Schema.RequiredMode.REQUIRED) long seq,
            @Schema(description = "`commit`：一般回存；`terminate`：課程呼叫 Terminate / LMSFinish；`fallback`：關頁時播放頁補送",
                    allowableValues = {"commit", "terminate", "fallback"}, example = "commit") String kind,
            @Schema(description = "scorm-again 的 cmi 物件（SCORM 1.2 或 2004 的資料模型）",
                    requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> cmi) {
    }
}
