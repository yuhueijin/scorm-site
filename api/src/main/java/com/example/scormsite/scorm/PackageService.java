package com.example.scormsite.scorm;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriUtils;

import com.example.scormsite.config.AppProperties;
import com.example.scormsite.scorm.ManifestParser.InvalidManifestException;
import com.example.scormsite.scorm.ManifestParser.Manifest;
import com.example.scormsite.scorm.ManifestParser.Sco;
import com.example.scormsite.scorm.Views.PackageDetail;
import com.example.scormsite.scorm.Views.PackageSummary;
import com.example.scormsite.scorm.Views.Progress;
import com.example.scormsite.scorm.Views.ScoView;
import com.example.scormsite.web.ApiException;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * 上傳、列出、刪除 SCORM 套件。
 * <p>
 * 上傳流程：zip 存成暫存檔 → 找 imsmanifest.xml 並解析 → 檢查檔名、檔案數、解壓後大小與進入頁 →
 * 寫資料庫（UPLOADING）→ 把每個檔案和原始 zip 放進 MinIO → 改成 READY。中途失敗就把 MinIO 與資料庫清掉。
 */
@Service
public class PackageService {

    private static final Logger log = LoggerFactory.getLogger(PackageService.class);
    /** 壓縮工具自己加的檔案，不放進 MinIO。 */
    private static final Set<String> IGNORED_NAMES = Set.of(".DS_Store", "Thumbs.db", "desktop.ini");

    private final JdbcClient jdbc;
    private final S3Client s3;
    private final PackageStorage storage;
    private final AppProperties props;
    private final ManifestParser parser = new ManifestParser();

    public PackageService(JdbcClient jdbc, S3Client s3, PackageStorage storage, AppProperties props) {
        this.jdbc = jdbc;
        this.s3 = s3;
        this.storage = storage;
        this.props = props;
    }

    // ── 上傳 ────────────────────────────────────────────────────────────────

    public PackageDetail upload(MultipartFile file, String titleOverride, String learner) throws IOException {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("沒有收到檔案");
        }
        Path tmp = Files.createTempFile("scorm-upload-", ".zip");
        try {
            file.transferTo(tmp);
            try (ZipFile zip = openZip(tmp)) {
                Contents contents = readContents(zip);
                Manifest m;
                try (InputStream in = zip.getInputStream(contents.manifest())) {
                    m = parser.parse(in);
                } catch (InvalidManifestException e) {
                    throw ApiException.badPackage(e.getMessage());
                }
                for (Sco sco : m.scos()) {
                    if (!launchFileExists(sco.launchHref(), contents.files())) {
                        throw ApiException.badPackage("「" + sco.title() + "」的進入頁 " + sco.launchHref() + " 不在 zip 裡");
                    }
                }
                String title = titleOverride != null && !titleOverride.isBlank() ? titleOverride.strip() : m.title();
                long id = insert(title, m, file.getOriginalFilename(), contents);
                try {
                    putFiles(id, zip, contents.files());
                    s3.putObject(PutObjectRequest.builder().bucket(storage.bucket()).key(PackageStorage.sourceKey(id))
                            .contentType("application/zip").build(), RequestBody.fromFile(tmp));
                    jdbc.sql("UPDATE scorm_package SET status = 'READY' WHERE id = ?").param(id).update();
                } catch (RuntimeException | IOException e) {
                    log.warn("套件 {} 放進 MinIO 失敗，清掉已上傳的部分", id, e);
                    cleanup(id);
                    throw e;
                }
                log.info("上傳套件 {}「{}」：SCORM {}，{} 個 SCO，{} 個檔案，{} bytes", id, title, m.version(),
                        m.scos().size(), contents.files().size(), contents.totalBytes());
                return detail(id, learner);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** 檔名先當 UTF-8 讀；舊的 Windows 壓縮工具沒標 UTF-8 時，改用 Big5（MS950）。 */
    private static ZipFile openZip(Path path) {
        try {
            return openZip(path, StandardCharsets.UTF_8);
        } catch (BadEntryNames e) {
            try {
                return openZip(path, Charset.forName("MS950"));
            } catch (BadEntryNames e2) {
                throw ApiException.badPackage("zip 裡的檔名編碼無法辨識");
            }
        }
    }

    private static ZipFile openZip(Path path, Charset charset) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(path.toFile(), charset);
            Collections.list(zip.entries()).forEach(ZipEntry::getName);
            return zip;
        } catch (IllegalArgumentException e) {
            closeQuietly(zip);
            throw new BadEntryNames();
        } catch (ZipException e) {
            closeQuietly(zip);
            if (e.getMessage() != null && e.getMessage().contains("bad entry name")) {
                throw new BadEntryNames();
            }
            throw ApiException.badPackage("不是有效的 zip 檔");
        } catch (IOException e) {
            closeQuietly(zip);
            throw ApiException.badPackage("不是有效的 zip 檔");
        }
    }

    /** 用這個編碼讀不出檔名。 */
    private static final class BadEntryNames extends RuntimeException {
        BadEntryNames() {
            super(null, null, false, false);
        }
    }

    private static void closeQuietly(ZipFile zip) {
        if (zip != null) {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 已經要丟出錯誤了
            }
        }
    }

    /**
     * @param manifest imsmanifest.xml 的 entry
     * @param files    套件根目錄底下的相對路徑 → entry（manifest 不在 zip 根目錄時，根目錄就是它所在的資料夾）
     */
    record Contents(ZipEntry manifest, Map<String, ZipEntry> files, long totalBytes) {
    }

    private Contents readContents(ZipFile zip) {
        List<ZipEntry> all = new ArrayList<>(Collections.list(zip.entries()));

        // 找 imsmanifest.xml：在根目錄最好；整包多包了一層資料夾時，取最淺的那一個
        ZipEntry manifest = null;
        int bestDepth = Integer.MAX_VALUE;
        boolean ambiguous = false;
        for (ZipEntry e : all) {
            String name = normalizeName(e.getName());
            if (e.isDirectory() || ignored(name)) {
                continue;
            }
            String last = name.substring(name.lastIndexOf('/') + 1);
            if (last.equalsIgnoreCase("imsmanifest.xml")) {
                int depth = name.split("/").length;
                if (depth < bestDepth) {
                    manifest = e;
                    bestDepth = depth;
                    ambiguous = false;
                } else if (depth == bestDepth) {
                    ambiguous = true;
                }
            }
        }
        if (manifest == null) {
            throw ApiException.badPackage("zip 裡沒有 imsmanifest.xml，不是 SCORM 套件");
        }
        if (ambiguous) {
            throw ApiException.badPackage("zip 裡有好幾個 imsmanifest.xml，請一個 zip 只放一個課程");
        }
        String manifestName = normalizeName(manifest.getName());
        String root = manifestName.substring(0, manifestName.lastIndexOf('/') + 1);

        Map<String, ZipEntry> files = new LinkedHashMap<>();
        long total = 0;
        for (ZipEntry e : all) {
            String name = normalizeName(e.getName());
            String check = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
            if (check.isEmpty() || ignored(name)) {
                continue;
            }
            if (!SafePath.isSafe(check)) {
                throw ApiException.badPackage("zip 裡有不安全的檔名：" + e.getName());
            }
            if (e.isDirectory() || !name.startsWith(root)) {
                continue;
            }
            if (e.getSize() < 0) {
                throw ApiException.badPackage("zip 沒有記錄檔案大小：" + name);
            }
            total += e.getSize();
            files.put(name.substring(root.length()), e);
            if (files.size() > props.upload().maxEntries()) {
                throw ApiException.badPackage("檔案數超過上限 " + props.upload().maxEntries() + " 個");
            }
            if (total > props.upload().maxUncompressedBytes()) {
                throw ApiException.badPackage("解壓後超過上限 " + props.upload().maxUncompressedBytes() / 1024 / 1024 + " MB");
            }
        }
        return new Contents(manifest, files, total);
    }

    private static String normalizeName(String name) {
        return name.replace('\\', '/');
    }

    private static boolean ignored(String name) {
        if (name.startsWith("__MACOSX/")) {
            return true;
        }
        String last = name.endsWith("/") ? "" : name.substring(name.lastIndexOf('/') + 1);
        return IGNORED_NAMES.contains(last) || last.startsWith("._");
    }

    /** 進入頁去掉 ?query 與 #fragment、整理 . 與 ..，原樣或 URL 解碼後在 zip 裡找得到就算存在。 */
    static boolean launchFileExists(String launchHref, Map<String, ZipEntry> files) {
        String path = launchHref.replaceAll("[?#].*$", "");
        if (path.contains("://") || path.startsWith("/")) {
            return false;
        }
        String normalized = normalizePath(path);
        if (normalized == null) {
            return false;
        }
        if (files.containsKey(normalized)) {
            return true;
        }
        try {
            return files.containsKey(UriUtils.decode(normalized, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String normalizePath(String path) {
        Deque<String> out = new ArrayDeque<>();
        for (String seg : path.split("/")) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                if (out.isEmpty()) {
                    return null;
                }
                out.removeLast();
            } else {
                out.addLast(seg);
            }
        }
        return String.join("/", out);
    }

    private long insert(String title, Manifest m, String originalFilename, Contents contents) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO scorm_package (title, scorm_version, original_filename, file_count, total_bytes, status, created_at)
                VALUES (?, ?, ?, ?, ?, 'UPLOADING', UTC_TIMESTAMP(3))""")
                .params(cut(title, 300), m.version(), cut(originalFilename == null ? "package.zip" : originalFilename, 300),
                        contents.files().size(), contents.totalBytes())
                .update(keys, "id");
        long id = keys.getKey().longValue();
        int seq = 0;
        for (Sco s : m.scos()) {
            jdbc.sql("""
                    INSERT INTO scorm_sco (package_id, seq, identifier, title, launch_href, mastery_score, launch_data,
                                           max_time_allowed, time_limit_action, completion_threshold)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(id, seq++, cut(s.identifier(), 200), cut(s.title(), 300), s.launchHref(),
                            cut(s.masteryScore(), 20), s.launchData(), cut(s.maxTimeAllowed(), 50),
                            cut(s.timeLimitAction(), 50), cut(s.completionThreshold(), 20))
                    .update();
        }
        return id;
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    /** 同時放好幾個檔案進 MinIO（小檔案很多時，一個一個放太慢）。 */
    private void putFiles(long id, ZipFile zip, Map<String, ZipEntry> files) throws IOException {
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, props.upload().parallelPuts()));
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (var f : files.entrySet()) {
                futures.add(pool.submit(() -> {
                    try (InputStream in = zip.getInputStream(f.getValue())) {
                        s3.putObject(PutObjectRequest.builder()
                                .bucket(storage.bucket())
                                .key(PackageStorage.contentKey(id, f.getKey()))
                                .contentType(PackageStorage.contentType(f.getKey()))
                                .build(), RequestBody.fromInputStream(in, f.getValue().getSize()));
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("上傳被中斷", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new IOException(e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    private void cleanup(long id) {
        try {
            storage.deleteAll(id);
        } catch (RuntimeException e) {
            log.error("清除套件 {} 在 MinIO 的檔案失敗", id, e);
        }
        jdbc.sql("DELETE FROM scorm_package WHERE id = ?").param(id).update();
    }

    // ── 查詢、刪除 ──────────────────────────────────────────────────────────

    public List<PackageSummary> list(String learner) {
        return jdbc.sql("""
                SELECT p.id, p.title, p.scorm_version, p.file_count, p.total_bytes, p.created_at,
                       COUNT(s.id) AS sco_count,
                       COUNT(a.id) AS started_count,
                       COUNT(a.completed_at) AS completed_count
                FROM scorm_package p
                JOIN scorm_sco s ON s.package_id = p.id
                LEFT JOIN scorm_attempt a ON a.sco_id = s.id AND a.learner_id = ?
                WHERE p.status = 'READY'
                GROUP BY p.id, p.title, p.scorm_version, p.file_count, p.total_bytes, p.created_at
                ORDER BY p.id DESC""")
                .param(learner)
                .query((rs, i) -> new PackageSummary(rs.getLong("id"), rs.getString("title"),
                        rs.getString("scorm_version"), rs.getInt("sco_count"), rs.getInt("file_count"),
                        rs.getLong("total_bytes"), utc(rs, "created_at"), rs.getInt("started_count"),
                        rs.getInt("completed_count")))
                .list();
    }

    public PackageDetail detail(long id, String learner) {
        var pkg = jdbc.sql("""
                SELECT id, title, scorm_version, original_filename, file_count, total_bytes, created_at
                FROM scorm_package WHERE id = ? AND status = 'READY'""")
                .param(id)
                .query((rs, i) -> new PackageDetail(rs.getLong("id"), rs.getString("title"),
                        rs.getString("scorm_version"), rs.getString("original_filename"), rs.getInt("file_count"),
                        rs.getLong("total_bytes"), utc(rs, "created_at"), List.of()))
                .optional()
                .orElseThrow(() -> ApiException.notFound("找不到課程 " + id));
        List<ScoView> scos = jdbc.sql("""
                SELECT s.id, s.identifier, s.title, s.launch_href,
                       a.id AS attempt_id, a.completion_status, a.success_status, a.score_raw, a.score_scaled,
                       a.total_time, a.completed_at, a.updated_at
                FROM scorm_sco s
                LEFT JOIN scorm_attempt a ON a.sco_id = s.id AND a.learner_id = ?
                WHERE s.package_id = ?
                ORDER BY s.seq""")
                .params(learner, id)
                .query((rs, i) -> new ScoView(rs.getLong("id"), rs.getString("identifier"), rs.getString("title"),
                        rs.getString("launch_href"),
                        rs.getObject("attempt_id") == null ? null : new Progress(rs.getString("completion_status"),
                                rs.getString("success_status"), rs.getBigDecimal("score_raw"),
                                rs.getBigDecimal("score_scaled"), rs.getString("total_time"),
                                utc(rs, "completed_at"), utc(rs, "updated_at"))))
                .list();
        return new PackageDetail(pkg.id(), pkg.title(), pkg.version(), pkg.originalFilename(), pkg.fileCount(),
                pkg.totalBytes(), pkg.createdAt(), scos);
    }

    public boolean isReady(long id) {
        return jdbc.sql("SELECT COUNT(*) FROM scorm_package WHERE id = ? AND status = 'READY'").param(id)
                .query(Integer.class).single() > 0;
    }

    /** 先刪資料庫（播放路徑馬上失效、學習紀錄一起刪），再刪 MinIO 的檔案。 */
    public void delete(long id) {
        int n = jdbc.sql("DELETE FROM scorm_package WHERE id = ?").param(id).update();
        if (n == 0) {
            throw ApiException.notFound("找不到課程 " + id);
        }
        storage.deleteAll(id);
    }

    static Instant utc(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}
