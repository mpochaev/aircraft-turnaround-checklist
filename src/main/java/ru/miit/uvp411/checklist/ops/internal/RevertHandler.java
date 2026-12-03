package ru.miit.uvp411.checklist.ops.internal;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import ru.miit.uvp411.checklist.ops.PlanCalculator;
import ru.miit.uvp411.checklist.ops.PlanCalculator.Norm;
import ru.miit.uvp411.checklist.ops.PlanCalculator.PlannedOperation;

@Component
class RevertHandler implements OperationActionHandler {

    private final OperationQueries queries;
    private final PlanCalculator planCalculator;
    private final OpsAudit audit;

    RevertHandler(OperationQueries queries, PlanCalculator planCalculator, OpsAudit audit) {
        this.queries = queries;
        this.planCalculator = planCalculator;
        this.audit = audit;
    }

    @Override
    public OperationAction action() {
        return OperationAction.REVERT;
    }

    @Override
    public void handle(OperationContext context, OperationRequest request) {
        String comment = request.requireComment();
        OperationContext.Operation operation = context.operation();
        String status = request.status();
        queries.revert(operation.id(), status, comment);

        Map<String, Object> before = values(operation.status(), operation.actualStart(), operation.actualEnd(),
                operation.executorId(), operation.delayCodeId(), operation.comment());
        Map<String, Object> after = values(status,
                "not_started".equals(status) ? null : operation.actualStart(),
                null,
                "not_started".equals(status) ? null : operation.executorId(),
                null,
                comment);
        audit.operation("op_revert", operation.id(), context.turnaround().id(), before, after);
        recalculateDependents(context);
    }

    private void recalculateDependents(OperationContext context) {
        List<OperationQueries.PlanEntry> entries = queries.planEntries(context.turnaround().id());
        Map<String, OperationQueries.PlanEntry> byCode = entries.stream()
                .collect(Collectors.toMap(OperationQueries.PlanEntry::operationCode, entry -> entry));
        String revertedCode = byCode.values().stream()
                .filter(entry -> entry.id() == context.operation().id())
                .map(OperationQueries.PlanEntry::operationCode)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Исправляемая операция отсутствует в плане"));

        Set<String> affected = new HashSet<>(Set.of(revertedCode));
        boolean foundNew;
        do {
            foundNew = false;
            for (OperationQueries.PlanEntry entry : entries) {
                if (!affected.contains(entry.operationCode())
                        && entry.after().stream().anyMatch(affected::contains)) {
                    affected.add(entry.operationCode());
                    foundNew = true;
                }
            }
        } while (foundNew);
        affected.remove(revertedCode);
        if (affected.isEmpty()) {
            return;
        }

        List<Norm> norms = entries.stream()
                .map(entry -> new Norm(entry.id(), entry.operationCode(), entry.seqNo(), entry.durationMin(),
                        entry.mandatory(), entry.after()))
                .toList();
        Set<String> notRequired = entries.stream()
                .filter(entry -> "not_required".equals(entry.status()))
                .map(OperationQueries.PlanEntry::operationCode)
                .collect(Collectors.toSet());
        Map<String, PlannedOperation> recalculated = planCalculator
                .calculate(context.turnaround().onBlockAt(), norms, notRequired).stream()
                .collect(Collectors.toMap(PlannedOperation::operationCode, operation -> operation));

        for (String code : affected) {
            OperationQueries.PlanEntry entry = byCode.get(code);
            PlannedOperation plan = recalculated.get(code);
            queries.updatePlannedTimes(entry.id(), plan.plannedStart(), plan.plannedEnd());
        }
    }

    private static Map<String, Object> values(String status, LocalDateTime actualStart, LocalDateTime actualEnd,
                                              Integer executorId, Integer delayCodeId, String comment) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("status", status);
        values.put("actualStart", actualStart);
        values.put("actualEnd", actualEnd);
        values.put("executorId", executorId);
        values.put("delayCodeId", delayCodeId);
        values.put("comment", comment);
        return values;
    }
}
