package com.sisa.domain.community.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 本番と同じCSRF発行APIを利用し、共有テストコンテキストのトークン保存方式を変更しない。 */
final class CommunityCsrfTestSupport {

  private CommunityCsrfTestSupport() {}

  static RequestPostProcessor csrfFromEndpoint(MockMvc mockMvc) throws Exception {
    var result = mockMvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
    Cookie csrf = result.getResponse().getCookie("XSRF-TOKEN");
    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");

    assertThat(csrf).as("CSRF cookie").isNotNull();
    assertThat(csrf.getValue()).isNotBlank();
    assertThat(token).as("CSRF response token").isNotBlank();

    return request -> {
      request.setCookies(csrf);
      request.addHeader("X-XSRF-TOKEN", token);
      return request;
    };
  }
}
