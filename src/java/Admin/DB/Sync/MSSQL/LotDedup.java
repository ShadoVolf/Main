/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Дедупликация данных таблицы лотов (LotRK / ИзвещенияЗаказыНомераИзделий)
 * при синхронизации mySQL <-> MSSQL.
 *
 * Логика (сохранена прежняя семантика ClearDataFraim/ClearDataFraimRQ):
 *
 * 1. "Мусорные" строки - код партии заказа пустой, "0" или отсутствует,
 *    ИЛИ строка номеров пустая/отсутствует - попадают в список удаления.
 *
 * 2. Дубликаты - строки с одинаковым кодом партии заказа (LotCode /
 *    КодПартииЗаказаRQ) и одинаковым НАБОРОМ номеров изделий (порядок и
 *    повторы номеров не учитываются, "1,2" и "2,1" - один набор). В группе
 *    дубликатов:
 *      - строки с реальным кодом партии извещения (Извещение /
 *        КодПартииИзвещенияRQ) остаются;
 *      - строки с пустым/нулевым кодом извещения удаляются (у дублей всегда
 *        оставляем версию, привязанную к извещению).
 *
 * 3. Строки с одинаковым первичным ключом (ID / Код) сворачиваются в одну:
 *        остаётся строка с реальным кодом извещения, если такая есть,
 *        иначе первая по порядку.
 *
 * Отличия от старой реализации (см. docs/db_sync_changes.md):
 *  - сложность O(N) вместо O(N^2) - группа дубликатов строится по ключу,
 *    а не попарным сравнением всех строк со всеми;
 *  - исправлена утечка дублей: в старой версии строка, попавшая в
 *    "оставленные" раньше по порядку обхода, защищалась от удаления
 *    (testDelArray) даже если она должна была удалиться как дубликат;
 *  - сравнение наборов номеров не зависит от порядка номеров;
 *  - null в коде партии больше не приводит к NPE - строка считается мусорной;
 *  - результат детерминирован (не зависит от порядка обхода данных).
 *
 * Класс не обращается к БД - используется и в синхронизации, и в юнит-тестах.
 *
 * @author dima
 */
public final class LotDedup {

    private LotDedup() {
    }

    /**
     * Дедупликация данных таблицы mySQL (LotRK).
     * @param Data - строки таблицы (HashMap с полями ID, LotCode, Numbers, Извещение)
     * @return HashMap: "Data" - оставленные строки, "Delete" - строки на удаление
     */
    public static HashMap clearDataFraimMySQL(ArrayList Data) {
        return clearDataFraim(Data, "ID", "LotCode", "Numbers", "Извещение");
    }

    /**
     * Дедупликация данных таблицы MSSQL (ИзвещенияЗаказыНомераИзделий).
     * @param Data - строки таблицы (HashMap с полями Код, КодПартииЗаказаRQ,
     *               НомераИзделий, КодПартииИзвещенияRQ)
     * @return HashMap: "Data" - оставленные строки, "Delete" - строки на удаление
     */
    public static HashMap clearDataFraimRQ(ArrayList Data) {
        return clearDataFraim(Data, "Код", "КодПартииЗаказаRQ", "НомераИзделий", "КодПартииИзвещенияRQ");
    }

    /**
     * Нормализует строку набора номеров: убирает пробелы, пустые элементы
     * и дубликаты, сортирует. Используется для сопоставления наборов номеров.
     * @param Numbers - исходная строка номеров, разделенная запятыми
     * @return нормализованная строка ("" для пустого набора)
     */
    public static String normalizeNumbers(String Numbers) {
        if (Numbers == null) {
            return "";
        }
        String[] items = Numbers.split(",");
        Set<String> set = new HashSet<String>();
        for (String item : items) {
            String t = item.trim();
            if (!t.isEmpty()) {
                set.add(t);
            }
        }
        String[] sorted = set.toArray(new String[set.size()]);
        Arrays.sort(sorted);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < sorted.length; i++) {
            if (i > 0) {
                b.append(",");
            }
            b.append(sorted[i]);
        }
        return b.toString();
    }

    /** Код извещения считается "реальным", если он заполнен и не равен 0. */
    private static boolean hasRealNotice(Object notice) {
        if (notice == null) {
            return false;
        }
        String s = notice.toString().trim();
        return !s.isEmpty() && !"0".equals(s);
    }

    /**
     * Общая реализация дедупликации для обеих сторон.
     * @param Data      - данные
     * @param keyField  - первичный ключ (ID / Код)
     * @param lotField  - код партии заказа (LotCode / КодПартииЗаказаRQ)
     * @param numField  - строка номеров (Numbers / НомераИзделий)
     * @param noticeField - код партии извещения (Извещение / КодПартииИзвещенияRQ)
     */
    private static HashMap clearDataFraim(ArrayList Data, String keyField, String lotField,
            String numField, String noticeField) {

        ArrayList keep = new ArrayList();
        ArrayList delete = new ArrayList();
        // строка -> причина удаления (для лога), без повторов
        LinkedHashMap<Object, String> deleteReasons = new LinkedHashMap<Object, String>();

        if (Data == null || Data.isEmpty()) {
            HashMap result = new HashMap();
            result.put("Data", keep);
            result.put("Delete", delete);
            return result;
        }

        //**********************************************************************************
        // Шаг 1. Мусорные строки - сразу в удаление, в группировке они не участвуют
        //**********************************************************************************
        ArrayList valid = new ArrayList();
        for (Object rowObj : Data) {
            HashMap row = (HashMap) rowObj;
            Object lot = row.get(lotField);
            Object nums = row.get(numField);
            String lotStr = lot == null ? "" : lot.toString().trim();
            boolean numbersEmpty = nums == null || nums.toString().trim().isEmpty();
            if (lotStr.isEmpty() || "0".equals(lotStr) || numbersEmpty) {
                markDelete(row, delete, deleteReasons,
                        numbersEmpty ? "пустой набор номеров" : "пустой код партии заказа");
            } else {
                valid.add(row);
            }
        }

        //**********************************************************************************
        // Шаг 2. Группировка по ключу "код партии + набор номеров"
        //**********************************************************************************
        // key -> список строк группы (порядок сохраняется)
        LinkedHashMap<String, ArrayList> groups = new LinkedHashMap<String, ArrayList>();
        // строки без первичного ключа обрабатываются как отдельные записи
        for (Object rowObj : valid) {
            HashMap row = (HashMap) rowObj;
            String key = row.get(lotField).toString().trim() + "#"
                    + normalizeNumbers(row.get(numField).toString());
            ArrayList group = groups.get(key);
            if (group == null) {
                group = new ArrayList();
                groups.put(key, group);
            }
            group.add(row);
        }

        //**********************************************************************************
        // Шаг 3. Разбор групп: реальные дубликаты (>=2 строк) чистим,
        //        у дублей оставляем строки с реальным кодом извещения
        //**********************************************************************************
        for (Map.Entry<String, ArrayList> e : groups.entrySet()) {
            ArrayList group = e.getValue();
            if (group.size() == 1) {
                keep.add(group.get(0));
                continue;
            }
            boolean anyReal = false;
            for (Object rowObj : group) {
                HashMap row = (HashMap) rowObj;
                if (hasRealNotice(row.get(noticeField))) {
                    anyReal = true;
                    break;
                }
            }
            for (Object rowObj : group) {
                HashMap row = (HashMap) rowObj;
                if (anyReal && !hasRealNotice(row.get(noticeField))) {
                    markDelete(row, delete, deleteReasons,
                            "дубликат набора номеров без кода извещения (осталась копия с извещением)");
                } else {
                    keep.add(row);
                }
            }
        }

        //**********************************************************************************
        // Шаг 4. Сворачивание одинаковых первичных ключей (ID / Код):
        //        остается строка с реальным кодом извещения, иначе первая
        //**********************************************************************************
        HashMap<String, HashMap> byKey = new HashMap<String, HashMap>();
        ArrayList keepOrdered = new ArrayList();
        for (Object rowObj : keep) {
            HashMap row = (HashMap) rowObj;
            Object keyVal = row.get(keyField);
            String key = keyVal == null ? null : keyVal.toString();
            if (key == null) {
                continue; // строка без ключа не может быть корректно записана в БД
            }
            HashMap first = byKey.get(key);
            if (first == null) {
                byKey.put(key, row);
                keepOrdered.add(row);
            } else {
                // дубликат первичного ключа - оставляем "лучшую" строку
                HashMap winner = first;
                if (!hasRealNotice(first.get(noticeField)) && hasRealNotice(row.get(noticeField))) {
                    winner = row;
                }
                HashMap loser = (winner == first) ? row : first;
                int idx = keepOrdered.indexOf(loser);
                if (idx >= 0) {
                    keepOrdered.set(idx, winner);
                }
                if (winner == row) {
                    byKey.put(key, row);
                }
                markDelete(loser, delete, deleteReasons, "повтор первичного ключа " + key);
            }
        }

        HashMap result = new HashMap();
        result.put("Data", keepOrdered);
        result.put("Delete", delete);
        result.put("DeleteReasons", deleteReasons);
        return result;
    }

    private static void markDelete(HashMap row, ArrayList delete,
            LinkedHashMap<Object, String> reasons, String reason) {
        delete.add(row);
        if (!reasons.containsKey(row)) {
            reasons.put(row, reason);
        }
    }
}
