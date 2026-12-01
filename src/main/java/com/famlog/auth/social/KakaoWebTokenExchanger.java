package com.famlog.auth.social;

import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.famlog.common.error.BusinessException;
import com.famlog.common.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.extern.slf4j.Slf4j;

/**
 * 카카오 웹 로그인 (S22-3): 웹 앱이 받은 인가 코드를 POST kauth.kakao.com/oauth/token 으로 카카오 액세스 토큰으로 바꾼다.
 * REST API 키·Client Secret 을 브라우저에 두지 않으려고 서버가 대신 바꾼다. 받은 토큰은 기존 로그인·가입 API 의
 * providerToken 으로 쓰고, 그때 {@link KakaoTokenVerifier} 가 우리 앱 토큰인지 다시 확인한다.
 * 허용 목록에 없는 Redirect URI 는 카카오에 보내지 않는다. 로그에 코드·토큰을 남기지 않는다.
 */
@Slf4j
public class KakaoWebTokenExchanger {

    private final RestClient restClient;
    private final String restApiKey;
    private final String clientSecret;
    private final List<String> redirectUris;

    public KakaoWebTokenExchanger(RestClient restClient, String restApiKey, String clientSecret,
            List<String> redirectUris) {
        this.restClient = restClient;
        this.restApiKey = blankToNull(restApiKey);
        this.clientSecret = blankToNull(clientSecret);
        this.redirectUris = redirectUris.stream().map(String::strip).filter(uri -> !uri.isEmpty()).toList();
    }

    /** @return 카카오 액세스 토큰 */
    public String exchange(String code, String redirectUri) {
        if (!redirectUris.contains(redirectUri)) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "허용되지 않은 redirectUri 예요.");
        }
        if (restApiKey == null) {
            log.warn("카카오 REST API 키(famlog.social.kakao.rest-api-key)가 설정되지 않아 카카오 웹 로그인을 처리할 수 없습니다");
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", restApiKey);
        form.add("redirect_uri", redirectUri);
        form.add("code", code);
        if (clientSecret != null) {
            form.add("client_secret", clientSecret);
        }
        TokenResponse response;
        try {
            response = restClient.post()
                    .uri("/oauth/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().is4xxClientError()) {
                // 만료·재사용된 코드, Redirect URI 불일치 등. 응답 본문은 남기지 않는다
                log.info("카카오 인가 코드 교환 거부: status={}", e.getStatusCode().value());
                throw new BusinessException(ErrorCode.AUTH_INVALID);
            }
            log.warn("카카오 인가 코드 교환 실패: status={}", e.getStatusCode().value());
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        } catch (ResourceAccessException e) {
            log.warn("카카오 인증 서버에 연결하지 못했습니다: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
            throw new BusinessException(ErrorCode.AUTH_INVALID);
        }
        return response.accessToken();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    record TokenResponse(@JsonProperty("access_token") String accessToken) {
    }
}
