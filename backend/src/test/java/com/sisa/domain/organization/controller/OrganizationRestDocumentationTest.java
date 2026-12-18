package com.sisa.domain.organization.controller;

import static org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.document;
import static org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.documentationConfiguration;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.modifyHeaders;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.replacePattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.restdocs.RestDocumentationContextProvider;
import org.springframework.restdocs.RestDocumentationExtension;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(RestDocumentationExtension.class)
@Transactional
class OrganizationRestDocumentationTest {
  private static final String INVITEE = "staff@example.test";
  private static final Pattern INVITATION_TOKEN =
      Pattern.compile("(?<=#token=)[A-Za-z0-9_-]{43}|(?<=\\\"token\\\":\\\")[A-Za-z0-9_-]{43}");

  @Autowired private WebApplicationContext context;
  @Autowired private JwtTokenProvider jwt;
  @Autowired private UserRepository users;
  private final JsonMapper json = JsonMapper.builder().build();
  private MockMvc mvc;

  @BeforeEach
  void configure(RestDocumentationContextProvider restDocumentation) {
    mvc =
        MockMvcBuilders.webAppContextSetup(context)
            .apply(springSecurity())
            .apply(
                documentationConfiguration(restDocumentation)
                    .operationPreprocessors()
                    .withRequestDefaults(
                        modifyHeaders()
                            .set(HttpHeaders.AUTHORIZATION, "Bearer <access-token>")
                            .remove(HttpHeaders.COOKIE)
                            .remove("X-CSRF-TOKEN")
                            .remove("X-XSRF-TOKEN"),
                        replacePattern(INVITATION_TOKEN, "<invitation-token>"),
                        prettyPrint())
                    .withResponseDefaults(
                        modifyHeaders().remove(HttpHeaders.SET_COOKIE),
                        replacePattern(INVITATION_TOKEN, "<invitation-token>"),
                        prettyPrint()))
            .build();
  }

  @Test
  void documentsCompanyBranchesInvitationsAndMemberships() throws Exception {
    User admin = user("admin@example.test", "管理者");
    User staff = user(INVITEE, "スタッフ");
    String accountCredential = bearer(admin, TenantContext.account());
    String staffAccount = bearer(staff, TenantContext.account());

    String tenantId =
        body(write(post("/api/tenants"), accountCredential, "{\"name\":\"テスト会社\"}")
                .andExpect(status().isCreated())
                .andDo(document("organization/tenant-create")))
            .get("id")
            .asString();
    String tenantCredential = bearer(admin, TenantContext.tenant(Long.valueOf(tenantId)));

    read(get("/api/tenants/me"), accountCredential)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].tenantId").value(tenantId))
        .andDo(document("organization/tenant-list-mine"));
    read(get("/api/tenants/current"), tenantCredential)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(tenantId))
        .andDo(document("organization/tenant-get-current"));
    write(patch("/api/tenants/current"), tenantCredential, "{\"name\":\"本社会社\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("本社会社"))
        .andDo(document("organization/tenant-update-current"));

    String branchId =
        body(write(
                    post("/api/branches"),
                    tenantCredential,
                    "{\"name\":\"新宿店\",\"address\":\"東京都新宿区\"}")
                .andExpect(status().isCreated())
                .andDo(document("organization/branch-create")))
            .get("id")
            .asString();
    read(get("/api/branches?status=ACTIVE&page=0&size=20"), tenantCredential)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(branchId))
        .andDo(document("organization/branch-list"));
    read(get("/api/branches/{branchId}", branchId), tenantCredential)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(branchId))
        .andDo(document("organization/branch-get"));
    write(
            patch("/api/branches/{branchId}", branchId),
            tenantCredential,
            "{\"name\":\"新宿本店\",\"address\":null}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("新宿本店"))
        .andDo(document("organization/branch-update"));

    JsonNode invitation =
        body(
            write(post("/api/invitations"), tenantCredential, inviteBody(INVITEE, branchId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andDo(document("organization/invitation-issue")));
    String rawToken = invitation.get("inviteUrl").asString().split("#token=", 2)[1];
    read(get("/api/invitations?branchId={branchId}&status=PENDING", branchId), tenantCredential)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].email").value(INVITEE))
        .andExpect(jsonPath("$.items[0].tokenHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.items[0].inviteUrl").doesNotHaveJsonPath())
        .andDo(document("organization/invitation-list"));
    String membershipId =
        body(write(
                    post("/api/invitations/accept"),
                    staffAccount,
                    "{\"token\":\"" + rawToken + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andDo(document("organization/invitation-accept")))
            .get("membershipId")
            .asString();
    String secondInvite =
        body(write(
                    post("/api/invitations"),
                    tenantCredential,
                    inviteBody("cancel@example.test", branchId))
                .andExpect(status().isCreated()))
            .get("id")
            .asString();
    write(post("/api/invitations/{invitationId}/revoke", secondInvite), tenantCredential, "{}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("REVOKED"))
        .andDo(document("organization/invitation-revoke"));

    read(
            get("/api/memberships?branchId={branchId}&status=ACTIVE&page=0&size=20", branchId),
            tenantCredential)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(membershipId))
        .andDo(document("organization/membership-list"));
    write(
            put("/api/memberships/{membershipId}/branches/{branchId}", membershipId, branchId),
            tenantCredential,
            "{\"role\":\"MANAGER\",\"status\":\"ACTIVE\"}")
        .andExpect(status().isNoContent())
        .andDo(document("organization/membership-branch-put"));
    write(
            patch("/api/memberships/{membershipId}", membershipId),
            tenantCredential,
            "{\"status\":\"INACTIVE\"}")
        .andExpect(status().isNoContent())
        .andDo(document("organization/membership-tenant-patch"));
  }

  private User user(String email, String name) {
    return users.save(User.createVerified(email, name, LocalDateTime.of(2026, 12, 18, 10, 0)));
  }

  private String bearer(User user, TenantContext tenantContext) {
    return "Bearer "
        + jwt.issueAccessToken(
                user.getId(), new AccessTokenContext(tenantContext, UUID.randomUUID()))
            .tokenValue();
  }

  private ResultActions read(MockHttpServletRequestBuilder request, String credential)
      throws Exception {
    return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, credential));
  }

  private ResultActions write(
      MockHttpServletRequestBuilder request, String credential, String payload) throws Exception {
    return mvc.perform(
        request
            .header(HttpHeaders.AUTHORIZATION, credential)
            .with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON)
            .content(payload));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
  }

  private static String inviteBody(String email, String branchId) {
    return "{\"email\":\"%s\",\"tenantRole\":\"MEMBER\",\"branchId\":\"%s\",\"branchRole\":\"STAFF\"}"
        .formatted(email, branchId);
  }
}
