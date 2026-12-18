package com.example.scormsite.scorm;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** API 回給前端的資料。 */
public final class Views {

    private Views() {
    }

    @Schema(description = "目前的使用者")
    public record Me(
            @Schema(description = "學員代號，學習紀錄用它區分人", example = "E001") String learnerId,
            @Schema(description = "顯示用的名稱", example = "王小明") String name,
            @Schema(description = "能不能上傳、刪除課程") boolean canManage,
            @Schema(description = "後端有沒有開啟登入驗證（AUTH_ENABLED）；前後端要一致") boolean authEnabled) {
    }

    /** 課程列表的一筆；startedCount / completedCount 是目前學員在這個套件裡開始過、完成的 SCO 數。 */
    @Schema(description = "課程列表的一筆")
    public record PackageSummary(
            long id,
            String title,
            @Schema(description = "SCORM 版本", allowableValues = {"1.2", "2004"}) String version,
            @Schema(description = "可播放的單元（SCO）數") int scoCount,
            @Schema(description = "套件裡的檔案數") int fileCount,
            @Schema(description = "解壓後的總大小（bytes）") long totalBytes,
            Instant createdAt,
            @Schema(description = "目前學員開始過的單元數") int startedCount,
            @Schema(description = "目前學員完成的單元數") int completedCount) {
    }

    @Schema(description = "課程內容")
    public record PackageDetail(
            long id,
            String title,
            @Schema(description = "SCORM 版本", allowableValues = {"1.2", "2004"}) String version,
            @Schema(description = "上傳時的檔名") String originalFilename,
            @Schema(description = "套件裡的檔案數") int fileCount,
            @Schema(description = "解壓後的總大小（bytes）") long totalBytes,
            Instant createdAt,
            @Schema(description = "單元，照 manifest 的順序") List<ScoView> scos) {
    }

    @Schema(description = "課程裡的一個單元（SCO）")
    public record ScoView(
            long id,
            @Schema(description = "manifest 裡 item 的 identifier") String identifier,
            String title,
            @Schema(description = "進入頁，相對於套件根目錄（可能帶 query）", example = "shared/launchpage.html")
            String launchHref,
            @Schema(description = "目前學員的進度；還沒開過是 null") Progress progress) {
    }

    /** 目前學員在這個 SCO 的進度；還沒開過是 null。 */
    @Schema(description = "學員在一個單元的進度")
    public record Progress(
            @Schema(description = "1.2 是 lesson_status；2004 是 completion_status", example = "passed")
            String completionStatus,
            @Schema(description = "1.2 是 lesson_status 為 passed / failed 時的值；2004 是 success_status", example = "passed")
            String successStatus,
            @Schema(description = "原始分數（score.raw）", example = "90") BigDecimal scoreRaw,
            @Schema(description = "2004 的 score.scaled（-1 到 1）；1.2 沒有", example = "0.9") BigDecimal scoreScaled,
            @Schema(description = "累計學習時間：1.2 是 HH:MM:SS，2004 是 ISO 8601（如 PT15.22S）", example = "00:02:09.83")
            String totalTime,
            @Schema(description = "第一次完成的時間，之後不會清掉；還沒完成是 null", nullable = true) Instant completedAt,
            Instant updatedAt) {
    }
}
