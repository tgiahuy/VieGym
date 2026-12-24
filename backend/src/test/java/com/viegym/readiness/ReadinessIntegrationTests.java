package com.viegym.readiness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.viegym.otp.FakeOtpSender;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class ReadinessIntegrationTests {
    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16.14-bookworm")
                    .withDatabaseName("viegym_test")
                    .withUsername("viegym_test")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("SPRING_DATASOURCE_URL", POSTGRES::getJdbcUrl);
        registry.add("SPRING_DATASOURCE_USERNAME", POSTGRES::getUsername);
        registry.add("SPRING_DATASOURCE_PASSWORD", POSTGRES::getPassword);
    }

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired FakeOtpSender otpSender;

    @BeforeEach
    void clean() {
        jdbc.update("delete from audit_logs");
        jdbc.update("delete from user_readiness_checkins");
        jdbc.update("delete from password_reset_proofs");
        jdbc.update("delete from security_rate_limit_events");
        jdbc.update("delete from refresh_tokens");
        jdbc.update("delete from otp_codes");
        jdbc.update("delete from user_profiles");
        jdbc.update("delete from users");
        otpSender.clear();
    }

    @Test
    void upsertsOneOwnedCheckinPerDayAndDoesNotAuditFreeText() throws Exception {
        Session owner = activate("readiness-owner@example.com");
        Session other = activate("readiness-other@example.com");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        String first =
                """
                {
                  "sleepHours":7.5,
                  "sleepQuality":4,
                  "energyLevel":4,
                  "stressLevel":2,
                  "overallSoreness":3,
                  "painLevel":2,
                  "painAreas":["KNEE"],
                  "availableMinutes":60,
                  "note":"private readiness note"
                }
                """;

        mockMvc.perform(authPut("/api/v1/readiness-checkins/" + today, owner.token(), first))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.created").value(true))
                .andExpect(jsonPath("$.data.checkin.energyLevel").value(4))
                .andExpect(jsonPath("$.data.checkin.painAreas[0]").value("KNEE"));

        String updated =
                """
                {
                  "energyLevel":3,
                  "overallSoreness":4,
                  "painLevel":0,
                  "painAreas":[],
                  "availableMinutes":45,
                  "note":"new private note"
                }
                """;
        mockMvc.perform(authPut("/api/v1/readiness-checkins/" + today, owner.token(), updated))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.created").value(false))
                .andExpect(jsonPath("$.data.checkin.energyLevel").value(3));

        mockMvc.perform(authGet("/api/v1/readiness-checkins/today", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.checkinDate").value(today.toString()))
                .andExpect(jsonPath("$.data.note").value("new private note"));
        mockMvc.perform(authGet("/api/v1/readiness-checkins", other.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from user_readiness_checkins where user_id = ?",
                                Integer.class,
                                owner.userId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForList(
                                "select metadata::text from audit_logs where actor_user_id = ?",
                                String.class,
                                owner.userId()))
                .hasSize(2)
                .allMatch(value -> !value.contains("private note"));
    }

    @Test
    void validatesPainAreasFutureDatesAndHistoryRange() throws Exception {
        Session owner = activate("readiness-validation@example.com");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        String missingPainArea =
                """
                {"energyLevel":3,"overallSoreness":3,"painLevel":4,"painAreas":[]}
                """;
        mockMvc.perform(
                        authPut(
                                "/api/v1/readiness-checkins/" + today,
                                owner.token(),
                                missingPainArea))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("painAreas"));

        String valid =
                """
                {"energyLevel":3,"overallSoreness":3,"painLevel":0,"painAreas":[]}
                """;
        mockMvc.perform(
                        authPut(
                                "/api/v1/readiness-checkins/" + today.plusDays(1),
                                owner.token(),
                                valid))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("checkinDate"));
        mockMvc.perform(
                        authGet(
                                "/api/v1/readiness-checkins?from="
                                        + today.minusDays(100)
                                        + "&to="
                                        + today,
                                owner.token()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("RANGE_TOO_LARGE"));
    }

    private Session activate(String email) throws Exception {
        MvcResult registered =
                mockMvc.perform(
                                post("/api/v1/auth/register")
                                        .contentType(APPLICATION_JSON)
                                        .content(
                                                """
                                                {"displayName":"Readiness User","email":"%s","password":"Password123!"}
                                                """
                                                        .formatted(email)))
                        .andExpect(status().isCreated())
                        .andReturn();
        String challenge =
                JsonPath.read(registered.getResponse().getContentAsString(), "$.data.challengeId");
        String code = otpSender.lastCodeFor(email).orElseThrow();
        MvcResult verified =
                mockMvc.perform(
                                post("/api/v1/auth/otp/verify")
                                        .contentType(APPLICATION_JSON)
                                        .content(
                                                """
                                                {"challengeId":"%s","purpose":"REGISTER","code":"%s"}
                                                """
                                                        .formatted(challenge, code)))
                        .andExpect(status().isOk())
                        .andReturn();
        return new Session(
                JsonPath.read(verified.getResponse().getContentAsString(), "$.data.accessToken"),
                jdbc.queryForObject("select id from users where email = ?", Long.class, email));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            authGet(String path, String token) {
        return get(path).header("Authorization", "Bearer " + token);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            authPut(String path, String token, String body) {
        return put(path)
                .header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON)
                .content(body);
    }

    private record Session(String token, Long userId) {}
}
