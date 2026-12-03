package ru.miit.uvp411.checklist.ops.internal;

import org.springframework.stereotype.Component;

@Component
class ResolveHandler implements OperationActionHandler {

    private final OperationQueries queries;
    private final OpsAudit audit;

    ResolveHandler(OperationQueries queries, OpsAudit audit) {
        this.queries = queries;
        this.audit = audit;
    }

    @Override
    public OperationAction action() {
        return OperationAction.RESOLVE;
    }

    @Override
    public void handle(OperationContext context, OperationRequest request) {
        String comment = request.requireComment();
        queries.updateStatusAndComment(context.operation().id(), "in_progress", comment);
        audit.operationStatusWithComment("op_resolve", context, "in_progress", comment);
    }
}
