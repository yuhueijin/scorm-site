# SCORM 上傳與播放網站

上傳 SCORM 1.2 / 2004 的 zip，解開後存進 MinIO，在網頁上播放，學習進度存在 MariaDB。

接手開發請先看 [docs/architecture.html](docs/architecture.html)：架構圖、資料流、使用的套件與注意事項（用瀏覽器開）。

| 層 | 技術 |
| --- | --- |
| 前端 | Next.js 16.5（App Router）、React 19、[scorm-again](https://github.com/jcputney/scorm-again) 3.7.1（MIT，瀏覽器端的 SCORM API） |
| 後端 | Java 21、Spring Boot 4.2、JdbcClient、AWS SDK v2（連 MinIO）、springdoc-openapi 3.3（API 文件） |
| 資料 | MariaDB 12.3（課程、單元、學習紀錄）、MinIO（課程檔案） |

## 啟動

只需要 Docker。

```bash
cp .env.example .env        # 改成自己的密碼；PLAY_TOKEN_SECRET 用 openssl rand -base64 48 產生
docker compose up -d --build
```

| 網址 | 用途 |
| --- | --- |
| http://localhost:3000 | 網站 |
| http://localhost:9101 | MinIO 管理介面（帳密在 `.env`） |
| 127.0.0.1:3309 | MariaDB（`scorm_app`，只有 DML 權限） |
| http://localhost:8081 | 後端（只給除錯用，瀏覽器平常不直接連） |
| http://localhost:8081/swagger-ui.html | API 文件（Swagger UI，可以直接 Try it out） |

測試用的套件：

```bash
python3 -I samples/build.py   # 產生 samples/dist/*.zip
```

- `scorm12-single.zip`：SCORM 1.2，一個 SCO，及格分數 80，有音檔（測 Range）
- `scorm2004-two-units.zip`：SCORM 2004，兩個單元；第二個單元的資料夾叫「第 2 單元」（中文加空白），外面多包一層資料夾

後端單元測試（不用裝 Maven、JDK 21）：

```bash
scripts/mvn.sh test
```

## 架構

```
瀏覽器 ──► Next.js :3000 ─┬─ 頁面（Server Component 在伺服器端呼叫後端）
                          ├─ /api/packages                     → app/api/packages/route.ts 轉給後端（列表、串流上傳）
                          ├─ POST /api/attempts/{id}/play-token → route handler：取得播放憑證，設成 cookie
                          ├─ 刪除、開始學習、進度回存          → rewrites 轉給後端（只轉這三支）
                          └─ /scorm-content/*                  → rewrites 轉給後端（課程檔案，要帶播放憑證）
                                     │
                          Spring Boot :8080 ──► MariaDB（課程、單元、學習紀錄）
                                     └────────► MinIO（packages/{id}/content/…、packages/{id}/source.zip）
```

### 為什麼課程檔案要經過 Next.js

SCORM 課程是在 iframe 裡跑的網頁，它會往上層視窗找 `window.API`（1.2）或 `window.API_1484_11`（2004）。瀏覽器只允許**同網域**的 iframe 讀上層視窗，所以課程檔案必須跟播放頁同一個網域。這裡用 Next.js 的 rewrites 把 `/scorm-content/*` 轉給後端；正式環境也可以由 ingress 直接把這個路徑導到後端，效果一樣。

### 為什麼上傳不走 rewrites

Next.js 16.5 轉送 rewrites 時會把請求內容讀進記憶體，超過 10 MB 就截斷（log 會出現 `Request body exceeded 10MB`），後端等不到剩下的資料就逾時。所以上傳另外寫了 `app/api/packages/route.ts`，把瀏覽器送來的串流直接轉給後端。實測 80 MB 的套件經過 Next.js 上傳約 3 秒。接 Keycloak 之後，access token 也是在這裡加。

rewrites 只轉列在 `next.config.ts` 裡的幾支 API（白名單），其他後端 API 瀏覽器碰不到。

### 課程檔案的存取控制

只知道網址，讀不到課程檔案。每次讀 `/scorm-content/{課程 id}/…` 都要帶這門課的播放憑證：

1. 播放頁開始學習後，呼叫 `POST /api/attempts/{id}/play-token`。這個路徑由 Next.js 的 route handler 處理（`app/api/attempts/[attemptId]/play-token/route.ts`），它轉呼叫後端。
2. 後端確認這筆學習紀錄是目前學員的，簽發 30 分鐘有效的憑證：HMAC-SHA256，內容是學員、課程、學習紀錄與到期時間（`PlayTokens.java`）。不存資料庫，多台後端只要用同一把金鑰（`PLAY_TOKEN_SECRET`）。
3. route handler 把憑證設成 cookie `scorm_play`：`HttpOnly`、`SameSite=Strict`、Path 只限 `/scorm-content/{課程 id}/`，https 時加 `Secure`。憑證不交給瀏覽器的 JavaScript，課程裡的程式也讀不到。
4. 後端每次讀課程檔案都驗證：簽章、到期時間、是不是這門課。不通過就回 403；先檢查權限再檢查課程存不存在，沒權限的人也查不出課程在不在。
5. 播放頁每 5 分鐘更新一次憑證。分頁回到前景時，超過 5 分鐘沒更新就馬上更新。
6. 課程檔案的回應是 `Cache-Control: private, no-cache`：瀏覽器可以存，但每次用之前都要先問後端（帶 `If-None-Match`，檔案沒變回 304，不重傳）。所以快取的檔案也會經過權限檢查。

播放憑證的 API 不能經過 rewrites 直接轉給後端，否則憑證會出現在回應裡。`next.config.ts` 的 rewrites 用白名單，就是為了這個。正式環境的 ingress 也只能把 `/scorm-content/` 直接導到後端，`/api/` 要經過 Next.js。

之後要加「這個人能不能上這門課」（課程對象、在職狀態），加在後端簽發憑證的地方（`AttemptService.playToken`）。權限被拿掉後，最慢 30 分鐘（憑證的有效時間）就讀不到課程檔案。

### 播放與進度回存

1. 播放頁向後端取得這個單元的學習紀錄（`GET /api/scos/{id}/attempt`），回傳上次存的 cmi，以及 LMS 要提供給課程的資料：學員代號、`entry`（第一次是 `ab-initio`，上次 `exit=suspend` 就是 `resume`）、manifest 的及格分數等。
2. 取得播放憑證（見上一節），之後每 5 分鐘更新一次。
3. 建立 scorm-again、載入 cmi，掛到 `window.API` 或 `window.API_1484_11`，再把課程放進 iframe。
4. 課程呼叫 `Commit` 時，scorm-again 用同步 XHR 把整包 cmi 送到 `POST /api/attempts/{id}/commit`。課程設值後 15 秒沒再變動也會自動回存。課程呼叫 `Terminate` / `LMSFinish` 時改用 `sendBeacon`。
5. 每次回存都帶遞增的 `seq`，後端只套用比已存的大的那筆。關頁時同步 XHR 與 `sendBeacon` 的到達順序不一定，舊的不會蓋掉新的。
6. 課程沒呼叫 `Terminate` 就被關掉（關分頁、切單元、回列表）時，播放頁在 `pagehide` 用 `sendBeacon` 補送一次。
7. 學習時間用實際經過的時間計算（`selfReportSessionTime`），因為很多課程不回報 `session_time`。每次回存都帶累計的 `total_time`。
8. 課程自己呼叫 `Terminate` / `LMSFinish`（例如按課程裡的「Exit」）後，這次連線就結束了，再操作也不會存。播放頁會收起課程，顯示「這次學習已結束」與目前的狀態，並提供「下一個單元」「重新開啟」「回課程列表」。重新開啟會接著上次的進度。

完成的判斷：1.2 是 `lesson_status` 為 completed 或 passed；2004 是 `completion_status` 為 completed，而且 `success_status` 不是 failed。第一次達到時寫入 `completed_at`，之後不會被清掉。

### 上傳時的檢查

- 不是 zip、沒有 `imsmanifest.xml`、manifest 解析不出來、判斷不出版本、進入頁不在 zip 裡：回 422，畫面顯示原因。
- `imsmanifest.xml` 不在根目錄時，以最淺的那一個所在的資料夾當根目錄（很多人壓縮時會多包一層資料夾）。
- 防 zip slip（檔名不能有 `..`、絕對路徑）、防 zip bomb（最多 20,000 個檔案、解壓後最多 4 GB）、XML 關掉 DTD 與外部實體（防 XXE）。
- 舊的 Windows 壓縮工具沒標 UTF-8 的中文檔名，改用 Big5（MS950）讀（這點還沒拿實際的檔案測過）。
- 忽略 `__MACOSX/`、`.DS_Store`、`Thumbs.db`。
- 中途失敗會把已放進 MinIO 的檔案和資料庫清掉。

manifest 解析是自己寫的（`ManifestParser.java`，用 JDK 內建 XML 解析器，不加依賴），會取出預設 organization 底下每個可播放的 item。多個 SCO 的課程，播放頁左邊會出現單元列表。

## API

| 方法與路徑 | 說明 |
| --- | --- |
| `GET /api/packages` | 課程列表，含目前學員的進度 |
| `POST /api/packages` | 上傳（multipart：`file`，`title` 可省略），回 201 |
| `GET /api/packages/{id}` | 課程內容與每個單元的進度 |
| `DELETE /api/packages/{id}` | 刪除課程，連同 MinIO 檔案與學習紀錄 |
| `GET /api/scos/{scoId}/attempt` | 開始學習：取得學習紀錄與初始 cmi |
| `POST /api/attempts/{attemptId}/play-token` | 取得播放憑證（Next.js 設成 cookie，不交給瀏覽器） |
| `POST /api/attempts/{attemptId}/commit` | 進度回存，body 是 `{seq, kind, cmi}` |
| `GET /scorm-content/{packageId}/{路徑}` | 課程檔案，要帶播放憑證；從 MinIO 串流，支援 Range 與 304 |

完整的說明（參數、回傳格式、錯誤）在 Swagger UI：http://localhost:8081/swagger-ui.html 。文件由 springdoc 從程式產生，OpenAPI 3.1 的 JSON 在 `/v3/api-docs`，可以拿來產生前端的型別。

錯誤一律是 ProblemDetail（RFC 9457），`detail` 是中文說明。寫入請求的 `Sec-Fetch-Site` 不是 `same-origin` 時回 403，擋掉別的網站偽造的請求。

## 資料庫

`db/schema.sql` 有三張表：`scorm_package`、`scorm_sco`、`scorm_attempt`，時間都存 UTC。不用 Flyway：本機由 MariaDB 容器第一次啟動時執行；正式環境交給公司的資料庫變更流程。

## 已驗證

本機 Docker 上跑過，結果如下：

- 兩個測試套件都能從網頁上傳。上傳後在列表出現，MinIO 與資料表的內容都正確。
- 1.2：換頁、送出 50 分（未通過）、重新整理後接續（`entry=resume`、停在第 3 頁）、再送 90 分（通過）。資料庫寫入 `passed`、90 分與 `completed_at`。
- 2004：兩個單元切換。中文加空白的資料夾可以播放。完成第 1 單元後，資料庫是 completed / passed，`score_scaled` 0.9，`total_time` PT15.22S，`exit=normal`。
- 切換學員後，進度各自分開。拿別人的學習紀錄回存回 403。
- Range 請求回 206；路徑穿越被擋；原始 zip 不能從播放路徑讀到。
- 80 MB 的套件經 Next.js 上傳，下載 80 MB 的影片也正常，前端容器記憶體約 150 MB。
- 不是 zip 的檔案回 422，畫面顯示「不是有效的 zip 檔」。
- Rustici 的範例課程「Golf Explained – Run-time Basic Calls」（SCORM 1.2，`RuntimeBasicCalls_SCORM12.zip`，44 個檔案）：
  - 這門課自己不呼叫 `LMSCommit`，靠 15 秒自動回存：停在第 4 頁時資料庫寫入 `lesson_location=3`、incomplete。
  - 重新整理時課程呼叫 `LMSFinish`，存成 `exit=suspend`。
  - 走到最後一頁變成 completed；測驗 14 題全對後是 passed、100 分，`completed_at` 有寫入。
  - 按課程的 Exit 後出現結束畫面；重新開啟後，passed、100 分與完成時間都沒被蓋掉。

只用自製套件和 Rustici 的範例課程驗證過，還沒拿 Articulate Storyline、iSpring、Captivate 等工具產生的真實課程試。

Rustici 的課程在接續播放時會用 `confirm()` 問要不要回到上次的位置。測試用的自動化瀏覽器不顯示對話框，一律回答「否」，所以這部分是看資料庫確認 `lesson_location` 有存下來，畫面上的接續沒有實際點過。

## 還沒做 / 限制

- **登入**：還沒接 Keycloak，先用右上角的「學員」欄位切換身分（cookie `learner`）。要換掉的地方只有後端 `web/Learner.java` 和前端 `lib/api.ts`、`app/api/packages/route.ts`、`app/api/attempts/[attemptId]/play-token/route.ts`。目前任何人都能上傳、刪除課程。課程檔案的存取控制要接上登入才完整：現在任何人改了 `learner` cookie 就能取得播放憑證。
- **2004 的 sequencing**：不處理 sequencing 規則與 `adl.nav.request`（課程要求「下一個單元」）。單元列表照 manifest 的順序排，由學員自己點。
- **學習次數**：每人每個單元只有一筆學習紀錄，重開會接著上次的進度，沒有「重新學習」。
- **上傳是同步處理**：大套件要等後端解壓、放進 MinIO 才回應。轉送上傳的 fetch 預設 5 分鐘逾時；更大的套件要改成背景處理。
- **課程與網站同網域**：課程裡的 JavaScript 可以用目前學員的身分呼叫網站的 API，所以只能上傳可信任的課程。要隔離的話，可以把播放頁（scorm-again 與課程 iframe）整個搬到另一個子網域，那個子網域只接受單次學習用的短效播放憑證，不帶網站的登入 cookie，課程就拿不到學員在網站上的身分。
- **正式環境要改的設定**：
  - `S3_CREATE_BUCKET=false`，bucket 由 DevOps 建；用專用的 MinIO access key，不要用 root。
  - ingress 的上傳大小上限要配合 `UPLOAD_MAX_SIZE`（預設 2 GB）。
  - `PLAY_TOKEN_SECRET`：每台後端用同一把，至少 32 個字元，放在 k8s Secret。換金鑰後，所有播放中的憑證立刻失效（播放頁 5 分鐘內會自動換新的）。
  - ingress 要帶 `X-Forwarded-Proto: https`，播放憑證的 cookie 才會加上 `Secure`。
  - API 文件不想對外公開的話，設 `API_DOCS_ENABLED=false`，`/swagger-ui.html` 與 `/v3/api-docs` 就會關掉。
  - MinIO 映像檔：官方已不在 Docker Hub 提供，本機用 `bitnamilegacy/minio`，正式環境接公司的 MinIO。
