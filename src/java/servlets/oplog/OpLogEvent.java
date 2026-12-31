/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

/**
 * Одна запись локального журнала (SQLite).
 *
 * Объект неизменяемый: после создания его читают и поток-писатель, и
 * страница просмотра, поэтому синхронизация не нужна.
 *
 * Поля-строки ограничены по длине на стороне журнала (см. OpLogConfig),
 * поэтому очередь событий не может расти по памяти бесконечно.
 */
public final class OpLogEvent {

    /** Уровни. */
    public static final String LEVEL_INFO = "INFO";
    public static final String LEVEL_WARN = "WARN";
    public static final String LEVEL_ERROR = "ERROR";

    /** Типы событий (свободный набор; страница просмотра берёт список из БД). */
    public static final String TYPE_REQUEST = "REQUEST";
    public static final String TYPE_ERROR = "ERROR";
    public static final String TYPE_SECURITY = "SECURITY";
    public static final String TYPE_SYSTEM = "SYSTEM";
    public static final String TYPE_APP = "APP";
    public static final String TYPE_STDERR = "STDERR";

    /** Ключ строки в базе (0 у нового, ещё не записанного события; заполняется при чтении из базы). */
    public long id = 0L;

    /** Момент события (мс от 1970 г.). */
    public final long ts;
    /** INFO | WARN | ERROR. */
    public final String level;
    /** REQUEST, ERROR, SECURITY, SYSTEM, APP, STDERR, ... */
    public final String type;
    /** Кто создал событие: сервлет, JSP, класс. */
    public final String source;
    /** Что делалось: "POST /CheckUser", "login", ... */
    public final String action;
    /** HTTP-статус ответа или 0, если статус не имеет смысла. */
    public final int status;
    /** Длительность операции, мс (для запросов). */
    public final long durationMs;
    /** Пользователь портала (имя входа) или null. */
    public final String user;
    /** IP клиента или null. */
    public final String ip;
    /** Текстовое описание. */
    public final String message;
    /** Исключение (класс, сообщение, стек) или null. */
    public final String error;

    public OpLogEvent(long ts, String level, String type, String source, String action,
                      int status, long durationMs, String user, String ip,
                      String message, String error) {
        if (level == null) {
            throw new IllegalArgumentException("level is null");
        }
        if (type == null) {
            throw new IllegalArgumentException("type is null");
        }
        this.ts = ts;
        this.level = level;
        this.type = type;
        this.source = source;
        this.action = action;
        this.status = status;
        this.durationMs = durationMs;
        this.user = user;
        this.ip = ip;
        this.message = message;
        this.error = error;
    }

    /** Событие HTTP-запроса уровня INFO (используется фильтром и тестами). */
    public static OpLogEvent newRequestForTest(long ts, String path) {
        return new OpLogEvent(ts, LEVEL_INFO, TYPE_REQUEST, path.substring(1), "GET " + path, 200, 1L,
                null, "127.0.0.1", "HTTP 200", null);
    }

    /** Обычное событие без HTTP-контекста. */
    public static OpLogEvent event(long ts, String level, String type, String source,
                                   String action, String message) {
        return new OpLogEvent(ts, level, type, source, action, 0, 0L, null, null, message, null);
    }

    /** Событие с исключением. */
    public static OpLogEvent failure(long ts, String type, String source, String action,
                                    String message, Throwable error) {
        return new OpLogEvent(ts, LEVEL_ERROR, type, source, action, 0, 0L, null, null, message,
                OpLogEvent.stackTrace(error));
    }

    /** Текст исключения: class: message + стек (для ERROR-записи). */
    public static String stackTrace(Throwable t) {
        if (t == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(512);
        appendException(sb, t);
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void appendException(StringBuilder sb, Throwable t) {
        // Циклические "cause" не встречаются в JDK, но защита от зацикливания нужна
        int guard = 0;
        Throwable cur = t;
        while (cur != null && guard++ < 10) {
            sb.append(cur.getClass().getName());
            if (cur.getMessage() != null) {
                sb.append(": ").append(cur.getMessage());
            }
            sb.append('\n');
            StackTraceElement[] frames = cur.getStackTrace();
            int max = frames.length < 60 ? frames.length : 60;
            for (int i = 0; i < max; i++) {
                sb.append("  at ").append(frames[i].toString()).append('\n');
            }
            if (frames.length > max) {
                sb.append("  ... ").append(frames.length - max).append(" more\n");
            }
            cur = cur.getCause();
            if (cur != null) {
                sb.append("Caused by: ");
            }
        }
    }

    @Override
    public String toString() {
        return "OpLogEvent{" + level + ' ' + type + ' ' + source + ' ' + action
                + " status=" + status + '}';
    }
}
