# 本機測試用的 Keycloak

`realm-scorm.json` 只給本機測試用，`docker compose --profile keycloak up -d` 啟動時匯入（realm 已存在就略過）。
裡面的 client secret 與測試帳號密碼都公開在 repo 裡，**不能用在任何正式環境**。

| 項目 | 值 |
| --- | --- |
| 網址（瀏覽器） | http://localhost:8180 ，管理介面帳號 `admin`，密碼是 `.env` 的 `KEYCLOAK_ADMIN_PASSWORD` |
| 網址（容器內） | http://keycloak:8080 |
| realm | `scorm`（issuer：`http://localhost:8180/realms/scorm`） |
| client | `scorm-site`（confidential，authorization code + PKCE；access token 的 `aud` 含 `scorm-site`） |
| 測試帳號 | `e001`、`e002`，密碼是「帳號-local-test」。`.env.example` 把 `e001` 設成可以上傳、刪除課程 |

為了用 curl 測後端，client 開了 Direct Access Grants（帳號密碼直接換 token）。公司的 Keycloak 不需要開。

資料存在容器裡，不掛 volume：`docker compose --profile keycloak down` 之後重開會重新匯入。
