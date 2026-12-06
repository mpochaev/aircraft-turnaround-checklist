// Форматы и подписи. Время на экранах: ЧЧ:ММ, дата: ДД.ММ.ГГГГ, всё в местном времени базового аэропорта.

export function time(iso) {
    return iso ? iso.substring(11, 16) : '';
}

export function date(iso) {
    if (!iso) {
        return '';
    }
    const [y, m, d] = iso.substring(0, 10).split('-');
    return `${d}.${m}.${y}`;
}

export function today() {
    const d = new Date();
    const pad = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

// Дата и время в формате API (YYYY-MM-DDTHH:MM:SS) по часам компьютера, без часового пояса.
export function localIso(d = new Date()) {
    const pad = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

export function minutesBetween(fromIso, toIso) {
    return Math.round((new Date(toIso) - new Date(fromIso)) / 60000);
}

export const TURNAROUND_STATUS = {
    planned: 'Запланирован',
    in_service: 'Обслуживание',
    ready: 'Готов к вылету',
    closed: 'Закрыт',
    cancelled: 'Отменён',
};

export const OPERATION_STATUS = {
    not_started: 'Не начата',
    in_progress: 'В работе',
    problem: 'Проблема',
    done: 'Выполнена',
    not_required: 'Не требуется',
};

// Отставание операции в секундах (ФТ-35): невыполненная считается по текущему времени,
// выполненная по времени окончания. Считаем в секундах, чтобы цвет менялся сразу, а не через минуту.
export function lagSeconds(op, nowIso) {
    if (op.status === 'not_required' || !op.plannedEnd) {
        return 0;
    }
    const end = op.status === 'done' ? op.actualEnd : nowIso;
    return end ? Math.max(0, (new Date(end) - new Date(op.plannedEnd)) / 1000) : 0;
}

// Отставание для подписи «+N мин»: неполная минута считается за минуту.
export function lagMinutes(op, nowIso) {
    return Math.ceil(lagSeconds(op, nowIso) / 60);
}

// Прошло минут с начала операции (для «17 / 20»).
export function elapsedMinutes(op, nowIso) {
    if (!op.actualStart) {
        return 0;
    }
    return Math.max(0, Math.floor((new Date(op.actualEnd || nowIso) - new Date(op.actualStart)) / 60000));
}

// Класс цвета ячейки операции по таблице 3 ЧТЗ: статус и отставание.
export function operationClass(op, nowIso) {
    if (op.status === 'problem' || op.status === 'not_required') {
        return `st-${op.status}`;
    }
    const lag = lagSeconds(op, nowIso);
    if (lag > 600) {
        return 'st-late_critical';
    }
    if (lag > 0) {
        return 'st-late';
    }
    return `st-${op.status}`;
}

export function escapeHtml(s) {
    return String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}
