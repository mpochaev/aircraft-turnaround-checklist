// Вход в систему. Режим берётся с сервера (/api/v1/config):
//   keycloak: страница отправляет пользователя на вход в Keycloak и получает токен;
//   dev:      токен не нужен, сервер считает пользователем sup01 (профиль dev).
let keycloak = null;
let config = null;

export async function initAuth() {
    if (config) {
        return config;
    }
    config = await (await fetch('/api/v1/config')).json();
    if (config.securityMode === 'keycloak') {
        const { default: Keycloak } = await import('/vendor/keycloak.js');
        keycloak = new Keycloak({
            url: config.keycloak.url,
            realm: config.keycloak.realm,
            clientId: config.keycloak.clientId,
        });
        // после смены пароля Keycloak возвращает результат: success, cancelled или error
        keycloak.onActionUpdate = (status, action) => {
            if (action === 'UPDATE_PASSWORD') sessionStorage.setItem('passwordChange', status);
        };
        await keycloak.init({ onLoad: 'login-required', pkceMethod: 'S256', checkLoginIframe: false });
    }
    return config;
}

// Заголовок с токеном для запроса к API. Токен живёт 5 минут, перед запросом продлеваем его.
export async function authHeaders() {
    if (!keycloak) {
        return {};
    }
    try {
        await keycloak.updateToken(30);
    } catch (e) {
        await keycloak.login();
    }
    return { Authorization: `Bearer ${keycloak.token}` };
}

export function logout() {
    if (keycloak) {
        keycloak.logout({ redirectUri: `${location.origin}/` });
    } else {
        location.href = '/';
    }
}

// Смена пароля на нашей странице Keycloak (login-update-password.ftl), после неё пользователь
// возвращается в профиль. Стандартная консоль Keycloak не используется.
export function changePassword() {
    if (keycloak) {
        keycloak.login({ action: 'UPDATE_PASSWORD', redirectUri: `${location.origin}/profile.html` });
        return true;
    }
    return false;
}

export function login() {
    if (keycloak) {
        keycloak.login();
    } else {
        location.reload();
    }
}
