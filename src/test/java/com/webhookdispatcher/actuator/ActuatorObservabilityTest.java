package com.webhookdispatcher.actuator;

import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webhookdispatcher.service.WebhookMetrics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActuatorObservabilityTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpointReportsUpWithDatabaseComponent() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"));
    }

    @Test
    void metricsEndpointListsAvailableMetricsAndServesMetricDetails() throws Exception {
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.names", not(empty())))
                .andExpect(jsonPath("$.names", hasItem("jvm.memory.used")))
                .andExpect(jsonPath("$.names", hasItems(
                        WebhookMetrics.EVENTS_INGESTED,
                        WebhookMetrics.EVENTS_FANOUT,
                        WebhookMetrics.EVENTS_RATE_LIMITED,
                        WebhookMetrics.EVENTS_DUPLICATE,
                        WebhookMetrics.DISPATCH_SUCCESS,
                        WebhookMetrics.DISPATCH_FAILURE,
                        WebhookMetrics.DISPATCH_TIMEOUT,
                        WebhookMetrics.DISPATCH_DLQ,
                        WebhookMetrics.DISPATCH_DURATION,
                        WebhookMetrics.DLQ_UNRESOLVED
                )));

        mockMvc.perform(get("/actuator/metrics/{name}", WebhookMetrics.DLQ_UNRESOLVED))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(WebhookMetrics.DLQ_UNRESOLVED))
                .andExpect(jsonPath("$.measurements", not(empty())));
    }
}
