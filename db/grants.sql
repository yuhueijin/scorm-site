-- 只給本機用：應用程式的帳號跟正式環境一樣只有 DML 權限，不能改資料表。
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'scorm_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON scorm.* TO 'scorm_app'@'%';
FLUSH PRIVILEGES;
