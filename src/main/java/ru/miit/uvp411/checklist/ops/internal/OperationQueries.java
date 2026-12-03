package ru.miit.uvp411.checklist.ops.internal;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ru.miit.uvp411.checklist.shared.jdbc.Rows;

@Repository
public class OperationQueries {

    static final String WAITS_FOR = """
            coalesce((select jsonb_agg(p.id order by p.seq_no, p.id)
                from ops.exec_dependency d join ops.operation_exec p on p.id = d.prev_exec_id
                where d.exec_id = e.id and p.status not in ('done', 'not_required')),
                '[]'::jsonb) as "waitsFor"
            """;

    private final JdbcClient jdbc;

    public OperationQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Вызывается внутри транзакции OperationService. Другие операции того же оборота не блокируются. */
    public Optional<OperationContext> lockById(long id) {
        return jdbc.sql("""
                        select e.*, t.status as turnaround_status, t.technician_id, u.login as technician_login,
                               t.on_block_at
                        from ops.operation_exec e
                        join ops.turnaround t on t.id = e.turnaround_id
                        join auth.app_user u on u.id = t.technician_id
                        where e.id = :id
                        for update of e
                        """)
                .param("id", id)
                .query((rs, row) -> new OperationContext(
                        new OperationContext.Operation(rs.getLong("id"), rs.getLong("turnaround_id"),
                                rs.getInt("operation_id"), rs.getInt("norm_id"), rs.getInt("seq_no"),
                                rs.getInt("duration_min"), rs.getBoolean("is_mandatory"), rs.getString("status"),
                                rs.getObject("planned_start", LocalDateTime.class),
                                rs.getObject("planned_end", LocalDateTime.class),
                                rs.getObject("actual_start", LocalDateTime.class),
                                rs.getObject("actual_end", LocalDateTime.class),
                                rs.getObject("executor_id", Integer.class), rs.getObject("delay_code_id", Integer.class),
                                rs.getString("comment")),
                        new OperationContext.Turnaround(rs.getLong("turnaround_id"), rs.getString("turnaround_status"),
                                rs.getInt("technician_id"), rs.getString("technician_login"),
                                rs.getObject("on_block_at", LocalDateTime.class)), List.of()))
                .optional()
                .map(context -> new OperationContext(context.operation(), context.turnaround(), predecessors(id)));
    }

    private List<OperationContext.Predecessor> predecessors(long id) {
        return jdbc.sql("""
                        select p.id, o.code, o.name, p.status
                        from ops.exec_dependency d
                        join ops.operation_exec p on p.id = d.prev_exec_id
                        join ref.operation o on o.id = p.operation_id
                        where d.exec_id = :id
                        order by p.seq_no, p.id
                        """)
                .param("id", id)
                .query((rs, row) -> new OperationContext.Predecessor(rs.getLong("id"), rs.getString("code"),
                        rs.getString("name"), rs.getString("status")))
                .list();
    }

    LocalDateTime start(long id, int executorId) {
        return jdbc.sql("""
                        update ops.operation_exec
                        set status = 'in_progress', actual_start = date_trunc('second', clock_timestamp()::timestamp),
                            executor_id = :executorId
                        where id = :id
                        returning actual_start
                        """)
                .param("id", id)
                .param("executorId", executorId)
                .query((rs, row) -> rs.getObject("actual_start", LocalDateTime.class))
                .single();
    }

    LocalDateTime currentTime() {
        return jdbc.sql("select date_trunc('second', clock_timestamp()::timestamp)")
                .query((rs, row) -> rs.getObject(1, LocalDateTime.class))
                .single();
    }

    void updateDelayCode(long id, int delayCodeId) {
        jdbc.sql("update ops.operation_exec set delay_code_id = :delayCodeId where id = :id")
                .param("id", id).param("delayCodeId", delayCodeId).update();
    }

    void finish(long id, LocalDateTime actualEnd, int executorId, Integer delayCodeId) {
        jdbc.sql("""
                        update ops.operation_exec
                        set status = 'done', actual_end = :actualEnd, executor_id = :executorId,
                            delay_code_id = :delayCodeId
                        where id = :id
                        """)
                .param("id", id)
                .param("actualEnd", actualEnd)
                .param("executorId", executorId)
                .param("delayCodeId", delayCodeId, java.sql.Types.INTEGER)
                .update();
    }

    void updateStatusAndComment(long id, String status, String comment) {
        jdbc.sql("""
                        update ops.operation_exec set status = :status, comment = :comment where id = :id
                        """)
                .param("id", id).param("status", status).param("comment", comment)
                .update();
    }

    void revert(long id, String status, String comment) {
        jdbc.sql("""
                        update ops.operation_exec
                           set status = :status,
                               actual_start = case when :status = 'not_started' then null else actual_start end,
                               actual_end = null,
                               executor_id = case when :status = 'not_started' then null else executor_id end,
                               delay_code_id = null,
                               comment = :comment
                         where id = :id
                        """)
                .param("id", id).param("status", status).param("comment", comment).update();
    }

    record PlanEntry(long id, String operationCode, int seqNo, int durationMin, boolean mandatory,
                     String status, List<String> after) {
    }

    List<PlanEntry> planEntries(long turnaroundId) {
        return jdbc.sql("""
                        select e.id, o.code as "operationCode", e.seq_no as "seqNo",
                               e.duration_min as "durationMin", e.is_mandatory as mandatory, e.status,
                               coalesce(string_agg(prev.code, ',' order by pe.seq_no), '') as after
                        from ops.operation_exec e
                        join ref.operation o on o.id = e.operation_id
                        left join ops.exec_dependency d on d.exec_id = e.id
                        left join ops.operation_exec pe on pe.id = d.prev_exec_id
                        left join ref.operation prev on prev.id = pe.operation_id
                        where e.turnaround_id = :id
                        group by e.id, o.code
                        order by e.seq_no
                        """)
                .param("id", turnaroundId)
                .query((rs, row) -> new PlanEntry(rs.getLong("id"), rs.getString("operationCode"),
                        rs.getInt("seqNo"), rs.getInt("durationMin"), rs.getBoolean("mandatory"),
                        rs.getString("status"), Arrays.stream(rs.getString("after").split(","))
                        .filter(code -> !code.isBlank()).toList()))
                .list();
    }

    void updatePlannedTimes(long id, LocalDateTime plannedStart, LocalDateTime plannedEnd) {
        jdbc.sql("""
                        update ops.operation_exec
                           set planned_start = :plannedStart, planned_end = :plannedEnd
                         where id = :id
                        """)
                .param("id", id).param("plannedStart", plannedStart).param("plannedEnd", plannedEnd).update();
    }

    /** Повторное чтение после обработчика: клиент получает сохранённые значения, а не старый снимок. */
    public Map<String, Object> operation(long id) {
        return Rows.clean(jdbc.sql("""
                        select e.id, e.seq_no as "seqNo", o.code as "operationCode", o.name, e.status,
                               e.duration_min as "durationMin", e.is_mandatory as "isMandatory",
                               e.planned_start as "plannedStart", e.planned_end as "plannedEnd",
                               e.actual_start as "actualStart", e.actual_end as "actualEnd",
                               case when u.id is not null then jsonb_build_object('id', u.id, 'shortName',
                                   u.last_name || ' ' || left(u.first_name, 1) || '.') end as executor,
                               case when dc.id is not null then jsonb_build_object('id', dc.id,
                                   'code', dc.code, 'name', dc.name) end as "delayCode", e.comment,
                        """ + WAITS_FOR + """
                               ,
                               case when e.actual_start is null then 0 else greatest(0,
                                   floor(extract(epoch from (coalesce(e.actual_end, localtimestamp) - e.actual_start)) / 60)
                                   )::integer end as "elapsedMin",
                               case when e.status = 'not_required' then 0 else greatest(0,
                                   floor(extract(epoch from (coalesce(e.actual_end, localtimestamp) - e.planned_end)) / 60)
                                   )::integer end as "delayMin"
                        from ops.operation_exec e
                        join ref.operation o on o.id = e.operation_id
                        left join auth.app_user u on u.id = e.executor_id
                        left join ref.delay_code dc on dc.id = e.delay_code_id
                        where e.id = :id
                        """).param("id", id).query().singleRow());
    }

    public Map<String, Object> turnaround(long id) {
        return Rows.clean(jdbc.sql("""
                        select turnaround_id as id, status,
                               jsonb_build_object('done', mandatory_done, 'total', mandatory_total) as progress,
                               coalesce(delay_risk, false) as "delayRisk"
                        from ops.v_turnaround_progress where turnaround_id = :id
                        """).param("id", id).query().singleRow());
    }
}
