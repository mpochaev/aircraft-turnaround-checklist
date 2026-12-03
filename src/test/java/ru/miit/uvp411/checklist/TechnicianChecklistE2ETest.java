package ru.miit.uvp411.checklist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Tag("e2e")
@EnabledIfSystemProperty(named = "playwright.e2e", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
class TechnicianChecklistE2ETest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    static {
        POSTGRES.start();
    }

    private static final List<String> OPERATIONS = List.of(
            "STAIRS", "DEBOARD", "UNLOAD", "INSPECT", "WATER", "FUEL",
            "CLEAN", "CATERING", "LOAD", "BOARD", "DEICE", "CLOSE");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbc;

    private long turnaroundId;
    private long stairsId;
    private long deiceId;
    private long unloadId;

    @BeforeEach
    void createTurnaround() {
        TestData data = new TestData(jdbc);
        data.users();
        LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
        LocalDateTime arrival = LocalDate.now().atTime(12, 0);
        turnaroundId = data.turnaround("RA-73725", "planned", arrival, arrival.plusMinutes(90), null, null, null);
        for (int i = 0; i < OPERATIONS.size(); i++) {
            String code = OPERATIONS.get(i);
            boolean target = code.equals("STAIRS");
            boolean optional = code.equals("DEICE");
            LocalDateTime start = target ? now.minusMinutes(1) : now.minusHours(3).plusMinutes(i * 5L);
            LocalDateTime end = target ? now.plusMinutes(20) : start.plusMinutes(20);
            long operationId = data.operation(turnaroundId, code,
                    target || optional ? "not_started" : "done",
                    start, end, target || optional ? null : end, null);
            if (target) {
                stairsId = operationId;
            } else if (optional) {
                deiceId = operationId;
            } else if (code.equals("UNLOAD")) {
                unloadId = operationId;
            }
        }
    }

    @Test
    void technicianAndSupervisorCompleteTurnaroundThroughTheirScreens() {
        try (Playwright playwright = Playwright.create();
             Browser browser = playwright.chromium().launch()) {
            BrowserContext technician = browser.newContext(new Browser.NewContextOptions()
                    .setViewportSize(1024, 768)
                    .setExtraHTTPHeaders(Map.of("X-Dev-User", "tech07", "X-Dev-Roles", "technician")));
            BrowserContext supervisor = browser.newContext(new Browser.NewContextOptions()
                    .setViewportSize(1024, 768)
                    .setExtraHTTPHeaders(Map.of("X-Dev-User", "sup01", "X-Dev-Roles", "supervisor")));
            try {
                Page technicianPage = technician.newPage();
                technicianPage.navigate(url("/technician/checklist.html?id=" + turnaroundId));
                technicianPage.waitForFunction("() => !document.querySelector('#onBlock').disabled");
                double bodyFont = ((Number) technicianPage.evaluate(
                        "() => parseFloat(getComputedStyle(document.body).fontSize)")).doubleValue();
                assertThat(bodyFont).isGreaterThanOrEqualTo(16.0);
                assertThat(technicianPage.locator("#onBlock").boundingBox().height).isGreaterThanOrEqualTo(48.0);
                String localTime = (String) technicianPage.evaluate(
                        "async () => (await import('/js/format.js')).localIso()");
                assertThat(localTime).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}");
                assertThat(((Number) technicianPage.evaluate(
                        "() => performance.getEntriesByName('checklist-render').length")).intValue()).isGreaterThan(0);
                String unloadIdValue = String.valueOf(unloadId);
                technicianPage.evaluate(
                        "id => { window.unchangedChecklistRow = document.querySelector(\"tr[data-op-id='\" + id + \"']\"); }",
                        unloadIdValue);
                clickAndConfirm(technicianPage.locator("#onBlock"), technicianPage, "Постановка ВС");

                Locator stairs = technicianPage.locator("tr[data-op-id='" + stairsId + "']");
                stairs.locator("button[data-action='start']").click();
                assertThat(stairs.locator("button[data-action='start']").isDisabled()).isTrue();
                technicianPage.locator("dialog button[value='cancel']").click();
                technicianPage.waitForFunction(
                        "() => !document.querySelector(\"tr[data-op-id='" + stairsId + "'] button[data-action='start']\").disabled");
                assertThat(stairs.locator("button[data-action='start']").isDisabled()).isFalse();
                stairs.locator("button[data-action='start']").click();
                confirmDialog(technicianPage, "Начать");
                assertThat((Boolean) technicianPage.evaluate(
                        "id => window.unchangedChecklistRow === document.querySelector(\"tr[data-op-id='\" + id + \"']\")",
                        unloadIdValue)).isTrue();
                stairs.locator("button[data-action='problem']").click();
                technicianPage.locator("dialog textarea[name='comment']").fill("Повреждение трапа");
                technicianPage.locator("dialog button[value='ok']").click();
                stairs.locator(".cl-comment").waitFor();
                assertThat(stairs.locator(".cl-comment").innerText()).contains("Повреждение трапа");

                Page supervisorPage = supervisor.newPage();
                supervisorPage.navigate(url("/supervisor/turnarounds.html"));
                supervisorPage.locator("input[name='dateFrom']").fill(LocalDate.now().toString());
                supervisorPage.locator("input[name='dateTo']").fill(LocalDate.now().toString());
                supervisorPage.locator("select[name='status']").selectOption("in_service");
                Locator turnaround = supervisorPage.locator("tr[data-id='" + turnaroundId + "']");
                turnaround.waitFor();
                Locator supervisorStairs = supervisorPage.locator("td[data-operation-id='" + stairsId + "']");
                supervisorPage.waitForFunction("() => document.querySelector(\"td[data-operation-id='" + stairsId
                        + "']\")?.getAttribute('data-tip').includes('Проблема')");
                assertThat(supervisorStairs.getAttribute("data-tip")).contains("Проблема");
                // ФТ-34: «Не требуется» отмечает супервайзер в окне ячейки
                supervisorPage.locator("td[data-operation-id='" + deiceId + "']").click();
                Locator notRequired = supervisorPage.locator("dialog button[data-action='not_required']");
                notRequired.waitFor();
                notRequired.click();
                confirmDialog(supervisorPage, "Подтвердить");
                Locator deice = technicianPage.locator("tr[data-op-id='" + deiceId + "']");
                technicianPage.waitForFunction("() => document.querySelector(\"tr[data-op-id='" + deiceId
                        + "'] .cl-status\")?.textContent.trim() === 'Не требуется'",
                        null, new Page.WaitForFunctionOptions().setTimeout(20_000));
                assertThat(deice.locator(".cl-status").innerText()).isEqualTo("Не требуется");

                supervisorStairs.click();
                Locator operationDialog = supervisorPage.locator("dialog").last();
                operationDialog.waitFor();
                assertThat(operationDialog.innerText()).contains("Решено");
                Locator resolve = supervisorPage.locator("button[data-action='resolve']");
                resolve.waitFor();
                resolve.click();
                supervisorPage.locator("dialog textarea[name='comment']").fill("Заменили трап, исправность подтверждена");
                supervisorPage.locator("dialog button[value='ok']").click();
                confirmDialog(supervisorPage, "Решено");

                Locator reaction = technicianPage.locator("tr[data-op-id='" + stairsId + "'] .cl-reaction");
                reaction.waitFor(new Locator.WaitForOptions().setTimeout(20_000));
                assertThat(reaction.innerText()).contains("Заменили трап, исправность подтверждена");

                stairs.locator("button[data-action='finish']").click();
                confirmDialog(technicianPage, "Завершить");
                technicianPage.waitForFunction("() => document.querySelector(\"dialog select[name='delayCodeId']\")"
                        + " || document.querySelector(\"tr[data-op-id='" + stairsId
                        + "'] .cl-status\")?.textContent.trim() === 'Выполнена'");
                Locator delayCode = technicianPage.locator("dialog select[name='delayCodeId']");
                if (delayCode.count() > 0) {
                    delayCode.selectOption(delayCode.locator("option").nth(1).getAttribute("value"));
                    confirmDialog(technicianPage, "Завершить");
                }
                stairs.getByText("Выполнена").waitFor();
                assertThat(stairs.locator(".cl-status").innerText()).isEqualTo("Выполнена");
                // ФТ-38: готовность подтверждает супервайзер
                supervisorPage.locator("select[name='status']").selectOption("in_service");
                Locator ready = turnaround.locator("button[data-action='ready']:not([disabled])");
                ready.waitFor(new Locator.WaitForOptions().setTimeout(20_000));
                ready.click();
                confirmDialog(supervisorPage, "Подтвердить");

                // ФТ-39: отправление отмечает техник
                technicianPage.waitForFunction("() => !document.querySelector('#offBlock').disabled",
                        null, new Page.WaitForFunctionOptions().setTimeout(20_000));
                clickAndConfirm(technicianPage.locator("#offBlock"), technicianPage, "Отправление ВС");
                supervisorPage.locator("select[name='status']").selectOption("closed");
                turnaround.getByText("Закрыт").waitFor();
            } finally {
                technician.close();
                supervisor.close();
            }
        }
    }

    private void clickAndConfirm(Locator button, Page page, String confirmation) {
        button.click();
        confirmDialog(page, confirmation);
    }

    private static void confirmDialog(Page page, String confirmation) {
        Locator button = page.locator("dialog button[value='ok']").last();
        assertThat(button.innerText()).isEqualTo(confirmation);
        button.click();
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
