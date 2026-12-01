package com.famlog.group.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.famlog.common.web.WebAppProperties;

/** 웹 앱 주소가 없을 때의 초대 안내 페이지 (S22-3). 주소가 있을 때는 WebSupportTest. */
class InvitePageControllerTest {

    @Test
    void 웹_앱_주소가_없으면_웹_앱_버튼을_숨긴다() {
        InvitePageController controller = new InvitePageController(
                new WebAppProperties(List.of(), " ", new WebAppProperties.Android("com.famlog", List.of())));

        ResponseEntity<String> response = controller.invite("ABCDEFGH");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("ABCD-EFGH").doesNotContain("웹 앱에서 열기</a>")
                .contains("준비 중");
    }
}
