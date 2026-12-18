-- SCORM 上傳與播放網站的資料表（MariaDB）
-- 不用 Flyway：這支腳本交給公司的資料庫變更流程執行；本機由 docker-compose 在建立資料庫時自動跑。
-- 時間一律存 UTC（UTC_TIMESTAMP(3)）。

CREATE TABLE scorm_package (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  title             VARCHAR(300)  NOT NULL,
  scorm_version     VARCHAR(10)   NOT NULL,              -- 1.2 / 2004
  original_filename VARCHAR(300)  NOT NULL,
  file_count        INT           NOT NULL,
  total_bytes       BIGINT        NOT NULL,              -- 解壓後的總大小
  status            VARCHAR(20)   NOT NULL,              -- UPLOADING：檔案還在放進 MinIO；READY：可以播放
  created_at        DATETIME(3)   NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 套件裡每個可播放的 item（SCO），依 manifest 的順序
CREATE TABLE scorm_sco (
  id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
  package_id           BIGINT        NOT NULL,
  seq                  INT           NOT NULL,
  identifier           VARCHAR(200)  NOT NULL,
  title                VARCHAR(300)  NOT NULL,
  launch_href          VARCHAR(2000) NOT NULL,           -- 相對套件根目錄的進入頁（含 xml:base 與 parameters）
  mastery_score        VARCHAR(20)   NULL,               -- 1.2 是 0–100，2004 是 0–1，原樣保存
  launch_data          TEXT          NULL,               -- adlcp:datafromlms → cmi.launch_data
  max_time_allowed     VARCHAR(50)   NULL,
  time_limit_action    VARCHAR(50)   NULL,
  completion_threshold VARCHAR(20)   NULL,               -- 只有 2004
  UNIQUE KEY uk_scorm_sco (package_id, seq),
  CONSTRAINT fk_scorm_sco_package FOREIGN KEY (package_id) REFERENCES scorm_package (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 學員在某個 SCO 的學習紀錄（每人每個 SCO 一筆，重開課程會接著上次的進度）
CREATE TABLE scorm_attempt (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  sco_id            BIGINT        NOT NULL,
  learner_id        VARCHAR(64)   NOT NULL,
  cmi               LONGTEXT      NULL CHECK (cmi IS NULL OR JSON_VALID(cmi)),  -- scorm-again 送來的整包 cmi
  commit_seq        BIGINT        NOT NULL DEFAULT 0,    -- 已套用的最大序號，舊的回存不能蓋掉新的
  completion_status VARCHAR(30)   NULL,                  -- 1.2 的 lesson_status、2004 的 completion_status
  success_status    VARCHAR(20)   NULL,                  -- passed / failed / unknown
  score_raw         DECIMAL(10,4) NULL,
  score_scaled      DECIMAL(10,7) NULL,                  -- 只有 2004
  total_time        VARCHAR(50)   NULL,                  -- 課程格式原樣保存（1.2 是 HH:MM:SS，2004 是 ISO 8601）
  completed_at      DATETIME(3)   NULL,                  -- 第一次達到完成條件的時間，之後不會被清掉
  created_at        DATETIME(3)   NOT NULL,
  updated_at        DATETIME(3)   NOT NULL,
  UNIQUE KEY uk_scorm_attempt (sco_id, learner_id),
  KEY ix_scorm_attempt_learner (learner_id),
  CONSTRAINT fk_scorm_attempt_sco FOREIGN KEY (sco_id) REFERENCES scorm_sco (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
