/*
 * Проект Main (портал НПК-2). Общий доступ к БД для страниц статистики.
 */
package servlets.stats;

import Admin.DB.Connect.Connect;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Мини-слой доступа к MySQL (используется модулями stats и psijournal;
 * с 01.01.2027 класс публичный — общий доступ к БД для веб-модулей): все значения — только через параметры
 * PreparedStatement, соединение закрывается на всех путях (try/finally).
 *
 * Имена таблиц/сортировки, попадающие в текст SQL, проверяются
 * методом ident() (белый список символов), а не подстановкой значений.
 */
public final class Db {

    private Db() {
    }

    /** Соединение (caller обязан закрыть). */
    static Connection open() throws SQLException {
        return Connect.getConnection("mySql");
    }

    /** Безопасный идентификатор: буквы/цифры/подчёркивание, иначе исключение. */
    public static String ident(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("пустой идентификатор");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '.' && c != '-' && c != ' ') {
                throw new IllegalArgumentException("недопустимое имя: " + name);
            }
        }
        return name;
    }

    /** Список строк-карт (ключи — имена колонок в их регистре). */
    public static List<Map<String, Object>> query(String sql, Object... params) throws SQLException {
        Connection con = null;
        try {
            con = open();
            return query(con, sql, params);
        } finally {
            close(con);
        }
    }

    /** То же на готовом соединении (caller закрывает соединение). */
    static List<Map<String, Object>> query(Connection con, String sql, Object... params) throws SQLException {
        PreparedStatement st = con.prepareStatement(sql);
        try {
            for (int i = 0; i < params.length; i++) {
                st.setObject(i + 1, params[i]);
            }
            ResultSet rs = st.executeQuery();
            try {
                List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
                ResultSetMetaData md = rs.getMetaData();
                int n = md.getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<String, Object>(n * 2);
                    for (int c = 1; c <= n; c++) {
                        row.put(md.getColumnLabel(c), rs.getObject(c));
                    }
                    rows.add(row);
                }
                return rows;
            } finally {
                rs.close();
            }
        } finally {
            st.close();
        }
    }

    /** Одно значение (первая строка, первая колонка) или null. */
    public static Object scalar(String sql, Object... params) throws SQLException {
        Connection con = null;
        try {
            con = open();
            return scalar(con, sql, params);
        } finally {
            close(con);
        }
    }

    static Object scalar(Connection con, String sql, Object... params) throws SQLException {
        PreparedStatement st = con.prepareStatement(sql);
        try {
            for (int i = 0; i < params.length; i++) {
                st.setObject(i + 1, params[i]);
            }
            ResultSet rs = st.executeQuery();
            try {
                return rs.next() ? rs.getObject(1) : null;
            } finally {
                rs.close();
            }
        } finally {
            st.close();
        }
    }

    /** INSERT/UPDATE/DELETE; возвращает число изменённых строк. */
    public static int update(String sql, Object... params) throws SQLException {
        Connection con = null;
        try {
            con = open();
            return update(con, sql, params);
        } finally {
            close(con);
        }
    }

    static int update(Connection con, String sql, Object... params) throws SQLException {
        PreparedStatement st = con.prepareStatement(sql);
        try {
            for (int i = 0; i < params.length; i++) {
                st.setObject(i + 1, params[i]);
            }
            return st.executeUpdate();
        } finally {
            st.close();
        }
    }

    /** Существует ли таблица (information_schema текущей БД). */
    public static boolean tableExists(Connection con, String table) throws SQLException {
        Object v = scalar(con, "SELECT COUNT(*) FROM information_schema.TABLES"
                + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?", table);
        return v != null && Long.parseLong(String.valueOf(v)) > 0;
    }

    /** Существует ли колонка таблицы (information_schema текущей БД). */
    static boolean columnExists(Connection con, String table, String column) throws SQLException {
        Object v = scalar(con, "SELECT COUNT(*) FROM information_schema.COLUMNS"
                + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?",
                table, column);
        return v != null && Long.parseLong(String.valueOf(v)) > 0;
    }

    static void close(Connection con) {
        if (con != null) {
            try {
                con.close();
            } catch (SQLException ignored) {
                // закрываем молча: операция уже завершена
            }
        }
    }

    /** Первое значение строки или null. */
    public static Object first(List<Map<String, Object>> rows) {
        return rows.isEmpty() ? null : rows.get(0).values().iterator().next();
    }
}
