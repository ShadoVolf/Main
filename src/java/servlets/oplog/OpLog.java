/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.io.File;
import java.io.PrintStream;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.servlet.RequestDispatcher;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

/**
 * Локальный журнал операций и ошибок портала (SQLite).
 *
 * КАК РАБОТАЕТ
 *  - События (HTTP-запросы, исключения, действия) складываются в ограниченную
 *    очередь в памяти; запись в базу делает ОДИН фоновый поток-писатель
 *    пакетами. Потоки запросов никогда не ждут диска и не блокируются на
 *    SQLite: в худшем случае событие отбрасывается и учитывается счётчиком
 *    dropped (виден на странице журнала).
 *  - Очередь ограничена (queueSize), поля события обрезаны до пределов из
 *    настроек, поэтому память под журнал ограничена при любом потоке событий.
 *    Если база недоступна, новые INFO-события отбрасываются до восстановления
 *    записи (режим degraded) — очередь не копит данные на неисправной базе.
 *  - Обслуживание (раз в maintenanceIntervalMs): удаление записей старше
 *    retentionDays и сверх maxRows, контрольная точка WAL.
 *  - При остановке приложения (ServletContextListener) поток останавливается,
 *    соединение закрывается, перехват System.err снимается — утечек классов
 *    и потоков при повторном развёртывании нет.
 *  - Любая ошибка самого журнала перехватывается и печатается в исходный
 *    stderr; работу портала журнал не ломает.
 *
 * Использование в коде:
 * <pre>
 *   OpLog.get().info(OpLogEvent.TYPE_APP, "SyncFiles", "upload", "загружен файл ...");
 *   OpLog.get().error("SaveData", "save", "не удалось сохранить", ex);
 * </pre>
 * Если журнал не запущен, методы ничего не делают и не бросают исключений.
 */
public final class OpLog {

    public static final String VERSION = "1.0";
    static final String WRITER_THREAD_NAME = "oplog-writer";
    /** Время, которое стек исключения из stderr может «дозревать» до записи. */
    static final long PENDING_TRACE_MAX_AGE_MS = 400L;

    /** Текущий экземпляр (запущенный или «пустой» — когда журнал выключен). */
    private static volatile OpLog current = new OpLog(null, null, null);

    private final OpLogConfig cfg;      // null - журнал отключён
    private final OpLogStore store;     // null - журнал отключён
    private final PrintStream diag;     // исходный System.err (никогда не перехватывается)
    private final ServletContext context;
    private final ArrayBlockingQueue<OpLogEvent> queue;
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile long startedMs = 0L;
    private volatile long lastWriteMs = 0L;
    private volatile long maintenanceCount = 0L;
    private volatile boolean degraded = false;
    private volatile String lastError = null;
    private volatile String startError = null;
    private volatile StderrTap tap;
    private volatile Thread writerThread;
    private final Object lifecycle = new Object();

    /** Экземпляр без хранилища (журнал отключён). */
    private OpLog(OpLogConfig cfg, OpLogStore store, ServletContext ctx) {
        this.cfg = cfg;
        this.store = store;
        this.diag = System.err;
        this.context = ctx;
        this.queue = new ArrayBlockingQueue<OpLogEvent>(16);
    }

    /** Экземпляр с хранилищем. */
    private OpLog(OpLogConfig cfg, OpLogStore store, ServletContext ctx, PrintStream diag) {
        this.cfg = cfg;
        this.store = store;
        this.diag = diag;
        this.context = ctx;
        this.queue = new ArrayBlockingQueue<OpLogEvent>(cfg.queueSize);
    }

    /** Текущий экземпляр журнала (никогда не null). */
    public static OpLog get() {
        return current;
    }

    /** true, если журнал запущен и пишет в базу. */
    public boolean isActive() {
        return store != null && running.get();
    }

    /** Конфигурация (null, если журнал отключён). */
    public OpLogConfig getConfig() {
        return cfg;
    }

    /** Файл базы журнала или null. */
    public File getDbFile() {
        return store == null ? null : store.getDbFile();
    }

    /** Хранилище для запросов страницы просмотра (null, если журнал отключён). */
    OpLogStore getStore() {
        return store;
    }

    public long getWritten() {
        return written.get();
    }

    public long getDropped() {
        return dropped.get();
    }

    public long getFailed() {
        return failed.get();
    }

    public int getQueueSize() {
        return queue.size();
    }

    public boolean isDegraded() {
        return degraded;
    }

    public String getLastError() {
        return lastError;
    }

    public String getStartError() {
        return startError;
    }

    public long getStartedMs() {
        return startedMs;
    }

    public long getLastWriteMs() {
        return lastWriteMs;
    }

    public long getMaintenanceCount() {
        return maintenanceCount;
    }

    /**
     * Запускает журнал. При любой ошибке (нет драйвера, каталог недоступен и т.п.)
     * портал продолжает работать с отключённым журналом; причина — в stderr
     * и в поле startError (видна на странице журнала).
     *
     * @return запущенный экземпляр (или «пустой», если запуск не удался)
     */
    public static OpLog start(OpLogConfig cfg, ServletContext ctx) {
        OpLog previous = current;
        if (previous != null && previous.isActive()) {
            previous.stop(3000L);
        }
        PrintStream diag = System.err;
        if (cfg == null || !cfg.enabled) {
            current = new OpLog(null, null, ctx);
            return current;
        }
        OpLogStore store = new OpLogStore(cfg.dbFile(), cfg);
        try {
            store.open();
        } catch (Throwable ex) {
            try {
                store.close();
            } catch (Throwable ignored) {
                // исходная ошибка важнее
            }
            OpLog off = new OpLog(null, null, ctx);
            off.startError = "Журнал не запущен: " + ex;
            diag.println("[OpLog] " + off.startError);
            current = off;
            return off;
        }
        final OpLog log = new OpLog(cfg, store, ctx, diag);
        synchronized (log.lifecycle) {
            current = log;
            log.startedMs = System.currentTimeMillis();
            log.running.set(true);
            log.writerThread = new Thread(new Runnable() {
                public void run() {
                    log.writerLoop();
                }
            }, WRITER_THREAD_NAME);
            log.writerThread.setDaemon(true);
            log.writerThread.start();
            if (cfg.tapStderr) {
                log.tap = StderrTap.install(log);
            }
        }
        String info = "Журнал запущен: база " + cfg.dbFile()
                + (store.exists() ? "" : " (создана)") + ", maxRows=" + cfg.maxRows
                + ", retentionDays=" + cfg.retentionDays + ", queue=" + cfg.queueSize;
        log.event(OpLogEvent.LEVEL_INFO, OpLogEvent.TYPE_SYSTEM, "OpLog", "start", info, null);
        if (cfg.verbose) {
            diag.println("[OpLog] " + info);
        }
        return log;
    }

    /**
     * Останавливает журнал: событие «stop», сброс остатков очереди в базу
     * (в пределах timeoutMs), закрытие соединения, снятие перехвата stderr.
     */
    public void stop(long timeoutMs) {
        Thread w;
        synchronized (lifecycle) {
            if (store == null || !running.get()) {
                return;
            }
            // событие остановки должно попасть в очередь, пока писатель работает
            event(OpLogEvent.LEVEL_INFO, OpLogEvent.TYPE_SYSTEM, "OpLog", "stop",
                    "записано " + written.get() + ", отброшено " + dropped.get() + ", с ошибкой " + failed.get(), null);
            StderrTap t = tap;
            if (t != null) {
                // перехват снимается первым: дальше stderr идёт как раньше
                t.uninstall();
                tap = null;
            }
            running.set(false);
            w = writerThread;
        }
        if (w != null && w != Thread.currentThread()) {
            w.interrupt();
            try {
                w.join(Math.max(0L, timeoutMs));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (lifecycle) {
            store.close();
        }
        if (current == this) {
            current = new OpLog(null, null, context);
        }
    }

    /** Тело потока-писателя. */
    void writerLoop() {
        List<OpLogEvent> batch = new ArrayList<OpLogEvent>(Math.max(16, cfg.maxBatch));
        long lastMaintenance = System.currentTimeMillis();
        long stopDeadline = 0L;
        while (true) {
            boolean stopping = !running.get();
            if (stopping && stopDeadline == 0L) {
                stopDeadline = System.currentTimeMillis() + 5000L;
            }
            if (queue.isEmpty()) {
                StderrTap t = tap;
                if (t != null) {
                    t.flushPendingIfOlderThan(PENDING_TRACE_MAX_AGE_MS);
                }
                if (stopping || Thread.currentThread().isInterrupted()) {
                    break;
                }
            }
            batch.clear();
            try {
                OpLogEvent first = queue.poll(cfg.flushIntervalMs, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                }
                if (queue.size() > 0) {
                    queue.drainTo(batch, cfg.maxBatch - batch.size());
                }
            } catch (InterruptedException ex) {
                // остановка: разобрать остатки очереди и выйти
                Thread.currentThread().interrupt();
                queue.drainTo(batch, cfg.maxBatch);
            }
            if (!batch.isEmpty()) {
                writeBatch(batch);
            }
            long now = System.currentTimeMillis();
            if (stopping && (queue.isEmpty() || now > stopDeadline)) {
                // остаток (если база не принимает записи) теряется при остановке — это учтено счётчиком failed
                if (!queue.isEmpty()) {
                    long left = queue.size();
                    queue.clear();
                    failed.addAndGet(left);
                }
                break;
            }
            if (now - lastMaintenance >= cfg.maintenanceIntervalMs) {
                lastMaintenance = now;
                runMaintenance(now);
            }
        }
        StderrTap t = tap;
        if (t != null) {
            t.flushPending();
        }
    }

    private void writeBatch(List<OpLogEvent> batch) {
        try {
            store.insert(batch);
            written.addAndGet(batch.size());
            lastWriteMs = System.currentTimeMillis();
            if (degraded) {
                degraded = false;
                diag.println("[OpLog] запись в базу журнала восстановлена");
            }
        } catch (Throwable ex) {
            long n = failed.addAndGet(batch.size());
            boolean first = !degraded;
            degraded = true;
            lastError = String.valueOf(ex);
            if (first) {
                diag.println("[OpLog] ошибка записи в базу журнала (" + n + " событий потеряно): " + ex);
            }
            // пауза перед следующей попыткой: не крутить цикл на неисправной базе
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void runMaintenance(long now) {
        try {
            long[] r = store.runMaintenance(now);
            maintenanceCount++;
            if (r[0] > 0 || r[1] > 0) {
                event(OpLogEvent.LEVEL_INFO, OpLogEvent.TYPE_SYSTEM, "OpLog", "maintenance",
                        "удалено по возрасту " + r[0] + ", по пределу строк " + r[1]
                        + " (всего " + store.countAll() + ")", null);
            }
        } catch (Throwable ex) {
            lastError = String.valueOf(ex);
            diag.println("[OpLog] ошибка обслуживания журнала: " + ex);
        }
    }

    // ------------------------------------------------------------------ events

    /** Информационное событие (возвращает true, если принято в очередь). */
    public boolean info(String type, String source, String action, String message) {
        return event(OpLogEvent.LEVEL_INFO, type, source, action, message, null);
    }

    /** Предупреждение. */
    public void warn(String type, String source, String action, String message) {
        event(OpLogEvent.LEVEL_WARN, type, source, action, message, null);
    }

    /** Предупреждение с исключением. */
    public void warn(String type, String source, String action, String message, Throwable error) {
        event(OpLogEvent.LEVEL_WARN, type, source, action, message, error);
    }

    /** Ошибка с исключением. */
    public void error(String type, String source, String action, String message, Throwable error) {
        event(OpLogEvent.LEVEL_ERROR, type, source, action, message, error);
    }

    /** Ошибка с исключением, тип ERROR. */
    public void error(String source, String action, String message, Throwable error) {
        event(OpLogEvent.LEVEL_ERROR, OpLogEvent.TYPE_ERROR, source, action, message, error);
    }

    /**
     * Основной метод журналирования. Никогда не бросает исключений и не блокирует
     * вызывающий поток (кроме короткой блокировки очереди).
     *
     * @return true, если событие принято в очередь
     */
    public boolean event(String level, String type, String source, String action,
                         String message, Throwable error) {
        return event(level, type, source, action, null, null, message, error);
    }

    /** Событие с пользователем и адресом (для действий, изменений, безопасности). */
    public boolean event(String level, String type, String source, String action,
                         String user, String ip, String message, Throwable error) {
        try {
            OpLogEvent e = new OpLogEvent(System.currentTimeMillis(), level, type, source, action, 0, 0L,
                    user, ip, message, OpLogEvent.stackTrace(error));
            return enqueue(e);
        } catch (Throwable ex) {
            return false;
        }
    }

    /** Событие с исключением без текста (используется, например, в перехвате stderr). */
    public boolean event(OpLogEvent e) {
        return enqueue(e);
    }

    /**
     * Кладёт событие в очередь с обрезкой полей. При переполнении:
     * INFO/REQUEST отбрасывается; ошибки/предупреждения вытесняют самое старое
     * событие из очереди. В режиме degraded INFO-события не принимаются.
     */
    boolean enqueue(OpLogEvent raw) {
        if (raw == null || store == null) {
            return false;
        }
        if (!running.get()) {
            return false;
        }
        boolean lowPriority = OpLogEvent.LEVEL_INFO.equals(raw.level);
        if (degraded && lowPriority) {
            dropped.incrementAndGet();
            return false;
        }
        OpLogEvent e = normalize(raw);
        if (queue.offer(e)) {
            return true;
        }
        if (lowPriority) {
            dropped.incrementAndGet();
            return false;
        }
        // важное событие: вытесняем самое старое из очереди
        OpLogEvent evicted = queue.poll();
        if (evicted != null) {
            dropped.incrementAndGet();
        }
        if (queue.offer(e)) {
            return true;
        }
        dropped.incrementAndGet();
        return false;
    }

    private OpLogEvent normalize(OpLogEvent e) {
        if (cfg == null) {
            return e;
        }
        String level = OpLogConfig.limit(e.level, 8);
        if (!OpLogEvent.LEVEL_INFO.equals(level) && !OpLogEvent.LEVEL_WARN.equals(level)
                && !OpLogEvent.LEVEL_ERROR.equals(level)) {
            level = OpLogEvent.LEVEL_INFO;
        }
        return new OpLogEvent(e.ts, level,
                cut(OpLogConfig.limit(e.type, cfg.maxTypeChars), OpLogEvent.TYPE_APP),
                cut(OpLogConfig.limit(e.source, cfg.maxSourceChars), "unknown"),
                cut(OpLogConfig.limit(e.action, cfg.maxActionChars), ""),
                e.status, e.durationMs,
                OpLogConfig.limit(e.user, cfg.maxUserChars),
                OpLogConfig.limit(e.ip, cfg.maxIpChars),
                OpLogConfig.limit(e.message, cfg.maxMessageChars),
                OpLogConfig.limitMultiline(e.error, cfg.maxErrorChars));
    }

    private static String cut(String s, String def) {
        return s == null || s.length() == 0 ? def : s;
    }

    /** Перехват System.err (устанавливается при запуске, если включён). */
    StderrTap getTap() {
        return tap;
    }

    /**
     * Ждёт, пока очередь будет записана (для тестов и остановки).
     *
     * @return true, если всё записано (или журнал неактивен)
     */
    public boolean flush(long timeoutMs) throws InterruptedException {
        if (store == null) {
            return true;
        }
        StderrTap t = tap;
        if (t != null) {
            t.flushPending();
        }
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (queue.size() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(5L);
        }
        return queue.size() == 0;
    }

    // ------------------------------------------------------------------ HTTP

    /**
     * Журналирование HTTP-запроса (вызывается фильтром OpLogFilter после цепочки).
     *
     * @param startMs момент начала обработки (System.currentTimeMillis())
     * @param failure исключение, вышедшее из цепочки (ServletException/IOException/RuntimeException), или null
     */
    public void request(HttpServletRequest req, HttpServletResponse resp, long startMs, Throwable failure) {
        try {
            OpLogEvent e = buildRequestEvent(req, resp, startMs, failure);
            if (e != null) {
                enqueue(e);
            }
        } catch (Throwable ex) {
            // журналирование не должно влиять на ответ клиенту
        }
    }

    /**
     * Строит событие запроса (или null, если запрос журналировать не нужно).
     * Чистая функция от аргументов — удобна для тестов.
     */
    public OpLogEvent buildRequestEvent(HttpServletRequest req, HttpServletResponse resp,
                                       long startMs, Throwable failure) {
        if (cfg == null || req == null) {
            return null;
        }
        long end = System.currentTimeMillis();
        String path = safePath(req);
        String original = null;
        try {
            Object fwd = req.getAttribute(RequestDispatcher.FORWARD_REQUEST_URI);
            if (fwd != null) {
                original = String.valueOf(fwd);
            }
        } catch (Throwable ignored) {
            original = null;
        }
        int status = 0;
        if (failure == null) {
            try {
                status = resp == null ? 0 : resp.getStatus();
            } catch (Throwable ignored) {
                status = 0;
            }
        } else {
            status = 500;
        }
        String level;
        if (failure != null || status >= 500) {
            level = OpLogEvent.LEVEL_ERROR;
        } else if (status >= 400) {
            level = OpLogEvent.LEVEL_WARN;
        } else {
            level = OpLogEvent.LEVEL_INFO;
        }
        // успешные обращения к статике и к «шумным» путям не журналируются
        String checkPath = original != null ? original : path;
        if (OpLogEvent.LEVEL_INFO.equals(level)
                && (cfg.isSkippedExtension(checkPath) || cfg.isSkippedPath(checkPath))) {
            return null;
        }
        String method;
        try {
            method = req.getMethod();
        } catch (Throwable ignored) {
            method = "?";
        }
        String action = method + " " + (original != null ? original + " -> " + path : path);
        StringBuilder msg = new StringBuilder(128);
        msg.append("HTTP ").append(status);
        try {
            Map<String, String[]> params = req.getParameterMap();
            if (params != null && !params.isEmpty()) {
                // ТОЛЬКО имена параметров: значения (пароли, коды) в журнал не попадают
                msg.append("; параметры: ");
                int shown = 0;
                for (String name : params.keySet()) {
                    if (shown > 0) {
                        msg.append(", ");
                    }
                    msg.append(OpLogConfig.limit(name, 40));
                    if (++shown >= 20) {
                        msg.append(", ...");
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
            // параметры недоступны (например, multipart) — не важно
        }
        String errorText = failure == null ? null : OpLogEvent.stackTrace(failure);
        if (failure == null && status >= 500) {
            // причина неизвестна (sendError без исключения) — в message только статус
            errorText = null;
        }
        if (failure != null) {
            msg.append("; исключение: ").append(OpLogConfig.limit(failure.toString(), 300));
        }
        String user = resolveUser(req);
        String ip = resolveIp(req);
        String source = sourceOf(original != null ? original : path);
        return new OpLogEvent(end, level, OpLogEvent.TYPE_REQUEST, source, action, status, end - startMs,
                user, ip, msg.toString(), errorText);
    }

    /** Имя пользователя из сессии (атрибут cfg.userSessionAttribute, метод getName) или null. */
    String resolveUser(HttpServletRequest req) {
        try {
            HttpSession session = req.getSession(false);
            if (session == null) {
                return null;
            }
            Object u = session.getAttribute(cfg.userSessionAttribute);
            if (u == null) {
                return null;
            }
            // класс пользователя известен проекту: Login.User.getName()
            if (u instanceof Login.User) {
                return ((Login.User) u).getName();
            }
            Object name = u.getClass().getMethod("getName").invoke(u);
            return name == null ? null : String.valueOf(name);
        } catch (Throwable ex) {
            return null;
        }
    }

    /** IP клиента: X-Forwarded-For (первый адрес) или remoteAddr. */
    static String resolveIp(HttpServletRequest req) {
        try {
            String fwd = req.getHeader("X-Forwarded-For");
            if (fwd != null) {
                int comma = fwd.indexOf(',');
                String first = (comma > 0 ? fwd.substring(0, comma) : fwd).trim();
                if (first.length() > 0 && first.length() <= 64) {
                    return first;
                }
            }
            return req.getRemoteAddr();
        } catch (Throwable ex) {
            return null;
        }
    }

    /** Источник события: первый сегмент пути (имя сервлета/JSP) без слэша. */
    static String sourceOf(String path) {
        if (path == null) {
            return "";
        }
        String p = path;
        int q = p.indexOf('?');
        if (q >= 0) {
            p = p.substring(0, q);
        }
        if (p.startsWith("/")) {
            p = p.substring(1);
        }
        int slash = p.indexOf('/');
        if (slash >= 0) {
            p = p.substring(0, slash);
        }
        return p.length() == 0 ? "/" : p;
    }

    private static String safePath(HttpServletRequest req) {
        try {
            String uri = req.getRequestURI();
            String ctx = req.getContextPath();
            if (uri != null && ctx != null && ctx.length() > 0 && uri.startsWith(ctx)) {
                return uri.substring(ctx.length());
            }
            return uri == null ? "/" : uri;
        } catch (Throwable ex) {
            return "/";
        }
    }

    /** Диагностика для страницы просмотра. */
    Map<String, Object> statusMap() {
        Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("active", Boolean.valueOf(isActive()));
        m.put("version", VERSION);
        m.put("startedMs", Long.valueOf(startedMs));
        m.put("written", Long.valueOf(written.get()));
        m.put("dropped", Long.valueOf(dropped.get()));
        m.put("failed", Long.valueOf(failed.get()));
        m.put("queueSize", Integer.valueOf(queue.size()));
        m.put("degraded", Boolean.valueOf(degraded));
        m.put("lastWriteMs", Long.valueOf(lastWriteMs));
        m.put("maintenanceCount", Long.valueOf(maintenanceCount));
        m.put("lastError", lastError);
        m.put("startError", startError);
        if (store != null) {
            m.put("dbFile", String.valueOf(store.getDbFile()));
            m.put("dbSizeBytes", Long.valueOf(store.sizeBytes()));
        }
        if (cfg != null) {
            m.put("maxRows", Long.valueOf(cfg.maxRows));
            m.put("retentionDays", Integer.valueOf(cfg.retentionDays));
            m.put("tapStderr", Boolean.valueOf(cfg.tapStderr));
            m.put("dir", String.valueOf(cfg.dir));
        }
        return m;
    }

    /** Для тестов: ждёт записи всех событий и возвращает содержимое базы. */
    public List<OpLogEvent> recent(int limit) throws SQLException {
        if (store == null) {
            return new ArrayList<OpLogEvent>();
        }
        OpLogFilter f = new OpLogFilter();
        f.limit = Math.max(1, Math.min(limit, OpLogFilter.MAX_LIMIT));
        return store.query(f);
    }

    /** Для страницы просмотра: отсутствующий драйвер или база — SQLException с причиной. */
    public OpLogStore requireStore() throws SQLException {
        if (store == null) {
            throw new SQLException(startError != null ? startError : "Журнал отключён (OpLog.enabled=false)");
        }
        return store;
    }

}
