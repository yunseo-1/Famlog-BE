package com.famlog.notification.push;

import java.util.Map;

import com.famlog.auth.domain.Platform;

/**
 * 기기 하나로 보내는 data 메시지. 값은 모두 문자열 (FCM data 규칙).
 * WEB 기기에는 발송기가 data 로 화면에 보일 알림(webpush notification)을 더 만든다 (S22-3).
 * 토큰·본문이 로그에 찍히지 않게 toString 에서 뺀다 (사양서 9.8).
 */
public record PushMessage(String token, Map<String, String> data, Platform platform) {

    public PushMessage(String token, Map<String, String> data) {
        this(token, data, Platform.ANDROID);
    }

    @Override
    public String toString() {
        return "PushMessage[type=" + data.get(PushData.TYPE) + ", platform=" + platform + "]";
    }
}
