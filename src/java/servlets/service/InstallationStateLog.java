/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates in and open the template in the editor.
 */
package servlets.service;

import Admin.DB.Connect.Connect;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Vector;
import servlets.programs.programs;

/**
 * Журнал состояния установок (таблица installation_state_log).
 *
 * Клиент JavaSync_New при запуске и остановке программы отправляет на сервер
 * (сервлет Programs, команда StateEvent) событие:
 *   Event=Start|Stop, Message, DateTime, Serial, IP, ID.
 *
 * Хранение: строка на событие в таблице installation_state_log. Если таблицы
 * нет - СОЗДАЁТСЯ АВТОМАТИЧЕСКИ при первом событии (как и sql-миграция
 * 2026-12-22_installation_state_log.sql; на старых БД достаточно деплоя
 * WAR без ручного SQL).
 *
 * Аудит Program_Options_ID (пользовательская задача): журнал никак не
 * затрагивает Program_Options_ID/Service - события пишутся только от имени
 * той установки, которая их прислала (Serial и ID из payload клиента).
 *
 * Java 1.7 (сервер), без внешних библиотек.
 */
public class InstallationStateLog {

    /** Имя таблицы журнала состояния установок. */
    public static final String TABLE = "installation_state_log";

    /** Создание таблицы при отсутствии (идемпотентно). */
    private static void ensureTable() throws SQLException {
        Connection base = null;
        Statement st = null;
        ResultSet rs = null;
        boolean ok = false;
        try {
            base = Connect.getConnection("mySql");
            rs = base.getMetaData().getTables(null, null, TABLE, new String[]{"TABLE"});
            ok = rs.next();
            if (!ok) {
                st = base.createStatement();
                st.executeUpdate("CREATE TABLE `" + TABLE + "` ("
                        + "`ID` INTEGER(11) NOT NULL AUTO_INCREMENT,"
                        + "`Event` VARCHAR(10) COLLATE cp1251_bulgarian_ci DEFAULT NULL,"
                        + "`Serial` VARCHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,"
                        + "`Program_ID` VARCHAR(20) COLLATE cp1251_bulgarian_ci DEFAULT NULL,"
                        + "`IP` CHAR(30) COLLATE cp1251_bulgarian_ci DEFAULT NULL,"
                        + "`Message` VARCHAR(500) COLLATE cp1251_bulgarian_ci DEFAULT NULL,"
                        + "`DateTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,"
                        + "`ServerTime` VARCHAR(19) COLLATE cp1251_bulgarian_ci DEFAULT NULL,"
                        + "PRIMARY KEY (`ID`)"
                        + ") ENGINE=MyISAM DEFAULT CHARSET=cp1251 COLLATE=cp1251_bulgarian_ci");
            }
        } finally {
            if (rs != null) { try { rs.close(); } catch (SQLException ignore) {} }
            if (st != null) { try { st.close(); } catch (SQLException ignore) {} }
            if (base != null) { try { base.close(); } catch (SQLException ignore) {} }
        }
    }

    /** Безопасное значение из HashMap (null -> ""). */
    private static String nv(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    /**
     * Запись события состояния установки.
     *
     * @param data payload клиента: Event (Start|Stop), Message, DateTime,
     *             Serial, IP, ID
     * @return HashMap для ответа клиенту: {Status: True/False, Message}
     */
    public HashMap receive(HashMap data) {
        HashMap out = new HashMap();
        try {
            String event = nv(data.get("Event")).toUpperCase();
            if (!event.equals("START") && !event.equals("STOP")) {
                out.put("Status", "False");
                out.put("Message", "Unknown Event '" + event + "' (expected Start|Stop)");
                return out;
            }
            // Троттлинг повторных Stop: подряд идущие Stop от одной установки
            // (рестарт веб-сервера и т.п.) не пишем - не нужен каскад строк.
            if (event.equals("STOP") && isLastStop(nv(data.get("Program_ID")))) {
                out.put("Status", "True");
                out.put("Message", "Skipped: installation already stopped");
                return out;
            }
            String message = nv(data.get("Message"));
            if (message.length() > 500) {
                message = message.substring(0, 500);
            }
            HashMap row = new HashMap();
            row.put("Event", event.equals("START") ? "Start" : "Stop");
            row.put("Serial", nv(data.get("Serial")));
            row.put("Program_ID", nv(data.get("Program_ID")));
            row.put("IP", nv(data.get("IP")));
            row.put("Message", message);
            row.put("DateTime", nv(data.get("DateTime")));
            row.put("ServerTime", Utils.ServerDate.get());
            ensureTable();
            StringBuilder sql = new StringBuilder("INSERT INTO `").append(TABLE).append("` (`Event`,`Serial`,`Program_ID`,`IP`,`Message`,`DateTime`,`ServerTime`) VALUES ('");
            sql.append(esc(row.get("Event").toString())).append("','");
            sql.append(esc(row.get("Serial").toString())).append("','");
            sql.append(esc(row.get("Program_ID").toString())).append("','");
            sql.append(esc(row.get("IP").toString())).append("','");
            sql.append(esc(row.get("Message").toString())).append("','");
            sql.append(esc(row.get("DateTime").toString())).append("','");
            sql.append(esc(row.get("ServerTime").toString())).append("')");
            Connection base = null;
            Statement st = null;
            try {
                base = Connect.getConnection("mySql");
                st = base.createStatement();
                st.executeUpdate(sql.toString());
            } finally {
                if (st != null) { try { st.close(); } catch (SQLException ignore) {} }
                if (base != null) { try { base.close(); } catch (SQLException ignore) {} }
            }
            // ДУБЛИРОВАНИЕ события ПСИ в Rocket.Chat через alert-сервер RoketBot
            // (HTTP POST /psi -> отдельный канал PSI_CHANNEL): асинхронно, сбой
            // доставки не влияет на запись журнала. Настройки - ServerList
            // Type='Alert' (AlertSender); при отсутствии строки дублирование
            // тихо отключено.
            String psiSource = "ПСИ " + nv(data.get("Serial"));
            String psiText = "Программа " + nv(data.get("Program_ID"))
                    + " (" + nv(data.get("IP")) + ")"
                    + (message.length() > 0 ? ": " + message : "");
            AlertSender.sendPsiEvent(row.get("Event").toString(), psiSource, psiText);
            out.put("Status", "True");
            out.put("Message", "State event stored: " + row.get("Event"));
        } catch (Throwable t) {
            LogError log = new LogError();
            log.ErrorLog("Ошибка приёма события состояния установки: " + t);
            out.put("Status", "False");
            out.put("Message", String.valueOf(t));
        }
        return out;
    }

    /**
     * Последнее событие установки - уже Stop? (троттлинг повторных Stop).
     */
    private boolean isLastStop(String programId) {
        if (programId.length() == 0) {
            return false;
        }
        try {
            GetElementsArray ge = new GetElementsArray("mySql", TABLE);
            HashMap usl = new HashMap();
            usl.put("Sort", "ID");
            // Fields=null -> вектор полей автозаполняется из метаданных
            // ResultSet (GetElementsArray): пустой Vector оставил бы
            // строки пустыми и троттлинг повторных Stop не работал.
            Vector rows = ge.GetElementsHashMapDesc(usl, null, 0, 1);
            if (rows == null || rows.isEmpty()) {
                return false;
            }
            HashMap last = (HashMap) rows.get(0);
            return programId.equals(nv(last.get("Program_ID")))
                    && "Stop".equalsIgnoreCase(nv(last.get("Event")));
        } catch (Throwable t) {
            return false;
        }
    }

    /** Экранирование одинарных кавычек для SQL. */
    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer b = new StringBuffer(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                b.append("''");
            } else if (c < 0x20) {
                b.append(' ');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
