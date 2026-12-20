/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Сравнительная таблица mySQL <-> MSSQL для ручного контроля синхронизации
 * таблицы лотов (LotRK / ИзвещенияЗаказыНомераИзделий).
 *
 * Для каждой строки mySQL (ID + LotCode + Извещение + Numbers) ищется её
 * копия в MSSQL (Код + КодПартииЗаказаRQ + КодПартииИзвещенияRQ +
 * НомераИзделий) по первичному ключу и отмечается состояние:
 *
 *  - "match"      - строка есть в MSSQL, LotCode/извещение/номера совпадают
 *                   (набор номеров сравнивается без учёта порядка и повторов);
 *  - "diff"       - строка есть в MSSQL, но поля отличаются (в Diff -
 *                   перечень отличий "поле: mySQL -> MSSQL");
 *  - "only_mysql" - строка отсутствует в MSSQL;
 *  - "only_mssql" - строка MSSQL, для которой нет строки в mySQL.
 *
 * Класс не обращается к БД - данные читает вызывающий код (syncData.jsp,
 * тесты). Числа и пустые/нулевые коды извещения считаются эквивалентными
 * ("0" == "" == null), как в LotDedup.
 *
 * @author dima
 */
public final class LotsCompare {

    private LotsCompare() {
    }

    /** Сравнивает данные mySQL (LotRK) и MSSQL (ИзвещенияЗаказыНомераИзделий). */
    public static HashMap compare(ArrayList myData, ArrayList rqData) {
        ArrayList rows = new ArrayList();
        int match = 0, diff = 0, onlyMy = 0, onlyMs = 0;

        HashMap rqByCode = new HashMap();
        HashSet usedCodes = new HashSet();
        if (rqData != null) {
            for (Object o : rqData) {
                HashMap rq = (HashMap) o;
                Object code = rq.get("Код");
                if (code == null) {
                    continue;
                }
                rqByCode.put(code.toString().trim(), rq);
            }
        }

        if (myData != null) {
            for (Object o : myData) {
                HashMap my = (HashMap) o;
                HashMap row = new HashMap();
                String id = str(my.get("ID"));
                String lotCode = str(my.get("LotCode"));
                String notice = str(my.get("Извещение"));
                String numbers = str(my.get("Numbers"));
                String lotName = str(my.get("Lot"));
                row.put("id", id);
                row.put("lotcode", lotCode);
                row.put("lot", !lotName.isEmpty() ? lotName : (!isReal(notice) ? "" : notice));
                row.put("notice", notice);
                row.put("numbers", numbers);

                HashMap rq = (HashMap) rqByCode.get(id);
                if (rq == null) {
                    row.put("status", "only_mysql");
                    row.put("mscode", "");
                    row.put("mslotcode", "");
                    row.put("mslot", "");
                    row.put("msnumbers", "");
                    row.put("diff", "");
                    onlyMy++;
                } else {
                    String msCode = str(rq.get("Код"));
                    String msLotCode = str(rq.get("КодПартииЗаказаRQ"));
                    String msNotice = str(rq.get("КодПартииИзвещенияRQ"));
                    String msNumbers = str(rq.get("НомераИзделий"));
                    row.put("mscode", msCode);
                    row.put("mslotcode", msLotCode);
                    row.put("mslot", isReal(msNotice) ? msNotice : "");
                    row.put("msnumbers", msNumbers);

                    LinkedHashMap diffs = new LinkedHashMap();
                    if (!lotCode.equals(msLotCode)) {
                        diffs.put("LotCode", lotCode + " -> " + msLotCode);
                    }
                    if (!normNotice(notice).equals(normNotice(msNotice))) {
                        diffs.put("Извещение", notice + " -> " + msNotice);
                    }
                    if (!LotDedup.normalizeNumbers(numbers).equals(LotDedup.normalizeNumbers(msNumbers))) {
                        diffs.put("Numbers", numbers + " -> " + msNumbers);
                    }
                    if (diffs.isEmpty()) {
                        row.put("status", "match");
                        row.put("diff", "");
                        match++;
                    } else {
                        row.put("status", "diff");
                        StringBuilder b = new StringBuilder();
                        for (Map.Entry e : (Iterable<Map.Entry>) diffs.entrySet()) {
                            if (b.length() > 0) {
                                b.append("; ");
                            }
                            b.append(e.getKey()).append(": ").append(e.getValue());
                        }
                        row.put("diff", b.toString());
                        diff++;
                    }
                    usedCodes.add(msCode);
                }
                rows.add(row);
            }
        }

        if (rqData != null) {
            for (Object o : rqData) {
                HashMap rq = (HashMap) o;
                Object code = rq.get("Код");
                if (code == null || usedCodes.contains(code.toString().trim())) {
                    continue;
                }
                HashMap row = new HashMap();
                row.put("id", "");
                row.put("lotcode", "");
                row.put("lot", "");
                row.put("notice", "");
                row.put("numbers", "");
                row.put("mscode", str(code));
                row.put("mslotcode", str(rq.get("КодПартииЗаказаRQ")));
                String msNotice = str(rq.get("КодПартииИзвещенияRQ"));
                row.put("mslot", isReal(msNotice) ? msNotice : "");
                row.put("msnumbers", str(rq.get("НомераИзделий")));
                row.put("status", "only_mssql");
                row.put("diff", "");
                rows.add(row);
                onlyMs++;
            }
        }

        HashMap summary = new HashMap();
        summary.put("mysql_total", myData == null ? 0 : myData.size());
        summary.put("mssql_total", rqData == null ? 0 : rqData.size());
        summary.put("match", match);
        summary.put("diff", diff);
        summary.put("only_mysql", onlyMy);
        summary.put("only_mssql", onlyMs);

        // Проблемные строки идут ПЕРВЫМИ (diff -> нет в MSSQL -> нет в mySQL),
        // совпадения - в конце: при усечении длинной выборки на странице
        // ручного контроля категории "отличается"/"нет" всегда видны.
        // Сортировка стабильная - исходный порядок внутри категории сохраняется.
        ArrayList problemFirst = new ArrayList(rows.size());
        for (int cat = 0; cat < 4; cat++) {
            String statusOf = cat == 0 ? "diff" : (cat == 1 ? "only_mysql" : (cat == 2 ? "only_mssql" : "match"));
            for (Object o : rows) {
                HashMap r = (HashMap) o;
                if (statusOf.equals(r.get("status"))) {
                    problemFirst.add(r);
                }
            }
        }

        HashMap result = new HashMap();
        result.put("rows", problemFirst);
        result.put("summary", summary);
        return result;
    }

    /** null -> "", остальное - trim(). */
    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    /** Код извещения "реальный" - заполнен и не равен "0". */
    private static boolean isReal(String s) {
        return !s.isEmpty() && !"0".equals(s);
    }

    /** Нормализация кода извещения для сравнения: "0" == "" == null. */
    private static String normNotice(String s) {
        return isReal(s) ? s : "";
    }
}
