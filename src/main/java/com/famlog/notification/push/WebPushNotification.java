package com.famlog.notification.push;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 웹 앱(PWA) 기기로 보낼 FCM webpush 블록 (S22-3). 브라우저·아이폰은 알림을 화면에 띄워야 하므로
 * data 로 제목·본문을 만든다. 미리보기를 숨긴 사람은 data 에 body·일정 제목이 없으므로 기본 문구만 나간다.
 * 방해 금지 시간(silent=true)이면 소리·진동 없이 띄운다. 웹 앱 주소가 있으면 누를 때 {웹 앱}/open?… 를 연다.
 */
final class WebPushNotification {

    static final String GENERIC_TITLE = "팸로그";
    static final String NEW_MESSAGE = "새 메시지가 있어요";
    /** 누르면 열 화면을 웹 앱이 고르는 데 쓰는 data 키 */
    private static final List<String> LINK_KEYS = List.of(PushData.TYPE, PushData.GROUP_ID, PushData.MESSAGE_ID,
            PushData.SCHEDULE_ID, PushData.EXPORT_ID);

    private WebPushNotification() {
    }

    /** @param appUrl 웹 앱 주소 (끝 / 없이). 없으면 null */
    static Map<String, Object> of(Map<String, String> data, String appUrl) {
        Map<String, Object> notification = new HashMap<>();
        notification.put("title", title(data));
        notification.put("body", body(data));
        if (Boolean.parseBoolean(data.get(PushData.SILENT))) {
            notification.put("silent", true);
        }
        Map<String, Object> webpush = new HashMap<>();
        webpush.put("headers", Map.of("Urgency", "high"));
        webpush.put("notification", notification);
        if (appUrl != null) {
            notification.put("icon", appUrl + "/icons/icon-192.png");
            webpush.put("fcm_options", Map.of("link", link(data, appUrl)));
        }
        return webpush;
    }

    static String title(Map<String, String> data) {
        String type = data.getOrDefault(PushData.TYPE, "");
        return switch (type) {
            case PushData.CHAT_MESSAGE, PushData.SCHEDULE_REMINDER ->
                    data.getOrDefault(PushData.GROUP_NAME, GENERIC_TITLE);
            case PushData.NEW_DEVICE_LOGIN -> "새 기기 로그인";
            default -> GENERIC_TITLE;
        };
    }

    static String body(Map<String, String> data) {
        String type = data.getOrDefault(PushData.TYPE, "");
        return switch (type) {
            case PushData.CHAT_MESSAGE -> chatBody(data);
            case PushData.SCHEDULE_REMINDER -> data.containsKey(PushData.TITLE)
                    ? "일정 알림: " + data.get(PushData.TITLE)
                    : "다가오는 일정이 있어요";
            case PushData.MEMBER_REMOVED -> data.getOrDefault(PushData.GROUP_NAME, "가족") + " 그룹에서 내보내졌어요";
            case PushData.NEW_DEVICE_LOGIN -> data.containsKey(PushData.DEVICE_NAME)
                    ? data.get(PushData.DEVICE_NAME) + "에서 내 계정에 로그인했어요"
                    : "새 기기에서 내 계정에 로그인했어요";
            case PushData.DATA_EXPORT_READY -> "내 데이터 내보내기 파일이 준비됐어요";
            default -> "새 알림이 있어요";
        };
    }

    private static String chatBody(Map<String, String> data) {
        String sender = data.get(PushData.SENDER_NAME);
        String prefix = sender == null ? "" : sender + ": ";
        if (data.containsKey(PushData.BODY)) {
            return prefix + data.get(PushData.BODY);
        }
        return switch (data.getOrDefault(PushData.MESSAGE_TYPE, "")) {
            case "IMAGE" -> prefix + "사진을 보냈어요";
            case "VIDEO" -> prefix + "동영상을 보냈어요";
            default -> NEW_MESSAGE;
        };
    }

    private static String link(Map<String, String> data, String appUrl) {
        String query = LINK_KEYS.stream()
                .filter(data::containsKey)
                .map(key -> key + "=" + URLEncoder.encode(data.get(key), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return appUrl + "/open" + (query.isEmpty() ? "" : "?" + query);
    }
}
