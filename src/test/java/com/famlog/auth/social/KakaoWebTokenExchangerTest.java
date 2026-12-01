package com.famlog.auth.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import com.famlog.common.error.BusinessException;
import com.famlog.common.error.ErrorCode;

/** 카카오 웹 로그인 인가 코드 교환 (S22-3). 카카오 인증 서버 대신 MockRestServiceServer. */
@ExtendWith(OutputCaptureExtension.class)
class KakaoWebTokenExchangerTest {

    private static final String TOKEN_URL = "https://kauth.kakao.com/oauth/token";
    private static final String REDIRECT = "https://app.famlog.test/auth/kakao";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://kauth.kakao.com");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private KakaoWebTokenExchanger exchanger(String restApiKey, String clientSecret) {
        return new KakaoWebTokenExchanger(builder.build(), restApiKey, clientSecret, List.of(" " + REDIRECT + " "));
    }

    @Test
    void 인가_코드를_REST_키로_카카오_액세스_토큰으로_바꾼다() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", "rest-key");
        form.add("redirect_uri", REDIRECT);
        form.add("code", "auth-code");
        server.expect(requestTo(TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formData(form))
                .andRespond(withSuccess("{\"token_type\":\"bearer\",\"access_token\":\"kakao-access\","
                        + "\"expires_in\":21599,\"refresh_token\":\"kakao-refresh\"}", MediaType.APPLICATION_JSON));

        assertThat(exchanger("rest-key", null).exchange("auth-code", REDIRECT)).isEqualTo("kakao-access");
        server.verify();
    }

    @Test
    void Client_Secret_을_켰으면_함께_보낸다() {
        server.expect(requestTo(TOKEN_URL))
                .andExpect(content().formDataContains(java.util.Map.of("client_secret", "secret-value")))
                .andRespond(withSuccess("{\"access_token\":\"kakao-access\"}", MediaType.APPLICATION_JSON));

        assertThat(exchanger("rest-key", "secret-value").exchange("auth-code", REDIRECT)).isEqualTo("kakao-access");
        server.verify();
    }

    @Test
    void 등록되지_않은_Redirect_URI_는_카카오에_보내지_않고_400() {
        assertError(() -> exchanger("rest-key", null).exchange("auth-code", "https://evil.example/cb"),
                ErrorCode.VALIDATION_FAILED);
        server.verify();   // 요청 없음
    }

    @Test
    void 카카오가_거절한_코드는_AUTH_INVALID_이고_코드를_로그에_남기지_않는다(CapturedOutput output) {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"invalid_grant\",\"error_description\":\"authorization code not found\"}"));

        assertError(() -> exchanger("rest-key", null).exchange("leaky-code-123", REDIRECT), ErrorCode.AUTH_INVALID);
        assertThat(output).doesNotContain("leaky-code-123").doesNotContain("rest-key");
    }

    @Test
    void 카카오_서버_오류나_연결_실패는_일시적_오류() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withServerError());
        server.expect(requestTo(TOKEN_URL)).andRespond(withException(new IOException("timeout")));

        assertError(() -> exchanger("rest-key", null).exchange("code", REDIRECT), ErrorCode.INTERNAL_ERROR);
        assertError(() -> exchanger("rest-key", null).exchange("code", REDIRECT), ErrorCode.INTERNAL_ERROR);
    }

    @Test
    void 응답에_토큰이_없으면_AUTH_INVALID() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertError(() -> exchanger("rest-key", null).exchange("code", REDIRECT), ErrorCode.AUTH_INVALID);
    }

    @Test
    void REST_키가_없으면_일시적_오류() {
        assertError(() -> exchanger(" ", null).exchange("code", REDIRECT), ErrorCode.INTERNAL_ERROR);
    }

    private static void assertError(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(code);
    }
}
