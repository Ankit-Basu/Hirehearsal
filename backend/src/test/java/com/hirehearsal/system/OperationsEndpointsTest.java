package com.hirehearsal.system;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** What an operator relies on: health probes, build info, metrics and the OpenAPI document. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OperationsEndpointsTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void healthProbesReportUp() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void infoCarriesTheBuild() throws Exception {
        mvc.perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.build.artifact").value("hirehearsal-api"))
                .andExpect(jsonPath("$.build.version").value("1.0.0"));
    }

    @Test
    void prometheusExportsTheLlmGauge() throws Exception {
        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("hirehearsal_llm_keys_available")))
                .andExpect(content().string(containsString("http_server_requests")));
    }

    @Test
    void openApiDocumentsEveryArea() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/interviews']").exists())
                .andExpect(jsonPath("$.paths['/api/assessments']").exists())
                .andExpect(jsonPath("$.paths['/api/me/assessments']").exists());
    }

    @Test
    void statusNeverLeaksKeys() throws Exception {
        mvc.perform(get("/api/status"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("gsk_"))));
    }
}
