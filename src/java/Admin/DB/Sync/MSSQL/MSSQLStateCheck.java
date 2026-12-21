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
     * Запускает все проверки состояния. Проверки структуры MSSQL (первичные
     * ключи, индексы) НЕ выполняются: структура MSSQL не подлежит изменению
     * и не является проблемой синхронизации. Проверяются: доступность
     * серверов, наличие таблиц, наличие необходимых колонок и соответствие
     * данных (счетчики строк, колонка «Извещение»).
     * @return ArrayList из HashMap (name, status, detail)
     */
    public ArrayList<HashMap> runAllChecks() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        results.addAll(checkMSSQLConnection());
        results.addAll(checkMySQLServers());
        results.addAll(checkMSSQLTables());
        results.addAll(checkRowCounts());
        results.addAll(checkMissingMySQLColumns());
        results.addAll(checkNoticeDataConsistency());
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
     * Проверка 4. Сравнение числа строк mySQL и MSSQL (статус синхронизации).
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
     * Проверка 5. Колонки MSSQL, отсутствующие в mySQL-таблице.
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
                // ДОБАВЛЕНО (22.12.2026): для LotRK автодобавление колонок
                // отключено (по требованию) - раньше сообщение обещало
                // автодобавление, которого для LotRK больше нет
                String note = (TableSql != null && TableSql.equalsIgnoreCase("LotRK"))
                        ? ". Автодобавление колонок в LotRK отключено (по требованию) - колонки не добавляются"
                        : ". Добавляются автоматически при синхронизации (структура MSSQL не изменяется)";
                results.add(makeResult("Колонки mySQL: " + TableSql, "WARN",
                        "В mySQL отсутствуют " + missing.size() + " колонок MSSQL: " + joinList(missing) + note));
            }
        } catch (Exception ex) {
            results.add(makeResult("Колонки mySQL: " + TableSql, err(ex.toString())));
        }
        return results;
    }

    /**
     * Проверка 6. Соответствие данных колонки «Извещение» (mySQL «Извещение»
     * <-> MSSQL «КодПартииИзвещенияRQ»). Для каждой строки MSSQL с
     * заполненным кодом партии извещения проверяется, что в mySQL у строки
     * с тем же ключом (Код <-> ID) стоит ТО ЖЕ значение. Пустые коды и "0"
     * считаются эквивалентными и не проверяются (как в LotDedup/LotsCompare).
     *
     * Проверка применяется только к парам таблиц, где обе колонки и ключи
     * (ID / Код) существуют; структура не изменяется. Расхождения
     * устраняются самой синхронизацией (SyncLots переносит КодПартииИзвещенияRQ
     * в Извещение при каждом проходе).
     */
    public ArrayList<HashMap> checkNoticeDataConsistency() {
        ArrayList<HashMap> results = new ArrayList<HashMap>();
        String myCol = "Извещение";
        String msCol = "КодПартииИзвещенияRQ";
        String msTable;
        try {
            msTable = SyncLots.getTableNamesMap().get(TableSql).toString();
        } catch (Exception ex) {
            results.add(makeResult("Данные Извещение: " + TableSql, err("таблица не найдена в карте синхронизации")));
            return results;
        }
        try {
            // наличие необходимых колонок: проверка применима только если
            // колонки извещения И ключевые колонки есть в обеих таблицах
            boolean myNotice = hasColumn("mySql", TableSql, myCol);
            boolean msNotice = hasColumn("MSSql", msTable, msCol);
            boolean myKey = hasColumn("mySql", TableSql, "ID");
            boolean msKey = hasColumn("MSSql", msTable, "Код");
            if (!myNotice || !msNotice || !myKey || !msKey) {
                results.add(makeResult("Данные Извещение: " + TableSql, "OK",
                        "Проверка не применима к этой паре таблиц (колонки: mySQL " + myCol + " - "
                        + (myNotice ? "есть" : "нет") + ", MSSQL " + msCol + " - " + (msNotice ? "есть" : "нет")
                        + "; ключи: ID - " + (myKey ? "есть" : "нет") + ", Код - " + (msKey ? "есть" : "нет") + ")"));
                return results;
            }
            ArrayList myFields = new ArrayList();
            myFields.add("ID");
            myFields.add(myCol);
            ArrayList msFields = new ArrayList();
            msFields.add("Код");
            msFields.add(msCol);
            ArrayList myData = new GetElementsArray("mySql", TableSql).GetArray(null, myFields, 0, 0);
            ArrayList rqData = new GetElementsArray("MSSql", msTable).GetArray(null, msFields, 0, 0);
            HashMap res = analyzeNoticeData(myData, rqData);
            long checked = (Long) res.get("checked");
            long mismatch = (Long) res.get("mismatch");
            long missing = (Long) res.get("missing");
            ArrayList examples = (ArrayList) res.get("examples");
            String status;
            StringBuilder detail = new StringBuilder();
            detail.append("строк с заполненным кодом извещения в MSSQL: ").append(checked)
                  .append("; нет строки в mySQL: ").append(missing);
            if (mismatch == 0) {
                status = "OK";
                detail.append("; значения «Извещение» в mySQL совпадают с MSSQL");
            } else {
                status = "WARN";
                detail.append("; ОТЛИЧИЙ: ").append(mismatch)
                      .append(" (в mySQL значение не совпадает с MSSQL). Примеры: ")
                      .append(joinList(examples))
                      .append(". Обновляется синхронизацией - запустите синхронизацию MSSQL для этой таблицы");
            }
            results.add(makeResult("Данные Извещение: " + TableSql, status, detail.toString()));
        } catch (Exception ex) {
            results.add(makeResult("Данные Извещение: " + TableSql, err(ex.toString())));
        }
        return results;
    }

    /**
     * Сравнение данных «Извещение» без обращения к БД (вызывается
     * checkNoticeDataConsistency и юнит-тестами).
     * @param myData - строки mySQL (поля ID, Извещение)
     * @param rqData - строки MSSQL (поля Код, КодПартииИзвещенияRQ)
     * @return HashMap: checked (строк MSSQL с заполненным извещением),
     *         mismatch (значение в mySQL отличается), missing (нет строки
     *         в mySQL по ключу), examples (ArrayList, до 5 примеров)
     */
    public static HashMap analyzeNoticeData(ArrayList myData, ArrayList rqData) {
        HashMap myById = new HashMap();
        if (myData != null) {
            for (Object o : myData) {
                HashMap r = (HashMap) o;
                Object id = r.get("ID");
                if (id != null) {
                    myById.put(id.toString().trim(), r);
                }
            }
        }
        long checked = 0;
        long mismatch = 0;
        long missing = 0;
        ArrayList examples = new ArrayList();
        if (rqData != null) {
            for (Object o : rqData) {
                HashMap rq = (HashMap) o;
                Object code = rq.get("Код");
                String msNotice = normNoticeCode(rq.get("КодПартииИзвещенияRQ"));
                if (!isRealNotice(msNotice)) {
                    continue; // пустой код извещения / "0" - проверять нечего
                }
                checked++;
                HashMap my = code == null ? null : (HashMap) myById.get(code.toString().trim());
                if (my == null) {
                    missing++;
                    continue;
                }
                String myNotice = normNoticeCode(my.get("Извещение"));
                if (!myNotice.equals(msNotice) && examples.size() < 5) {
                    examples.add("Код " + code.toString().trim() + ": mySQL '" + myNotice
                            + "' -> MSSQL '" + msNotice + "'");
                }
                if (!myNotice.equals(msNotice)) {
                    mismatch++;
                }
            }
        }
        HashMap res = new HashMap();
        res.put("checked", Long.valueOf(checked));
        res.put("mismatch", Long.valueOf(mismatch));
        res.put("missing", Long.valueOf(missing));
        res.put("examples", examples);
        return res;
    }

    /** null -> "", остальное - trim(). */
    private static String normNoticeCode(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    /** Код извещения "реальный" - заполнен и не равен "0" (как в LotsCompare). */
    private static boolean isRealNotice(String s) {
        return !s.isEmpty() && !"0".equals(s);
    }

    /** Есть ли колонка в таблице (наличие необходимых колонок; структуру не изменяет). */
    private static boolean hasColumn(String dbType, String table, String column) {
        try {
            ArrayList cols = new GetElementsArray(dbType, table).GetColumnNames();
            for (Object c : cols) {
                if (column.equalsIgnoreCase(c.toString())) {
                    return true;
                }
            }
        } catch (Exception ex) {
            /* таблица недоступна - колонка считается отсутствующей */
        }
        return false;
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
