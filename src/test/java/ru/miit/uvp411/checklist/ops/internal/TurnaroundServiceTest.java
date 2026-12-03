package ru.miit.uvp411.checklist.ops.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import ru.miit.uvp411.checklist.IntegrationTest;
import ru.miit.uvp411.checklist.log.AuditLog;

class TurnaroundServiceTest extends IntegrationTest {

    @MockitoBean
    private AuditLog auditLog;

    @Autowired
    private TurnaroundQueries queries;

    @Test
    void onBlockRollsBackWhenAuditRecordingFails() throws Exception {
        LocalDateTime sta = LocalDateTime.now().plusDays(4).withSecond(0).withNano(0);
        long turnaroundId = data.turnaround("RA-73725", "planned", sta, sta.plusHours(2), null, null, null);
        data.operation(turnaroundId, "DEBOARD", "not_started",
                sta.plusMinutes(5), sta.plusMinutes(15), null, null);
        LocalDateTime plannedStart = jdbc.sql("""
                        select planned_start from ops.operation_exec where turnaround_id = :id
                        """)
                .param("id", turnaroundId).query(LocalDateTime.class).single();
        doThrow(new IllegalStateException("journal unavailable"))
                .when(auditLog).record(any(AuditLog.Entry.class));

        mvc.perform(patch("/api/v1/turnarounds/{id}", turnaroundId)
                        .header("X-Dev-User", "tech07").header("X-Dev-Roles", "technician")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"in_service\"}"))
                .andExpect(status().isInternalServerError());

        assertThat(queries.lockById(turnaroundId).orElseThrow().status()).isEqualTo("planned");
        assertThat(jdbc.sql("select on_block_at from ops.turnaround where id = :id")
                .param("id", turnaroundId).query(LocalDateTime.class).optional()).isEmpty();
        assertThat(jdbc.sql("""
                        select planned_start from ops.operation_exec where turnaround_id = :id
                        """)
                .param("id", turnaroundId).query(LocalDateTime.class).single()).isEqualTo(plannedStart);
    }
}
