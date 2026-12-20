/*
 * To change this license header, choose License Headers in Project Properties.
 * To choose this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import Admin.DB.Connect.Connect;
import Admin.DB.Read.GetElementsArray;
import Admin.DB.Sync.SyncLogHub;
import Admin.Servers.Servers;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * Проверки состояния для MSSQL и пары MSSQL <-> mySQL.
 *
 * Используется:
 *  - веб-интерфейсом sync.jsp (кнопка "Проверить состояние MSSQL") -
 *    результаты выводятся в живой лог;
 *  - юнит-тестами test/Admin/DB/Sync/MSSQL/MSSQLStateTest.java.
 *
 * Каждая проверка возвращает HashMap с полями:
 *   name   - название проверки
 *   status - OK / WARN / ERROR
 *   detail - расшифровка результата
 *
 * ВАЖНО: проверки только ЧИТАЮТ состояние. Структура MSSQL не изменяется,
 * данные не удаляются. Скан дубликатов (scanDuplicates) только считает
 * дубликаты - удаление выполняет сама синхронизация (LotsRKSyncRun).
 *
 * @author dima
 */
public class MSSQLStateCheck {

    private final String TableSql;
    private SyncLots lot;

    public MSSQLStateCheck(String Table) {
        this.TableSql = Table;
    }

    private SyncLots getLot() {
        if (lot == null) {
            lot = new SyncLots(TableSql, "mySql", "MSSql", false);
        }
        return lot;
    }

    /** Таблицы синхронизации MSSQL (имя mySQL -> имя MSSQL). */
    public static HashMap getTableNames() {
        return SyncLots.getTableNamesMap();
    }

    /**
     * Запускает все проверки состояния.
     * @return ArrayList из HashMap (name, status, detail)
     */
    public ArrayList<HashMap> runAllChecks() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        results.addAll(checkMSSQLConnection());
        results.addAll(checkMySQLServers());
        results.addAll(checkMSSQLTables());
        results.addAll(checkMSSQLPrimaryKeys());
        results.addAll(checkRowCounts());
        results.addAll(checkMissingMySQLColumns());
        logResults(results);
        return results;
    }

    /**
     * Проверка доступности MSSQL (используется тестами для assumeTrue).
     * @return true если соединение установлено
     */
    public static boolean isMSSQLReachable() {
        try {
            Connection base = Connect.getConnection("MSSql", null);
            base.close();
            return true;
        } catch (SQLException ex) {
            return false;
        }
    }

    /**
     * Проверка 1. Доступность MSSQL: соединение и версия сервера.
     */
    public ArrayList<HashMap> checkMSSQLConnection() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        results.add(makeResult("MSSQL: соединение", testConnection()));
        return results;
    }

    private HashMap testConnection() {
        HashMap res = new HashMap();
        try {
            Connection base = Connect.getConnection("MSSql", null);
            try (Statement st = base.createStatement(); ResultSet rs = st.executeQuery("SELECT @@VERSION")) {
                rs.next();
                String version = rs.getString(1);
                res.put("name", "MSSQL: соединение");
                res.put("status", "OK");
                res.put("detail", "Соединение установлено: " + cutVersion(version));
            }
            base.close();
        } catch (SQLException ex) {
            res.put("name", "MSSQL: соединение");
            res.put("status", "ERROR");
            res.put("detail", "Соединение не установлено: " + ex.getMessage());
        }
        return res;
    }

    private static String cutVersion(String v) {
        if (v == null) {
            return "";
        }
        int idx = v.indexOf('\n');
        return idx > 0 ? v.substring(0, idx) : v;
    }

    /**
     * Проверка 2. Доступность основного и контрольного серверов mySQL.
     */
    public ArrayList<HashMap> checkMySQLServers() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        try {
            Servers sr = new Servers();
            HashMap serv = sr.getMYSQLServers();
            HashMap main = (HashMap) serv.get("Main");
            HashMap ctrl = (HashMap) serv.get("Control");
            results.add(makeResult("mySQL: основной сервер",
                    main == null ? err("не найден в ServerList") : ok("IP " + ((HashMap) main.get("Server")).get("IP") + ", чтение " + main.get("ReadTime") + " мс, запись " + main.get("WriteTime") + " мс")));
            results.add(makeResult("mySQL: контрольный сервер",
                    ctrl == null ? err("не найден в ServerList") : ok("IP " + ((HashMap) ctrl.get("Server")).get("IP") + ", чтение " + ctrl.get("ReadTime") + " мс, запись " + ctrl.get("WriteTime") + " мс")));
        } catch (Exception ex) {
            results.add(makeResult("mySQL: серверы", err(ex.toString())));
        }
        return results;
    }

    /**
     * Проверка 3. Наличие всех таблиц синхронизации в MSSQL и в mySQL.
     */
    public ArrayList<HashMap> checkMSSQLTables() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        HashMap names = SyncLots.getTableNamesMap();
        for (Object keyObj : names.keySet()) {
            String myTable = (String) keyObj;
            String msTable = names.get(myTable).toString();
            String msStatus = tableExists("MSSql", msTable);
            String myStatus = tableExists("mySql", myTable);
            String status = "OK";
            String detail = "MSSQL [" + msTable + "]: " + msStatus + "; mySQL [" + myTable + "]: " + myStatus;
            if (msStatus.contains("нет") || myStatus.contains("нет")) {
                status = "ERROR";
            }
            results.add(makeResult("Таблицы: " + myTable, status, detail));
        }
        return results;
    }

    /** Проверяет наличие таблицы: "есть (N строк)" / "нет". */
    private String tableExists(String dbType, String table) {
        try {
            GetElementsArray t = new GetElementsArray(dbType, table);
            int count = t.GetCount(null);
            return "есть (" + count + " строк)";
        } catch (SQLException ex) {
            return "нет/недоступна";
        }
    }

    /**
     * Проверка 4. Первичные ключи таблиц MSSQL (для синхронизации нужен
     * ключ "Код" - по нему выполняются вставки/удаления/сравнение).
     */
    public ArrayList<HashMap> checkMSSQLPrimaryKeys() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        HashMap names = SyncLots.getTableNamesMap();
        for (Object keyObj : names.keySet()) {
            String myTable = (String) keyObj;
            String msTable = names.get(myTable).toString();
            try {
                GetElementsArray t = new GetElementsArray("MSSql", msTable);
                String pk = t.getPrimaryKey(null);
                if (pk == null || pk.trim().isEmpty()) {
                    results.add(makeResult("Ключ MSSQL: " + myTable, "ERROR",
                            "У таблицы [" + msTable + "] нет первичного ключа - синхронизация по Код невозможна"));
                } else {
                    results.add(makeResult("Ключ MSSQL: " + myTable, "OK",
                            "Таблица [" + msTable + "], первичный ключ: " + pk));
                }
            } catch (Exception ex) {
                results.add(makeResult("Ключ MSSQL: " + myTable, "ERROR",
                        "Ошибка чтения ключа [" + msTable + "]: " + ex.getMessage()));
            }
        }
        return results;
    }

    /**
     * Проверка 5. Сравнение числа строк mySQL и MSSQL (статус синхронизации).
     */
    public ArrayList<HashMap> checkRowCounts() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        try {
            SyncLots s = getLot();
            HashMap names = SyncLots.getTableNamesMap();
            String myTable = TableSql;
            String msTable = names.get(myTable).toString();
            GetElementsArray tMy = new GetElementsArray("mySql", myTable);
            GetElementsArray tMs = new GetElementsArray("MSSql", msTable);
            long myCount = tMy.GetCount(null);
            long msCount = tMs.GetCount(null);
            String status;
            String detail;
            if (msCount == 0 && myCount == 0) {
                status = "WARN";
                detail = "Обе таблицы пусты";
            } else if (msCount == 0) {
                status = "WARN";
                detail = "MSSQL [" + msTable + "] пуста, в mySQL " + myCount + " строк";
            } else {
                double ratio = (double) myCount / (double) msCount * 100;
                if (ratio >= 99.9 && ratio <= 100.1) {
                    status = "OK";
                } else if (ratio >= 95) {
                    status = "WARN";
                } else {
                    status = "ERROR";
                }
                detail = "mySQL " + myCount + " строк / MSSQL " + msCount + " строк = " + String.format("%.2f", ratio) + "%";
            }
            results.add(makeResult("Счетчики строк: " + myTable, status, detail));
        } catch (Exception ex) {
            results.add(makeResult("Счетчики строк: " + TableSql, err(ex.toString())));
        }
        return results;
    }

    /**
     * Проверка 6. Колонки MSSQL, отсутствующие в mySQL-таблице.
     * Отчет БЕЗ изменений структуры: сами колонки добавляет синхронизация
     * (SyncLots.checkAndAddMissingColumns) либо действие check_columns в веб.
     */
    public ArrayList<HashMap> checkMissingMySQLColumns() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        try {
            SyncLots s = getLot();
            HashMap names = SyncLots.getTableNamesMap();
            String msTable = names.get(TableSql).toString();
            ArrayList msMeta = new GetElementsArray("MSSql", msTable).getColumnsMeta();
            ArrayList myCols = new GetElementsArray("mySql", TableSql).GetColumnNames();
            HashMap mySet = new HashMap();
            for (Object c : myCols) {
                mySet.put(c.toString(), Boolean.TRUE);
            }
            ArrayList missing = new ArrayList();
            for (Object metaObj : msMeta) {
                HashMap col = (HashMap) metaObj;
                String colName = col.get("name").toString();
                if (!mySet.containsKey(colName)) {
                    missing.add(colName);
                }
            }
            if (missing.isEmpty()) {
                results.add(makeResult("Колонки mySQL: " + TableSql, "OK",
                        "Все колонки MSSQL [" + msTable + "] есть в mySQL (" + myCols.size() + " колонок)"));
            } else {
                results.add(makeResult("Колонки mySQL: " + TableSql, "WARN",
                        "В mySQL отсутствуют " + missing.size() + " колонок MSSQL: " + joinList(missing)
                        + ". Добавляются автоматически при синхронизации (структура MSSQL не изменяется)"));
            }
        } catch (Exception ex) {
            results.add(makeResult("Колонки mySQL: " + TableSql, err(ex.toString())));
        }
        return results;
    }

    /**
     * Скан дубликатов в данных таблицы (mySQL и MSSQL) БЕЗ удаления.
     * Использует ту же логику (LotDedup), что и синхронизация.
     * @return HashMap: mysql_total, mysql_delete, mssql_total, mssql_delete,
     *                  mysql_junk, mssql_junk
     */
    public HashMap scanDuplicates() {
        HashMap result = new HashMap();
        try {
            SyncLots s = getLot();
            ArrayList sqlData = s.getDataSQL();
            ArrayList rqData = s.getDataRQ();
            HashMap clearMy = LotDedup.clearDataFraimMySQL(sqlData);
            HashMap clearRQ = LotDedup.clearDataFraimRQ(rqData);
            ArrayList delMy = (ArrayList) clearMy.get("Delete");
            ArrayList delRQ = (ArrayList) clearRQ.get("Delete");
            int myJunk = countJunk(sqlData, "LotCode", "Numbers");
            int rqJunk = countJunk(rqData, "КодПартииЗаказаRQ", "НомераИзделий");
            result.put("mysql_total", sqlData.size());
            result.put("mysql_delete", delMy.size());
            result.put("mysql_junk", myJunk);
            result.put("mssql_total", rqData.size());
            result.put("mssql_delete", delRQ.size());
            result.put("mssql_junk", rqJunk);
            SyncLogHub.log(SyncLogHub.MSSQL, "Скан дубликатов " + TableSql
                    + ": mySQL " + sqlData.size() + " строк, к удалению " + delMy.size()
                    + " (мусорных " + myJunk + "); MSSQL " + rqData.size() + " строк, к удалению " + delRQ.size()
                    + " (мусорных " + rqJunk + "). Удаление выполняет синхронизация (LotsRK)");
        } catch (Exception ex) {
            result.put("error", ex.toString());
            SyncLogHub.log(SyncLogHub.MSSQL, "ОШИБКА скана дубликатов " + TableSql + ": " + ex.toString());
        }
        return result;
    }

    /** Число мусорных строк (пустой код партии или пустой набор номеров). */
    private static int countJunk(ArrayList data, String lotField, String numField) {
        int count = 0;
        for (Object rowObj : data) {
            HashMap row = (HashMap) rowObj;
            Object lotv = row.get(lotField);
            Object numv = row.get(numField);
            String lot = lotv == null ? "" : lotv.toString().trim();
            boolean numsEmpty = numv == null || numv.toString().trim().isEmpty();
            if (lot.isEmpty() || "0".equals(lot) || numsEmpty) {
                count++;
            }
        }
        return count;
    }

    private static String joinList(ArrayList list) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                b.append(", ");
            }
            b.append(list.get(i));
        }
        return b.toString();
    }

    private static HashMap makeResult(String name, String status, String detail) {
        HashMap r = new HashMap();
        r.put("name", name);
        r.put("status", status);
        r.put("detail", detail);
        return r;
    }

    private static HashMap makeResult(String name, HashMap pair) {
        HashMap r = new HashMap();
        r.put("name", name);
        r.put("status", pair.get("status"));
        r.put("detail", pair.get("detail"));
        return r;
    }

    private static HashMap ok(String detail) {
        HashMap r = new HashMap();
        r.put("status", "OK");
        r.put("detail", detail);
        return r;
    }

    private static HashMap err(String detail) {
        HashMap r = new HashMap();
        r.put("status", "ERROR");
        r.put("detail", detail);
        return r;
    }

    /** Выводит результаты проверок в живой лог. */
    private void logResults(ArrayList<HashMap> results) {
        for (HashMap r : results) {
            SyncLogHub.log(SyncLogHub.MSSQL, "[Проверка MSSQL] " + r.get("name") + ": " + r.get("status") + " - " + r.get("detail"));
        }
    }
}
