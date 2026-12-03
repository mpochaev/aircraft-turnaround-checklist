package ru.miit.uvp411.checklist.ops.internal;

import java.util.Objects;

import org.springframework.stereotype.Component;

import ru.miit.uvp411.checklist.ref.RefApi;
import ru.miit.uvp411.checklist.shared.error.ApiException;

@Component
class DelayCodeHandler implements OperationActionHandler {

    private final OperationQueries queries;
    private final RefApi ref;
    private final OpsAudit audit;

    DelayCodeHandler(OperationQueries queries, RefApi ref, OpsAudit audit) {
        this.queries = queries;
        this.ref = ref;
        this.audit = audit;
    }

    @Override
    public OperationAction action() {
        return OperationAction.DELAY_CODE;
    }

    @Override
    public void handle(OperationContext context, OperationRequest request) {
        int delayCodeId = request.delayCodeId();
        if (!ref.isActive("delay-codes", delayCodeId)) {
            throw ApiException.validation("delayCodeId", delayCodeId, "Выберите действующий код задержки");
        }
        if (!Objects.equals(context.operation().delayCodeId(), delayCodeId)) {
            queries.updateDelayCode(context.operation().id(), delayCodeId);
            audit.operationDelayCode(context, delayCodeId);
        }
    }
}
