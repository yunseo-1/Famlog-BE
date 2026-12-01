package com.famlog.common.web;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 웹 앱(PWA)·앱 링크 설정 (S22-3). 비밀이 아니지만 환경마다 다르다.
 *
 * @param allowedOrigins 브라우저에서 API·WebSocket(/ws)을 부를 수 있는 출처 (예: https://app.famlog.kr). 비우면 막는다
 * @param appUrl         웹 앱 주소 (끝 / 없이). 초대 페이지의 [웹 앱에서 열기]·웹 푸시를 누르면 열 곳. 비우면 쓰지 않는다
 * @param android        Android App Links 확인 파일(/.well-known/assetlinks.json)
 */
@ConfigurationProperties("famlog.web")
public record WebAppProperties(
        @DefaultValue List<String> allowedOrigins,
        String appUrl,
        @DefaultValue Android android) {

    public WebAppProperties {
        allowedOrigins = allowedOrigins.stream().map(String::strip).filter(origin -> !origin.isEmpty()).toList();
        appUrl = appUrl == null || appUrl.isBlank() ? null : appUrl.strip().replaceAll("/+$", "");
    }

    /**
     * @param packageName              앱 패키지 이름
     * @param sha256CertFingerprints 앱 서명 인증서 SHA-256 지문 (AA:BB:… 형식). 비우면 assetlinks.json 은 404
     */
    public record Android(@DefaultValue("com.famlog") String packageName,
            @DefaultValue List<String> sha256CertFingerprints) {

        public Android {
            sha256CertFingerprints = sha256CertFingerprints.stream().map(String::strip)
                    .filter(fingerprint -> !fingerprint.isEmpty()).toList();
        }
    }
}
