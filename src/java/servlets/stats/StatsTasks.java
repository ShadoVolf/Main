/*
 * Проект Main (портал НПК-2). Задания: статистика по изделию -> Rocket.Chat.
 */
package servlets.stats;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Map;
import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Задания статистики (таблицы stats_tasks / stats_task_runs):
 * по расписанию (или вручную) вычисляется статистика изделия
 * (StatsWeb), формируется сообщение (StatsMessage) и PDF-отчёт
 * (StatsReportPdf) и отправляется ботом в ЛИЧНЫЙ чат заданного
 * пользователя Rocket.Chat (RocketChat.dmWithFile).
 *
 * Логин Rocket.Chat получателя хранится в колонке пользователи.Rocket_Chat
 * (миграция sql/2026-12-31_stats_specs_rocket.sql); если логина нет —
 * страница спрашивает его при создании задания и сохраняет (saveUserRocket).
 *
 * Автоматизация сбора статистики: тот же фоновый поток раз в сутки
 * пересчитывает снимки item_stats по всем изделиям (marker.Name).
 *
 * Действия (statsData.jsp): list, users, saveUserRocket, save, delete, run,
 * runs, status, snapshotAll.
 */
public final class StatsTasks {

    public static final String THREAD_NAME = "stats-scheduler";
    /** Интервал проверки расписания, мс. */
    static final long TICK_MS = 30000L;
    /** Час автоматического пересчёта снимков статистики. */
    static final int AUTOMATION_HOUR = 3;

    private static volatile Thread worker;

    // ------------------------------------------------------------------ обработка

    public void handle(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String action = SpecWeb.param(req, "action");
        if (action.startsWith("task")) {              // taskList -> list, taskSave -> save ...
            action = action.substring(4).toLowerCase(java.util.Locale.ENGLISH);
        }
        try {
            if ("list".equals(action)) {
                list(resp);
            } else if ("users".equals(action)) {
                users(resp);
            } else if ("saveUserRocket".equals(action)) {
                saveUserRocket(req, resp);
            } else if ("save".equals(action)) {
                save(req, resp);
            } else if ("delete".equals(action)) {
                delete(req, resp);
            } else if ("run".equals(action)) {
                run(req, resp);
            } else if ("runs".equals(action)) {
                runs(req, resp);
            } else if ("status".equals(action)) {
                status(resp);
            } else if ("snapshotAll".equals(action)) {
                snapshotAll(req, resp);
            } else {
                SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Неизвестное действие: " + action);
            }
        } catch (IllegalArgumentException ex) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, String.valueOf(ex.getMessage()));
        } catch (SQLException ex) {
            SpecWeb.error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка базы данных: " + ex.getMessage());
        } catch (RuntimeException ex) {
            SpecWeb.error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка обработки: " + ex);
        }
    }

    // ------------------------------------------------------------------ чтение

    /** Список заданий (+ последние выполнения). */
    void list(HttpServletResponse resp) throws SQLException, IOException {
        List<Map<String, Object>> rows = Db.query("SELECT * FROM stats_tasks ORDER BY ID");
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"ok\":true,\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            SpecWeb.rowJson(sb, rows.get(i));
        }
        sb.append("]}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    /** Пользователи портала + их логины Rocket.Chat (колонка может отсутствовать). */
    void users(HttpServletResponse resp) throws SQLException, IOException {
        Connection con = null;
        try {
            con = Db.open();
            boolean hasCol = Db.columnExists(con, "пользователи", "Rocket_Chat");
            List<Map<String, Object>> rows = Db.query(con, hasCol
                    ? "SELECT ID, Name, FName, PName, Допуск, Rocket_Chat FROM пользователи ORDER BY Name"
                    : "SELECT ID, Name, FName, PName, Допуск FROM пользователи ORDER BY Name");
            StringBuilder sb = new StringBuilder(4096);
            sb.append("{\"ok\":true,\"column\":").append(hasCol);
            sb.append(",\"users\":[");
            for (int i = 0; i < rows.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                SpecWeb.rowJson(sb, rows.get(i));
            }
            sb.append("]}");
            SpecWeb.writeJson(resp, sb.toString());
        } finally {
            Db.close(con);
        }
    }

    /** История выполнения задания. */
    void runs(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        int id = intParam(req, "id", 0, 0, 100000000);
        List<Map<String, Object>> rows = Db.query("SELECT * FROM stats_task_runs WHERE TaskID = ?"
                + " ORDER BY ID DESC LIMIT 50", Integer.valueOf(id));
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"ok\":true,\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            SpecWeb.rowJson(sb, rows.get(i));
        }
        sb.append("]}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    /** Состояние планировщика и Rocket.Chat. */
    void status(HttpServletResponse resp) throws SQLException, IOException {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ok\":true,\"scheduler\":").append(isRunning());
        sb.append(",\"rocket\":");
        Map<String, Object> rc = RocketChat.describe();
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> e : rc.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            StatsJson.str(sb, e.getKey());
            sb.append(':');
            StatsJson.val(sb, e.getValue());
        }
        sb.append("}}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    // ------------------------------------------------------------------ запись

    /** Сохранение логина Rocket.Chat пользователя (заполняется при создании задания). */
    void saveUserRocket(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        int userId = intParam(req, "userId", 0, 1, 100000000);
        String rocket = SpecWeb.param(req, "rocket");
        if (userId == 0) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Не выбран пользователь");
            return;
        }
        if (rocket.length() == 0) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Логин Rocket.Chat пуст");
            return;
        }
        Connection con = null;
        try {
            con = Db.open();
            if (!Db.columnExists(con, "пользователи", "Rocket_Chat")) {
                SpecWeb.error(resp, HttpServletResponse.SC_PRECONDITION_FAILED,
                        "Нет колонки пользователи.Rocket_Chat — выполните sql/2026-12-31_stats_specs_rocket.sql");
                return;
            }
            int updated = Db.update(con, "UPDATE `пользователи` SET `Rocket_Chat` = ? WHERE `ID` = ?",
                    rocket, Integer.valueOf(userId));
            if (updated == 0) {
                SpecWeb.error(resp, HttpServletResponse.SC_NOT_FOUND, "Пользователь не найден: " + userId);
                return;
            }
            SpecWeb.writeJson(resp, "{\"ok\":true,\"userId\":" + userId + ",\"rocket\":"
                    + SpecWeb.jsonStr(rocket) + "}");
        } finally {
            Db.close(con);
        }
    }

    /**
     * Создание/обновление задания. Обязательны: item, userId, rocketUser, schedule.
     * Rocket-логин берется из пользователя (или из параметра — и сохраняется).
     */
    void save(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        int id = intParam(req, "id", 0, 0, 100000000);
        String item = SpecWeb.param(req, "item");
        int userId = intParam(req, "userId", 0, 0, 100000000);
        String rocket = SpecWeb.param(req, "rocket");
        String param = SpecWeb.param(req, "param");
        String period = SpecWeb.param(req, "period");
        String schedule = SpecWeb.param(req, "schedule");
        String runAt = SpecWeb.param(req, "runAt");
        int weekday = intParam(req, "weekday", 1, 1, 7);
        int dayOfMonth = intParam(req, "dayOfMonth", 1, 1, 31);
        int withPdf = "1".equals(SpecWeb.param(req, "withPdf")) ? 1 : 0;
        int enabled = "0".equals(SpecWeb.param(req, "enabled")) ? 0 : 1;
        if (item.length() == 0) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Не задано изделие");
            return;
        }
        if (!"day".equals(period) && !"week".equals(period) && !"month".equals(period) && !"all".equals(period)) {
            period = "week";
        }
        if (!"manual".equals(schedule) && !"hourly".equals(schedule) && !"daily".equals(schedule)
                && !"weekly".equals(schedule) && !"monthly".equals(schedule)) {
            schedule = "daily";
        }
        if (runAt.length() == 0 || !runAt.matches("[0-9]{1,2}:[0-9]{2}")) {
            runAt = "08:00";
        }
        Connection con = null;
        try {
            con = Db.open();
            String userName = "";
            if (userId > 0) {
                Object n = Db.scalar(con, "SELECT Name FROM пользователи WHERE ID = ?", Integer.valueOf(userId));
                userName = n == null ? "" : String.valueOf(n);
                if (userName.length() == 0) {
                    SpecWeb.error(resp, HttpServletResponse.SC_NOT_FOUND, "Пользователь не найден: " + userId);
                    return;
                }
                if (Db.columnExists(con, "пользователи", "Rocket_Chat")) {
                    Object r = Db.scalar(con, "SELECT Rocket_Chat FROM пользователи WHERE ID = ?",
                            Integer.valueOf(userId));
                    if (r != null && String.valueOf(r).trim().length() > 0) {
                        rocket = String.valueOf(r).trim();
                    }
                }
            }
            if (rocket.length() == 0) {
                SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "У пользователя нет логина Rocket.Chat — укажите его при создании задания");
                return;
            }
            Date next = nextRun(schedule, runAt, weekday, dayOfMonth, new Date());
            if (id > 0) {
                Db.update(con, "UPDATE stats_tasks SET Item=?, Param=?, Period=?, UserID=?, UserName=?,"
                        + " RocketUser=?, Schedule=?, RunAt=?, WeekDay=?, DayOfMonth=?, WithPdf=?, Enabled=?,"
                        + " NextRun=? WHERE ID=?", item, param, period, Integer.valueOf(userId), userName,
                        rocket, schedule, runAt, Integer.valueOf(weekday), Integer.valueOf(dayOfMonth),
                        Integer.valueOf(withPdf), Integer.valueOf(enabled), new Timestamp(next.getTime()),
                        Integer.valueOf(id));
                SpecWeb.writeJson(resp, "{\"ok\":true,\"id\":" + id + "}");
            } else {
                Object key = Db.scalar(con, "SELECT MAX(ID) FROM stats_tasks");
                int newId = key == null || String.valueOf(key).length() == 0 ? 1
                        : Integer.parseInt(String.valueOf(key)) + 1;
                Db.update(con, "INSERT INTO stats_tasks (ID, Item, Param, Period, UserID, UserName,"
                        + " RocketUser, Schedule, RunAt, WeekDay, DayOfMonth, WithPdf, Enabled, NextRun,"
                        + " CreatedBy, CreatedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        Integer.valueOf(newId), item, param, period, Integer.valueOf(userId), userName,
                        rocket, schedule, runAt, Integer.valueOf(weekday), Integer.valueOf(dayOfMonth),
                        Integer.valueOf(withPdf), Integer.valueOf(enabled), new Timestamp(next.getTime()),
                        userName, new Timestamp(System.currentTimeMillis()));
                SpecWeb.writeJson(resp, "{\"ok\":true,\"id\":" + newId + "}");
            }
        } finally {
            Db.close(con);
        }
    }

    /** Удаление задания. */
    void delete(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        int id = intParam(req, "id", 0, 0, 100000000);
        if (id == 0) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Не задано задание");
            return;
        }
        Db.update("DELETE FROM stats_task_runs WHERE TaskID = ?", Integer.valueOf(id));
        int deleted = Db.update("DELETE FROM stats_tasks WHERE ID = ?", Integer.valueOf(id));
        if (deleted == 0) {
            SpecWeb.error(resp, HttpServletResponse.SC_NOT_FOUND, "Задание не найдено: " + id);
            return;
        }
        SpecWeb.writeJson(resp, "{\"ok\":true,\"deleted\":" + deleted + "}");
    }

    /** Ручной запуск задания (и пересчёт снимков — snapshotAll). */
    void run(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        int id = intParam(req, "id", 0, 0, 100000000);
        final Task t = readTask(id);
        if (t == null) {
            SpecWeb.error(resp, HttpServletResponse.SC_NOT_FOUND, "Задание не найдено: " + id);
            return;
        }
        final boolean manual = !"1".equals(SpecWeb.param(req, "scheduled"));
        // расчёт в текущем потоке: ответ ждёт результата (обычно секунды)
        RunResult r = execute(t, manual);
        SpecWeb.writeJson(resp, "{\"ok\":" + r.ok + ",\"message\":"
                + SpecWeb.jsonStr(r.summary) + ",\"error\":" + SpecWeb.jsonStr(r.error) + "}");
    }

    /** Ручной пересчёт снимков статистики по всем изделиям. */
    void snapshotAll(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        int n = recomputeSnapshots();
        SpecWeb.writeJson(resp, "{\"ok\":true,\"items\":" + n + "}");
    }

    // ------------------------------------------------------------------ модель

    /** Задание (строка stats_tasks). */
    static final class Task {

        int id;
        String item;
        String param;
        String period;
        int userId;
        String userName;
        String rocketUser;
        String schedule;
        String runAt;
        int weekday;
        int dayOfMonth;
        int withPdf;
        int enabled;
    }

    static Task readTask(int id) throws SQLException {
        if (id <= 0) {
            return null;
        }
        List<Map<String, Object>> rows = Db.query("SELECT * FROM stats_tasks WHERE ID = ? LIMIT 1",
                Integer.valueOf(id));
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> r = rows.get(0);
        Task t = new Task();
        t.id = Integer.parseInt(String.valueOf(r.get("ID")));
        t.item = str(r.get("Item"));
        t.param = str(r.get("Param"));
        t.period = str(r.get("Period"));
        t.userId = parseInt(r.get("UserID"));
        t.userName = str(r.get("UserName"));
        t.rocketUser = str(r.get("RocketUser"));
        t.schedule = str(r.get("Schedule"));
        t.runAt = str(r.get("RunAt"));
        t.weekday = parseInt(r.get("WeekDay"));
        t.dayOfMonth = parseInt(r.get("DayOfMonth"));
        t.withPdf = parseInt(r.get("WithPdf"));
        t.enabled = parseInt(r.get("Enabled"));
        return t;
    }

    static RunResult execute(Task t, boolean manual) {
        RunResult r = new RunResult();
        r.ok = false;
        try {
            StatsWeb web = new StatsWeb();
            StatsWeb.ItemStats st = web.computeItemStats(t.item, t.period, t.param);
            String now = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date());
            String message = StatsMessage.format(st, now);
            r.summary = StatsMessage.shortResult(message);
            // снимок статистики пишется при каждом выполнении (автоматизация сбора)
            storeSnapshot(st);
            if ("manual".equals(t.schedule) && t.rocketUser.length() == 0) {
                // ручной запуск без адресата — только пересчёт
                r.ok = true;
                r.summary = "Пересчитана статистика (адресат не задан): " + r.summary;
                finishRun(t, manual, true, r.summary);
                return r;
            }
            if (t.rocketUser.length() == 0) {
                r.error = "не задан логин Rocket.Chat";
                finishRun(t, manual, false, r.summary + " — " + r.error);
                return r;
            }
            RocketChat rc = new RocketChat(RocketChat.config());
            if (t.withPdf == 1) {
                byte[] pdf = pdfReport(st, now);
                String fileName = "stats_" + safeName(t.item) + "_"
                        + new SimpleDateFormat("yyyyMMdd_HHmm").format(new Date()) + ".pdf";
                rc.dmWithFile(t.rocketUser, message, fileName, "application/pdf", pdf);
            } else {
                rc.dm(t.rocketUser, message);
            }
            r.ok = true;
            finishRun(t, manual, true, "отправлено " + t.rocketUser + ": " + r.summary);
        } catch (Throwable ex) {
            r.error = String.valueOf(ex);
            r.summary = r.summary == null ? "" : r.summary;
            try {
                finishRun(t, manual, false, r.summary + " — ошибка: " + RocketChat.cut(String.valueOf(ex), 400));
            } catch (SQLException ignored) {
                // история не записалась — результат уже в ответе
            }
        }
        return r;
    }

    static final class RunResult {

        boolean ok;
        String summary = "";
        String error;
    }

    /** Обновление задания после выполнения + запись истории. */
    static void finishRun(Task t, boolean manual, boolean ok, String result) throws SQLException {
        Date now = new Date();
        if (!"manual".equals(t.schedule)) {
            Date next = nextRun(t.schedule, t.runAt, t.weekday, t.dayOfMonth, now);
            Db.update("UPDATE stats_tasks SET LastRun=?, NextRun=?, LastStatus=?, LastResult=? WHERE ID=?",
                    new Timestamp(now.getTime()), new Timestamp(next.getTime()), ok ? "OK" : "ERROR",
                    result, Integer.valueOf(t.id));
        } else {
            Db.update("UPDATE stats_tasks SET LastRun=?, LastStatus=?, LastResult=? WHERE ID=?",
                    new Timestamp(now.getTime()), ok ? "OK" : "ERROR", result, Integer.valueOf(t.id));
        }
        Db.update("INSERT INTO stats_task_runs (TaskID, RanAt, Ok, Manual, Message) VALUES (?,?,?,?,?)",
                Integer.valueOf(t.id), new Timestamp(now.getTime()), Integer.valueOf(ok ? 1 : 0),
                Integer.valueOf(manual ? 1 : 0), result);
    }

    /** PDF-отчёт (шрифты DejaVu из web/fonts). */
    public static byte[] pdfReport(StatsWeb.ItemStats st, String generatedAt) {
        try {
            byte[] reg = StatsReportPdf.readFont("web/fonts/DejaVuSans.ttf");
            byte[] bold = StatsReportPdf.readFont("web/fonts/DejaVuSans-Bold.ttf");
            return new StatsReportPdf(reg, bold).build(st, generatedAt);
        } catch (IOException ex) {
            throw new IllegalStateException("шрифты отчёта недоступны: " + ex, ex);
        }
    }

    /** Снимок статистики изделия в item_stats (UPSERT). */
    static void storeSnapshot(StatsWeb.ItemStats st) throws SQLException {
        Connection con = null;
        try {
            con = Db.open();
            if (!Db.tableExists(con, "item_stats")) {
                return;
            }
            Timestamp now = new Timestamp(System.currentTimeMillis());
            int parties = st.partyMsk.size();
            int measured = 0;
            for (int c : st.partyCount) {
                measured += c;
            }
            for (StatsWeb.ParamResult p : st.params) {
                Db.update(con, "INSERT INTO item_stats (Item, Param, Period, N, Good, Bad, MinV, MaxV,"
                        + " Avg, Median, StdDev, MskCount, ComputedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)"
                        + " ON DUPLICATE KEY UPDATE N=VALUES(N), Good=VALUES(Good), Bad=VALUES(Bad),"
                        + " MinV=VALUES(MinV), MaxV=VALUES(MaxV), Avg=VALUES(Avg), Median=VALUES(Median),"
                        + " StdDev=VALUES(StdDev), MskCount=VALUES(MskCount), ComputedAt=VALUES(ComputedAt)",
                        st.item, p.column, st.period, Integer.valueOf(measured), Long.valueOf(st.good),
                        Long.valueOf(st.bad), Double.valueOf(p.stat.min), Double.valueOf(p.stat.max),
                        Double.valueOf(p.stat.avg), Double.valueOf(p.stat.median),
                        Double.valueOf(p.stat.stdDev), Integer.valueOf(parties), now);
            }
        } finally {
            Db.close(con);
        }
    }

    /** Пересчёт снимков по всем изделиям (автоматизация сбора статистики). */
    static int recomputeSnapshots() {
        int n = 0;
        try {
            List<Map<String, Object>> items = Db.query("SELECT DISTINCT Name FROM marker"
                    + " WHERE Name IS NOT NULL AND Name <> '' ORDER BY Name LIMIT 500");
            StatsWeb web = new StatsWeb();
            for (Map<String, Object> i : items) {
                String item = String.valueOf(i.get("Name"));
                try {
                    StatsWeb.ItemStats st = web.computeItemStats(item, "day", null);
                    storeSnapshot(st);
                    st = web.computeItemStats(item, "week", null);
                    storeSnapshot(st);
                    st = web.computeItemStats(item, "month", null);
                    storeSnapshot(st);
                    n++;
                } catch (SQLException ex) {
                    System.err.println("[stats] снимок " + item + ": " + ex);
                }
            }
        } catch (SQLException ex) {
            System.err.println("[stats] список изделий: " + ex);
        }
        return n;
    }

    // ------------------------------------------------------------------ расписание

    /**
     * Следующий момент запуска после now.
     * manual -> null (только вручную; в БД пишем NULL).
     */
    public static Date nextRun(String schedule, String runAt, int weekday, int dayOfMonth, Date now) {
        Calendar c = Calendar.getInstance();
        c.setTime(now);
        int[] hm = parseTime(runAt);
        if ("hourly".equals(schedule)) {
            c.set(Calendar.MINUTE, hm[1]);
            c.set(Calendar.SECOND, 0);
            c.add(Calendar.HOUR_OF_DAY, 1);
            return c.getTime();
        }
        if ("daily".equals(schedule)) {
            setAt(c, hm);
            if (c.getTime().before(now) || c.getTime().equals(now)) {
                c.add(Calendar.DAY_OF_MONTH, 1);
            }
            return c.getTime();
        }
        if ("weekly".equals(schedule)) {
            setAt(c, hm);
            for (int i = 0; i <= 8; i++) {
                if ((c.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY && weekday == 1)
                        || dayOfWeekRu(c) == weekday) {
                    if (c.getTime().after(now)) {
                        return c.getTime();
                    }
                }
                c.add(Calendar.DAY_OF_MONTH, 1);
                setAt(c, hm);
            }
            return c.getTime();
        }
        if ("monthly".equals(schedule)) {
            setAt(c, hm);
            for (int i = 0; i <= 40; i++) {
                if (c.get(Calendar.DAY_OF_MONTH) == dayOfMonth && c.getTime().after(now)) {
                    return c.getTime();
                }
                c.add(Calendar.DAY_OF_MONTH, 1);
                setAt(c, hm);
                if (c.get(Calendar.DAY_OF_MONTH) == dayOfMonth) {
                    return c.getTime();
                }
            }
            return c.getTime();
        }
        return null;
    }

    private static void setAt(Calendar c, int[] hm) {
        c.set(Calendar.HOUR_OF_DAY, hm[0]);
        c.set(Calendar.MINUTE, hm[1]);
        c.set(Calendar.SECOND, 0);
    }

    /** День недели по-русски: 1=Пн..7=Вс. */
    static int dayOfWeekRu(Calendar c) {
        int j = c.get(Calendar.DAY_OF_WEEK);        // 1=Вс..7=Сб
        return j == Calendar.SUNDAY ? 7 : j - 1;
    }

    /** «08:05» -> {8, 5}. */
    public static int[] parseTime(String runAt) {
        try {
            int i = runAt.indexOf(':');
            return new int[]{Integer.parseInt(runAt.substring(0, i)),
                Integer.parseInt(runAt.substring(i + 1))};
        } catch (RuntimeException ex) {
            return new int[]{8, 0};
        }
    }

    private static String safeName(String s) {
        return s == null ? "item" : s.replaceAll("[^A-Za-z0-9А-Яа-я_-]", "_");
    }

    // ================================================================== поток

    public static boolean isRunning() {
        return worker != null && worker.isAlive();
    }

    /** Запуск планировщика (StatsContextListener при старте приложения). */
    public static synchronized void start() {
        if (isRunning()) {
            return;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                loop();
            }
        }, THREAD_NAME);
        t.setDaemon(true);
        worker = t;
        t.start();
        System.err.println("[stats] планировщик заданий запущен");
    }

    public static synchronized void stop() {
        Thread t = worker;
        worker = null;
        if (t != null) {
            t.interrupt();
            try {
                t.join(3000L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void loop() {
        String snapshotDate = "";
        while (worker != null && Thread.currentThread() == worker && !Thread.currentThread().isInterrupted()) {
            try {
                Calendar now = Calendar.getInstance();
                String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
                if (now.get(Calendar.HOUR_OF_DAY) >= AUTOMATION_HOUR && !snapshotDate.equals(today)) {
                    final int items = recomputeSnapshots();
                    snapshotDate = today;
                    System.err.println("[stats] снимки статистики пересчитаны: изделий " + items);
                }
                runDueTasks();
                Thread.sleep(TICK_MS);
            } catch (InterruptedException ex) {
                return;
            } catch (Throwable ex) {
                System.err.println("[stats] планировщик: " + ex);
                try {
                    Thread.sleep(TICK_MS);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }

    /** Запуск всех заданий, чей NextRun уже наступил (пакет, по одному). */
    static int runDueTasks() {
        int started = 0;
        try {
            List<Map<String, Object>> due = Db.query("SELECT ID FROM stats_tasks WHERE Enabled = 1"
                    + " AND Schedule <> 'manual' AND NextRun IS NOT NULL AND NextRun <= ?"
                    + " ORDER BY NextRun LIMIT 20", new Timestamp(System.currentTimeMillis()));
            for (Map<String, Object> r : due) {
                int id = Integer.parseInt(String.valueOf(r.get("ID")));
                Task t = readTask(id);
                if (t == null) {
                    continue;
                }
                execute(t, false);
                started++;
            }
        } catch (SQLException ex) {
            System.err.println("[stats] расписание: " + ex);
        }
        return started;
    }

    // ------------------------------------------------------------------ утилиты

    static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    static int parseInt(Object v) {
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    static int intParam(HttpServletRequest req, String name, int def, int min, int max) {
        try {
            long v = Long.parseLong(SpecWeb.param(req, name));
            return (int) Math.max(min, Math.min(max, v));
        } catch (RuntimeException ex) {
            return def;
        }
    }

    /** Слушатель жизненного цикла: запуск/остановка планировщика. */
    public static final class Listener implements ServletContextListener {

        public void contextInitialized(ServletContextEvent sce) {
            start();
        }

        public void contextDestroyed(ServletContextEvent sce) {
            stop();
        }
    }
}
