import { escapeHtml, time, OPERATION_STATUS } from '../js/format.js';
import { renderActionButtons } from '../js/actions.js';

function showDialog(dialog) {
    return new Promise((resolve) => {
        dialog.addEventListener('close', () => {
            dialog.remove();
            resolve(dialog.result || null);
        }, { once: true });
        document.body.append(dialog);
        dialog.showModal();
    });
}

export function operationDialog(operation, turnaround, delayCodes = []) {
    const actions = operation.allowedActions || [];
    const actionButtons = renderActionButtons(actions.filter((action) => action !== 'delay_code'), {
        attrs: 'data-operation-action',
    });
    const delayCodePicker = actions.includes('delay_code') ? `
        <label class="field">
            <span>Код задержки</span>
            <select class="select" name="delayCodeId">
                <option value="">Выберите код</option>
                ${delayCodes.map((code) => `<option value="${code.id}" ${code.id === (operation.delayCode?.id ?? operation.defaultDelayCodeId) ? 'selected' : ''}>
                    ${escapeHtml(code.code)} ${escapeHtml(code.name || '')}
                </option>`).join('')}
            </select>
        </label>
        ${delayCodes.length
            ? '<button type="button" class="btn" data-action="delay_code">Сохранить код</button>'
            : '<p class="muted">Нет активных кодов задержки</p>'}` : '';
    const dialog = document.createElement('dialog');
    dialog.className = 'dialog';
    dialog.innerHTML = `
        <h2>${escapeHtml(operation.name || operation.operationCode)}</h2>
        <dl class="details-list">
            <dt>Статус</dt><dd>${escapeHtml(OPERATION_STATUS[operation.status] || operation.status)}</dd>
            <dt>План</dt><dd>${escapeHtml(time(operation.plannedStart) || '—')} – ${escapeHtml(time(operation.plannedEnd) || '—')}</dd>
            <dt>Начало</dt><dd>${escapeHtml(time(operation.actualStart) || '—')}</dd>
            <dt>Завершение</dt><dd>${escapeHtml(time(operation.actualEnd) || '—')}</dd>
            <dt>Техник</dt><dd>${escapeHtml(operation.executor?.shortName || turnaround.technician?.shortName || '—')}</dd>
            <dt>Код задержки</dt><dd>${escapeHtml(operation.delayCode ? `${operation.delayCode.code} ${operation.delayCode.name}` : 'нет')}</dd>
            <dt>Комментарий</dt><dd>${escapeHtml(operation.comment || '—')}</dd>
        </dl>
        ${delayCodePicker}
        <div class="actions">${actionButtons}</div>
        <div class="actions"><button type="button" class="btn" data-action="close">Закрыть</button></div>`;
    dialog.addEventListener('click', (event) => {
        const button = event.target.closest('button[data-action]');
        if (!button) {
            return;
        }
        if (button.dataset.action === 'close') {
            dialog.close();
            return;
        }
        if (button.dataset.action === 'delay_code') {
            const select = dialog.querySelector('select[name="delayCodeId"]');
            if (!select.value) {
                const field = select.closest('.field');
                field.classList.add('invalid');
                if (!field.querySelector('.field-error')) {
                    const error = document.createElement('span');
                    error.className = 'field-error';
                    error.textContent = 'Выберите код задержки';
                    field.append(error);
                }
                return;
            }
            dialog.result = { action: 'delay_code', delayCodeId: Number(select.value) };
        } else {
            dialog.result = { action: button.dataset.action };
        }
        dialog.close();
    });
    return showDialog(dialog);
}

export function technicianDialog(technicians, currentTechnicianId) {
    const dialog = document.createElement('dialog');
    dialog.className = 'dialog';
    dialog.innerHTML = `
        <h2>Замена техника</h2>
        <label class="field">
            <span>Техник</span>
            <select class="select" name="technicianId" required>
                <option value="">Выберите техника</option>
                ${technicians.map((technician) => {
                    const label = technician.shortName
                        || [technician.lastName, technician.firstName].filter(Boolean).join(' ')
                        || technician.login;
                    return `<option value="${technician.id}" ${technician.id === currentTechnicianId ? 'selected' : ''}>
                        ${escapeHtml(label)}${technician.login ? ` · ${escapeHtml(technician.login)}` : ''}
                    </option>`;
                }).join('')}
            </select>
        </label>
        <div class="actions">
            <button type="button" class="btn" data-action="cancel">Отмена</button>
            <button type="button" class="btn btn-primary" data-action="save">Заменить</button>
        </div>`;
    dialog.addEventListener('click', (event) => {
        const button = event.target.closest('button[data-action]');
        if (!button) {
            return;
        }
        if (button.dataset.action === 'save') {
            const select = dialog.querySelector('select[name="technicianId"]');
            if (!select.value) {
                const field = select.closest('.field');
                field.classList.add('invalid');
                if (!field.querySelector('.field-error')) {
                    const error = document.createElement('span');
                    error.className = 'field-error';
                    error.textContent = 'Выберите техника';
                    field.append(error);
                }
                return;
            }
            dialog.result = Number(select.value);
        }
        dialog.close();
    });
    return showDialog(dialog);
}
