package com.example.scormsite.scorm;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Component;

import com.example.scormsite.config.AppProperties;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * 套件在 MinIO 裡的位置：
 * <pre>
 * packages/{id}/content/{套件內路徑}   解開的課程檔案（播放時讀這裡）
 * packages/{id}/source.zip            原始上傳的 zip（留著備查，不會被播放路徑讀到）
 * </pre>
 */
@Component
public class PackageStorage {

    private static final Logger log = LoggerFactory.getLogger(PackageStorage.class);

    private final S3Client s3;
    private final String bucket;

    public PackageStorage(S3Client s3, AppProperties props) {
        this.s3 = s3;
        this.bucket = props.s3().bucket();
    }

    public String bucket() {
        return bucket;
    }

    public static String contentKey(long packageId, String path) {
        return "packages/" + packageId + "/content/" + path;
    }

    public static String sourceKey(long packageId) {
        return "packages/" + packageId + "/source.zip";
    }

    /** 刪掉一個套件的所有物件；一次最多 1000 個。 */
    public void deleteAll(long packageId) {
        String prefix = "packages/" + packageId + "/";
        List<ObjectIdentifier> ids = new ArrayList<>();
        for (S3Object o : s3.listObjectsV2Paginator(b -> b.bucket(bucket).prefix(prefix)).contents()) {
            ids.add(ObjectIdentifier.builder().key(o.key()).build());
        }
        for (int i = 0; i < ids.size(); i += 1000) {
            List<ObjectIdentifier> batch = ids.subList(i, Math.min(i + 1000, ids.size()));
            var res = s3.deleteObjects(b -> b.bucket(bucket).delete(Delete.builder().objects(batch).quiet(true).build()));
            if (res.hasErrors() && !res.errors().isEmpty()) {
                log.warn("套件 {} 有 {} 個物件刪不掉，第一個：{} {}", packageId, res.errors().size(),
                        res.errors().get(0).key(), res.errors().get(0).message());
            }
        }
        log.info("已刪除套件 {} 在 MinIO 的 {} 個物件", packageId, ids.size());
    }

    /** 常見的課程檔案類型先查這張表，其他交給 Spring 內建的 mime.types。 */
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("html", "text/html"), Map.entry("htm", "text/html"),
            Map.entry("js", "text/javascript"), Map.entry("mjs", "text/javascript"),
            Map.entry("css", "text/css"), Map.entry("json", "application/json"),
            Map.entry("xml", "application/xml"), Map.entry("xsd", "application/xml"),
            Map.entry("svg", "image/svg+xml"), Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"), Map.entry("ico", "image/x-icon"),
            Map.entry("mp4", "video/mp4"), Map.entry("m4v", "video/mp4"), Map.entry("webm", "video/webm"),
            Map.entry("mp3", "audio/mpeg"), Map.entry("m4a", "audio/mp4"), Map.entry("wav", "audio/wav"),
            Map.entry("ogg", "audio/ogg"), Map.entry("vtt", "text/vtt"),
            Map.entry("woff", "font/woff"), Map.entry("woff2", "font/woff2"), Map.entry("ttf", "font/ttf"),
            Map.entry("otf", "font/otf"), Map.entry("eot", "application/vnd.ms-fontobject"),
            Map.entry("pdf", "application/pdf"), Map.entry("txt", "text/plain"),
            Map.entry("swf", "application/x-shockwave-flash"));

    public static String contentType(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot > slash) {
            String t = TYPES.get(path.substring(dot + 1).toLowerCase(Locale.ROOT));
            if (t != null) {
                return t;
            }
        }
        return MediaTypeFactory.getMediaType(path).orElse(MediaType.APPLICATION_OCTET_STREAM).toString();
    }
}
