package com.famlog.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** 웹 앱 알림 문구 (S22-3). 미리보기를 숨긴 사람은 data 에 본문·일정 제목이 없으므로 기본 문구만 나간다. */
class WebPushNotificationTest {

    @Test
    void 사진_동영상은_보낸_사람과_종류만_알린다() {
        assertThat(WebPushNotification.body(Map.of("type", "CHAT_MESSAGE", "messageType", "IMAGE",
                "senderName", "아빠", "mediaCount", "3"))).isEqualTo("아빠: 사진을 보냈어요");
        assertThat(WebPushNotification.body(Map.of("type", "CHAT_MESSAGE", "messageType", "VIDEO",
                "senderName", "아빠"))).isEqualTo("아빠: 동영상을 보냈어요");
    }

    @Test
    void 일정_리마인드는_미리보기를_숨기면_제목을_넣지_않는다() {
        assertThat(WebPushNotification.body(Map.of("type", "SCHEDULE_REMINDER", "title", "병원 예약")))
                .isEqualTo("일정 알림: 병원 예약");
        assertThat(WebPushNotification.body(Map.of("type", "SCHEDULE_REMINDER"))).isEqualTo("다가오는 일정이 있어요");
        assertThat(WebPushNotification.title(Map.of("type", "SCHEDULE_REMINDER", "groupName", "우리 가족")))
                .isEqualTo("우리 가족");
    }

    @Test
    void 시스템_알림과_모르는_종류도_문구가_있다() {
        assertThat(WebPushNotification.body(Map.of("type", "MEMBER_REMOVED", "groupName", "우리 가족")))
                .isEqualTo("우리 가족 그룹에서 내보내졌어요");
        assertThat(WebPushNotification.body(Map.of("type", "NEW_DEVICE_LOGIN", "deviceName", "iPhone")))
                .isEqualTo("iPhone에서 내 계정에 로그인했어요");
        assertThat(WebPushNotification.body(Map.of("type", "DATA_EXPORT_READY")))
                .isEqualTo("내 데이터 내보내기 파일이 준비됐어요");
        assertThat(WebPushNotification.title(Map.of("type", "SOMETHING_NEW"))).isEqualTo("팸로그");
        assertThat(WebPushNotification.body(Map.of())).isEqualTo("새 알림이 있어요");
    }

    @Test
    void 링크에는_화면을_고르는_키만_넣는다() {
        Map<String, Object> webpush = WebPushNotification.of(Map.of("type", "DATA_EXPORT_READY", "exportId", "5",
                "sentAt", "2026-11-30T09:00:00+09:00"), "https://app.famlog.test");

        assertThat(webpush.get("fcm_options"))
                .isEqualTo(Map.of("link", "https://app.famlog.test/open?type=DATA_EXPORT_READY&exportId=5"));
    }
}
