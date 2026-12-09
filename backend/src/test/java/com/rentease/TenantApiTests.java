package com.rentease;

import com.rentease.entity.Role;
import com.rentease.entity.SmsStatus;
import com.rentease.entity.Tenant;
import com.rentease.entity.User;
import com.rentease.entity.UserStatus;
import com.rentease.integration.SemaphoreClient;
import com.rentease.repository.SmsLogRepository;
import com.rentease.repository.TenantRepository;
import com.rentease.repository.UserRepository;
import com.rentease.security.JwtService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Hardening tests for the core feature (tenant management) through the real security chain,
 * validation, services and an in-memory database. Semaphore is mocked so no SMS is ever sent.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional // every test is rolled back, so tests never affect each other
class TenantApiTests {

    private static final String VALID_BODY = """
            {
              "fullName": "Mike Tenant",
              "email": "mike@example.com",
              "mobileNumber": "09171234567",
              "emergencyContactName": "Mary Tenant",
              "emergencyContactNumber": "09181234567"
            }
            """;

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired TenantRepository tenants;
    @Autowired SmsLogRepository smsLogs;
    @Autowired PasswordEncoder encoder;
    @Autowired JwtService jwtService;
    @Value("${app.jwt.secret}") String jwtSecret;

    @MockBean SemaphoreClient semaphore;

    User ownerA;
    User ownerB;
    String tokenA;
    String tokenB;

    @BeforeEach
    void setUp() {
        ownerA = saveUser("owner.a@example.com", Role.OWNER);
        ownerB = saveUser("owner.b@example.com", Role.OWNER);
        tokenA = jwtService.generateToken(ownerA);
        tokenB = jwtService.generateToken(ownerB);
        // By default Semaphore accepts the message.
        when(semaphore.isConfigured()).thenReturn(true);
        when(semaphore.send(anyString(), anyString()))
                .thenReturn(new SemaphoreClient.Result(true, "Accepted by Semaphore"));
    }

    // ------------------------------------------------------------ 1. valid request

    @Test
    void createTenant_validRequest_returns201_andNeverExposesPasswordHash() throws Exception {
        mvc.perform(post("/api/owner/tenants")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenant.email").value("mike@example.com"))
                .andExpect(jsonPath("$.credentialsSentBySms").value(true))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsStringIgnoringCase("passwordHash"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsStringIgnoringCase("password_hash"))));

        assertThat(tenants.countForOwner(ownerA.getId())).isEqualTo(1);
    }

    // ------------------------------------------------------------ 2. invalid request (400)

    @Test
    void createTenant_invalidBody_returns400_withFieldErrors() throws Exception {
        String bad = """
                { "fullName": "", "email": "not-an-email", "mobileNumber": "123",
                  "emergencyContactName": "Mary", "emergencyContactNumber": "09181234567" }
                """;
        mvc.perform(post("/api/owner/tenants")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bad))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.fullName").exists())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.mobileNumber").exists());

        assertThat(tenants.countForOwner(ownerA.getId())).isZero(); // nothing was saved
    }

    @Test
    void createTenant_malformedJson_returns400() throws Exception {
        mvc.perform(post("/api/owner/tenants")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ this is not json"))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------ 3. unauthenticated (401)

    @Test
    void listTenants_withoutToken_returns401() throws Exception {
        mvc.perform(get("/api/owner/tenants"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listTenants_withTamperedToken_returns401() throws Exception {
        mvc.perform(get("/api/owner/tenants")
                        .header("Authorization", "Bearer " + tokenA + "tampered"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listTenants_withExpiredToken_returns401() throws Exception {
        String expired = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(ownerA.getEmail())
                .claim("ver", ownerA.getTokenVersion())
                .issuedAt(new Date(System.currentTimeMillis() - 7_200_000L))
                .expiration(new Date(System.currentTimeMillis() - 3_600_000L))
                .signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();

        mvc.perform(get("/api/owner/tenants")
                        .header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------ 4. role check (403)

    @Test
    void listTenants_asTenantRole_returns403() throws Exception {
        User tenantUser = saveUser("tenant.user@example.com", Role.TENANT);
        String tenantToken = jwtService.generateToken(tenantUser);

        mvc.perform(get("/api/owner/tenants")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------ 5. another user's record (404)

    @Test
    void updateTenant_ownedByAnotherOwner_returns404_andDataIsUnchanged() throws Exception {
        Tenant tenantOfA = saveTenant(ownerA, "tenant.of.a@example.com");

        String update = """
                { "fullName": "Hacked Name", "mobileNumber": "09171111111",
                  "emergencyContactName": "X", "emergencyContactNumber": "09182222222" }
                """;
        mvc.perform(put("/api/owner/tenants/" + tenantOfA.getId())
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isNotFound());

        assertThat(users.findById(tenantOfA.getUser().getId()).orElseThrow().getFullName())
                .isEqualTo("Tenant tenant.of.a@example.com");
    }

    @Test
    void deactivateTenant_ownedByAnotherOwner_returns404_andTenantStaysActive() throws Exception {
        Tenant tenantOfA = saveTenant(ownerA, "tenant.of.a@example.com");

        mvc.perform(post("/api/owner/tenants/" + tenantOfA.getId() + "/deactivate")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        assertThat(users.findById(tenantOfA.getUser().getId()).orElseThrow().getStatus())
                .isEqualTo(UserStatus.ACTIVE);
    }

    @Test
    void listTenants_returnsOnlyTheCallersOwnTenants() throws Exception {
        saveTenant(ownerA, "tenant.of.a@example.com");

        mvc.perform(get("/api/owner/tenants").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mvc.perform(get("/api/owner/tenants").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    // ------------------------------------------------------------ 6. business rule (409)

    @Test
    void createTenant_duplicateEmail_returns409() throws Exception {
        saveTenant(ownerA, "mike@example.com");

        mvc.perform(post("/api/owner/tenants")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errors.email").exists());
    }

    // ------------------------------------------------------------ 7. external system failure

    @Test
    void createTenant_whenSemaphoreFails_stillCreatesTenant_andLogsFailedSms() throws Exception {
        when(semaphore.send(anyString(), anyString()))
                .thenReturn(new SemaphoreClient.Result(false, "Could not reach Semaphore"));

        mvc.perform(post("/api/owner/tenants")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credentialsSentBySms").value(false))
                // the owner gets the fallback: the password to hand over in person
                .andExpect(jsonPath("$.temporaryPassword").isNotEmpty())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("SMS could not be sent")));

        assertThat(tenants.countForOwner(ownerA.getId())).isEqualTo(1);
        assertThat(smsLogs.findAll()).hasSize(1);
        assertThat(smsLogs.findAll().get(0).getStatus()).isEqualTo(SmsStatus.FAILED);
        // the stored log must never contain the temporary password
        assertThat(smsLogs.findAll().get(0).getMessageBody()).doesNotContain("Temporary password: ");
    }

    // ------------------------------------------------------------ helpers

    private User saveUser(String email, Role role) {
        User u = new User();
        u.setFullName("Tenant " + email);
        u.setEmail(email);
        u.setMobileNumber("09170000000");
        u.setPasswordHash(encoder.encode("Password123"));
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        return users.save(u);
    }

    private Tenant saveTenant(User owner, String email) {
        User account = saveUser(email, Role.TENANT);
        Tenant t = new Tenant();
        t.setOwner(owner);
        t.setUser(account);
        t.setEmergencyContactName("Contact");
        t.setEmergencyContactNumber("09180000000");
        return tenants.save(t);
    }
}
