/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.servlet.ServletContext;

/**
 * Настройки локального журнала.
 *
 * Источник значения (в порядке приоритета):
 *   1) системное свойство JVM  -Dnpk2.oplog.&lt;ключ&gt;=&lt;значение&gt;
 *   2) &lt;context-param&gt;OpLog.&lt;ключ&gt;&lt;/context-param&gt; в web.xml
 *   3) значение по умолчанию из этого класса.
 *
 * Ключи (тип, значение по умолчанию):
 *   enabled      (bool, true)     - журнал включён
 *   dir          (строка)         - каталог файла БД; по умолчанию
 *                                   ${catalina.base}/oplog (или ./oplog, если
 *                                   приложение запущено без Tomcat)
 *   filePrefix   (строка, oplog)  - имя файла: &lt;prefix&gt;.db
 *   queueSize    (int, 4000)      - ёмкость очереди событий в памяти
 *   flushIntervalMs (int, 1000)    - максимальная задержка записи пакета
 *   maxBatch     (int, 200)       - строк в одном INSERT-пакете
 *   maxRows      (int, 500000)    - предел строк; старые REQUEST-записи удаляются
 *   retentionDays(int, 30)         - удалять записи старше N дней
 *   skipExtensions (строка)       - расширения статических файлов, запросы к
 *                                   которым не журналируются при статусе &lt; 400
 *   skipPaths    (строка)         - префиксы путей, успешные запросы к которым
 *                                   не журналируются (через запятую)
 *   tapStderr    (bool, true)     - перехват System.err (printStackTrace) в журнал
 *   stderrMaxLinesPerMinute (int, 300) - предел строк stderr в минуту
 *   maintenanceIntervalMs (int, 3600000) - период очистки по возрасту/лимиту
 *   userSessionAttribute (строка, loginuser) - атрибут сессии с пользователем
 *   verbose      (bool, false)    - диагностика запуска в stderr
 */
public final class OpLogConfig {

    public static final String PREFIX = "OpLog.";
    public static final String SYSPREFIX = "npk2.oplog.";

    public boolean enabled = true;
    public File dir;
    public String filePrefix = "oplog";
    public int queueSize = 4000;
    public int flushIntervalMs = 1000;
    public int maxBatch = 200;
    public long maxRows = 500000L;
    public int retentionDays = 30;
    public int maxMessageChars = 1000;
    public int maxErrorChars = 6000;
    public int maxActionChars = 300;
    public int maxSourceChars = 100;
    public int maxTypeChars = 32;
    public int maxUserChars = 64;
    public int maxIpChars = 64;
    public Set<String> skipExtensions = new LinkedHashSet<String>();
    public List<String> skipPaths = new ArrayList<String>();
    public boolean tapStderr = true;
    public int stderrMaxLinesPerMinute = 300;
    public long maintenanceIntervalMs = 60L * 60L * 1000L;
    public String userSessionAttribute = "loginuser";
    public boolean verbose = false;

    /** Файл базы SQLite. */
    public File dbFile() {
        return new File(dir, filePrefix + ".db");
    }

    /** Значение по умолчанию с учётом окружения (без ServletContext). */
    public static OpLogConfig defaults() {
        return resolve(null);
    }

    /** Настройки из контекста приложения + системных свойств + значения по умолчанию. */
    public static OpLogConfig from(ServletContext ctx) {
        return resolve(ctx);
    }

    /** Загружает настройки; ошибки в числах не прерывают запуск — берётся значение по умолчанию. */
    public static OpLogConfig resolve(ServletContext ctx) {
        OpLogConfig c = new OpLogConfig();
        Resolver r = new Resolver(ctx);
        c.enabled = r.bool("enabled", true);
        String dir = r.get("dir", null);
        if (dir == null || dir.trim().isEmpty()) {
            String base = System.getProperty("catalina.base");
            c.dir = new File(base != null && base.trim().length() > 0 ? base
                    : System.getProperty("user.dir"), "oplog").getAbsoluteFile();
        } else {
            c.dir = new File(dir.trim()).getAbsoluteFile();
        }
        c.filePrefix = r.get("filePrefix", "oplog");
        c.queueSize = r.intIn("queueSize", 4000, 100, 1000000);
        c.flushIntervalMs = r.intIn("flushIntervalMs", 1000, 0, 600000);
        c.maxBatch = r.intIn("maxBatch", 200, 1, 10000);
        c.maxRows = r.longIn("maxRows", 500000L, 1000L, 100000000L);
        c.retentionDays = r.intIn("retentionDays", 30, 1, 3650);
        c.maxMessageChars = r.intIn("maxMessageChars", 1000, 100, 8000);
        c.maxErrorChars = r.intIn("maxErrorChars", 6000, 200, 60000);
        c.maxActionChars = r.intIn("maxActionChars", 300, 50, 2000);
        c.maxSourceChars = r.intIn("maxSourceChars", 100, 20, 500);
        c.maxTypeChars = r.intIn("maxTypeChars", 32, 8, 100);
        c.maxUserChars = r.intIn("maxUserChars", 64, 8, 500);
        c.maxIpChars = r.intIn("maxIpChars", 64, 8, 500);
        for (String ext : splitList(r.get("skipExtensions",
                "css,js,png,gif,jpg,jpeg,ico,bmp,svg,woff,woff2,ttf,eot,otf,map,htmls,txt"))) {
            c.skipExtensions.add(ext);
        }
        for (String p : splitList(r.get("skipPaths", "/logsData.jsp"))) {
            c.skipPaths.add(p);
        }
        c.tapStderr = r.bool("tapStderr", true);
        c.stderrMaxLinesPerMinute = r.intIn("stderrMaxLinesPerMinute", 300, 10, 100000);
        c.maintenanceIntervalMs = r.longIn("maintenanceIntervalMs", 3600000L, 10000L, 86400000L);
        c.userSessionAttribute = r.get("userSessionAttribute", "loginuser");
        c.verbose = r.bool("verbose", false);
        return c;
    }

    /** Разбирает список через запятую: пустые элементы отбрасываются, регистр не меняется. */
    static List<String> splitList(String value) {
        List<String> res = new ArrayList<String>();
        if (value == null) {
            return res;
        }
        for (String item : Arrays.asList(value.split("[,;\\s]+"))) {
            String t = item.trim();
            if (!t.isEmpty()) {
                res.add(t);
            }
        }
        return res;
    }

    /** Расширение пути в нижнем регистре без точки ("css") или null. */
    static String extensionOf(String path) {
        if (path == null) {
            return null;
        }
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot < slash || dot == path.length() - 1) {
            return null;
        }
        return path.substring(dot + 1).toLowerCase(Locale.ENGLISH);
    }

    /** true, если расширение входит в skipExtensions. */
    public boolean isSkippedExtension(String path) {
        String ext = extensionOf(path);
        return ext != null && skipExtensions.contains(ext);
    }

    /** true, если путь начинается с одного из skipPaths (без строки запроса). */
    public boolean isSkippedPath(String path) {
        if (path == null) {
            return false;
        }
        for (String p : skipPaths) {
            String prefix = p.startsWith("/") ? p : "/" + p;
            if (path.equals(prefix) || path.startsWith(prefix + "?") || path.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ограничивает однострочное поле длиной max символов: переносы/табуляция -> пробелы,
     * прочие управляющие символы отбрасываются, суррогатные пары не разрезаются.
     */
    public static String limit(String s, int max) {
        if (s == null) {
            return null;
        }
        return clean(s, max, false);
    }

    /** То же для многострочного текста (стек исключения): переносы строк сохраняются. */
    public static String limitMultiline(String s, int max) {
        if (s == null) {
            return null;
        }
        return clean(s, max, true);
    }

    private static String clean(String s, int max, boolean keepNewlines) {
        int n = s.length();
        StringBuilder sb = new StringBuilder(n < max ? n + 1 : max + 1);
        boolean truncated = false;
        for (int i = 0; i < n; i++) {
            char ch = s.charAt(i);
            char out;
            if (ch == '\t') {
                out = ' ';
            } else if (ch == '\n') {
                out = keepNewlines ? '\n' : ' ';
            } else if (ch == '\r') {
                continue;                       // CR отбрасывается всегда
            } else if (ch >= 0x20 && ch != 0x7f) {
                out = ch;
            } else {
                continue;                       // прочие управляющие символы
            }
            if (sb.length() >= max) {
                truncated = true;
                continue;
            }
            boolean pair = Character.isHighSurrogate(out) && i + 1 < n
                    && Character.isLowSurrogate(s.charAt(i + 1));
            if (pair && sb.length() + 1 >= max) {
                truncated = true;               // пара не помещается целиком
                continue;
            }
            if (Character.isLowSurrogate(out)) {
                continue;                       // непарный младший суррогат
            }
            sb.append(out);
            if (pair) {
                sb.append(s.charAt(i + 1));
                i++;
            }
        }
        if (truncated) {
            sb.append('\u2026');
        }
        return sb.toString();
    }

    /** Поиск значения: системное свойство -> context-param -> значение по умолчанию. */
    private static final class Resolver {
        private final ServletContext ctx;

        Resolver(ServletContext ctx) {
            this.ctx = ctx;
        }

        String raw(String key) {
            String v = System.getProperty(SYSPREFIX + key);
            if (v != null && v.trim().length() > 0) {
                return v;
            }
            if (ctx != null) {
                try {
                    v = ctx.getInitParameter(PREFIX + key);
                } catch (Throwable ignored) {
                    v = null;
                }
            }
            return v != null && v.trim().length() > 0 ? v : null;
        }

        String get(String key, String def) {
            String v = raw(key);
            return v == null ? def : v.trim();
        }

        boolean bool(String key, boolean def) {
            String v = raw(key);
            if (v == null) {
                return def;
            }
            v = v.trim().toLowerCase(Locale.ENGLISH);
            if ("true".equals(v) || "1".equals(v) || "yes".equals(v) || "on".equals(v) || "да".equals(v)) {
                return true;
            }
            if ("false".equals(v) || "0".equals(v) || "no".equals(v) || "off".equals(v) || "нет".equals(v)) {
                return false;
            }
            return def;
        }

        int intIn(String key, int def, int min, int max) {
            long v = longIn(key, (long) def, (long) min, (long) max);
            return (int) v;
        }

        long longIn(String key, long def, long min, long max) {
            String v = raw(key);
            if (v == null) {
                return def;
            }
            try {
                long parsed = Long.parseLong(v.trim());
                if (parsed < min) {
                    return min;
                }
                if (parsed > max) {
                    return max;
                }
                return parsed;
            } catch (NumberFormatException ex) {
                return def;
            }
        }
    }
}
