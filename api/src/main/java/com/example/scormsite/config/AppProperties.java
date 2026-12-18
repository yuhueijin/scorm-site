package com.example.scormsite.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record AppProperties(S3 s3, Upload upload, int maxCommitBytes) {

    public record S3(String endpoint, String accessKey, String secretKey, String bucket, String region,
            boolean createBucket) {
    }

    public record Upload(int maxEntries, long maxUncompressedBytes, int parallelPuts) {
    }
}
