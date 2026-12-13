package com.hirehearsal.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The production database, for real: Flyway migrates a PostgreSQL container, Hibernate validates the entities
 * against it, and the main flows run end to end. Skipped when Docker is not available.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class PostgresIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void flywayMigratesPostgresAndHibernateAgrees() {
        assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("PostgreSQL 17");
        List<String> applied = jdbc.queryForList(
                "select version from flyway_schema_history where success order by installed_rank", String.class);
        assertThat(applied).containsExactly("1", "2");
    }

    @Test
    void signedInCandidateRunsAnInterviewAndAMockTestOnPostgres() throws Exception {
        String token = JsonPath.read(mvc.perform(json(post("/api/auth/register"), null, """
                        {"email": "pg-%s@example.com", "password": "correct-horse-battery", "name": "Pg"}"""
                        .formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.token");

        String interview = JsonPath.read(mvc.perform(json(post("/api/interviews"), token, """
                        {"track": "hr", "persona": "mentor", "role": "SDE Intern", "questionCount": 3, "preConfidence": 5}"""))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        for (int index = 1; index <= 3; index++) {
            mvc.perform(json(post("/api/interviews/{id}/answers", interview), token, """
                            {"index": %d, "answer": "In my final-year project I led a team of four. The situation was a slipping deadline, so I split the work, set daily check-ins, and we shipped a week early."}"""
                            .formatted(index)))
                    .andExpect(status().isOk());
        }
        mvc.perform(json(post("/api/interviews/{id}/finish", interview), token, "{\"postConfidence\": 7}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turns", hasSize(3)));

        String test = JsonPath.read(mvc.perform(json(post("/api/assessments"), token,
                        "{\"sections\": [\"technical\"], \"questionCount\": 5, \"negativeMarking\": true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(json(post("/api/assessments/{id}/submit", test), token,
                        "{\"answers\": [{\"position\": 1, \"chosenIndex\": 0, \"flagged\": true}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.review", hasSize(5)))
                .andExpect(jsonPath("$.questions[0].options", hasSize(4)));

        mvc.perform(get("/api/me/interviews").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get("/api/me/assessments").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get("/api/me/progress").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/insights")).andExpect(status().isOk());
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String token,
                                                      String body) {
        request.contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request;
    }
}
