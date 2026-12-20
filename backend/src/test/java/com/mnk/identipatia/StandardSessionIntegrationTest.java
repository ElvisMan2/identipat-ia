package com.mnk.identipatia;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterAll;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.legal.repository.LegalDocumentHistoryRepository;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.legal.repository.UserTermsAcceptanceRepository;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.StandardSessionCloseReason;
import com.mnk.identipatia.model.StandardSessionStatus;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.StandardSessionTokenService;
import com.mnk.identipatia.service.UserService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
class StandardSessionIntegrationTest {

    private static EIsolatedDatabase database;

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open(System.getProperty("identipat.e.session.scenario", "standard_session"));
        database.register(registry);
    }

    @AfterAll
    static void closeDatabase() { if (database != null) database.close(); }

    private EV18Fixtures fixtures() { return new EV18Fixtures(database); }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired StandardSessionRepository sessionRepository;
    @Autowired UserTermsAcceptanceRepository acceptanceRepository;
    @Autowired LegalDocumentRepository legalDocumentRepository;
    @Autowired LegalDocumentHistoryRepository legalHistoryRepository;
    @Autowired StandardSessionTokenService tokenService;
    @Autowired UserService userService;
    @Autowired AnalysisRepository analysisRepository;

    @BeforeEach
    void ensureLegalDocument() {
        fixtures().clearOperationalRows();
    }

    @Test
    void textAnalysisReturns503AndPersistsNothingWhenAiIsDisabled() throws Exception {
        User user = saveUser("STANDARD", "A");
        Csrf csrf = csrf();
        Cookie standard = createSession(user, csrf, null).getResponse()
                .getCookie("IDENTIPAT_STANDARD_SESSION");
        mockMvc.perform(consentPost(standard, csrf, "ACCEPTED", fixtures().currentLegalHash()))
                .andExpect(status().isOk());

        mockMvc.perform(post("/analyses/text").cookie(standard, csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"DescripciÃ³n suficientemente extensa para analizar.\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ANALYSIS_AI_UNAVAILABLE"));
        assertThat(analysisRepository.count()).isZero();
    }

    @Test
    void activeAdminCannotCreateStandardSession() throws Exception {
        User admin = saveUser("ADMIN", "A");
        Csrf csrf = csrf();
        long sessionsBefore = sessionRepository.count();
        mockMvc.perform(csrfPost("/standard-sessions", csrf).content(sessionBody(admin)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STANDARD_SESSION_NOT_AVAILABLE"));
        assertThat(sessionRepository.count()).isEqualTo(sessionsBefore);
    }

    @Test
    void realCookieHeaderCsrfProtectsCreateConsentAndClose() throws Exception {
        User user = saveUser("STANDARD", "A");
        Csrf csrf = csrf();

        mockMvc.perform(post("/standard-sessions").contentType(MediaType.APPLICATION_JSON)
                        .content(sessionBody(user)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/standard-session/consent")
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content(consentBody("ACCEPTED", fixtures().currentLegalHash())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("STANDARD_SESSION_REQUIRED"));

        MvcResult created = createSession(user, csrf, null);
        Cookie standard = created.getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");
        assertThat(standard).isNotNull();
        assertThat(standard.isHttpOnly()).isTrue();
        assertThat(standard.getSecure()).isFalse();
        assertThat(standard.getPath()).isEqualTo("/");
        assertThat(created.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("SameSite=Lax");
        assertThat(created.getResponse().getContentAsString()).doesNotContain(standard.getValue());

        mockMvc.perform(post("/standard-session/consent").cookie(standard)
                        .contentType(MediaType.APPLICATION_JSON).content(consentBody("ACCEPTED", fixtures().currentLegalHash())))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/standard-session/consent")
                        .cookie(standard, csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content(consentBody("ACCEPTED", fixtures().currentLegalHash())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("ACCEPTED"))
                .andExpect(jsonPath("$.consentRequired").value(false))
                .andExpect(jsonPath("$.userId").doesNotExist())
                .andExpect(jsonPath("$.sessionId").doesNotExist())
                .andExpect(jsonPath("$.consentDocumentHash").doesNotExist());

        mockMvc.perform(delete("/standard-session").cookie(standard)).andExpect(status().isForbidden());
        MvcResult closed = mockMvc.perform(delete("/standard-session")
                        .cookie(standard, csrf.cookie()).header("X-XSRF-TOKEN", csrf.token()))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(closed.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(value -> assertThat(value)
                        .contains("IDENTIPAT_STANDARD_SESSION=", "Max-Age=0", "Path=/"));
        mockMvc.perform(get("/standard-session").cookie(standard))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenIsHmacProtectedAndTtlsAndRenewalRespectAbsoluteLimit() throws Exception {
        User user = saveUser("STANDARD", "A");
        Instant before = Instant.now();
        Cookie cookie = createSession(user, csrf(), null).getResponse()
                .getCookie("IDENTIPAT_STANDARD_SESSION");
        StandardSession stored = sessionRepository.findByTokenHash(tokenService.hash(cookie.getValue())).orElseThrow();

        assertThat(stored.getTokenHash()).containsExactly(tokenService.hash(cookie.getValue()));
        assertThat(Base64.getUrlDecoder().decode(cookie.getValue())).hasSize(32);
        assertThat(stored.getTokenHash()).isNotEqualTo(cookie.getValue().getBytes(StandardCharsets.US_ASCII));
        assertThat(stored.getCreatedAt()).isBetween(before.minusSeconds(1), Instant.now().plusSeconds(1));
        Duration expectedInactivityTtl = Duration.ofMinutes(30);
        Duration observedInactivityTtl = Duration.between(stored.getCreatedAt(), stored.getExpiresAt());
        assertThat(observedInactivityTtl)
                .as("Persisted inactivity TTL, expected %s, observed %s", expectedInactivityTtl, observedInactivityTtl)
                .isEqualTo(expectedInactivityTtl);
        Duration expectedAbsoluteTtl = Duration.ofHours(8);
        Duration observedAbsoluteTtl = Duration.between(stored.getCreatedAt(), stored.getAbsoluteExpiresAt());
        assertThat(observedAbsoluteTtl)
                .as("Persisted absolute TTL, expected %s, observed %s", expectedAbsoluteTtl, observedAbsoluteTtl)
                .isEqualTo(expectedAbsoluteTtl);

        Instant oldActivity = stored.getLastActivityAt();
        Thread.sleep(5);
        mockMvc.perform(get("/standard-session").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.consentRequired").value(true))
                .andExpect(jsonPath("$.requiredConsentVersion").doesNotExist())
                .andExpect(jsonPath("$.doi").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist());
        StandardSession renewed = sessionRepository.findById(stored.getSessionId()).orElseThrow();
        assertThat(renewed.getLastActivityAt()).isAfter(oldActivity);
        assertThat(renewed.getExpiresAt()).isBeforeOrEqualTo(renewed.getAbsoluteExpiresAt());
    }

    @Test
    void onlyActiveStandardCanCreateSession() throws Exception {
        Csrf csrf = csrf();
        User standard = saveUser("STANDARD", "A");
        MvcResult created = createSession(standard, csrf, null);
        assertThat(created.getResponse().getCookie("IDENTIPAT_STANDARD_SESSION")).isNotNull();

        User admin = saveUser("ADMIN", "A");
        mockMvc.perform(csrfPost("/standard-sessions", csrf).content(sessionBody(admin)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STANDARD_SESSION_NOT_AVAILABLE"));
    }

    @Test
    void historicalAdminSessionCannotBeUsedForSessionConsentOrAnalysis() throws Exception {
        User admin = saveUser("ADMIN", "A");
        String rawToken = tokenService.generateToken();
        Instant now = Instant.now();
        StandardSession historical = new StandardSession();
        historical.setSessionId(UUID.randomUUID());
        historical.setUser(admin);
        historical.setTokenHash(tokenService.hash(rawToken));
        historical.setStatus(StandardSessionStatus.ACTIVE);
        historical.setCreatedAt(now);
        historical.setLastActivityAt(now);
        historical.setExpiresAt(now.plus(Duration.ofMinutes(30)));
        historical.setAbsoluteExpiresAt(now.plus(Duration.ofHours(8)));
        sessionRepository.saveAndFlush(fixtures().preauthenticated(historical));

        Cookie cookie = new Cookie("IDENTIPAT_STANDARD_SESSION", rawToken);
        Csrf csrf = csrf();
        long consentsBefore = acceptanceRepository.count();
        long analysesBefore = analysisRepository.count();
        mockMvc.perform(get("/standard-session").cookie(cookie))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(consentPost(cookie, csrf, "ACCEPTED", fixtures().currentLegalHash()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/analyses/text").cookie(cookie, csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"DescripciÃ³n suficientemente extensa para analizar.\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(acceptanceRepository.count()).isEqualTo(consentsBefore);
        assertThat(analysisRepository.count()).isEqualTo(analysesBefore);
    }

    @Test
    void createRejectsMissingInactiveUnsupportedAndInvalidDocument() throws Exception {
        Csrf csrf = csrf();
        mockMvc.perform(csrfPost("/standard-sessions", csrf)
                        .content("{\"doi\":\"missing\",\"doiType\":\"DNI\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STANDARD_REGISTRATION_REQUIRED"));

        for (User user : new User[]{saveUser("STANDARD", "I"), saveUser("ADMIN", "I"),
                saveUser("AUDITOR", "A")}) {
            mockMvc.perform(csrfPost("/standard-sessions", csrf).content(sessionBody(user)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("STANDARD_SESSION_NOT_AVAILABLE"));
        }
        mockMvc.perform(csrfPost("/standard-sessions", csrf)
                        .content("{\"doi\":\"anything\",\"doiType\":\"PASSPORT\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DOCUMENT"));
    }

    @Test
    void rotationClosesOnlyPresentedBrowserSessionAndInvalidCookieDoesNotBlock() throws Exception {
        User user = saveUser("STANDARD", "A");
        Csrf csrf = csrf();
        Cookie first = createSession(user, csrf, null).getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");
        Cookie other = createSession(user, csrf, null).getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");
        MvcResult replacement = createSession(user, csrf, first);

        StandardSession rotated = sessionRepository.findByTokenHash(tokenService.hash(first.getValue())).orElseThrow();
        StandardSession untouched = sessionRepository.findByTokenHash(tokenService.hash(other.getValue())).orElseThrow();
        assertThat(rotated.getStatus()).isEqualTo(StandardSessionStatus.CLOSED);
        assertThat(rotated.getCloseReason()).isEqualTo(StandardSessionCloseReason.ROTATED);
        assertThat(untouched.getStatus()).isEqualTo(StandardSessionStatus.ACTIVE);
        assertThat(replacement.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(value -> assertThat(value).contains("Max-Age=0", "Path=/"));
        createSession(user, csrf, new Cookie("IDENTIPAT_STANDARD_SESSION", "invalid-token"));
    }

    @Test
    void consentIsHashBasedIdempotentAndRejectionKeepsSessionActive() throws Exception {
        User user = saveUser("STANDARD", "A");
        Csrf csrf = csrf();
        Cookie standard = createSession(user, csrf, null).getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");

        mockMvc.perform(consentPost(standard, csrf, "UNKNOWN", fixtures().currentLegalHash()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CONSENT_DECISION"));
        mockMvc.perform(consentPost(standard, csrf, "ACCEPTED", "0000000000000000000000000000000000000000000000000000000000000000"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LEGAL_DOCUMENT_CHANGED"));
        String acceptedAt = null;
        for (int i = 0; i < 2; i++) {
            MvcResult acceptedResult = mockMvc.perform(consentPost(standard, csrf, "ACCEPTED", fixtures().currentLegalHash()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contentHash").value(fixtures().currentLegalHash()))
                    .andReturn();
            String currentAcceptedAt = objectMapper.readTree(acceptedResult.getResponse().getContentAsString())
                    .path("acceptedAt").asText();
            if (acceptedAt == null) acceptedAt = currentAcceptedAt;
            assertThat(currentAcceptedAt).isEqualTo(acceptedAt);
        }
        assertThat(acceptanceRepository.findByUserIdAndAcceptedContentSha256AndAcceptedDocumentUpdatedAt(
                user.getUserId(), fixtures().currentLegalHash(),
                legalDocumentRepository.findCurrent().orElseThrow().getUpdatedAt())).get()
                .extracting("source").isEqualTo("STANDARD_WEB");
        mockMvc.perform(get("/standard-session").cookie(standard))
                .andExpect(status().isOk()).andExpect(jsonPath("$.consentRequired").value(false));

        User rejectingUser = saveUser("STANDARD", "A");
        Cookie rejectedCookie = createSession(rejectingUser, csrf, null).getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");
        mockMvc.perform(consentPost(rejectedCookie, csrf, "REJECTED", fixtures().currentLegalHash()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.decision").value("REJECTED"))
                .andExpect(jsonPath("$.acceptedAt").isEmpty())
                .andExpect(jsonPath("$.sessionStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.consentRequired").value(true))
                .andExpect(cookie().doesNotExist("IDENTIPAT_STANDARD_SESSION"));
        StandardSession rejected = sessionRepository.findByTokenHash(tokenService.hash(rejectedCookie.getValue())).orElseThrow();
        assertThat(rejected.getStatus()).isEqualTo(StandardSessionStatus.ACTIVE);
        assertThat(rejected.getCloseReason()).isNull();
        assertThat(acceptanceRepository.findByUserIdAndAcceptedContentSha256AndAcceptedDocumentUpdatedAt(
                rejectingUser.getUserId(), fixtures().currentLegalHash(),
                legalDocumentRepository.findCurrent().orElseThrow().getUpdatedAt())).isEmpty();
    }

    @Test
    void missingInvalidExpiredAndInactiveSessionsReturn401AndAreInvalidated() throws Exception {
        mockMvc.perform(get("/standard-session"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("STANDARD_SESSION_REQUIRED"));
        mockMvc.perform(get("/standard-session").cookie(new Cookie("IDENTIPAT_STANDARD_SESSION", "invalid")))
                .andExpect(status().isUnauthorized()).andExpect(cookie().maxAge("IDENTIPAT_STANDARD_SESSION", 0));

        User expiredUser = saveUser("STANDARD", "A");
        String expiredToken = tokenService.generateToken();
        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS).minus(Duration.ofHours(1));
        StandardSession expired = new StandardSession();
        expired.setSessionId(UUID.randomUUID());
        expired.setUser(expiredUser);
        expired.setTokenHash(tokenService.hash(expiredToken));
        expired.setStatus(StandardSessionStatus.ACTIVE);
        expired.setLastActivityAt(createdAt);
        expired.setExpiresAt(createdAt.plus(Duration.ofMinutes(30)));
        expired.setAbsoluteExpiresAt(createdAt.plus(Duration.ofHours(8)));
        sessionRepository.saveAndFlush(fixtures().insertedAt(expired,
                AuditContext.preauthenticationSessionCreate("127.0.0.1"), createdAt));

        StandardSession stored = sessionRepository.findById(expired.getSessionId()).orElseThrow();
        Instant evaluatedAt = Instant.now();
        assertThat(stored.getStatus()).isEqualTo(StandardSessionStatus.ACTIVE);
        assertThat(stored.getCreatedAt()).isEqualTo(createdAt);
        assertThat(stored.getLastActivityAt()).isEqualTo(stored.getCreatedAt());
        assertThat(stored.getExpiresAt()).isAfter(stored.getCreatedAt()).isBefore(evaluatedAt);
        assertThat(stored.getAbsoluteExpiresAt()).isAfter(evaluatedAt);

        Cookie expiredCookie = new Cookie("IDENTIPAT_STANDARD_SESSION", expiredToken);
        mockMvc.perform(get("/standard-session").cookie(expiredCookie)).andExpect(status().isUnauthorized());
        assertThat(sessionRepository.findById(expired.getSessionId()).orElseThrow().getStatus())
                .isEqualTo(StandardSessionStatus.EXPIRED);

        User inactiveUser = saveUser("STANDARD", "A");
        Cookie inactiveCookie = createSession(inactiveUser, csrf(), null).getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");
        inactiveUser.setStatus("I");
        userRepository.saveAndFlush(fixtures().updated(inactiveUser));
        mockMvc.perform(get("/standard-session").cookie(inactiveCookie)).andExpect(status().isUnauthorized());
        StandardSession inactive = sessionRepository.findByTokenHash(tokenService.hash(inactiveCookie.getValue())).orElseThrow();
        assertThat(inactive.getCloseReason()).isEqualTo(StandardSessionCloseReason.USER_INACTIVE);
    }

    @Test
    void corsAllowsExplicitDevOriginCredentialsAndCsrfHeaderOnly() throws Exception {
        mockMvc.perform(options("/standard-sessions")
                        .header(HttpHeaders.ORIGIN, "http://localhost:4200")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "X-XSRF-TOKEN"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:4200"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "X-XSRF-TOKEN"));
        mockMvc.perform(get("/standard-session/csrf").header(HttpHeaders.ORIGIN, "https://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void deletingUserWithSessionHistoryDeactivatesAndPreservesTraceability() throws Exception {
        User user = saveUser("STANDARD", "A");
        createSession(user, csrf(), null);

        User admin = saveUser("ADMIN", "A");
        userService.delete(user.getUserId(),
                com.mnk.identipatia.audit.AuditContext.admin(admin.getUserId(), "127.0.0.1"));

        assertThat(userRepository.findById(user.getUserId())).get()
                .extracting(User::getStatus).isEqualTo("I");
        assertThat(sessionRepository.existsByUserUserId(user.getUserId())).isTrue();
    }

    private Csrf csrf() throws Exception {
        MvcResult result = mockMvc.perform(get("/standard-session/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
                .andExpect(cookie().httpOnly("XSRF-TOKEN", false)).andReturn();
        String token = objectMapper.readTree(result.getResponse().getContentAsString()).path("token").asText();
        assertThat(result.getResponse().getCookie("XSRF-TOKEN").getAttribute("SameSite")).isEqualTo("Lax");
        return new Csrf(result.getResponse().getCookie("XSRF-TOKEN"), token);
    }

    private MvcResult createSession(User user, Csrf csrf, Cookie presented) throws Exception {
        var request = csrfPost("/standard-sessions", csrf).content(sessionBody(user));
        if (presented != null) request.cookie(presented);
        return mockMvc.perform(request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE")).andReturn();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder csrfPost(String path, Csrf csrf) {
        return post(path).cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                .contentType(MediaType.APPLICATION_JSON);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder consentPost(
            Cookie standard, Csrf csrf, String decision, String contentHash) {
        return post("/standard-session/consent").cookie(standard, csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON)
                .content(consentBody(decision, contentHash));
    }

    private User saveUser(String type, String status) {
        User user = new User();
        user.setDoi("TEST-" + UUID.randomUUID());
        user.setDoiType("DNI");
        user.setUserType(type);
        user.setStatus(status);
        return userRepository.saveAndFlush("ADMIN".equals(type)
                ? fixtures().inserted(user) : fixtures().registered(user));
    }

    private static String sessionBody(User user) {
        return "{\"doi\":\"" + user.getDoi() + "\",\"doiType\":\"DNI\"}";
    }

    private static String consentBody(String decision, String contentHash) {
        return "{\"contentHash\":\"" + contentHash + "\",\"decision\":\"" + decision + "\"}";
    }

    private record Csrf(Cookie cookie, String token) { }
}
