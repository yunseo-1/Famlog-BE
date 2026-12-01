package com.famlog.common.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.famlog.common.error.BusinessException;
import com.famlog.common.error.ErrorCode;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

/**
 * Android App Links 확인 파일 (S22-3). 초대 링크(https://{도메인}/invite/…)를 설치된 앱이 바로 열 수 있게
 * 이 도메인이 앱(패키지·서명 지문)을 믿는다고 알린다. 지문이 설정되지 않으면 404 (링크는 웹 안내 페이지로 열린다).
 * 웹 경로라 API 계약(openapi)에 넣지 않는다.
 */
@Hidden
@RestController
@RequiredArgsConstructor
public class AppLinksController {

    private final WebAppProperties properties;

    @GetMapping(path = "/.well-known/assetlinks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    List<Map<String, Object>> assetLinks() {
        WebAppProperties.Android android = properties.android();
        if (android.sha256CertFingerprints().isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return List.of(Map.of(
                "relation", List.of("delegate_permission/common.handle_all_urls"),
                "target", Map.of(
                        "namespace", "android_app",
                        "package_name", android.packageName(),
                        "sha256_cert_fingerprints", android.sha256CertFingerprints())));
    }
}
