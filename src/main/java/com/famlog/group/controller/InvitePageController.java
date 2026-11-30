package com.famlog.group.controller;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import com.famlog.common.web.WebAppProperties;
import com.famlog.group.service.InviteCodes;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

/**
 * 초대 링크 안내 페이지 (S22-3, GRP-02). 앱이 공유한 https://{도메인}/invite/{코드} 를 앱이 없는 기기·아이폰에서 열면 보인다.
 * <ul>
 * <li>코드는 형식만 본다. DB 를 찾지 않고(있는 코드인지 알려 주지 않는다) 자동으로 참여시키지 않는다</li>
 * <li>웹 앱 주소가 있으면 [웹 앱에서 열기] → {웹 앱}/join?code=… (참여는 웹 앱에서 로그인한 뒤 기존 참여 API 로)</li>
 * <li>검색에 노출하지 않고(noindex) 저장하지 않으며(no-store) 스크립트를 쓰지 않는다 (CSP default-src 'none')</li>
 * <li>코드는 로그에 남기지 않는다 (Nginx 도 이 경로의 접속 기록을 끈다)</li>
 * </ul>
 * 웹 경로라 API 계약(openapi)에 넣지 않는다.
 */
@Hidden
@RestController
@RequiredArgsConstructor
public class InvitePageController {

    static final String CSP = "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; base-uri 'none'; "
            + "form-action 'none'; frame-ancestors 'none'";

    private final WebAppProperties properties;

    @GetMapping(path = "/invite/{code}", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> invite(@PathVariable String code) {
        Optional<String> normalized = InviteCodes.normalize(code);
        String html = normalized.map(this::invitePage).orElseGet(InvitePageController::invalidPage);
        return ResponseEntity.status(normalized.isPresent() ? HttpStatus.OK : HttpStatus.NOT_FOUND)
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Content-Security-Policy", CSP)
                .header("Referrer-Policy", "no-referrer")
                .body(html);
    }

    private String invitePage(String code) {
        String display = code.substring(0, 4) + "-" + code.substring(4);
        String appUrl = properties.appUrl();
        String webButton = appUrl == null ? "" : """
                <p><a class="button" href="%s/join?code=%s">웹 앱에서 열기</a></p>
                """.formatted(HtmlUtils.htmlEscape(appUrl), HtmlUtils.htmlEscape(code));
        String iphone = appUrl == null
                ? "<li>아이폰용 웹 앱은 준비 중이에요. 초대한 가족에게 물어봐 주세요.</li>"
                : """
                <li>위의 <strong>[웹 앱에서 열기]</strong>를 누르고 로그인하면 초대 코드가 채워져요.</li>
                <li>Safari 아래쪽 공유 버튼 &gt; <strong>홈 화면에 추가</strong>를 하면 앱처럼 쓰고 알림도 받을 수 있어요.</li>
                """;
        return page("팸로그 가족 초대", """
                <h1>팸로그 가족 초대</h1>
                <p class="muted">가족이 팸로그 가족 그룹에 초대했어요.</p>
                <div class="card"><div class="muted">초대 코드</div><div class="code">%s</div></div>
                %s
                <h2>Android 폰</h2>
                <ol>
                  <li>팸로그 앱이 설치되어 있으면 이 링크를 누를 때 앱에서 바로 열려요.</li>
                  <li>앱이 열리지 않으면 앱에서 <strong>그룹 참여</strong>를 누르고 위 코드를 입력해요.</li>
                </ol>
                <h2>아이폰</h2>
                <ol>
                %s
                </ol>
                <p class="muted">초대 코드에는 사용 기한이 있어요. 모르는 사람에게서 받은 링크라면 참여하지 마세요.</p>
                """.formatted(HtmlUtils.htmlEscape(display), webButton, iphone));
    }

    private static String invalidPage() {
        return page("팸로그 초대 링크", """
                <h1>초대 링크가 올바르지 않아요</h1>
                <p class="muted">링크가 잘렸거나 잘못 복사됐을 수 있어요. 초대한 가족에게 링크를 다시 받아 주세요.</p>
                """);
    }

    private static String page(String title, String body) {
        return """
                <!doctype html>
                <html lang="ko">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <meta name="robots" content="noindex, nofollow">
                <title>%s</title>
                <style>
                  :root { --bg: #ffffff; --fg: #1f2328; --muted: #59636e; --line: #d1d9e0; --accent: #2f6fde; --card: #f6f8fa; }
                  @media (prefers-color-scheme: dark) {
                    :root { --bg: #0d1117; --fg: #e6edf3; --muted: #9198a1; --line: #30363d; --accent: #6ea8fe; --card: #161b22; }
                  }
                  * { box-sizing: border-box; }
                  body { margin: 0; background: var(--bg); color: var(--fg); font: 16px/1.7 system-ui, -apple-system, sans-serif; }
                  main { max-width: 560px; margin: 0 auto; padding: 32px 16px 64px; }
                  h1 { font-size: 24px; margin: 0 0 8px; }
                  h2 { font-size: 18px; margin: 28px 0 8px; }
                  .muted { color: var(--muted); }
                  ol { padding-left: 22px; }
                  .card { background: var(--card); border: 1px solid var(--line); border-radius: 10px; padding: 16px; margin: 16px 0; }
                  .code { font: 600 28px/1.4 ui-monospace, monospace; letter-spacing: 2px; }
                  .button { display: inline-block; background: var(--accent); color: #fff; text-decoration: none;
                            padding: 12px 20px; border-radius: 10px; font-weight: 600; }
                </style>
                </head>
                <body>
                <main>
                %s
                </main>
                </body>
                </html>
                """.formatted(title, body);
    }
}
