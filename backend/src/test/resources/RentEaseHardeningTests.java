package com.rentease;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rentease.entity.Lease;
import com.rentease.entity.LeaseStatus;
import com.rentease.entity.Role;
import com.rentease.entity.Room;
import com.rentease.entity.RoomStatus;
import com.rentease.entity.Tenant;
import com.rentease.entity.User;
import com.rentease.entity.UserStatus;
import com.rentease.integration.SemaphoreClient;
import com.rentease.repository.LeaseRepository;
import com.rentease.repository.RoomRepository;
import com.rentease.repository.TenantRepository;
import com.rentease.repository.UserRepository;
import com.rentease.security.JwtService;
import com.rentease.service.LeaseService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Date;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Hardening tests for the core feature (rooms, tenants, leases) and the account feature.
 * Runs on an in-memory H2 database; the Semaphore SMS provider is mocked, so nothing leaves the machine.
 * Each test is rolled back, so tests do not affect each other.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RentEaseHardeningTests {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired RoomRepository rooms;
    @Autowired TenantRepository tenants;
    @Autowired LeaseRepository leases;
    @Autowired LeaseService leaseService;
    @Autowired JwtService jwtService;
    @Autowired PasswordEncoder encoder;
    @Value("${app.jwt.secret}") String jwtSecret;

    /** The external SMS system. Mocked so tests are fast and can simulate it failing. */
    @MockBean SemaphoreClient semaphore;

    // ------------------------------------------------------------------ helpers

    private User user(Role role) {
        User u = new User();
        u.setFullName(role + " Test");
        u.setEmail(UUID.randomUUID().toString().substring(0, 8) + "@test.com");
        u.setMobileNumber("09171234567");
        u.setPasswordHash(encoder.encode("Passw0rdOK"));
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        return users.save(u);
    }

    private String bearer(User u) {
        return "Bearer " + jwtService.generateToken(u);
    }

    private long createRoom(User owner, String number, int capacity) throws Exception {
        String body = """
                {"roomNumber":"%s","description":"Test room","capacity":%d,"monthlyRate":2500.00}
                """.formatted(number, capacity);
        MvcResult result = mvc.perform(post("/api/owner/rooms")
                        .header("Authorization", bearer(owner)).contentType(JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        return json(result).get("id").asLong();
    }

    private long createTenant(User owner, String email) throws Exception {
        String body = """
                {"fullName":"Tenant One","email":"%s","mobileNumber":"09171234567",
                 "emergencyContactName":"Mom","emergencyContactNumber":"09181234567"}
                """.formatted(email);
        MvcResult result = mvc.perform(post("/api/owner/tenants")
                        .header("Authorization", bearer(owner)).contentType(JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        return json(result).get("tenant").get("id").asLong();
    }

    private String leaseBody(long roomId, long tenantId) {
        LocalDate start = LocalDate.now();
        return """
                {"roomId":%d,"tenantId":%d,"startDate":"%s","endDate":"%s",
                 "monthlyRent":2500.00,"dueDay":5,"depositAmount":2500.00}
                """.formatted(roomId, tenantId, start, start.plusMonths(6));
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    // ------------------------------------------------------------------ 1. valid request

    @Test
    void register_withValidData_returns201_andNeverExposesPasswordHash() throws Exception {
        String body = """
                {"fullName":"Juan Dela Cruz","email":"juan@test.com","mobileNumber":"09171234567",
                 "password":"Secret123","confirmPassword":"Secret123","role":"TENANT"}
                """;
        mvc.perform(post("/api/auth/register").contentType(JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("juan@test.com"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void createRoom_withValidData_returns201() throws Exception {
        User owner = user(Role.OWNER);
        mvc.perform(post("/api/owner/rooms").header("Authorization", bearer(owner)).contentType(JSON)
                        .content("{\"roomNumber\":\"101\",\"capacity\":2,\"monthlyRate\":3000}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomNumber").value("101"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"));
    }

    // ------------------------------------------------------------------ 2. invalid request (400)

    @Test
    void register_withBadEmailAndWeakPassword_returns400_withFieldErrors() throws Exception {
        String body = """
                {"fullName":"Juan","email":"not-an-email","mobileNumber":"12345",
                 "password":"short","confirmPassword":"short","role":"TENANT"}
                """;
        mvc.perform(post("/api/auth/register").contentType(JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.mobileNumber").exists())
                .andExpect(jsonPath("$.errors.password").exists());
    }

    @Test
    void createRoom_withBlankNumberAndZeroCapacity_returns400() throws Exception {
        User owner = user(Role.OWNER);
        mvc.perform(post("/api/owner/rooms").header("Authorization", bearer(owner)).contentType(JSON)
                        .content("{\"roomNumber\":\"  \",\"capacity\":0,\"monthlyRate\":-5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.roomNumber").exists())
                .andExpect(jsonPath("$.errors.capacity").exists())
                .andExpect(jsonPath("$.errors.monthlyRate").exists());
    }

    @Test
    void malformedJson_returns400_withoutStackTrace() throws Exception {
        User owner = user(Role.OWNER);
        mvc.perform(post("/api/owner/rooms").header("Authorization", bearer(owner)).contentType(JSON)
                        .content("{ this is not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid request"))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    // ------------------------------------------------------------------ 3. unauthenticated (401)

    @Test
    void ownerEndpoint_withoutToken_returns401() throws Exception {
        mvc.perform(get("/api/owner/rooms")).andExpect(status().isUnauthorized());
    }

    @Test
    void ownerEndpoint_withExpiredToken_returns401() throws Exception {
        User owner = user(Role.OWNER);
        String expired = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(owner.getEmail())
                .claim("ver", owner.getTokenVersion())
                .issuedAt(new Date(System.currentTimeMillis() - 7_200_000))
                .expiration(new Date(System.currentTimeMillis() - 3_600_000))
                .signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();
        mvc.perform(get("/api/owner/rooms").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void login_withWrongPassword_returns401() throws Exception {
        User owner = user(Role.OWNER);
        mvc.perform(post("/api/auth/login").contentType(JSON)
                        .content("{\"email\":\"" + owner.getEmail() + "\",\"password\":\"WrongPass1\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    // ------------------------------------------------------------------ 4. wrong role (403) and other user's record (404)

    @Test
    void tenant_cannotUseOwnerEndpoints_returns403() throws Exception {
        User tenantUser = user(Role.TENANT);
        mvc.perform(get("/api/owner/rooms").header("Authorization", bearer(tenantUser)))
                .andExpect(status().isForbidden());
    }

    @Test
    void owner_cannotReadAnotherOwnersRoom_returns404() throws Exception {
        User ownerA = user(Role.OWNER);
        User ownerB = user(Role.OWNER);
        long roomOfA = createRoom(ownerA, "A-1", 2);

        mvc.perform(get("/api/owner/rooms/" + roomOfA).header("Authorization", bearer(ownerB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void owner_cannotEditAnotherOwnersRoom_returns404() throws Exception {
        User ownerA = user(Role.OWNER);
        User ownerB = user(Role.OWNER);
        long roomOfA = createRoom(ownerA, "A-2", 2);

        mvc.perform(put("/api/owner/rooms/" + roomOfA).header("Authorization", bearer(ownerB))
                        .contentType(JSON)
                        .content("{\"roomNumber\":\"hijacked\",\"capacity\":5,\"monthlyRate\":1}"))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ 5. business rules (409)

    @Test
    void createRoom_withDuplicateNumber_returns409() throws Exception {
        User owner = user(Role.OWNER);
        createRoom(owner, "202", 2);
        mvc.perform(post("/api/owner/rooms").header("Authorization", bearer(owner)).contentType(JSON)
                        .content("{\"roomNumber\":\"202\",\"capacity\":2,\"monthlyRate\":1000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errors.roomNumber").exists());
    }

    @Test
    void createLease_whenRoomIsFull_returns409() throws Exception {
        User owner = user(Role.OWNER);
        long room = createRoom(owner, "303", 1);
        long tenantOne = createTenant(owner, "one@test.com");
        long tenantTwo = createTenant(owner, "two@test.com");

        mvc.perform(post("/api/owner/leases").header("Authorization", bearer(owner)).contentType(JSON)
                        .content(leaseBody(room, tenantOne)))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/owner/leases").header("Authorization", bearer(owner)).contentType(JSON)
                        .content(leaseBody(room, tenantTwo)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("full")));
    }

    // ------------------------------------------------------------------ 6. external system failure (Semaphore SMS)

    @Test
    void addTenant_whenSemaphoreIsDown_stillSavesTenant_andGivesFallbackPassword() throws Exception {
        when(semaphore.isConfigured()).thenReturn(true);
        when(semaphore.send(anyString(), anyString()))
                .thenReturn(new SemaphoreClient.Result(false, "Could not reach Semaphore"));
        User owner = user(Role.OWNER);

        String body = """
                {"fullName":"Tenant Down","email":"down@test.com","mobileNumber":"09171234567",
                 "emergencyContactName":"Mom","emergencyContactNumber":"09181234567"}
                """;
        mvc.perform(post("/api/owner/tenants").header("Authorization", bearer(owner)).contentType(JSON)
                        .content(body))
                .andExpect(status().isCreated())                              // no crash, no 500
                .andExpect(jsonPath("$.credentialsSentBySms").value(false))
                .andExpect(jsonPath("$.temporaryPassword").isNotEmpty())      // owner can hand it over in person
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("SMS could not be sent")));
    }

    @Test
    void addTenant_whenSemaphoreWorks_doesNotReturnThePassword() throws Exception {
        when(semaphore.isConfigured()).thenReturn(true);
        when(semaphore.send(anyString(), anyString()))
                .thenReturn(new SemaphoreClient.Result(true, "Accepted by Semaphore"));
        User owner = user(Role.OWNER);

        mvc.perform(post("/api/owner/tenants").header("Authorization", bearer(owner)).contentType(JSON)
                        .content("""
                                {"fullName":"Tenant Ok","email":"ok@test.com","mobileNumber":"09171234567",
                                 "emergencyContactName":"Mom","emergencyContactNumber":"09181234567"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credentialsSentBySms").value(true))
                .andExpect(jsonPath("$.temporaryPassword").doesNotExist());
    }

    // ------------------------------------------------------------------ 7. error handling and paging

    @Test
    void unknownEndpoint_returnsJson404() throws Exception {
        User owner = user(Role.OWNER);
        mvc.perform(get("/api/owner/does-not-exist").header("Authorization", bearer(owner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void listRooms_isPaged_andReportsTotalInHeader() throws Exception {
        User owner = user(Role.OWNER);
        createRoom(owner, "P1", 1);
        createRoom(owner, "P2", 1);
        createRoom(owner, "P3", 1);

        mvc.perform(get("/api/owner/rooms?page=0&size=2").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("X-Total-Count", "3"));
    }

    // ------------------------------------------------------------------ 8. ISS-03: expired leases end automatically

    @Test
    void expiryJob_endsOverdueLeases_andFreesTheRoom() throws Exception {
        User owner = user(Role.OWNER);
        long roomId = createRoom(owner, "404", 1);
        long tenantId = createTenant(owner, "late@test.com");

        Room room = rooms.findById(roomId).orElseThrow();
        Tenant tenant = tenants.findById(tenantId).orElseThrow();
        Lease lease = new Lease();
        lease.setRoom(room);
        lease.setTenant(tenant);
        lease.setStartDate(LocalDate.now().minusMonths(7));
        lease.setEndDate(LocalDate.now().minusDays(1));
        lease.setMonthlyRent(new BigDecimal("2500.00"));
        lease.setDueDay(5);
        lease.setDepositAmount(new BigDecimal("2500.00"));
        lease.setStatus(LeaseStatus.ACTIVE);
        lease.touch(owner.getId());
        leases.save(lease);
        room.setStatus(RoomStatus.FULL);
        rooms.save(room);

        int ended = leaseService.expireOverdue(LocalDate.now());

        assertEquals(1, ended);
        assertEquals(LeaseStatus.ENDED, leases.findById(lease.getId()).orElseThrow().getStatus());
        assertEquals(RoomStatus.AVAILABLE, rooms.findById(roomId).orElseThrow().getStatus());
    }
}
