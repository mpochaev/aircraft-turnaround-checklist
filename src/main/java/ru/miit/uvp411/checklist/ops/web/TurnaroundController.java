package ru.miit.uvp411.checklist.ops.web;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ru.miit.uvp411.checklist.ops.internal.OperationService;
import ru.miit.uvp411.checklist.ops.internal.TurnaroundQueries;
import ru.miit.uvp411.checklist.ops.internal.TurnaroundPatchRequest;
import ru.miit.uvp411.checklist.ops.internal.TurnaroundRequest;
import ru.miit.uvp411.checklist.ops.internal.TurnaroundService;
import ru.miit.uvp411.checklist.ops.internal.TurnaroundTransitionRequest;
import ru.miit.uvp411.checklist.ops.internal.TurnaroundTransitions;
import ru.miit.uvp411.checklist.shared.error.ApiError;
import ru.miit.uvp411.checklist.shared.error.ApiException;
import ru.miit.uvp411.checklist.shared.security.CurrentUser;
import ru.miit.uvp411.checklist.shared.web.Paging;

/**
 * Обороты, раздел 7 спецификации API.
 * Чтение списка и карточки оборота.
 */
@RestController
@RequestMapping("/api/v1/turnarounds")
class TurnaroundController {

    private static final int MAX_DAYS = 92;
    private static final Set<String> STATUSES = Set.of("planned", "in_service", "ready", "closed", "cancelled");

    private final TurnaroundQueries queries;
    private final OperationService operationService;
    private final TurnaroundService turnaroundService;
    private final TurnaroundTransitions transitions;

    TurnaroundController(TurnaroundQueries queries, OperationService operationService,
                         TurnaroundService turnaroundService, TurnaroundTransitions transitions) {
        this.queries = queries;
        this.operationService = operationService;
        this.turnaroundService = turnaroundService;
        this.transitions = transitions;
    }

    /**
     * Супервайзер (право turnarounds.read_all) видит все обороты, техник только назначенные ему.
     * Это проверка на уровне данных: право на метод есть у всех, а что вернуть, решает сервер.
     */
    @GetMapping
    @Operation(summary = "Получить список оборотов",
            description = """
                    Возвращает обороты, доступные текущему пользователю: супервайзер видит все, техник только назначенные ему.
                    Фильтры: дата или диапазон до 92 дней, статусы, авиакомпания, борт, тип ВС, номер рейса, диапазон стоянок
                    и только обороты с проблемами или фактическим отставанием. Сортировка: sort (flight, aircraft, stand, technician,
                    sta, std, onBlock, progress, status) и direction (asc или desc), по умолчанию по STA. Список постраничный (page от 1, size 1–100,
                    по умолчанию 1 и 50). Ответ содержит total, summary (problems и delayed; закрытые и отменённые
                    не включаются в delayed), операции и разрешённые для текущего пользователя allowedActions.
                    """)
    @ApiResponse(responseCode = "200", description = "Страница оборотов")
    @ApiResponse(responseCode = "400", description = "Некорректные фильтры",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    Map<String, Object> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) Integer airlineId,
            @RequestParam(required = false) Integer aircraftId,
            @RequestParam(required = false) Integer aircraftTypeId,
            @RequestParam(required = false) String flightNumber,
            @RequestParam(required = false) String standFrom,
            @RequestParam(required = false) String standTo,
            @RequestParam(defaultValue = "false") boolean onlyIssues,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "asc") String direction,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int size) {
        if (sort != null && !TurnaroundQueries.SORT_COLUMNS.containsKey(sort)) {
            throw ApiException.validation("sort", sort,
                    "Сортировка возможна по " + String.join(", ", new java.util.TreeSet<>(TurnaroundQueries.SORT_COLUMNS.keySet())));
        }
        if (!direction.equals("asc") && !direction.equals("desc")) {
            throw ApiException.validation("direction", direction, "Направление сортировки: asc или desc");
        }
        LocalDate[] period = period(dateFrom, dateTo, date);
        validateStatuses(status);
        validatePositive("airlineId", airlineId);
        validatePositive("aircraftId", aircraftId);
        validatePositive("aircraftTypeId", aircraftTypeId);
        if (flightNumber != null && !flightNumber.matches("\\d{1,4}")) {
            throw ApiException.validation("flightNumber", flightNumber, "Номер рейса должен содержать от 1 до 4 цифр");
        }
        if (standFrom != null && standTo != null && standTo.compareTo(standFrom) < 0) {
            throw ApiException.validation("standTo", standTo, "Конец диапазона стоянок раньше начала");
        }

        CurrentUser user = CurrentUser.get();
        String onlyTechnician = user.can("turnarounds.read_all") ? null : user.login();
        Paging paging = Paging.of(page, size);
        TurnaroundQueries.Page result = queries.find(new TurnaroundQueries.Filter(
                period[0], period[1], status, airlineId, aircraftId, aircraftTypeId,
                flightNumber, standFrom, standTo,
                onlyIssues, onlyTechnician), paging, sort, direction.equals("desc"));
        return Map.of("items", result.items().stream().map(item -> withOperationActions(item, user)).toList(),
                "total", result.total(), "summary", result.summary());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('turnarounds.create')")
    @Operation(summary = "Создать оборот",
            description = "Проверяет рейсы, самолёт, стоянку и техника; сохраняет снимок нормативов и план операций.")
    @ApiResponse(responseCode = "201", description = "Оборот и созданный план")
    @ApiResponse(responseCode = "409", description = "Рейс или ресурсы заняты",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ResponseEntity<Map<String, Object>> create(@Valid @RequestBody TurnaroundRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(turnaroundService.create(request));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('turnarounds.manage', 'turnarounds.service')")
    @Operation(summary = "Изменить состояние или техника оборота", description = """
            Постановка ВС (in_service) и отправление (closed) отмечает назначенный техник, право turnarounds.service.
            Готовность (ready) подтверждает супервайзер, право turnarounds.manage, только когда выполнены все
            обязательные операции, иначе 409 MANDATORY_NOT_DONE. Супервайзер также отменяет запланированный оборот
            с причиной и заменяет техника. Доступные пользователю переходы возвращаются в allowedActions.
            """)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            mediaType = "application/json", schema = @Schema(implementation = TurnaroundPatchRequest.class),
            examples = {
                @ExampleObject(name = "Постановка ВС", value = "{\"status\":\"in_service\"}"),
                @ExampleObject(name = "Готовность", value = "{\"status\":\"ready\"}"),
                @ExampleObject(name = "Отправление ВС", value = "{\"status\":\"closed\"}"),
                @ExampleObject(name = "Отмена", value = "{\"status\":\"cancelled\",\"cancelReason\":\"Рейс отменён\"}"),
                @ExampleObject(name = "Замена техника", value = "{\"technicianId\":12}")
            }))
    @ApiResponse(responseCode = "200", description = "Оборот после изменения")
    @ApiResponse(responseCode = "403", description = "Недостаточно прав",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Недопустимый переход или обязательные операции не выполнены (MANDATORY_NOT_DONE)",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "Некорректные поля или причина отмены",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    Map<String, Object> update(@PathVariable long id, @RequestBody TurnaroundPatchRequest request) {
        if (id <= 0) {
            throw ApiException.validation("id", id, "Идентификатор должен быть положительным");
        }
        if (request != null && ("in_service".equals(request.status())
                || "ready".equals(request.status()) || "closed".equals(request.status()))) {
            if (request.cancelReason() != null || request.technicianId() != null) {
                throw ApiException.validation("status", request.status(),
                        "Переход статуса не может содержать другие изменения");
            }
            transitions.update(id, new TurnaroundTransitionRequest(request.status()));
        } else {
            turnaroundService.update(id, request);
        }
        CurrentUser user = CurrentUser.get();
        Map<String, Object> row = queries.row(id).orElseThrow(() -> ApiException.notFound("Оборот"));
        return withOperationActions(row, user);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Получить оборот с операциями и разрешёнными действиями")
    @ApiResponse(responseCode = "200", description = "Оборот с планом, фактом, прогрессом и allowedActions")
    @ApiResponse(responseCode = "404", description = "Оборот не найден",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    Map<String, Object> one(@PathVariable long id) {
        CurrentUser user = CurrentUser.get();
        Map<String, Object> t = queries.byId(id).orElseThrow(() -> ApiException.notFound("Оборот"));
        if (!user.can("turnarounds.read_all") && !user.login().equals(t.get("technicianLogin"))) {
            throw ApiException.notFound("Оборот");   // спецификация 7.5: чужой оборот выглядит как несуществующий
        }
        Map<String, Object> body = new LinkedHashMap<>(t);
        body.put("operations", queries.operations(id).stream()
                .map(operation -> operationService.withAllowedActions(operation, (String) t.get("status"),
                        (String) t.get("technicianLogin"), user))
                .toList());
        body.put("allowedActions", turnaroundAllowedActions(t, user));
        return body;
    }

    private Map<String, Object> withOperationActions(Map<String, Object> source, CurrentUser user) {
        Map<String, Object> row = new LinkedHashMap<>(source);
        String status = (String) row.get("status");
        String technicianLogin = (String) row.get("technicianLogin");
        Object rawOperations = row.get("operations");
        if (!(rawOperations instanceof List<?> operations)) {
            throw new IllegalStateException("Запрос оборота вернул operations не в виде списка");
        }
        row.put("operations", operations.stream().map(operation -> {
            if (!(operation instanceof Map<?, ?> values)) {
                throw new IllegalStateException("Запрос оборота вернул операцию не в виде объекта");
            }
            Map<String, Object> fields = new LinkedHashMap<>();
            values.forEach((key, value) -> {
                if (!(key instanceof String name)) {
                    throw new IllegalStateException("Запрос оборота вернул поле операции без строкового имени");
                }
                fields.put(name, value);
            });
            return operationService.withAllowedActions(fields, status, technicianLogin, user);
        }).toList());
        row.put("allowedActions", turnaroundAllowedActions(row, user));
        row.remove("technicianLogin");
        return row;
    }

    private List<String> turnaroundAllowedActions(Map<String, Object> turnaround, CurrentUser user) {
        int done = number(turnaround.get("mandatoryDone"));
        int total = number(turnaround.get("mandatoryTotal"));
        if (turnaround.get("progress") instanceof Map<?, ?> progress) {
            done = number(progress.get("done"));
            total = number(progress.get("total"));
        }
        List<String> actions = new ArrayList<>(TurnaroundService.allowedActions(
                (String) turnaround.get("status"), user));
        Map<String, Object> transitionView = new LinkedHashMap<>(turnaround);
        transitionView.put("mandatoryDone", done);
        transitionView.put("mandatoryTotal", total);
        for (String action : transitions.allowedActions(transitionView, user)) {
            if (!actions.contains(action)) {
                actions.add(action);
            }
        }
        return List.copyOf(actions);
    }

    private static int number(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static LocalDate[] period(LocalDate dateFrom, LocalDate dateTo, LocalDate date) {
        if (date != null && (dateFrom != null || dateTo != null)) {
            throw ApiException.validation("date", date, "Используйте date или dateFrom/dateTo, но не оба варианта");
        }
        if (date != null) {
            return new LocalDate[]{date, date};
        }
        if (dateFrom == null && dateTo == null) {
            LocalDate today = LocalDate.now();
            return new LocalDate[]{today, today};
        }
        if (dateFrom == null || dateTo == null) {
            String missing = dateFrom == null ? "dateFrom" : "dateTo";
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Укажите обе границы периода",
                    List.of(new ApiError.Detail(missing, null, "обязательное поле")));
        }
        if (dateTo.isBefore(dateFrom)) {
            throw ApiException.validation("dateTo", dateTo, "Конец периода раньше начала");
        }
        if (ChronoUnit.DAYS.between(dateFrom, dateTo) + 1 > MAX_DAYS) {
            throw ApiException.validation("dateTo", dateTo, "Период больше 92 дней");
        }
        return new LocalDate[]{dateFrom, dateTo};
    }

    private static void validateStatuses(List<String> statuses) {
        if (statuses != null && (statuses.isEmpty() || statuses.stream().anyMatch(s -> !STATUSES.contains(s)))) {
            throw ApiException.validation("status", statuses, "Список содержит неизвестный статус оборота");
        }
    }

    private static void validatePositive(String field, Integer value) {
        if (value != null && value <= 0) {
            throw ApiException.validation(field, value, "Идентификатор должен быть положительным");
        }
    }
}
