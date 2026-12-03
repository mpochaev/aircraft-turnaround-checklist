package ru.miit.uvp411.checklist.ops.web;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ru.miit.uvp411.checklist.ops.internal.OperationRequest;
import ru.miit.uvp411.checklist.ops.internal.OperationService;
import ru.miit.uvp411.checklist.shared.error.ApiError;
import ru.miit.uvp411.checklist.shared.error.ApiException;
import ru.miit.uvp411.checklist.shared.web.RequestIdFilter;

/** Общий маршрут раздела 7.7; обработчики действий подключаются отдельными Spring-компонентами. */
@RestController
@RequestMapping("/api/v1/operations")
class OperationController {

    private final OperationService service;

    OperationController(OperationService service) {
        this.service = service;
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('operations.execute', 'operations.manage')")
    @Operation(summary = "Отметить операцию или сменить код задержки", description = """
            Назначенный техник начинает и завершает операции и сообщает о проблемах.
            Супервайзер снимает проблему, отмечает «Не требуется» и может сменить код задержки отдельно от статуса.
            «Решено» возвращает операцию из problem в in_progress и требует комментарий.
            Для «Не требуется» комментарий необязателен, пропустить можно только необязательную операцию.
            Операции меняются во время обслуживания. Супервайзер может обновить код задержки и на этапе готовности.
            """)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            mediaType = "application/json", schema = @Schema(implementation = OperationRequest.class),
            examples = {
                @ExampleObject(name = "Решено", value = "{\"status\":\"in_progress\",\"comment\":\"Оборудование заменено\"}"),
                @ExampleObject(name = "Не требуется", value = "{\"status\":\"not_required\"}"),
                @ExampleObject(name = "Сменить код задержки", value = "{\"delayCodeId\":7}")
            }))
    @ApiResponse(responseCode = "200", description = "Обновлённая операция и прогресс оборота")
    @ApiResponse(responseCode = "400", description = "VALIDATION_ERROR: неверные поля или неактивный код задержки",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "FORBIDDEN: недостаточно прав или техник не назначен",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "NOT_FOUND: операция не найдена",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409",
            description = "INVALID_TRANSITION, TURNAROUND_NOT_IN_SERVICE или PREDECESSORS_NOT_DONE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422",
            description = "COMMENT_REQUIRED для проблемы, решения или исправления отметки, DELAY_CODE_REQUIRED "
                    + "при задержке больше 10 минут, MANDATORY_OPERATION при пропуске обязательной операции",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public Map<String, Object> update(@PathVariable long id, @Valid @RequestBody OperationRequest request) {
        if (id <= 0) {
            throw ApiException.validation("id", id, "Идентификатор должен быть положительным");
        }
        return service.update(id, request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> invalidJson(HttpMessageNotReadableException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiError.of("VALIDATION_ERROR",
                "Проверьте JSON: допустимы только status, comment и delayCodeId", List.of(), RequestIdFilter.current()));
    }
}
