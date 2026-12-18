package com.example.scormsite.scorm;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.example.scormsite.web.ApiException;

import io.swagger.v3.oas.annotations.media.Schema;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 開始學習（取得或建立學習紀錄、組出初始 cmi）與進度回存。 */
@Service
public class AttemptService {

    private static final Logger log = LoggerFactory.getLogger(AttemptService.class);

    /** 播放頁需要的資料。launchUrl 是同網域的相對網址；commitSeq 是已存的最大序號，播放頁從這裡往上編。 */
    @Schema(description = "開始學習時，播放頁需要的資料")
    public record Launch(
            @Schema(description = "學習紀錄 id，進度回存用") long attemptId,
            long packageId,
            long scoId,
            @Schema(description = "SCORM 版本", allowableValues = {"1.2", "2004"}) String version,
            @Schema(description = "課程進入頁（同網域的相對網址），放進 iframe 開啟", example = "/scorm-content/6/shared/launchpage.html")
            String launchUrl,
            @Schema(description = "已存的最大回存序號；播放頁從這裡往上編") long commitSeq,
            @Schema(implementation = Map.class, description = "初始 cmi：上次存的資料，加上 LMS 提供的學員、entry、credit、mode 等欄位")
            ObjectNode cmi) {
    }

    /** 進度回存的結果；scorm-again 只看 result / errorCode。 */
    @Schema(description = "進度回存的結果")
    public record CommitResult(
            @Schema(description = "一律是 true（序號較舊而略過也算成功）") boolean result,
            @Schema(description = "SCORM 錯誤碼，0 表示沒有錯誤") int errorCode) {

        static final CommitResult OK = new CommitResult(true, 0);
    }

    /** 播放憑證；Next.js 把 token 設成 contentPath 底下的 HttpOnly cookie，不交給瀏覽器的 JavaScript。 */
    @Schema(description = "播放憑證（讀課程檔案用）")
    public record PlayToken(
            @Schema(description = "憑證；放在 cookie `" + PlayTokens.COOKIE + "`，只在 contentPath 底下送出") String token,
            long packageId,
            @Schema(description = "cookie 的 Path：這門課的檔案路徑", example = "/scorm-content/6/") String contentPath,
            @Schema(description = "到期時間；播放中要在這之前更新") Instant expiresAt) {
    }

    record ScoRow(long id, long packageId, String version, String launchHref, String masteryScore,
            String launchData, String maxTimeAllowed, String timeLimitAction, String completionThreshold) {
    }

    record AttemptRow(long id, long scoId, String learnerId, String cmi, long commitSeq, boolean completed) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final PlayTokens playTokens;

    public AttemptService(JdbcClient jdbc, ObjectMapper json, PlayTokens playTokens) {
        this.jdbc = jdbc;
        this.json = json;
        this.playTokens = playTokens;
    }

    public Launch open(long scoId, String learner) {
        ScoRow sco = jdbc.sql("""
                SELECT s.id, s.package_id, p.scorm_version, s.launch_href, s.mastery_score, s.launch_data,
                       s.max_time_allowed, s.time_limit_action, s.completion_threshold
                FROM scorm_sco s JOIN scorm_package p ON p.id = s.package_id
                WHERE s.id = ? AND p.status = 'READY'""")
                .param(scoId)
                .query((rs, i) -> new ScoRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9)))
                .optional()
                .orElseThrow(() -> ApiException.notFound("找不到這個課程單元"));
        // 每人每個 SCO 一筆；同時開兩個分頁時 INSERT IGNORE 保證只建一筆
        jdbc.sql("""
                INSERT IGNORE INTO scorm_attempt (sco_id, learner_id, created_at, updated_at)
                VALUES (?, ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))""")
                .params(scoId, learner).update();
        AttemptRow a = jdbc.sql(SELECT_ATTEMPT + " WHERE sco_id = ? AND learner_id = ?")
                .params(scoId, learner).query(this::mapAttempt).single();
        return new Launch(a.id(), sco.packageId(), sco.id(), sco.version(),
                "/scorm-content/" + sco.packageId() + "/" + sco.launchHref(), a.commitSeq(),
                initialCmi(a, sco, learner));
    }

    /**
     * 簽發播放憑證：學習紀錄必須是目前學員的。
     * 之後要加「這個人能不能上這門課」（課程對象、在職狀態）的檢查，就加在這裡；播放頁每 5 分鐘更新一次，
     * 權限被拿掉後最慢 30 分鐘（憑證的有效時間）就讀不到課程檔案。
     */
    public PlayToken playToken(long attemptId, String learner) {
        record Row(String learnerId, long packageId) {
        }
        Row row = jdbc.sql("""
                SELECT a.learner_id, s.package_id
                FROM scorm_attempt a JOIN scorm_sco s ON s.id = a.sco_id JOIN scorm_package p ON p.id = s.package_id
                WHERE a.id = ? AND p.status = 'READY'""")
                .param(attemptId)
                .query((rs, i) -> new Row(rs.getString(1), rs.getLong(2)))
                .optional()
                .orElseThrow(() -> ApiException.notFound("找不到這筆學習紀錄"));
        if (!row.learnerId().equals(learner)) {
            throw ApiException.forbidden("這筆學習紀錄不是目前學員的");
        }
        PlayTokens.Issued issued = playTokens.issue(learner, row.packageId(), attemptId);
        return new PlayToken(issued.token(), row.packageId(), "/scorm-content/" + row.packageId() + "/",
                issued.expiresAt());
    }

    /**
     * 給 scorm-again 的初始 cmi：上次存的資料，加上 LMS 要提供給課程的學員資料、entry 與 manifest 的設定；
     * 拿掉只能寫不能讀的欄位（exit、session_time），scorm-again 載入時才不會出錯。
     */
    ObjectNode initialCmi(AttemptRow a, ScoRow sco, String learner) {
        ObjectNode cmi = a.cmi() == null ? json.createObjectNode() : (ObjectNode) json.readTree(a.cmi());
        boolean is12 = "1.2".equals(sco.version());
        ObjectNode core = is12 ? cmi.withObjectProperty("core") : cmi;
        String lastExit = text(core.path("exit"));
        core.remove("exit");
        core.remove("session_time");
        core.put(is12 ? "student_id" : "learner_id", learner);
        core.put(is12 ? "student_name" : "learner_name", learner);
        core.put("entry", a.cmi() == null ? "ab-initio" : "suspend".equals(lastExit) ? "resume" : "");
        core.put("credit", "credit");
        core.put(is12 ? "lesson_mode" : "mode", "normal");
        putIfPresent(cmi, "launch_data", sco.launchData());
        if (is12) {
            ObjectNode sd = cmi.withObjectProperty("student_data");
            putIfPresent(sd, "mastery_score", sco.masteryScore());
            putIfPresent(sd, "max_time_allowed", sco.maxTimeAllowed());
            putIfPresent(sd, "time_limit_action", sco.timeLimitAction());
        } else {
            putIfPresent(cmi, "scaled_passing_score", sco.masteryScore());
            putIfPresent(cmi, "max_time_allowed", sco.maxTimeAllowed());
            putIfPresent(cmi, "time_limit_action", sco.timeLimitAction());
            putIfPresent(cmi, "completion_threshold", sco.completionThreshold());
        }
        return cmi;
    }

    private static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null && !value.isBlank()) {
            node.put(field, value);
        }
    }

    /**
     * 回存進度：body 是 {seq, kind, cmi}，整包覆蓋 cmi；序號比已存的大才套用
     * （同步 XHR 與關頁時的 sendBeacon 到達順序不保證）。
     */
    public CommitResult commit(long attemptId, String learner, byte[] body) {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (RuntimeException e) {
            throw ApiException.badRequest("進度資料不是 JSON");
        }
        long seq = root.path("seq").asLong(-1);
        String kind = root.path("kind").asString("commit");
        JsonNode cmi = root.path("cmi");
        if (seq <= 0 || !cmi.isObject()) {
            throw ApiException.badRequest("進度資料缺少 seq 或 cmi");
        }
        AttemptRow a = jdbc.sql(SELECT_ATTEMPT + " WHERE id = ?").param(attemptId).query(this::mapAttempt)
                .optional().orElseThrow(() -> ApiException.notFound("找不到這筆學習紀錄"));
        if (!a.learnerId().equals(learner)) {
            throw ApiException.forbidden("這筆學習紀錄不是目前學員的");
        }
        String version = jdbc.sql("""
                SELECT p.scorm_version FROM scorm_sco s JOIN scorm_package p ON p.id = s.package_id WHERE s.id = ?""")
                .param(a.scoId()).query(String.class).single();
        Status s = status(version, cmi);
        int n = jdbc.sql("""
                UPDATE scorm_attempt
                SET cmi = ?, commit_seq = ?, completion_status = ?, success_status = ?, score_raw = ?, score_scaled = ?,
                    total_time = ?,
                    completed_at = COALESCE(completed_at, CASE WHEN ? THEN UTC_TIMESTAMP(3) END),
                    updated_at = UTC_TIMESTAMP(3)
                WHERE id = ? AND commit_seq < ?""")
                .params(json.writeValueAsString(cmi), seq, s.completion(), s.success(), s.scoreRaw(), s.scoreScaled(),
                        s.totalTime(), s.completed(), a.id(), seq)
                .update();
        if (n == 1 && s.completed() && !a.completed()) {
            log.info("學員 {} 完成 SCO {}（attempt {}）", learner, a.scoId(), a.id());
        }
        log.debug("attempt {} 回存 seq={} kind={} {}", a.id(), seq, kind, n == 1 ? "已套用" : "比已存的舊，略過");
        // scorm-again 只看 result / errorCode；舊的回存略過也算成功，課程不用知道
        return CommitResult.OK;
    }

    record Status(String completion, String success, BigDecimal scoreRaw, BigDecimal scoreScaled, String totalTime,
            boolean completed) {
    }

    /** 1.2 看 lesson_status（completed / passed 算完成）；2004 看 completion_status，回報 failed 的不算完成。 */
    static Status status(String version, JsonNode cmi) {
        if ("1.2".equals(version)) {
            JsonNode core = cmi.path("core");
            String st = text(core.path("lesson_status"));
            String success = "passed".equals(st) || "failed".equals(st) ? st : null;
            boolean done = "completed".equals(st) || "passed".equals(st);
            return new Status(st, success, number(core.path("score").path("raw")), null,
                    text(core.path("total_time")), done);
        }
        String completion = text(cmi.path("completion_status"));
        String success = text(cmi.path("success_status"));
        boolean done = "completed".equals(completion) && !"failed".equals(success);
        return new Status(completion, success, number(cmi.path("score").path("raw")),
                number(cmi.path("score").path("scaled")), text(cmi.path("total_time")), done);
    }

    private static final String SELECT_ATTEMPT = """
            SELECT id, sco_id, learner_id, cmi, commit_seq, completed_at IS NOT NULL AS completed FROM scorm_attempt""";

    private AttemptRow mapAttempt(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new AttemptRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getLong(5),
                rs.getBoolean(6));
    }

    private static String text(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) {
            return null;
        }
        String s = n.asString();
        return s.isBlank() ? null : s;
    }

    private static BigDecimal number(JsonNode n) {
        String t = text(n);
        if (t == null) {
            return null;
        }
        try {
            return new BigDecimal(t.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
