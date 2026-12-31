/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import Login.User;

/**
 * Права доступа к журналу — по тем же правилам, что и остальные страницы
 * портала (сессия "loginuser"): просмотр — уровень допуска <= 10,
 * действия администратора (очистка, перестройка) — уровень <= 1.
 */
public final class OpLogAccess {

    /** Максимальный уровень допуска для просмотра (как у sync.jsp, w2200.jsp и др.). */
    public static final int VIEW_MAX_LEVEL = 10;
    /** Максимальный уровень допуска администратора (как «syncAdmin» в sync.jsp). */
    public static final int ADMIN_MAX_LEVEL = 1;

    private OpLogAccess() {
    }

    /** Пользователь вошёл (сессия содержит имя пользователя). */
    public static boolean isLogged(User u) {
        return u != null && u.getName() != null;
    }

    public static boolean canView(User u) {
        return isLogged(u) && u.getAccessLevel() <= VIEW_MAX_LEVEL;
    }

    public static boolean canAdmin(User u) {
        return isLogged(u) && u.getAccessLevel() <= ADMIN_MAX_LEVEL;
    }
}
