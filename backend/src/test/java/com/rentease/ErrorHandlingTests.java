package com.rentease;

import com.rentease.entity.Role;
import com.rentease.entity.Tenant;
import com.rentease.entity.User;
import com.rentease.entity.UserStatus;
import com.rentease.integration.SemaphoreClient;
import com.rentease.repository.TenantRepository;
import com.rentease.repository.UserRepository;
import com.rentease.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Checks the global error handler (consistent JSON, right status codes, no stack traces) and pagination. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ErrorHandlingTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired TenantRepository tenants;
    @Autowired PasswordEncoder encoder;
    @Autowired JwtService jwtService;

    @MockBean SemaphoreClient semaphore;

    User owner;
    String token;

    @BeforeEach
    void setUp() {
        owner = saveUser("owner@example.com", Role.OWNER);
        token = jwtService.generateToken(owner);
    }

    @Test
    void unexpectedError_returnsCleanJson500_withoutStackTrace() throws Exception {
        when(semaphore.isConfigured()).thenReturn(true);
        when(semaphore.send(anyString(), anyString())).thenThrow(new RuntimeException("boom: secret internal detail"));

        String body = """
                { "fullName": "Mike Tenant", "email": "mike@example.com", "mobileNumber": "09171234567",
                  "emergencyContactName": "Mary", "emergencyContactNumber": "09181234567" }
                """;
        mvc.perform(post("/api/owner/tenants")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").exists())
                .andExpect(content().string(not(containsString("boom"))))
                .andExpect(content().string(not(containsString("RuntimeException"))))
                .andExpect(content().string(not(containsString("at com.rentease"))));
    }

    @Test
    void unknownUrl_returnsJson404() throws Exception {
        mvc.perform(get("/api/owner/does-not-exist").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void wrongHttpMethod_returnsJson405() throws Exception {
        mvc.perform(get("/api/owner/tenants/1/deactivate").header("Authorization", "Bearer " + token))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void list_withNegativePage_returns400() throws Exception {
        mvc.perform(get("/api/owner/tenants?page=-1").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.page").exists());
    }

    @Test
    void list_isPaginated_andReportsTheTotal() throws Exception {
        saveTenant("t1@example.com");
        saveTenant("t2@example.com");
        saveTenant("t3@example.com");

        mvc.perform(get("/api/owner/tenants?page=0&size=2").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "3"))
                .andExpect(jsonPath("$.length()").value(2));

        mvc.perform(get("/api/owner/tenants?page=1&size=2").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    private User saveUser(String email, Role role) {
        User u = new User();
        u.setFullName("User " + email);
        u.setEmail(email);
        u.setMobileNumber("09170000000");
        u.setPasswordHash(encoder.encode("Password123"));
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        return users.save(u);
    }

    private void saveTenant(String email) {
        Tenant t = new Tenant();
        t.setOwner(owner);
        t.setUser(saveUser(email, Role.TENANT));
        t.setEmergencyContactName("Contact");
        t.setEmergencyContactNumber("09180000000");
        tenants.save(t);
    }
}
