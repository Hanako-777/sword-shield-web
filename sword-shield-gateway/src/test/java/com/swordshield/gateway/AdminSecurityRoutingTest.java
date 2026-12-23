package com.swordshield.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.core.FileAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.nacos.discovery.enabled=false",
        "spring.cloud.nacos.config.enabled=false",
        "spring.cloud.sentinel.enabled=false",
        "management.tracing.enabled=true",
        "management.tracing.sampling.probability=0"
})
class AdminSecurityRoutingTest {
    private static final AtomicInteger FILE_REQUESTS = new AtomicInteger();
    private static HttpServer upstream;
    private static JwtEncoder jwtEncoder;

    @LocalServerPort
    private int port;

    @Autowired
    private Environment environment;

    private final HttpClient client = HttpClient.newHttpClient();

    /** 用本地上游检查网关真实的安全链、服务发现与转发请求。 */
    @DynamicPropertySource
    static void registerUpstream(DynamicPropertyRegistry registry) throws Exception {
        // 测试独立生成密钥，由真实网关读取公钥并验签。
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keyPair = generator.generateKeyPair();
        jwtEncoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(
                new RSAKey.Builder((RSAPublicKey) keyPair.getPublic()).privateKey(keyPair.getPrivate()).build())));
        Path publicKeyFile = Files.createTempFile("sword-shield-gateway-test-", ".pem");
        publicKeyFile.toFile().deleteOnExit();
        Files.writeString(publicKeyFile, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keyPair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        registry.add("app.jwt.public-key-location", () -> publicKeyFile.toUri().toString());

        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/internal/admin/auth/verify", AdminSecurityRoutingTest::validateSession);
        upstream.createContext("/api/admin/auth", AdminSecurityRoutingTest::adminAuth);
        upstream.createContext("/api/user/auth/refresh", exchange -> {
            var headers = exchange.getRequestHeaders();
            if (headers.containsKey("Authorization") || !"refresh_token=test-rt".equals(headers.getFirst("Cookie"))) {
                reply(exchange, 400, "{}");
                return;
            }
            reply(exchange, 200, "{\"refresh\":true}");
        });
        upstream.createContext("/api/content", exchange -> reply(exchange, 200, "{\"content\":true}"));
        upstream.createContext("/api/file/upload", AdminSecurityRoutingTest::uploadedFile);
        upstream.start();

        String upstreamUri = "http://127.0.0.1:" + upstream.getAddress().getPort();
        for (String service : new String[]{"identity", "content", "file"}) {
            registry.add("spring.cloud.discovery.client.simple.instances.sword-shield-" + service + "[0].uri",
                    () -> upstreamUri);
        }
    }

    @AfterAll
    static void stopUpstream() {
        upstream.stop(0);
    }

    /** 刷新仅依赖 RT Cookie，仍执行网关已有的浏览器来源校验。 */
    @Test
    void refreshForwardsOnlyPortalCookieWithoutAccessToken() throws Exception {
        var accepted = send("POST", "/api/user/auth/refresh", "Cookie", "refresh_token=test-rt; admin_session=stale",
                "Origin", "http://localhost:5173");
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(accepted.body()).isEqualTo("{\"refresh\":true}");
        var denied = send("POST", "/api/user/auth/refresh", "Cookie", "refresh_token=test-rt",
                "Origin", "https://evil.example");
        assertThat(denied.statusCode()).isEqualTo(403);
    }

    /** 用唯一日志标记核对当前 profile 的实际输出器、控制台与两份本地日志。 */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void configuredLoggingWritesTraceToConsoleAndFiles(CapturedOutput output)
            throws IOException {
        // 1. 检查 Spring Boot 实际加载到根记录器上的输出器。
        var logger = (Logger) LoggerFactory.getLogger("ROOT");
        var names = new ArrayList<String>();
        logger.iteratorForAppenders().forEachRemaining(appender -> names.add(appender.getName()));
        var expected = new ArrayList<>(List.of("CONSOLE", "FILE", "ERROR_FILE"));
        if (environment.acceptsProfiles(Profiles.of("elk"))) {
            expected.add("ASYNC_LOGSTASH");
        }
        assertThat(names).containsExactlyInAnyOrderElementsOf(expected);

        // 2. 用每次执行独有的追踪号验证真实输出，避免命中之前的日志记录。
        String traceId = UUID.randomUUID().toString().replace("-", "");
        try (var ignored = MDC.putCloseable("traceId", traceId)) {
            logger.error("profile-output-check");
        }
        String marker = "[trace_id:" + traceId + "] - profile-output-check";
        assertThat(output.getOut()).contains(marker);
        for (String name : List.of("FILE", "ERROR_FILE")) {
            var file = (FileAppender<?>) logger.getAppender(name);
            assertThat(Path.of(file.getFile())).content(StandardCharsets.UTF_8)
                    .contains(marker);
        }
    }

    /** 路由之前的拒绝也应返回调用链中的同一追踪 ID。 */
    @Test
    void traceIsPreservedOnRejection() throws Exception {
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        var denied = send("POST", "/api/admin/file/upload", "traceparent",
                "00-" + traceId + "-00f067aa0ba902b7-00", "Origin", "http://localhost:5173");
        assertThat(denied.statusCode()).isEqualTo(401);
        assertThat(denied.headers().firstValue("X-Trace-Id")).hasValue(traceId);
    }

    @Test
    void adminAuthEndpointsReceiveSessionCookieWithoutForwardAuth() throws Exception {
        // 1. 旧会话也能到达 Identity 的登录、查询和退出端点。
        for (String action : new String[]{"login", "me", "logout"}) {
            var response = send(action.equals("me") ? "GET" : "POST", "/api/admin/auth/" + action,
                    "Cookie", "admin_session=stale", "Authorization", "Bearer stale", "X-Admin-Id", "external",
                    "Origin", "http://localhost:5173");
            if (action.equals("logout")) {
                assertThat(response.statusCode()).isEqualTo(204);
                assertThat(response.body()).isEmpty();
                continue;
            }
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"auth\":\"" + action + "\"}");
        }
    }

    @Test
    void adminWriteRequiresSessionAndCsrfBeforeForwardingOneUpload() throws Exception {
        String upload = "/api/admin/file/upload";
        // 1. 会话校验拒绝或 Identity 不可用时，业务服务均收不到上传。
        int uploadsBefore = FILE_REQUESTS.get();
        assertThat(send("POST", upload, "Authorization", "Bearer " + userToken("21", "sword-shield-portal-api", Instant.now()), "Origin", "http://localhost:5173").statusCode())
                .isEqualTo(401);
        assertThat(send("POST", upload, "Cookie", "admin_session=stale", "Origin", "http://localhost:5173").statusCode()).isEqualTo(401);
        var invalidCsrf = send("POST", upload, "Cookie", "admin_session=valid", "Origin", "http://localhost:5173");
        assertThat(invalidCsrf.statusCode()).isEqualTo(403);
        assertThat(invalidCsrf.body()).contains("FORBIDDEN", "请求校验失败，请刷新页面后重试");
        var disabled = send("POST", upload, "Cookie", "admin_session=disabled",
                "X-CSRF-Token", "proof", "Origin", "http://localhost:5173");
        assertThat(disabled.statusCode()).isEqualTo(403);
        assertThat(disabled.body()).contains("\"code\":\"ACCOUNT_DISABLED\"");
        var unavailable = send("POST", upload, "Cookie", "admin_session=offline", "Origin", "http://localhost:5173");
        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(unavailable.body()).contains("SERVICE_UNAVAILABLE");

        var internal = send("POST", upload, "Cookie", "admin_session=error500", "Origin", "http://localhost:5173");
        assertThat(internal.statusCode()).isEqualTo(500);
        assertThat(internal.body()).contains("INTERNAL_ERROR").doesNotContain("private-db-host");
        var timedOut = send("POST", upload, "Cookie", "admin_session=timeout", "Origin", "http://localhost:5173");
        assertThat(timedOut.statusCode()).isEqualTo(504);
        assertThat(timedOut.body()).contains("GATEWAY_TIMEOUT");

        // 内部认证返回非预期状态、空正文、非法身份或畸形拒绝正文时，网关应返回 502 且不调用业务上游。
        for (String badSession : new String[]{
                "notfound", "disconnect", "bad-json", "empty200", "missing-id", "invalid-id", "zero-id",
                "empty-roles", "bad-forbidden"
        }) {
            var badGateway = send("POST", upload, "Cookie", "admin_session=" + badSession, "Origin", "http://localhost:5173");
            assertThat(badGateway.statusCode()).as("session=%s", badSession).isEqualTo(502);
            assertThat(badGateway.body()).contains("\"code\":\"BAD_GATEWAY\"");
        }
        var nonAdmin = send("POST", upload, "Cookie", "admin_session=no-admin-role", "Origin", "http://localhost:5173");
        assertThat(nonAdmin.statusCode()).isEqualTo(403);
        assertThat(nonAdmin.body()).contains("\"code\":\"FORBIDDEN\"");
        assertThat(FILE_REQUESTS.get()).isEqualTo(uploadsBefore);

        // 2. 通过校验后沿用文件服务原路由，身份来自 Identity，认证凭证留在网关。
        var response = send("POST", upload, "Cookie", "admin_session=valid", "X-CSRF-Token", "proof",
                "Origin", "http://localhost:5173", "Authorization", "Bearer stale", "X-Admin-Id", "external",
                "X-Admin-Roles", "external", "X-User-Id", "external");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"upload\":\"admin_42/42/ADMIN/42\"}");
        assertThat(FILE_REQUESTS.get()).isEqualTo(uploadsBefore + 1);
    }

    @Test
    void portalReadsAndUploadsKeepTheirOriginalAuthenticationRules() throws Exception {
        // 1. 公开读取照常开放，资料和媒体的写操作属于后台链。
        assertThat(send("GET", "/api/content/materials").statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/content/media/item").statusCode()).isEqualTo(200);
        Instant now = Instant.now();
        String userToken = "Bearer " + userToken("21", "sword-shield-portal-api", now);
        assertThat(send("POST", "/api/content/material", "Authorization", userToken, "Origin", "http://localhost:5173").statusCode()).isEqualTo(401);
        assertThat(send("DELETE", "/api/content/media/1", "Authorization", userToken, "Origin", "http://localhost:5173").statusCode()).isEqualTo(401);
        assertThat(send("GET", "/internal/admin/auth/verify", "Authorization", userToken, "Origin", "http://localhost:5173").statusCode())
                .isEqualTo(403);

        // 2. 已过期或不符合用户 AT 声明的令牌，均由网关提前拒绝。
        int uploadsBefore = FILE_REQUESTS.get();
        for (String invalid : List.of(
                userToken("21", "sword-shield-portal-api", now.minusSeconds(700)),
                userToken("21", "other-api", now),
                userToken("admin_42", "sword-shield-portal-api", now),
                "invalid.jwt.token")) {
            var denied = send("POST", "/api/file/upload", "Authorization", "Bearer " + invalid, "Origin", "http://localhost:5173");
            assertThat(denied.statusCode()).isEqualTo(401);
            assertThat(denied.body()).contains("\"code\":\"ACCESS_TOKEN_INVALID\"");
        }
        assertThat(FILE_REQUESTS.get()).isEqualTo(uploadsBefore);
        assertThat(send("POST", "/api/ai/chat", "Origin", "http://localhost:5173").statusCode()).isEqualTo(401);
        var response = send("POST", "/api/file/upload", "Authorization", userToken, "Cookie", "admin_session=valid",
                "X-Admin-Id", "external", "X-Admin-Roles", "external", "Origin", "http://localhost:5173");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"upload\":\"21/null/null/21\"}");
    }

    /** 用测试私钥签发指定受众和时间的 JWT，供真实网关验证。 */
    private static String userToken(String subject, String audience, Instant issuedAt) {
        var claims = JwtClaimsSet.builder().issuer("sword-shield-identity").audience(List.of(audience))
                .subject(subject).issuedAt(issuedAt).expiresAt(issuedAt.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    /** 真实网关在转发和远程认证之前统一拒绝不可信的浏览器写请求。 */
    @Test
    void checksBrowserWriteOriginBeforeForwarding() throws Exception {
        String upload = "/api/admin/file/upload";
        int uploadsBefore = FILE_REQUESTS.get();
        var denied = send("POST", upload, "Origin", "https://evil.example",
                "Referer", "http://localhost:5173/admin", "Cookie", "admin_session=valid", "X-CSRF-Token", "proof");
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.body()).contains("FORBIDDEN", "请求来源不可信");
        assertThat(send("POST", upload, "Cookie", "admin_session=valid", "X-CSRF-Token", "proof").statusCode()).isEqualTo(403);
        assertThat(FILE_REQUESTS.get()).isEqualTo(uploadsBefore);
        var allowed = send("POST", upload, "Referer", "http://localhost:5173/admin/file",
                "Cookie", "admin_session=valid", "X-CSRF-Token", "proof");
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(FILE_REQUESTS.get()).isEqualTo(uploadsBefore + 1);
    }

    /** 发出真实 HTTP 请求，验证安全链和 Gateway 路由同时生效。 */
    private HttpResponse<String> send(String method, String path, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (headers.length > 0) {
            request.headers(headers);
        }
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        // 认证提前拒绝和路由转发都要能关联日志。
        assertThat(response.headers().firstValue("X-Trace-Id").orElseThrow()).matches("[0-9a-f]{32}");
        return response;
    }

    /** 按内部契约返回管理员身份或认证错误。 */
    private static void validateSession(HttpExchange exchange) throws IOException {
        var headers = exchange.getRequestHeaders();
        if (!java.util.Set.of("GET", "POST").contains(exchange.getRequestMethod())) {
            reply(exchange, 400, "{\"code\":\"BAD_REQUEST\"}");
        } else if ("admin_session=offline".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 503, "{\"code\":\"SERVICE_UNAVAILABLE\"}");
        } else if ("admin_session=notfound".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 404, "{\"code\":\"NOT_FOUND\"}");
        } else if ("admin_session=error500".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 500, "{\"code\":\"INTERNAL_ERROR\",\"message\":\"private-db-host\"}");
        } else if ("admin_session=disconnect".equals(headers.getFirst("Cookie"))) {
            exchange.close();
        } else if ("admin_session=timeout".equals(headers.getFirst("Cookie"))) {
            // 保持连接打开，让生产配置的三秒超时终止这次校验。
        } else if ("admin_session=bad-json".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 200, "{");
        } else if ("admin_session=empty200".equals(headers.getFirst("Cookie"))) {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        } else if ("admin_session=missing-id".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 200, "{\"roles\":[\"ADMIN\"]}");
        } else if ("admin_session=invalid-id".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 200, "{\"adminId\":\"abc\",\"roles\":[\"ADMIN\"]}");
        } else if ("admin_session=zero-id".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 200, "{\"adminId\":\"0\",\"roles\":[\"ADMIN\"]}");
        } else if ("admin_session=empty-roles".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 200, "{\"adminId\":\"42\",\"roles\":[]}");
        } else if ("admin_session=no-admin-role".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 200, "{\"adminId\":\"42\",\"roles\":[\"EDITOR\"]}");
        } else if ("admin_session=bad-forbidden".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 403, "{\"code\":\"BAD_REQUEST\"}");
        } else if ("admin_session=disabled".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 403, "{\"code\":\"ACCOUNT_DISABLED\",\"message\":\"账号已被禁用\"}");
        } else if (!"admin_session=valid".equals(headers.getFirst("Cookie"))) {
            reply(exchange, 401, "{\"code\":\"ADMIN_SESSION_INVALID\"}");
        } else if ("POST".equals(exchange.getRequestMethod()) && !"proof".equals(headers.getFirst("X-CSRF-Token"))) {
            reply(exchange, 403, "{\"code\":\"FORBIDDEN\",\"message\":\"请求校验失败，请刷新页面后重试\"}");
        } else {
            reply(exchange, 200, "{\"adminId\":\"42\",\"roles\":[\"ADMIN\"]}");
        }
    }

    /** 登录、会话查询及退出应保留 Cookie，并清理外部身份头和旧 Bearer。 */
    private static void adminAuth(HttpExchange exchange) throws IOException {
        var headers = exchange.getRequestHeaders();
        if (!"admin_session=stale".equals(headers.getFirst("Cookie")) || headers.containsKey("X-Admin-Id")
                || headers.containsKey("Authorization")) {
            reply(exchange, 400, "{}");
            return;
        }
        String path = exchange.getRequestURI().getPath();
        if (path.endsWith("/logout")) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }
        reply(exchange, 200, "{\"auth\":\"" + path.substring(path.lastIndexOf('/') + 1) + "\"}");
    }

    /** 回传收到的身份头，检查上传路由和凭证剥离。 */
    private static void uploadedFile(HttpExchange exchange) throws IOException {
        FILE_REQUESTS.incrementAndGet();
        var headers = exchange.getRequestHeaders();
        if (!exchange.getRequestURI().getPath().equals("/api/file/upload") || headers.containsKey("Cookie")
                || headers.containsKey("Authorization") || headers.containsKey("X-CSRF-Token")) {
            reply(exchange, 400, "{}");
            return;
        }
        String identity = String.join("/", headers.getFirst("X-Auth-Subject"), headers.getFirst("X-Admin-Id"),
                headers.getFirst("X-Admin-Roles"), headers.getFirst("X-User-Id"));
        reply(exchange, 200, "{\"upload\":\"" + identity + "\"}");
    }

    /** 返回 JSON 响应，供真实网关读取或转发。 */
    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var response = exchange.getResponseBody()) {
            response.write(bytes);
        }
    }
}
