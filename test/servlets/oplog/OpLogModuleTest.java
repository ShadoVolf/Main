/*
 * Проект Main (портал НПК-2). Тесты модуля локального журнала (SQLite).
 * JUnit 4, Java 7. База создаётся во временном каталоге, внешние сервисы не нужны.
 */
package servlets.oplog;
import java.io.File;
import java.util.List;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;
public class OpLogModuleTest {
    private static File dir;
    private static int seq = 0;
    @BeforeClass
    public static void up() throws Exception {
        // драйвер SQLite лежит в web/WEB-INF/lib; в тестах Tomcat его не подключает
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ex) {
            fail("sqlite-jdbc должен быть в classpath тестов: " + ex);
        }
        dir = new File(System.getProperty("java.io.tmpdir"), "oplog-test-" + System.nanoTime());
        assertTrue(dir.mkdirs());
    }
    @AfterClass
    public static void down() {
        OpLog.get().stop(3000L);
        delete(dir);
    }
    private static void delete(File f) {
        File[] l = f.listFiles();
        if (l != null) {
            for (File c : l) {
                delete(c);
            }
        }
        f.delete();
    }
    /** Прокси-объект интерфейса: методы возвращают значения из maps, иначе null/0/false. */
    @SuppressWarnings("unchecked")
    private static <T> T proxy(final Class<T> type, final Map<String, Object> values, final Map<String, String> params) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, new InvocationHandler() {
            public Object invoke(Object p, Method m, Object[] a) {
                String name = m.getName();
                if (values != null && values.containsKey(name)) {
                    return values.get(name);
                }
                if ("getParameter".equals(name)) {
                    return params == null ? null : params.get(String.valueOf(a[0]));
                }
                if ("getParameterMap".equals(name)) {
                    return params == null ? new HashMap<String, String[]>() : wrap(params);
                }
                Class<?> rt = m.getReturnType();
                return rt == boolean.class ? Boolean.FALSE : rt == int.class ? Integer.valueOf(0) : null;
            }
        });
    }
    private static Map<String, String[]> wrap(Map<String, String> p) {
        Map<String, String[]> m = new HashMap<String, String[]>();
        for (Map.Entry<String, String> e : p.entrySet()) {
            m.put(e.getKey(), new String[]{e.getValue()});
        }
        return m;
    }
    private static HttpServletRequest req(Map<String, Object> values, Map<String, String> params) {
        Map<String, Object> v = new HashMap<String, Object>();
        if (values != null) {
            v.putAll(values);
        }
        v.put("getSession", proxy(HttpSession.class, null, null));
        return proxy(HttpServletRequest.class, v, params);
    }
    private OpLogConfig cfg(String name, int queue) {
        OpLogConfig c = OpLogConfig.defaults();
        c.dir = new File(dir, "c" + (seq++));
        c.filePrefix = name;
        c.queueSize = queue;
        c.flushIntervalMs = 50;
        return c;
    }
    @Test
    public void configDefaultsAndLimits() {
        OpLogConfig c = OpLogConfig.defaults();
        assertEquals(4000, c.queueSize);
        assertEquals(500000L, c.maxRows);
        assertEquals(30, c.retentionDays);
        assertTrue(c.enabled);
        assertEquals("oplog.db", c.dbFile().getName());
        assertTrue(new File(c.dbFile().getParent()).isAbsolute());
        System.setProperty("npk2.oplog.maxRows", "5");          // ниже минимума -> минимум
        System.setProperty("npk2.oplog.queueSize", "abc");       // не число -> значение по умолчанию
        System.setProperty("npk2.oplog.enabled", "нет");
        try {
            OpLogConfig d = OpLogConfig.defaults();
            assertEquals(1000L, d.maxRows);
            assertEquals(4000, d.queueSize);
            assertFalse(d.enabled);
        } finally {
            System.clearProperty("npk2.oplog.maxRows");
            System.clearProperty("npk2.oplog.queueSize");
            System.clearProperty("npk2.oplog.enabled");
        }
    }
    @Test
    public void stringLimits() {
        assertEquals("ab…", OpLogConfig.limit("abcdef", 2));
        assertEquals("a b", OpLogConfig.limit("a\nb", 10));
        assertEquals("ab", OpLogConfig.limit("a\u0000b\r", 10));
        assertEquals("a\nb", OpLogConfig.limitMultiline("a\r\nb", 10));
        assertNull(OpLogConfig.limit(null, 5));
        assertEquals("x…", OpLogConfig.limit("\ud83d\ude00x", 1));   // пара не помещается целиком -> не начинается
    }
    @Test
    public void skipRules() {
        OpLogConfig c = OpLogConfig.defaults();
        assertTrue(c.isSkippedExtension("/Main/images/a.PNG"));
        assertTrue(c.isSkippedExtension("/x.js"));
        assertFalse(c.isSkippedExtension("/CheckUser"));
        assertFalse(c.isSkippedExtension("/a."));
        assertTrue(c.isSkippedPath("/logsData.jsp?action=list"));
        assertTrue(c.isSkippedPath("/logsData.jsp"));
        assertFalse(c.isSkippedPath("/logsData.jspx"));
    }
    @Test
    public void filterFromRequestAndWhere() {
        Map<String, String> p = new HashMap<String, String>();
        p.put("level", "error");
        p.put("type", "Stderr");
        p.put("excludeTypes", "REQUEST,, system");
        p.put("q", "a%b_c");
        p.put("from", "2026-12-31");
        p.put("to", "2026-13-40");            // неверная дата игнорируется
        p.put("limit", "99999");
        p.put("offset", "-7");
        OpLogFilter f = OpLogFilter.parse(req(null, p));
        assertEquals("ERROR", f.level);
        assertEquals("STDERR", f.type);
        assertEquals(OpLogFilter.MAX_LIMIT, f.limit);
        assertEquals(0, f.offset);
        assertNull(f.toTs);
        assertEquals(Long.valueOf(OpLogFilter.parseTime("2026-12-31", false) + 86400000L), OpLogFilter.parseTime("2026-12-31", true));
        List<Object> params = new java.util.ArrayList<Object>();
        String where = f.buildWhere(params);
        assertTrue(where.contains("level = ?"));
        assertTrue(where, where.contains("type NOT IN (?, ?)"));
        assertTrue(where.contains("ESCAPE '\\'"));
        assertTrue(where.contains("ts >= ?"));
        assertTrue(String.valueOf(params.get(4)).startsWith("%a"));
        assertTrue(where, where.indexOf("ESCAPE '\\'") > 0);
        assertTrue(OpLogFilter.parse(req(null, null)).isEmpty());
    }
    @Test
    public void stackTraceText() {
        Exception cause = new IllegalStateException("cause");
        Exception e = new Exception("outer", cause);
        String s = OpLogEvent.stackTrace(e);
        assertTrue(s, s.startsWith("java.lang.Exception: outer\n"));
        assertTrue(s, s.contains("  at servlets.oplog."));
        assertTrue(s, s.contains("java.lang.IllegalStateException: cause"));
        assertNull(OpLogEvent.stackTrace(null));
    }
    @Test
    public void jsonAndCsv() {
        String j = OpLogJson.string("a\"b</script>&\n\u2028");
        assertTrue(j.contains("\\\""));
        assertTrue(j.contains("\\u003c"));
        assertFalse(j.contains("<"));
        assertTrue(j.contains("\\n"));
        assertTrue(j.contains("\\u2028"));
        assertEquals("\"\"", OpLogJson.string(null));
        StringBuilder sb = new StringBuilder();
        Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("total", Long.valueOf(7));
        m.put("x", null);
        OpLogJson.appendMap(sb, m);
        assertEquals("{\"total\":7,\"x\":null}", sb.toString());
        assertTrue(OpLogCsv.row("a;b", "x\"y", "=1+1"), OpLogCsv.row("a;b", "x\"y", "=1+1").startsWith("\"a;b\";\"x\"\"y\";") && OpLogCsv.row("a;b", "x\"y", "=1+1").endsWith("\"'=1+1\""));
        assertEquals("\"a b\"", OpLogCsv.row("a\nb"));
    }
    public void writeFlushQuery() throws Exception {
    public void writeFlushQuery() throws Exception {
        OpLog log = OpLog.start(cfg("main", 4000), null);
        assertTrue("startError: " + log.getStartError(), log.isActive());
        assertTrue(System.err instanceof StderrTap);
        assertTrue(log.info("APP", "Test", "op", "сообщение ' с апострофом"));
        try {
            throw new IllegalArgumentException("тест");
        } catch (IllegalArgumentException ex) {
            log.error("Test", "fail", "действие", ex);
        }
        log.event("WARN", "SECURITY", "CheckUser", "login", "user1", "10.0.0.1", "вход", null);
        //Thread.sleep(700L);                       // дозревание события stderr (flushIntervalMs=50)
        assertTrue(log.flush(10000L));
        List<OpLogEvent> rows = log.recent(50);
        assertEquals("rows=" + rows, 4, rows.size());
        assertEquals(OpLogEvent.LEVEL_ERROR, rows.get(0).level);
        assertEquals("SECURITY", rows.get(0).type);
        assertEquals("user1", rows.get(0).user);
        assertEquals("ERROR", rows.get(1).type);
        assertTrue(rows.get(1).error.contains("IllegalArgumentException: тест"));
        assertEquals("SYSTEM", rows.get(2).type);
        OpLogFilter f = new OpLogFilter();
        f.q = "апострофом";
        assertEquals(1, log.getStore().count(f));
        f = new OpLogFilter();
        f.level = "ERROR";
        assertEquals(1, log.getStore().count(f));
        f = new OpLogFilter();
        f.excludeTypes.add(OpLogEvent.TYPE_STDERR);
        assertEquals(4, log.getStore().count(f));
        Map<String, Object> st = log.getStore().stats(System.currentTimeMillis());
        assertEquals(4L, ((Long) st.get("total")).longValue());
        assertTrue(log.getStore().sizeBytes() > 0);
        assertEquals(Long.valueOf(1), log.getStore().groupBy("level").get("ERROR"));
        assertEquals(0L, log.getDropped());
        assertEquals(4L, log.getWritten());
        log.stop(5000L);
        assertFalse(log.isActive());
        assertFalse(System.err instanceof StderrTap);
        assertTrue(log.getStore().isClosed());
        assertFalse(log.info("APP", "Test", "late", "после остановки"));
        assertNull(OpLog.get().getConfig());
        assertNull(log.buildRequestEvent(req(null, null), null, 0L, null));
    }
    @Test
    public void retentionByAgeAndMaxRows() throws Exception {
        OpLogConfig c = cfg("ret", 4000);
        c.maxRows = 10;
        OpLog log = OpLog.start(c, null);
        long now = System.currentTimeMillis();
        long old = now - 40L * 24L * 3600L * 1000L;
        for (int i = 0; i < 30; i++) {
            log.event(OpLogEvent.newRequestForTest(old + i, "/old" + i));
        }
        for (int i = 0; i < 60; i++) {
            log.event(OpLogEvent.newRequestForTest(now - 1000L + i, "/new" + i));
        }
        for (int i = 0; i < 5; i++) {
            log.event(OpLogEvent.event(now - 500L + i, OpLogEvent.LEVEL_ERROR, OpLogEvent.TYPE_ERROR, "T", "e" + i, "ошибка"));
        }
        assertTrue(log.flush(10000L));
        long[] r = log.getStore().runMaintenance(now);
        assertEquals(30L, r[0]);                  // 30 старых запросов + событие start
        long total = log.getStore().countAll();
        assertTrue("total=" + total, total <= 10);
        OpLogFilter f = new OpLogFilter();
        f.level = "ERROR";
        assertEquals(5L, log.getStore().count(f));   // ошибки переживают лимит строк
        log.stop(5000L);
    }
    @Test
    public void burstNeverBlocksAndCountsEveryEvent() throws Exception {
        OpLogConfig c = cfg("burst", 20);
        c.maxBatch = 5;
        OpLog log = OpLog.start(c, null);
        for (int i = 0; i < 400; i++) {
            log.info("APP", "Burst", "b" + i, "m");
        }
        assertTrue(log.flush(20000L));
        assertTrue("written=" + log.getWritten() + " dropped=" + log.getDropped(),
                log.getWritten() + log.getDropped() >= 400L);
        assertEquals(0, log.getQueueSize());
        assertEquals(0L, log.getFailed());
        log.stop(5000L);
    }
    @Test
    public void requestEventRules() {
        OpLog log = OpLog.get();
        assertNull(log.buildRequestEvent(req(null, null), null, 0L, null));   // журнал выключен
        OpLogConfig c = cfg("req", 4000);
        c.tapStderr = false;
        OpLog on = OpLog.start(c, null);
        Map<String, Object> v = new HashMap<String, Object>();
        v.put("getRequestURI", "/Main/CheckUser");
        v.put("getContextPath", "/Main");
        v.put("getMethod", "POST");
        v.put("getRemoteAddr", "10.0.0.5");
        v.put("getHeader", "192.168.1.1, 10.0.0.99");
        Map<String, String> p = new HashMap<String, String>();
        p.put("user", "secret-value");
        p.put("password", "topsecret");
        Map<String, Object> ok = new HashMap<String, Object>();
        ok.put("getStatus", Integer.valueOf(200));
        OpLogEvent e = on.buildRequestEvent(req(v, p), (HttpServletResponse) proxy(HttpServletResponse.class, ok, null), System.currentTimeMillis() - 5L, null);
        assertEquals(OpLogEvent.TYPE_REQUEST, e.type);
        assertEquals(OpLogEvent.LEVEL_INFO, e.level);
        assertEquals("CheckUser", e.source);
        assertEquals("POST /CheckUser", e.action);
        assertEquals("192.168.1.1", e.ip);
        assertTrue(e.message.contains("user, password"));
        assertFalse(e.message.contains("secret"));
        assertTrue(e.durationMs >= 0);
        Map<String, Object> err = new HashMap<String, Object>();
        err.put("getStatus", Integer.valueOf(500));
        OpLogEvent bad = on.buildRequestEvent(req(v, p), (HttpServletResponse) proxy(HttpServletResponse.class, err, null), System.currentTimeMillis(), null);
        assertEquals(OpLogEvent.LEVEL_ERROR, bad.level);
        assertEquals(500, bad.status);
        OpLogEvent thrown = on.buildRequestEvent(req(v, p), null, System.currentTimeMillis(), new NullPointerException("npe"));
        assertEquals(OpLogEvent.LEVEL_ERROR, thrown.level);
        assertTrue(thrown.error.contains("NullPointerException: npe"));
        Map<String, Object> png = new HashMap<String, Object>(v);
        png.put("getRequestURI", "/Main/images/logo.png");
        png.put("getMethod", "GET");
        assertNull(on.buildRequestEvent(req(png, null), (HttpServletResponse) proxy(HttpServletResponse.class, ok, null), System.currentTimeMillis(), null));
        Map<String, Object> nf = new HashMap<String, Object>(png);
        nf.put("getRequestURI", "/Main/images/missing.png");
        Map<String, Object> notFound = new HashMap<String, Object>();
        notFound.put("getStatus", Integer.valueOf(404));
        assertEquals(OpLogEvent.LEVEL_WARN, on.buildRequestEvent(req(nf, null), (HttpServletResponse) proxy(HttpServletResponse.class, notFound, null), System.currentTimeMillis(), null).level);
        on.stop(5000L);
    }
    @Test
    public void apiGuards() throws java.io.IOException, java.sql.SQLException {
        OpLogApi api = new OpLogApi();
        try {
            api.clear(req(null, null), null, OpLog.get(), null);
            fail("GET must be refused");
        } catch (OpLogApi.OpLogApiException ex) {
            assertEquals(HttpServletResponse.SC_METHOD_NOT_ALLOWED, ex.status);
        }
        Map<String, Object> post = new HashMap<String, Object>();
        post.put("getMethod", "POST");
        try {
            api.checkPost(req(post, null));
            fail("anonymous POST must be refused");
        } catch (OpLogApi.OpLogApiException ex) {
            assertEquals(HttpServletResponse.SC_FORBIDDEN, ex.status);
        }
        Login.User u = new Login.User();
        u.setName("admin");
        u.setAccessLevel(1);
        assertTrue(OpLogAccess.canAdmin(u));
        assertTrue(OpLogAccess.canView(u));
        u.setAccessLevel(5);
        assertFalse(OpLogAccess.canAdmin(u));
        u.setAccessLevel(11);
        assertFalse(OpLogAccess.canView(u));
        assertFalse(OpLogAccess.canView(null));
        assertEquals("2026-12-31 00:00:00", OpLogApi.formatTime(OpLogFilter.parseTime("2026-12-31", false).longValue()));
    }
}
