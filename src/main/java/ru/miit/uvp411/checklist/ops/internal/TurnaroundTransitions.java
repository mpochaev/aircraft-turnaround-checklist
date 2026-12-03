package ru.miit.uvp411.checklist.ops.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.miit.uvp411.checklist.shared.error.ApiException;
import ru.miit.uvp411.checklist.shared.security.CurrentUser;

/**
 * Этапы оборота по таблице 7.6 спецификации API и ФТ-29, ФТ-38, ФТ-39 ЧТЗ:
 * planned → in_service: назначенный техник («Постановка ВС»);
 * in_service → ready: супервайзер, когда выполнены все обязательные операции («Подтвердить готовность»);
 * ready → closed: назначенный техник («Отправление ВС»).
 */
@Service
public class TurnaroundTransitions {

    private final TurnaroundQueries queries;
    private final OpsAudit audit;

    public TurnaroundTransitions(TurnaroundQueries queries, OpsAudit audit) {
        this.queries = queries;
        this.audit = audit;
    }

    /** Переход, доступный пользователю сейчас: in_service, ready или closed. */
    public List<String> allowedActions(Map<String, Object> turnaround, CurrentUser user) {
        String status = (String) turnaround.get("status");
        boolean assigned = user.can("turnarounds.service") && user.login().equals(turnaround.get("technicianLogin"));
        if ("planned".equals(status) && assigned) {
            return List.of("in_service");
        }
        if ("in_service".equals(status) && user.can("turnarounds.manage") && mandatoryDone(turnaround)) {
            return List.of("ready");
        }
        if ("ready".equals(status) && assigned) {
            return List.of("closed");
        }
        return List.of();
    }

    @Transactional
    public Map<String, Object> update(long id, TurnaroundTransitionRequest request) {
        String target = request.status();
        String from = switch (target == null ? "" : target) {
            case "in_service" -> "planned";
            case "ready" -> "in_service";
            case "closed" -> "ready";
            default -> throw invalidTransition();
        };

        CurrentUser user = CurrentUser.get();
        boolean manage = "ready".equals(target);
        if (!user.can(manage ? "turnarounds.manage" : "turnarounds.service")) {
            throw ApiException.forbidden();
        }
        Map<String, Object> before = queries.lockForTransition(id)
                .orElseThrow(() -> ApiException.notFound("Оборот"));
        if (!manage && !user.login().equals(before.get("technicianLogin"))) {
            throw ApiException.forbidden();   // постановку и отправление отмечает назначенный техник
        }
        if (!from.equals(before.get("status"))) {
            throw invalidTransition();
        }
        if (manage && !mandatoryDone(before)) {
            throw new ApiException(HttpStatus.CONFLICT, OpsErrors.MANDATORY_NOT_DONE,
                    "Сначала выполните все обязательные операции");
        }

        String action;
        switch (target) {
            case "in_service" -> {
                try {
                    queries.markInService(id);
                } catch (DataIntegrityViolationException e) {
                    throw translateConstraint(e);
                }
                queries.shiftPlanToActualOnBlock(id);
                action = "on_block";
            }
            case "ready" -> {
                queries.markReady(id);
                action = "ready";
            }
            default -> {
                queries.markOffBlock(id);
                action = "off_block";
            }
        }
        audit.turnaround(action, id, Map.of("status", from), Map.of("status", target));
        Map<String, Object> turnaround = new LinkedHashMap<>(queries.byId(id)
                .orElseThrow(() -> new IllegalStateException("Оборот не найден после перехода")));
        turnaround.put("operations", queries.operations(id));
        turnaround.put("allowedActions", allowedActions(turnaround, user));
        return turnaround;
    }

    private static boolean mandatoryDone(Map<String, Object> turnaround) {
        int total = number(turnaround, "mandatoryTotal");
        return total > 0 && number(turnaround, "mandatoryDone") == total;
    }

    private static int number(Map<String, Object> values, String key) {
        return values.get(key) instanceof Number n ? n.intValue() : 0;
    }

    private static ApiException invalidTransition() {
        return new ApiException(HttpStatus.CONFLICT, OpsErrors.INVALID_TRANSITION,
                "Недопустимый переход статуса оборота");
    }

    private static RuntimeException translateConstraint(DataIntegrityViolationException exception) {
        String message = exception.getMostSpecificCause().getMessage();
        if (message != null && (message.contains("turnaround_aircraft_busy_uq")
                || message.contains("turnaround_stand_busy_uq"))) {
            return new ApiException(HttpStatus.CONFLICT, OpsErrors.AIRCRAFT_BUSY,
                    "Борт или стоянка заняты другим оборотом");
        }
        return exception;
    }
}
