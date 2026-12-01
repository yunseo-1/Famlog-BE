package com.famlog.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.famlog.common.error.BusinessException;
import com.famlog.support.AuthApi;
import com.famlog.support.FakeSocialLoginVerifier;
import com.famlog.support.IntegrationTest;

/**
 * 웹 앱 지원 (S22-3): 브라우저 출처 허용(CORS·/ws), 플랫폼 WEB, 카카오 웹 로그인 입력 검사, 앱 링크 확인 파일, 초대 안내 페이지.
 * 테스트 프로필의 웹 앱 주소는 https://app.famlog.test
 */
class WebSupportTest extends IntegrationTest {

    private static final String WEB_ORIGIN = "https://app.famlog.test";
    private static final String EVIL_ORIGIN = "https://evil.example";

    @AfterEach
    void restoreAppVersion() {
        jdbcTemplate.update("UPDATE app_versions SET min_supported_version = '0.0.0' WHERE platform = 'ANDROID'");
    }

    // ── CORS ──

    @Test
    void 웹_앱_출처의_사전_요청은_허용한다() throws Exception {
        mockMvc.perform(options("/api/v1/auth/kakao/login")
                        .header(HttpHeaders.ORIGIN, WEB_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type,authorization,x-platform"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_ORIGIN))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void 다른_출처의_사전_요청과_요청은_막는다() throws Exception {
        mockMvc.perform(options("/api/v1/auth/kakao/login")
                        .header(HttpHeaders.ORIGIN, EVIL_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        mockMvc.perform(get("/api/v1/app/config").header(HttpHeaders.ORIGIN, EVIL_ORIGIN))
                .andExpect(status().isForbidden());
    }

    @Test
    void 웹_앱_요청에는_허용_헤더가_붙고_Origin_없는_앱_요청은_그대로다() throws Exception {
        mockMvc.perform(get("/api/v1/app/config").header(HttpHeaders.ORIGIN, WEB_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Retry-After, X-Trace-Id"));
        mockMvc.perform(get("/api/v1/app/config"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    // ── WebSocket 출처 ──

    @Test
    void 웹소켓은_웹_앱_출처와_Origin_없는_앱만_연결된다() throws Exception {
        connect(WEB_ORIGIN).close();
        connect(null).close();
        assertThatThrownBy(() -> connect(EVIL_ORIGIN)).isInstanceOf(ExecutionException.class);
    }

    private WebSocketSession connect(String origin) throws Exception {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        if (origin != null) {
            headers.setOrigin(origin);
        }
        return new StandardWebSocketClient()
                .execute(new TextWebSocketHandler(), headers, URI.create("ws://localhost:" + port + "/ws"))
                .get(5, TimeUnit.SECONDS);
    }

    // ── 플랫폼 WEB ──

    @Test
    void 웹_앱으로_가입하면_세션이_WEB_으로_저장된다() throws Exception {
        String providerUserId = "web-" + randomId();
        String body = mockMvc.perform(withIp(post("/api/v1/auth/kakao/signup")).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerToken":"%s","device":{"deviceId":"web-%d","deviceName":"iPhone Safari","platform":"WEB"},
                                 "nickname":"형","birthYm":"199501","agreements":{"termsVersion":"%s","privacyVersion":"%s"}}
                                """.formatted(FakeSocialLoginVerifier.token(providerUserId), randomId(),
                                AuthApi.TERMS_VERSION, AuthApi.PRIVACY_VERSION)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        long userId = Long.parseLong(AuthApi.read(body, "$.user.id"));
        assertThat(jdbcTemplate.queryForList("SELECT platform FROM user_sessions WHERE user_id = ?", String.class,
                userId)).containsExactly("WEB");
    }

    @Test
    void 모르는_플랫폼은_400() throws Exception {
        mockMvc.perform(withIp(post("/api/v1/auth/kakao/login")).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerToken":"%s","device":{"deviceId":"d-1","platform":"WINDOWS"}}
                                """.formatted(FakeSocialLoginVerifier.token("x-" + randomId()))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 웹_앱은_강제_업데이트_검사를_하지_않는다() throws Exception {
        long userId = createUser();
        jdbcTemplate.update("UPDATE app_versions SET min_supported_version = '9.0.0' WHERE platform = 'ANDROID'");

        mockMvc.perform(get("/api/v1/users/me/consents").with(asUser(userId))
                        .header("X-App-Version", "1.0.0").header("X-Platform", "ANDROID"))
                .andExpect(status().isUpgradeRequired());
        mockMvc.perform(get("/api/v1/users/me/consents").with(asUser(userId))
                        .header("X-App-Version", "1.0.0").header("X-Platform", "WEB"))
                .andExpect(status().isOk());
    }

    // ── 카카오 웹 로그인 (교환 자체는 KakaoWebTokenExchangerTest) ──

    @Test
    void 카카오_웹_토큰_교환은_토큰_없이_부르고_입력을_검사한다() throws Exception {
        mockMvc.perform(withIp(post("/api/v1/auth/kakao/web-token")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"\",\"redirectUri\":\"https://app.famlog.test/auth/kakao\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(withIp(post("/api/v1/auth/kakao/web-token")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"abc\",\"redirectUri\":\"https://evil.example/cb\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // ── 앱 링크 확인 파일 ──

    @Test
    void assetlinks_json_은_로그인_없이_패키지와_지문을_돌려준다() throws Exception {
        mockMvc.perform(get("/.well-known/assetlinks.json"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[0].relation[0]").value("delegate_permission/common.handle_all_urls"))
                .andExpect(jsonPath("$[0].target.namespace").value("android_app"))
                .andExpect(jsonPath("$[0].target.package_name").value("com.famlog"))
                .andExpect(jsonPath("$[0].target.sha256_cert_fingerprints[0]").value("AA:BB:CC:DD"));
    }

    @Test
    void 지문이_없으면_assetlinks_json_은_404() {
        AppLinksController controller = new AppLinksController(
                new WebAppProperties(List.of(), null, new WebAppProperties.Android("com.famlog", List.of(" "))));

        assertThatThrownBy(controller::assetLinks).isInstanceOf(BusinessException.class);
    }

    // ── 초대 안내 페이지 ──

    @Test
    void 초대_페이지는_로그인_없이_코드와_웹_앱_버튼을_보여_주고_검색_저장을_막는다() throws Exception {
        String html = mockMvc.perform(get("/invite/abcd-efgh"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.startsWith("default-src 'none'")))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("ABCD-EFGH")
                .contains("href=\"https://app.famlog.test/join?code=ABCDEFGH\"")
                .contains("noindex")
                .doesNotContain("<script");
    }

    @Test
    void 형식이_틀린_코드는_404_안내_페이지이고_입력을_되돌려_보여_주지_않는다() throws Exception {
        String html = mockMvc.perform(get("/invite/{code}", "<img src=x onerror=alert(1)>"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("초대 링크가 올바르지 않아요").doesNotContain("alert").doesNotContain("<img");
    }

    private static MockHttpServletRequestBuilder withIp(MockHttpServletRequestBuilder builder) {
        String ip = "10.9." + (int) (randomId() % 250) + "." + (int) (randomId() % 250 + 1);
        return builder.with(request -> {
            request.setRemoteAddr(ip);
            return request;
        });
    }
}
