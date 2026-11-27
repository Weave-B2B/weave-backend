package com.weave.common.security;

import com.weave.common.repository.AuthSessionRepository;
import com.weave.mail.client.PubSubTokenVerifier;
import com.weave.mail.config.GmailProperties;
import com.weave.mail.controller.GmailWebhookController;
import com.weave.mail.repository.MailConnectionRepository;
import com.weave.mail.service.MailSyncService;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #122: Pub/Sub push의 Google OIDC Bearer 토큰이 앱 JWT 필터에서 401로 막히지 않고 웹훅 컨트롤러까지 가는지,
 * 다른 보호 API는 그대로 앱 JWT를 검증하는지 실제 Security 필터로 확인한다.
 */
@WebMvcTest(GmailWebhookController.class)
@Import(JwtSecurityConfiguration.class)
class GmailWebhookSecurityTest {

    // dev와 같은 HS256 앱 JWT 디코더가 만들어지도록 서명 키(32바이트)를 둔다. 시크릿 스캔에 걸리지 않게 실행 시 생성
    @DynamicPropertySource
    static void jwtSigningKey(DynamicPropertyRegistry registry) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        registry.add("app.security.jwt.secret-base64", () -> Base64.getEncoder().encodeToString(key));
    }

    private static final String WEBHOOK = JwtSecurityConfiguration.GMAIL_WEBHOOK_PATH;
    private static final String NON_APP_TOKEN = "Bearer google-oidc-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuthSessionRepository authSessionRepository;

    @MockitoBean
    private PubSubTokenVerifier tokenVerifier;

    @MockitoBean
    private MailConnectionRepository connectionRepository;

    @MockitoBean
    private MailSyncService syncService;

    @MockitoBean
    private GmailProperties properties;

    @MockitoBean(name = "mailTaskExecutor")
    private Executor mailTaskExecutor;

    @BeforeEach
    void setUp() {
        when(properties.enabled()).thenReturn(true);
    }

    @Test
    @DisplayName("웹훅에 앱 JWT가 아닌 Bearer가 오면 401이 아니라 컨트롤러에서 검증해 403을 돌려준다")
    void webhookWithForeignBearerReachesControllerAndFails() throws Exception {
        when(tokenVerifier.verify(NON_APP_TOKEN)).thenReturn(false);

        mockMvc.perform(post(WEBHOOK)
                        .header(HttpHeaders.AUTHORIZATION, NON_APP_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        verify(tokenVerifier).verify(NON_APP_TOKEN);
    }

    @Test
    @DisplayName("웹훅 토큰 검증에 성공하면 204를 돌려준다")
    void webhookWithValidPubSubTokenReturns204() throws Exception {
        when(tokenVerifier.verify(NON_APP_TOKEN)).thenReturn(true);

        mockMvc.perform(post(WEBHOOK)
                        .header(HttpHeaders.AUTHORIZATION, NON_APP_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("다른 보호 API는 같은 Bearer를 앱 JWT로 검증해 401을 돌려준다")
    void protectedApiStillRequiresAppJwt() throws Exception {
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, NON_APP_TOKEN))
                .andExpect(status().isUnauthorized());
    }
}
