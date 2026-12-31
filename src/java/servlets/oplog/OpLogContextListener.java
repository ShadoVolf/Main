/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import javax.servlet.ServletContext;
import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;

/**
 * Запуск и остановка локального журнала вместе с веб-приложением.
 *
 * При старте: читает настройки (context-param OpLog.* в web.xml, системные
 * свойства npk2.oplog.*), открывает базу SQLite в каталоге OpLog.dir
 * (по умолчанию ${catalina.base}/oplog/oplog.db) и включает перехват stderr.
 *
 * При остановке: останавливает поток-писатель, сбрасывает остатки очереди в
 * базу (до 5 секунд) и закрывает соединение — при повторном развёртывании
 * потоки и соединения не остаются в старом загрузчике классов.
 */
public final class OpLogContextListener implements ServletContextListener {

    /** Время на сброс очереди при остановке, мс. */
    static final long STOP_TIMEOUT_MS = 5000L;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        ServletContext ctx = sce.getServletContext();
        OpLogConfig cfg;
        try {
            cfg = OpLogConfig.from(ctx);
        } catch (Throwable ex) {
            cfg = OpLogConfig.defaults();
            cfg.enabled = false;
        }
        OpLog.start(cfg, ctx);
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        try {
            OpLog.get().stop(STOP_TIMEOUT_MS);
        } catch (Throwable ex) {
            // остановка не должна мешать контейнеру
        }
    }
}
