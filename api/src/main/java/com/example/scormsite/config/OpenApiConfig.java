package com.example.scormsite.config;

import java.util.List;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;

/**
 * OpenAPI 文件（springdoc 從程式產生）：
 * <ul>
 * <li>/v3/api-docs：OpenAPI 3 的 JSON</li>
 * <li>/swagger-ui.html：Swagger UI</li>
 * </ul>
 * 環境變數 API_DOCS_ENABLED=false 可以關掉這兩個網址。
 */
@Configuration
public class OpenApiConfig {

    public static final String TAG_PACKAGES = "課程";
    public static final String TAG_LEARNING = "學習";
    public static final String TAG_CONTENT = "課程檔案";
    public static final String TAG_USER = "使用者";
    private static final String BEARER = "bearer";

    private static final String PROBLEM = "ProblemDetail";

    @Bean
    OpenAPI scormSiteOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("SCORM 上傳與播放 API")
                        .version("v1")
                        .description("""
                                上傳 SCORM 1.2 / 2004 的 zip、播放課程、記錄每個學員的學習進度。

                                - **登入**：`AUTH_ENABLED=true` 時，`/api/**` 要帶 OIDC（Keycloak）的 access token：\
                                `Authorization: Bearer …`（右上角 Authorize 可以貼 token），學員代號取自 token 的 claim（`AUTH_LEARNER_CLAIM`）。\
                                關閉時用 cookie `learner` 指定學員（英數字與 `._@-`，最多 64 字），沒帶就是 `demo`。
                                - **錯誤**：一律回 ProblemDetail（RFC 9457，`application/problem+json`），`detail` 是中文說明。
                                - **跨站請求**：POST、DELETE 的 `Sec-Fetch-Site` 不是 `same-origin` 或 `none` 時回 403。在這個頁面按 Try it out 是同網域，可以直接用。
                                - **播放流程**：`GET /api/scos/{scoId}/attempt` 取得初始 cmi → \
                                `POST /api/attempts/{attemptId}/play-token` 取得播放憑證（Next.js 設成 cookie）→ \
                                課程放進 iframe 開 `launchUrl` → 課程的進度由 `POST /api/attempts/{attemptId}/commit` 回存。
                                - **課程檔案**：`/scorm-content/…` 每次都要帶這門課的播放憑證，只有網址讀不到。
                                """))
                .tags(List.of(
                        new Tag().name(TAG_PACKAGES).description("上傳、列出、刪除 SCORM 套件"),
                        new Tag().name(TAG_LEARNING).description("開始學習與進度回存（給播放頁的 scorm-again 用）"),
                        new Tag().name(TAG_CONTENT).description("課程裡的 HTML、圖片、影音等檔案"),
                        new Tag().name(TAG_USER).description("目前登入的人")))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")
                        .description("OIDC（Keycloak）的 access token；登入關閉（AUTH_ENABLED=false）時不需要")));
    }

    /**
     * 4xx / 5xx 回應一律標成 ProblemDetail，不用在每個 @ApiResponse 重複寫。
     * springdoc 預設會把錯誤回應也標成 API 正常回傳的型別，這裡蓋掉。
     * 416（Range 超出檔案大小）沒有內容，不套。
     * ProblemDetail 的定義在這裡才加：放在 OpenAPI bean 裡，會在加上引用之前被 springdoc 當成沒用到而清掉。
     */
    @Bean
    OpenApiCustomizer problemDetailResponses() {
        return api -> {
            if (api.getComponents() == null) {
                api.setComponents(new Components());
            }
            api.getComponents().addSchemas(PROBLEM, problemSchema());
            api.getPaths().forEach((url, path) -> path.readOperations().forEach(op -> {
                if (url.startsWith("/api/")) {
                    op.addSecurityItem(new SecurityRequirement().addList(BEARER));
                }
                if (op.getResponses() == null) {
                    return;
                }
                op.getResponses().forEach((code, response) -> {
                    if ((code.startsWith("4") || code.startsWith("5")) && !code.equals("416")) {
                        response.setContent(new Content().addMediaType("application/problem+json",
                                new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM))));
                    }
                });
            }));
        };
    }

    private static Schema<?> problemSchema() {
        return new ObjectSchema()
                .description("錯誤內容（RFC 9457）")
                .addProperty("type", new StringSchema().example("about:blank"))
                .addProperty("title", new StringSchema().example("Not Found"))
                .addProperty("status", new IntegerSchema().example(404))
                .addProperty("detail", new StringSchema().description("中文說明").example("找不到課程 42"))
                .addProperty("instance", new StringSchema().example("/api/packages/42"));
    }
}
