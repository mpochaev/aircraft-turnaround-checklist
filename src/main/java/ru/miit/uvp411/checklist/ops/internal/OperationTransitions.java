package ru.miit.uvp411.checklist.ops.internal;

import java.util.List;
import java.util.Set;
import java.util.ArrayList;

import org.springframework.http.HttpStatus;

import ru.miit.uvp411.checklist.shared.error.ApiException;
import ru.miit.uvp411.checklist.shared.security.CurrentUser;

/** Переходы операции по рисунку А.3 и таблице 7.2. */
public final class OperationTransitions {

    private static final List<Transition> TRANSITIONS = List.of(
            new Transition("not_started", "in_progress", OperationAction.START),
            new Transition("in_progress", "done", OperationAction.FINISH),
            new Transition("in_progress", "problem", OperationAction.PROBLEM),
            new Transition("problem", "in_progress", OperationAction.RESOLVE),
            new Transition("not_started", "not_required", OperationAction.NOT_REQUIRED),
            new Transition("in_progress", "not_started", OperationAction.REVERT),
            new Transition("done", "in_progress", OperationAction.REVERT));

    private static final java.util.Map<String, String> STATUS_NAMES = java.util.Map.of(
            "not_started", "Не начата", "in_progress", "В работе", "problem", "Проблема",
            "done", "Выполнена", "not_required", "Не требуется");

    private OperationTransitions() {
    }

    public static OperationAction resolve(String status, OperationRequest request) {
        if (request.status() == null && request.delayCodeId() != null) {
            return OperationAction.DELAY_CODE;
        }
        return TRANSITIONS.stream()
                .filter(transition -> transition.from().equals(status) && transition.to().equals(request.status()))
                .map(Transition::action)
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, OpsErrors.INVALID_TRANSITION,
                        status.equals(request.status())
                                ? "Операция уже в статусе «" + STATUS_NAMES.getOrDefault(status, status)
                                        + "», её изменил другой пользователь. Экран обновлён"
                                : "Из статуса «" + STATUS_NAMES.getOrDefault(status, status)
                                        + "» так перевести операцию нельзя. Экран обновлён"));
    }

    static List<String> allowedActions(String status, boolean mandatory, boolean waitingForPredecessors,
                                       String turnaroundStatus, String technicianLogin, CurrentUser user,
                                       Set<OperationAction> implementedActions) {
        boolean inService = "in_service".equals(turnaroundStatus);
        boolean readyForDelayCode = "ready".equals(turnaroundStatus) && user.can("operations.manage");
        if (!inService && !readyForDelayCode) {
            return List.of();
        }
        List<String> actions = inService
                ? new ArrayList<>(TRANSITIONS.stream()
                        .filter(transition -> transition.from().equals(status))
                        .map(Transition::action)
                        .filter(implementedActions::contains)
                        .filter(action -> action.permitted(user, technicianLogin))
                        .filter(action -> action != OperationAction.START || !waitingForPredecessors)
                        .filter(action -> action != OperationAction.NOT_REQUIRED || !mandatory)
                        .map(OperationAction::code)
                        .toList())
                : new ArrayList<>();
        // Кнопка смены кода нужна супервайзеру; техник выбирает код при завершении операции
        if (implementedActions.contains(OperationAction.DELAY_CODE) && user.can("operations.manage")) {
            actions.add(OperationAction.DELAY_CODE.code());
        }
        return List.copyOf(actions);
    }

    private record Transition(String from, String to, OperationAction action) {
    }
}
