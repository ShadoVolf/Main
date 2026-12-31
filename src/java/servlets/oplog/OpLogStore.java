/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Доступ к локальной базе журнала (SQLite, драйвер org.xerial sqlite-jdbc).
 *
 * Схема (создаётся при первом запуске):
 * <pre>
 *   oplog(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, level, type, source,
 *         action, status, duration_ms, user, ip, message, error)
 *   индексы: ts, (level, ts), (type, ts), source
 * </pre>
 *
 * Потоки: ровно ОДНО соединение на всё приложение, все операции выполняются под
 * блокировкой lock. SQLite всё равно выполняет операции последовательно, а один
 * объект соединения проще закрыть при остановке, и он не может «утечь». Пакетная
 * запись идёт из единственного фонового потока (см. OpLog), страница просмотра
 * читает между пакетами — запросы идут по индексам и удерживают блокировку
 * миллисекунды; очередь событий в OpLog компенсирует редкие задержки.
 *
 * Режим WAL: файл oplog.db-wal живёт рядом с базой; при обслуживании и при
 * закрытии выполняется контрольная точка, поэтому WAL-файл не растёт бесконечно.
 * Все значения в SQL передаются только параметрами PreparedStatement; в текст
 * запроса попадают исключительно целые числа, вычисленные самим журналом
 * (лимиты строк, границы времени).
 */
final class OpLogStore {

    static final String URL_PREFIX = "jdbc:sqlite:";
    static final int BUSY_TIMEOUT_MS = 5000;

    private static final String SQL_INSERT = "INSERT INTO oplog(ts, level, type, source, action, status,"
            + " duration_ms, user, ip, message, error) VALUES (?,?,?,?,?,?,?,?,?,?,?)";
    private static final String SQL_COLUMNS = "id, ts, level, type, source, action, status, duration_ms,"
            + " user, ip, message, error";
    private static final String SQL_SELECT = "SELECT " + SQL_COLUMNS + " FROM oplog";

    private final Object lock = new Object();
    private final File dbFile;
    private final OpLogConfig cfg;
    private Connection connection;
    private PreparedStatement insert;

    /** Счётчики последнего обслуживания (для диагностики). */
    long lastMaintenanceMs = 0L;
    long lastDeletedByAge = 0L;
    long lastDeletedByLimit = 0L;

    OpLogStore(File dbFile, OpLogConfig cfg) {
        this.dbFile = dbFile;
        this.cfg = cfg;
    }

    File getDbFile() {
        return dbFile;
    }

    File getWalFile() {
        return new File(dbFile.getPath() + "-wal");
    }

    boolean exists() {
        return dbFile.isFile();
    }

    /** Открывает соединение, применяет прагмы, создаёт схему. Повторный вызов безвреден. */
    void open() throws SQLException, IOException {
        synchronized (lock) {
            if (connection != null) {
                return;
            }
            File parent = dbFile.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
                throw new IOException("Не удалось создать каталог журнала: " + parent);
            }
            try {
                // Явная загрузка драйвера: класс загружается загрузчиком веб-приложения,
                // и Tomcat при остановке приложения снимает его из DriverManager
                Class.forName("org.sqlite.JDBC");
            } catch (ClassNotFoundException ex) {
                throw new SQLException("Драйвер SQLite (sqlite-jdbc) отсутствует в WEB-INF/lib", ex);
            }
            Properties props = new Properties();
            props.setProperty("busy_timeout", String.valueOf(BUSY_TIMEOUT_MS));
            Connection con = DriverManager.getConnection(URL_PREFIX + dbFile.getAbsolutePath(), props);
            try {
                applyPragmas(con);
                con.setAutoCommit(true);
                createSchema(con);
                insert = con.prepareStatement(SQL_INSERT);
                connection = con;
            } catch (SQLException ex) {
                try {
                    con.close();
                } catch (SQLException ignored) {
                    // исходное исключение важнее
                }
                throw ex;
            }
        }
    }

    private static void applyPragmas(Connection con) throws SQLException {
        Statement st = con.createStatement();
        try {
            // WAL: читатели не блокируют писателя, при сбое питания база не портится
            st.execute("PRAGMA journal_mode=WAL");
            // NORMAL: в WAL-режиме достаточно надёжно и заметно быстрее FULL
            st.execute("PRAGMA synchronous=NORMAL");
            st.execute("PRAGMA busy_timeout=" + BUSY_TIMEOUT_MS);
            st.execute("PRAGMA cache_size=-8000");
        } finally {
            st.close();
        }
    }

    private static void createSchema(Connection con) throws SQLException {
        Statement ddl = con.createStatement();
        try {
            ddl.executeUpdate("CREATE TABLE IF NOT EXISTS oplog ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "ts INTEGER NOT NULL, "
                    + "level TEXT NOT NULL, "
                    + "type TEXT NOT NULL, "
                    + "source TEXT NOT NULL, "
                    + "action TEXT NOT NULL, "
                    + "status INTEGER NOT NULL DEFAULT 0, "
                    + "duration_ms INTEGER NOT NULL DEFAULT 0, "
                    + "user TEXT, "
                    + "ip TEXT, "
                    + "message TEXT, "
                    + "error TEXT)");
            ddl.executeUpdate("CREATE INDEX IF NOT EXISTS idx_oplog_ts ON oplog(ts)");
            ddl.executeUpdate("CREATE INDEX IF NOT EXISTS idx_oplog_level_ts ON oplog(level, ts)");
            ddl.executeUpdate("CREATE INDEX IF NOT EXISTS idx_oplog_type_ts ON oplog(type, ts)");
            ddl.executeUpdate("CREATE INDEX IF NOT EXISTS idx_oplog_source ON oplog(source)");
        } finally {
            ddl.close();
        }
    }

    /** Закрывает соединение; безопасно вызывать повторно. */
    void close() {
        synchronized (lock) {
            if (insert != null) {
                try {
                    insert.close();
                } catch (SQLException ignored) {
                    // соединение всё равно закрывается
                }
                insert = null;
            }
            Connection con = connection;
            connection = null;
            if (con != null) {
                try {
                    if (!con.isClosed()) {
                        checkpoint(con, "TRUNCATE");
                    }
                } catch (SQLException ignored) {
                    // на закрытии не важно
                }
                try {
                    con.close();
                } catch (SQLException ignored) {
                    // ничего сделать нельзя
                }
            }
        }
    }

    boolean isClosed() {
        synchronized (lock) {
            return connection == null;
        }
    }

    private static void checkpoint(Connection con, String mode) throws SQLException {
        Statement st = con.createStatement();
        try {
            st.execute("PRAGMA wal_checkpoint(" + mode + ")");
        } finally {
            st.close();
        }
    }

    private void checkOpen() throws SQLException {
        if (connection == null) {
            throw new SQLException("journal store is closed");
        }
    }

    /** Вставляет пакет записей одной транзакцией (либо весь пакет, либо ничего). */
    void insert(List<OpLogEvent> events) throws SQLException {
        if (events == null || events.isEmpty()) {
            return;
        }
        synchronized (lock) {
            checkOpen();
            boolean oldAuto = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                for (OpLogEvent e : events) {
                    fill(insert, e);
                    insert.addBatch();
                }
                insert.executeBatch();
                connection.commit();
            } catch (SQLException ex) {
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                    // исходная ошибка важнее
                }
                throw ex;
            } finally {
                try {
                    connection.setAutoCommit(oldAuto);
                } catch (SQLException ignored) {
                    // соединение останется в режиме без автофиксации только при его потере
                }
            }
        }
    }

    private static void fill(PreparedStatement ps, OpLogEvent e) throws SQLException {
        ps.setLong(1, e.ts);
        ps.setString(2, e.level);
        ps.setString(3, e.type);
        ps.setString(4, e.source);
        ps.setString(5, e.action);
        ps.setInt(6, e.status);
        ps.setLong(7, e.durationMs);
        ps.setString(8, e.user);
        ps.setString(9, e.ip);
        ps.setString(10, e.message);
        ps.setString(11, e.error);
    }

    /**
     * Удаление старых и избыточных записей (вызывается потоком обслуживания).
     * Сначала удаляются записи старше retentionDays, затем — если строк больше
     * maxRows — самые старые рутинные запросы (INFO/REQUEST), а если и этого
     * мало, самые старые записи любого вида: объём файла ограничен всегда.
     *
     * @return массив {удалено по возрасту, удалено по пределу строк}
     */
    long[] runMaintenance(long now) throws SQLException {
        synchronized (lock) {
            checkOpen();
            long byAge = 0L;
            long byLimit = 0L;
            long oldTs = now - cfg.retentionDays * 24L * 60L * 60L * 1000L;
            PreparedStatement delOld = connection.prepareStatement("DELETE FROM oplog WHERE ts < ?");
            PreparedStatement delRequests = connection.prepareStatement("DELETE FROM oplog WHERE id IN ("
                    + "SELECT id FROM oplog WHERE level = ? AND type = ? ORDER BY id LIMIT ?)");
            PreparedStatement delAny = connection.prepareStatement("DELETE FROM oplog WHERE id IN ("
                    + "SELECT id FROM oplog ORDER BY id LIMIT ?)");
            try {
                delOld.setLong(1, oldTs);
                byAge = delOld.executeUpdate();
                long total = countAllLocked();
                if (total > cfg.maxRows) {
                    long excess = total - cfg.maxRows;
                    delRequests.setString(1, OpLogEvent.LEVEL_INFO);
                    delRequests.setString(2, OpLogEvent.TYPE_REQUEST);
                    delRequests.setLong(3, excess);
                    byLimit = delRequests.executeUpdate();
                    total = countAllLocked();
                    if (total > cfg.maxRows) {
                        delAny.setLong(1, total - cfg.maxRows);
                        byLimit += delAny.executeUpdate();
                    }
                }
                // контрольная точка: содержимое oplog.db-wal переносится в основной файл
                checkpoint(connection, "PASSIVE");
            } finally {
                delOld.close();
                delRequests.close();
                delAny.close();
            }
            lastMaintenanceMs = System.currentTimeMillis();
            lastDeletedByAge = byAge;
            lastDeletedByLimit = byLimit;
            return new long[]{byAge, byLimit};
        }
    }

    private long countAllLocked() throws SQLException {
        Statement st = connection.createStatement();
        try {
            ResultSet rs = st.executeQuery("SELECT count(*) FROM oplog");
            try {
                rs.next();
                return rs.getLong(1);
            } finally {
                rs.close();
            }
        } finally {
            st.close();
        }
    }

    /** Общее число записей. */
    long countAll() throws SQLException {
        synchronized (lock) {
            checkOpen();
            return countAllLocked();
        }
    }

    /** Число записей, подходящих под фильтр. */
    long count(OpLogFilter f) throws SQLException {
        synchronized (lock) {
            checkOpen();
            List<Object> params = new ArrayList<Object>();
            String where = f.buildWhere(params);
            PreparedStatement ps = connection.prepareStatement("SELECT count(*) FROM oplog"
                    + (where == null ? "" : " WHERE " + where));
            try {
                bind(ps, params);
                ResultSet rs = ps.executeQuery();
                try {
                    rs.next();
                    return rs.getLong(1);
                } finally {
                    rs.close();
                }
            } finally {
                ps.close();
            }
        }
    }

    /** Страница записей, начиная с самых новых (ORDER BY id DESC). */
    List<OpLogEvent> query(OpLogFilter f) throws SQLException {
        synchronized (lock) {
            checkOpen();
            List<Object> params = new ArrayList<Object>();
            String where = f.buildWhere(params);
            PreparedStatement ps = connection.prepareStatement(SQL_SELECT
                    + (where == null ? "" : " WHERE " + where) + " ORDER BY id DESC LIMIT ? OFFSET ?");
            try {
                bind(ps, params);
                ps.setInt(params.size() + 1, f.limit);
                ps.setInt(params.size() + 2, f.offset);
                ResultSet rs = ps.executeQuery();
                try {
                    List<OpLogEvent> res = new ArrayList<OpLogEvent>();
                    while (rs.next()) {
                        res.add(readRow(rs));
                    }
                    return res;
                } finally {
                    rs.close();
                }
            } finally {
                ps.close();
            }
        }
    }

    /** Потоковое чтение для экспорта: обработчик вызывается под блокировкой соединения. */
    void forEach(OpLogFilter f, RowVisitor visitor) throws SQLException {
        synchronized (lock) {
            checkOpen();
            List<Object> params = new ArrayList<Object>();
            String where = f.buildWhere(params);
            PreparedStatement ps = connection.prepareStatement(SQL_SELECT
                    + (where == null ? "" : " WHERE " + where) + " ORDER BY id DESC LIMIT ?");
            try {
                bind(ps, params);
                ps.setInt(params.size() + 1, f.limit);
                ResultSet rs = ps.executeQuery();
                try {
                    while (rs.next()) {
                        visitor.visit(readRow(rs));
                    }
                } finally {
                    rs.close();
                }
            } finally {
                ps.close();
            }
        }
    }

    interface RowVisitor {
        void visit(OpLogEvent row);
    }

    private static OpLogEvent readRow(ResultSet rs) throws SQLException {
        OpLogEvent e = new OpLogEvent(rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getInt(7), rs.getLong(8), rs.getString(9), rs.getString(10),
                rs.getString(11), rs.getString(12));
        e.id = rs.getLong(1);
        return e;
    }

    /** Сводка: количество записей по уровням за последние час/сутки/7/30 суток и всего. */
    Map<String, Object> stats(long now) throws SQLException {
        synchronized (lock) {
            checkOpen();
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            PreparedStatement ps = connection.prepareStatement("SELECT level, count(*) FROM oplog"
                    + " WHERE ts >= ? GROUP BY level");
            try {
                long[] windows = {1L, 24L, 7L * 24L, 30L * 24L};
                for (long window : windows) {
                    ps.setLong(1, now - window * 60L * 60L * 1000L);
                    ResultSet rs = ps.executeQuery();
                    try {
                        while (rs.next()) {
                            m.put(rs.getString(1) + "_" + window, Long.valueOf(rs.getLong(2)));
                        }
                    } finally {
                        rs.close();
                    }
                }
            } finally {
                ps.close();
            }
            Statement st = connection.createStatement();
            try {
                ResultSet rs = st.executeQuery("SELECT count(*), min(ts), max(ts) FROM oplog");
                try {
                    rs.next();
                    m.put("total", Long.valueOf(rs.getLong(1)));
                    m.put("oldest", rs.wasNull() ? null : Long.valueOf(rs.getLong(2)));
                    long newest = rs.getLong(3);
                    m.put("newest", rs.wasNull() ? null : Long.valueOf(newest));
                } finally {
                    rs.close();
                }
            } finally {
                st.close();
            }
            return m;
        }
    }

    /** Значения колонки (type/source/level/user) с количеством записей — для списков фильтра. */
    Map<String, Long> groupBy(String column) throws SQLException {
        String col;
        if ("type".equals(column)) {
            col = "type";
        } else if ("source".equals(column)) {
            col = "source";
        } else if ("level".equals(column)) {
            col = "level";
        } else if ("user".equals(column)) {
            col = "user";
        } else {
            throw new IllegalArgumentException("unsupported column: " + column);
        }
        synchronized (lock) {
            checkOpen();
            PreparedStatement ps = connection.prepareStatement("SELECT " + col + ", count(*) FROM oplog"
                    + " GROUP BY " + col + " ORDER BY count(*) DESC LIMIT 200");
            try {
                ResultSet rs = ps.executeQuery();
                try {
                    Map<String, Long> res = new LinkedHashMap<String, Long>();
                    while (rs.next()) {
                        String key = rs.getString(1);
                        res.put(key == null ? "" : key, Long.valueOf(rs.getLong(2)));
                    }
                    return res;
                } finally {
                    rs.close();
                }
            } finally {
                ps.close();
            }
        }
    }

    /**
     * Очистка журнала: удаляются записи старше olderThanTs (весь журнал при null).
     * @return число удалённых записей
     */
    int clear(Long olderThanTs) throws SQLException {
        synchronized (lock) {
            checkOpen();
            PreparedStatement del = connection.prepareStatement(olderThanTs == null
                    ? "DELETE FROM oplog" : "DELETE FROM oplog WHERE ts < ?");
            try {
                if (olderThanTs != null) {
                    del.setLong(1, olderThanTs.longValue());
                }
                int deleted = del.executeUpdate();
                checkpoint(connection, "TRUNCATE");
                return deleted;
            } finally {
                del.close();
            }
        }
    }

    /** Перестройка файла базы (освобождение места после массовых удалений) — только по команде администратора. */
    void vacuum() throws SQLException {
        synchronized (lock) {
            checkOpen();
            checkpoint(connection, "TRUNCATE");
            Statement st = connection.createStatement();
            try {
                st.execute("VACUUM");
            } finally {
                st.close();
            }
        }
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            ps.setObject(i + 1, params.get(i));
        }
    }

    /** Размер файлов базы (db + wal) в байтах. */
    long sizeBytes() {
        long size = dbFile.length();
        File wal = getWalFile();
        if (wal.isFile()) {
            size += wal.length();
        }
        return size;
    }
}
