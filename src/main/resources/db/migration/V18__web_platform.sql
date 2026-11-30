-- 웹 앱(PWA) 로그인·웹 푸시 (S22-3): 세션·푸시 기기에 WEB 을 허용한다.
-- app_versions 는 그대로 둔다 (웹은 배포가 곧 최신이라 강제 업데이트 대상이 아니다)
ALTER TABLE user_sessions DROP CONSTRAINT ck_user_sessions_platform;
ALTER TABLE user_sessions ADD CONSTRAINT ck_user_sessions_platform CHECK (platform IN ('ANDROID', 'IOS', 'WEB'));

ALTER TABLE device_tokens DROP CONSTRAINT ck_device_tokens_platform;
ALTER TABLE device_tokens ADD CONSTRAINT ck_device_tokens_platform CHECK (platform IN ('ANDROID', 'IOS', 'WEB'));
