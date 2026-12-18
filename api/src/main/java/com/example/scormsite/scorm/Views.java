package com.example.scormsite.scorm;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** API 回給前端的資料。 */
public final class Views {

    private Views() {
    }

    /** 課程列表的一筆；startedCount / completedCount 是目前學員在這個套件裡開始過、完成的 SCO 數。 */
    public record PackageSummary(long id, String title, String version, int scoCount, int fileCount,
            long totalBytes, Instant createdAt, int startedCount, int completedCount) {
    }

    public record PackageDetail(long id, String title, String version, String originalFilename, int fileCount,
            long totalBytes, Instant createdAt, List<ScoView> scos) {
    }

    public record ScoView(long id, String identifier, String title, String launchHref, Progress progress) {
    }

    /** 目前學員在這個 SCO 的進度；還沒開過是 null。 */
    public record Progress(String completionStatus, String successStatus, BigDecimal scoreRaw,
            BigDecimal scoreScaled, String totalTime, Instant completedAt, Instant updatedAt) {
    }
}
