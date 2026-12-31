/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import javax.servlet.http.HttpServletRequest;

/**
 * УСЛОВИЯ ВЫБОРКИ из журнала (для страницы просмотра и экспорта).
 * (Не путать с сервлетным фильтром OpLogRequestFilter.)
 *
 * Все значения в SQL попадают только через параметры PreparedStatement;
 * спецсимволы LIKE экранируются (ESCAPE '\' ), поэтому произвольный текст
 * фильтра не может изменить запрос.
 *
 * Объект изменяемый: метод parse(HttpServletRequest) заполняет поля из
 * параметров запроса и нормализует их (пустые -> null, длины ограничены).
 */
public final class OpLogFilter {

    public static final int MAX_LIMIT = 2000;
    public static final int DEFAULT_LIMIT = 200;
    public static final int MAX_OFFSET = 50000000;
    public static final int MAX_TEXT = 200;

    /** INFO | WARN | ERROR или null (все уровни). */
    public String level;
    /** Только записи уровня WARN/ERROR. */
    public boolean errorsOnly;
    /** Точный тип события или null. */
    public String type;
    /** Типы, которые нужно исключить (например REQUEST). */
    public List<String> excludeTypes = new ArrayList<String>();
    /** Точное значение source или null. */
    public String source;
    /** Точное значение user или null. */
    public String user;
    /** Точное значение ip или null. */
    public String ip;
    /** Подстрока в action/message/error (LIKE %q%) или null. */
    public String q;
    /** Границы времени (мс от 1970 г.) или null. */
    public Long fromTs;
    public Long toTs;
    /** Пагинация. */
    public int limit = DEFAULT_LIMIT;
    public int offset = 0;

    /** Пустой фильтр. */
    public OpLogFilter() {
    }

    /** Нормализует значения: уровни/типы в верхнем регистре, пустые -> null, длины ограничены. */
    public void normalize() {
        level = normalizeKey(level);
        if (!OpLogEvent.LEVEL_INFO.equals(level) && !OpLogEvent.LEVEL_WARN.equals(level)
                && !OpLogEvent.LEVEL_ERROR.equals(level)) {
            level = null;
        }
        type = normalizeKey(type);
        if (excludeTypes == null) {
            excludeTypes = new ArrayList<String>();
        } else {
            List<String> cleaned = new ArrayList<String>();
            for (String t : excludeTypes) {
                String k = normalizeKey(t);
                if (k != null && !cleaned.contains(k)) {
                    cleaned.add(k);
                }
            }
            excludeTypes = cleaned;
        }
        source = normalizeText(source);
        user = normalizeText(user);
        ip = normalizeText(ip);
        q = normalizeText(q);
        if (limit <= 0) {
            limit = DEFAULT_LIMIT;
        }
        if (limit > MAX_LIMIT) {
            limit = MAX_LIMIT;
        }
        if (offset < 0) {
            offset = 0;
        }
        if (offset > MAX_OFFSET) {
            offset = MAX_OFFSET;
        }
        if (fromTs != null && toTs != null && fromTs > toTs) {
            Long t = fromTs;
            fromTs = toTs;
            toTs = t;
        }
    }

    /** Ключевые поля: верхний регистр, без управляющих символов, до 64 символов. */
    static String normalizeKey(String s) {
        if (s == null) {
            return null;
        }
        String t = OpLogConfig.limit(s, 64).trim();
        return t.length() == 0 ? null : t.toUpperCase(Locale.ENGLISH);
    }

    /** Текстовые поля: обрезка до MAX_TEXT, переносов нет. */
    static String normalizeText(String s) {
        if (s == null) {
            return null;
        }
        String t = OpLogConfig.limit(s, MAX_TEXT).trim();
        return t.length() == 0 ? null : t;
    }

    /**
     * Заполняет фильтр из параметров HTTP-запроса.
     * Параметры: level, type, excludeTypes (через запятую), source, user, ip, q,
     * from, to (yyyy-MM-dd или yyyy-MM-dd HH:mm), errorsOnly (1), limit, offset.
     */
    public static OpLogFilter parse(HttpServletRequest request) {
        OpLogFilter f = new OpLogFilter();
        if (request == null) {
            return f;
        }
        f.level = param(request, "level");
        f.type = param(request, "type");
        String ex = param(request, "excludeTypes");
        if (ex != null) {
            f.excludeTypes.addAll(OpLogConfig.splitList(ex));
        }
        f.source = param(request, "source");
        f.user = param(request, "user");
        f.ip = param(request, "ip");
        f.q = param(request, "q");
        String eo = param(request, "errorsOnly");
        f.errorsOnly = "1".equals(eo) || "true".equalsIgnoreCase(eo);
        f.fromTs = parseTime(param(request, "from"), false);
        f.toTs = parseTime(param(request, "to"), true);
        f.limit = parseInt(param(request, "limit"), DEFAULT_LIMIT);
        f.offset = parseInt(param(request, "offset"), 0);
        f.normalize();
        return f;
    }

    static String param(HttpServletRequest request, String name) {
        try {
            String v = request.getParameter(name);
            return v == null ? null : v.trim();
        } catch (Throwable ex) {
            return null;                        // битый запрос не должен ломать выборку
        }
    }

    static int parseInt(String s, int def) {
        if (s == null || s.length() == 0) {
            return def;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    /**
     * Разбор времени фильтра: "yyyy-MM-dd" или "yyyy-MM-dd HH:mm" (локальная зона).
     * Для верхней границы неполная дата трактуется как 00:00 следующего дня
     * (чтобы "по 31.12" включал весь день).
     */
    public static Long parseTime(String s, boolean endOfDay) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.length() == 0) {
            return null;
        }
        try {
            if (t.length() >= 19) {
                return Long.valueOf(parseStrict("yyyy-MM-dd HH:mm:ss", t.substring(0, 19)).getTime());
            }
            if (t.length() >= 16) {
                return Long.valueOf(parseStrict("yyyy-MM-dd HH:mm", t.substring(0, 16)).getTime());
            }
            Date d = parseStrict("yyyy-MM-dd", t.substring(0, Math.min(10, t.length())));
            return Long.valueOf(endOfDay ? d.getTime() + 24L * 60L * 60L * 1000L : d.getTime());
        } catch (RuntimeException ex) {
            return null;
        } catch (ParseException ex) {
            return null;
        }
    }

    private static Date parseStrict(String pattern, String value) throws ParseException {
        SimpleDateFormat f = new SimpleDateFormat(pattern);
        f.setLenient(false);
        return f.parse(value);
    }

    /** true, если условий нет (выбрать всё). */
    public boolean isEmpty() {
        return level == null && !errorsOnly && type == null && excludeTypes.isEmpty()
                && source == null && user == null && ip == null && q == null
                && fromTs == null && toTs == null;
    }

    /**
     * Строит условие WHERE (без слова WHERE) и список параметров.
     * Возвращает null, если условий нет.
     */
    public String buildWhere(List<Object> params) {
        StringBuilder sb = new StringBuilder(128);
        if (level != null) {
            add(sb, "level = ?", level, params);
        }
        if (errorsOnly) {
            add(sb, "level <> ?", OpLogEvent.LEVEL_INFO, params);
        }
        if (type != null) {
            add(sb, "type = ?", type, params);
        }
        if (!excludeTypes.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" AND ");
            }
            sb.append("type NOT IN (");
            for (int i = 0; i < excludeTypes.size(); i++) {
                sb.append(i == 0 ? "?" : ", ?");
                params.add(excludeTypes.get(i));
            }
            sb.append(')');
        }
        if (source != null) {
            add(sb, "source = ?", source, params);
        }
        if (user != null) {
            add(sb, "user = ?", user, params);
        }
        if (ip != null) {
            add(sb, "ip = ?", ip, params);
        }
        if (q != null) {
            // %, _ и \ экранируются: шаблон LIKE не должен зависеть от пользовательского ввода
            String pattern = "%" + escapeLike(q) + "%";
            String cond = "(action LIKE ? ESCAPE '\\' OR message LIKE ? ESCAPE '\\' OR error LIKE ? ESCAPE '\\')";
            if (sb.length() > 0) {
                sb.append(" AND ");
            }
            sb.append(cond);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (fromTs != null) {
            add(sb, "ts >= ?", fromTs, params);
        }
        if (toTs != null) {
            add(sb, "ts < ?", toTs, params);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void add(StringBuilder sb, String cond, Object value, List<Object> params) {
        if (sb.length() > 0) {
            sb.append(" AND ");
        }
        sb.append(cond);
        params.add(value);
    }

    /** Экранирование спецсимволов LIKE. */
    public static String escapeLike(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' || c == '_' || c == '\\') {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return "OpLogFilter{level=" + level + " errorsOnly=" + errorsOnly + " type=" + type
                + " exclude=" + excludeTypes + " source=" + source + " user=" + user + " ip=" + ip
                + " q=" + q + " from=" + fromTs + " to=" + toTs + " limit=" + limit
                + " offset=" + offset + '}';
    }
}
