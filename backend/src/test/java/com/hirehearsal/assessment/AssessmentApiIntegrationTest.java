package com.hirehearsal.assessment;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AssessmentApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AssessmentRepository repository;

    @Autowired
    private TransactionTemplate tx;

    @Test
    void listsTheSections() throws Exception {
        mvc.perform(get("/api/assessments/sections"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0].id").value("quantitative"))
                .andExpect(jsonPath("$[0].questionCount", notNullValue()));
    }

    @Test
    void guestTakesATestAndGetsItMarkedWithNegativeMarking() throws Exception {
        String response = mvc.perform(json(post("/api/assessments"), null,
                        "{\"sections\": [\"logical\", \"technical\"], \"questionCount\": 8, \"negativeMarking\": true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("in_progress"))
                .andExpect(jsonPath("$.questionCount").value(8))
                .andExpect(jsonPath("$.durationSeconds").value(480))
                .andExpect(jsonPath("$.sections", hasSize(2)))
                .andExpect(jsonPath("$.questions[0].options", hasSize(4)))
                // The answer key stays on the server while the test runs.
                .andExpect(jsonPath("$.questions[0].answer").doesNotExist())
                .andExpect(jsonPath("$.result").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(response, "$.id");

        // Answer 5 right, 2 wrong, leave the last one blank.
        List<Integer> key = answerKey(id);
        List<String> entries = new ArrayList<>();
        for (int position = 1; position <= 7; position++) {
            int right = key.get(position - 1);
            int chosen = position <= 5 ? right : (right + 1) % 4;
            entries.add("{\"position\": %d, \"chosenIndex\": %d, \"flagged\": %b, \"timeSpentSeconds\": 30}"
                    .formatted(position, chosen, position == 6));
        }
        entries.add("{\"position\": 8, \"chosenIndex\": null}");

        mvc.perform(json(post("/api/assessments/{id}/submit", id), null,
                        "{\"answers\": [" + String.join(",", entries) + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("submitted"))
                .andExpect(jsonPath("$.result.correct").value(5))
                .andExpect(jsonPath("$.result.wrong").value(2))
                .andExpect(jsonPath("$.result.skipped").value(1))
                .andExpect(jsonPath("$.result.score").value(4.5))
                .andExpect(jsonPath("$.result.percent").value(56))
                .andExpect(jsonPath("$.result.accuracy").value(71))
                .andExpect(jsonPath("$.result.band").value("Getting there"))
                .andExpect(jsonPath("$.result.sections", hasSize(2)))
                .andExpect(jsonPath("$.result.review", hasSize(8)))
                .andExpect(jsonPath("$.result.review[5].flagged").value(true))
                .andExpect(jsonPath("$.result.review[0].explanation", notNullValue()));

        mvc.perform(json(post("/api/assessments/{id}/submit", id), null, "{\"answers\": []}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/assessments/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.correct").value(5));
    }

    @Test
    void rejectsBadPapersAndAnswers() throws Exception {
        mvc.perform(json(post("/api/assessments"), null, "{\"sections\": [\"astrology\"], \"questionCount\": 5}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/assessments"), null, "{\"questionCount\": 2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.questionCount", notNullValue()));

        String id = startGuest("{\"sections\": [\"verbal\"], \"questionCount\": 5}");
        mvc.perform(json(post("/api/assessments/{id}/submit", id), null,
                        "{\"answers\": [{\"position\": 9, \"chosenIndex\": 0}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/assessments/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void aTestLeftPastItsTimeIsClosedAndLateAnswersAreRefused() throws Exception {
        String id = startGuest("{\"sections\": [\"quantitative\"], \"questionCount\": 5, \"durationMinutes\": 5}");
        tx.executeWithoutResult(status -> repository.findById(id).orElseThrow()
                .setCreatedAt(Instant.now().minusSeconds(3600)));

        mvc.perform(json(post("/api/assessments/{id}/submit", id), null,
                        "{\"answers\": [{\"position\": 1, \"chosenIndex\": 0}]}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/assessments/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("submitted"))
                .andExpect(jsonPath("$.result.timedOut").value(true))
                .andExpect(jsonPath("$.result.skipped").value(5));
    }

    @Test
    void signedInCandidateKeepsTheirTestsAndClaimsGuestOnes() throws Exception {
        String token = register();
        String guestId = startGuest("{\"questionCount\": 5}");
        mvc.perform(json(post("/api/assessments/{id}/submit", guestId), null, "{\"answers\": []}"))
                .andExpect(status().isOk());

        String response = mvc.perform(json(post("/api/assessments"), token, "{\"questionCount\": 6}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(response, "$.id");
        mvc.perform(json(post("/api/assessments/{id}/submit", id), register(), "{\"answers\": []}"))
                .andExpect(status().isForbidden());
        mvc.perform(json(post("/api/assessments/{id}/submit", id), token, "{\"answers\": []}"))
                .andExpect(status().isOk());

        mvc.perform(json(post("/api/me/claim"), token,
                        "{\"interviewIds\": [], \"assessmentIds\": [\"" + guestId + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claimed").value(1));
        mvc.perform(get("/api/me/assessments").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].band", notNullValue()));
    }

    private List<Integer> answerKey(String id) {
        return tx.execute(status -> repository.findById(id).orElseThrow().getQuestions().stream()
                .map(AssessmentQuestion::getAnswerIndex).toList());
    }

    private String startGuest(String body) throws Exception {
        String response = mvc.perform(json(post("/api/assessments"), null, body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    private String register() throws Exception {
        String email = "tester-" + UUID.randomUUID() + "@example.com";
        String response = mvc.perform(json(post("/api/auth/register"), null, """
                        {"email": "%s", "password": "correct-horse-battery", "name": "Tester"}""".formatted(email)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.token");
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
