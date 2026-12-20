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
 * Логика (правила удаления дубликатов уточнены, см. docs/db_sync_changes.md):
 *
 * 1. "Мусорные" строки - попадают в список удаления:
 *      - код партии заказа (LotCode / КодПартииЗаказаRQ) пустой, "0" или
 *        отсутствует - удаляются ВСЕГДА (в логе синхронизации - уровень
 *        "ошибка", формат: ID | номера / Lot | Номенклатура);
 *      - строка номеров пустая/отсутствует.
 *    Классификация возврата: "DeleteJunk" - мусорные строки, "DeleteDups" -
 *    дубликаты.
 *
 * 2. Дубликаты - строки с одинаковым кодом партии заказа (LotCode /
 *    КодПартииЗаказаRQ) и одинаковым НАБОРОМ номеров изделий (порядок и
 *    повторы номеров не учитываются, "1,2" и "2,1" - один набор).
 *    В каждой группе дубликатов ОСТАЁТСЯ ОДНА строка:
 *      - если хотя бы у одной строки группы стоит реальный код извещения
 *        (Извещение / КодПартииИзвещенияRQ) - остаётся такая строка (при
 *        нескольких - последняя добавленная в БД, с большим ID);
 *      - если извещения нет ни у одной строки группы - остаётся последняя
 *        добавленная в БД строка (с большим ID).
 *    Остальные строки группы удаляются (в логе - уровень "предупреждение").
 *
 * 3. Строки с одинаковым первичным ключом (ID / Код) сворачиваются в одну по
 *    тому же правилу: с реальным кодом извещения, при нескольких/без него -
 *    с большим ID.
 *
 * Отличия от старой реализации (см. docs/db_sync_changes.md):
 *  - сложность O(N) вместо O(N^2) - группа дубликатов строится по ключу,
 *    а не попарным сравнением всех строк со всеми;
 *  - в группе дубликатов остаётся ровно одна строка (раньше оставались ВСЕ
 *    строки с извещением - дубликаты партий с разными извещениями не
 *    чистились);
 *  - при отсутствии извещения остаётся строка с большим ID (последняя
 *    добавленная в БД), а не первая по порядку обхода;
 *  - сравнение наборов номеров не зависит от порядка номеров;
 *  - null в коде партии больше не приводит к NPE - строка считается мусорной;
 *  - результат детерминирован (не зависит от порядка обхода данных).
 *
 * Класс не обращается к БД и не пишет в лог - используется в синхронизации
 * (логирование выполняет SyncLots по спискам DeleteJunk / DeleteDups) и в
 * юнит-тестах.
 *
 * @author dima
 */
public final class LotDedup {

    private LotDedup() {
    }

    /**
     * Дедупликация данных таблицы mySQL (LotRK).
     * @param Data - строки таблицы (HashMap с полями ID, LotCode, Numbers, Извещение)
     * @return HashMap: "Data" - оставленные строки, "Delete" - строки на удаление,
     *         "DeleteJunk" - мусорные строки (без кода партии/номеров),
     *         "DeleteDups" - дубликаты, "DeleteReasons" - строка -> причина
     */
    public static HashMap clearDataFraimMySQL(ArrayList Data) {
        return clearDataFraim(Data, "ID", "LotCode", "Numbers", "Извещение");
    }

    /**
     * Дедупликация данных таблицы MSSQL (ИзвещенияЗаказыНомераИзделий).
     * @param Data - строки таблицы (HashMap с полями Код, КодПартииЗаказаRQ,
     *               НомераИзделий, КодПартииИзвещенияRQ)
     * @return HashMap: аналогично clearDataFraimMySQL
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
     * Числовое значение первичного ключа для выбора "последней добавленной"
     * строки (с большим ID). Нечисловые ключи дают Long.MIN_VALUE - при
     * сравнении они проигрывают любому числовому ключу, а между собой
     * остаётся первая по порядку обхода (детерминированно).
     */
    private static long idNumber(Object key) {
        if (key == null) {
            return Long.MIN_VALUE;
        }
        try {
            return Long.parseLong(key.toString().trim());
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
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
        ArrayList deleteJunk = new ArrayList();
        ArrayList deleteDups = new ArrayList();
        // строка -> причина удаления (для лога), без повторов
        LinkedHashMap<Object, String> deleteReasons = new LinkedHashMap<Object, String>();

        HashMap result = new HashMap();
        result.put("Data", keep);
        result.put("Delete", delete);
        result.put("DeleteJunk", deleteJunk);
        result.put("DeleteDups", deleteDups);
        result.put("DeleteReasons", deleteReasons);

        if (Data == null || Data.isEmpty()) {
            return result;
        }

        //**********************************************************************************
        // Шаг 1. Мусорные строки - сразу в удаление, в группировке они не участвуют.
        //        Отдельно отмечаем строки БЕЗ кода партии (LotCode) - по ним
        //        синхронизация пишет в лог запись уровня "ошибка".
        //**********************************************************************************
        ArrayList valid = new ArrayList();
        for (Object rowObj : Data) {
            HashMap row = (HashMap) rowObj;
            Object lot = row.get(lotField);
            Object nums = row.get(numField);
            String lotStr = lot == null ? "" : lot.toString().trim();
            boolean numbersEmpty = nums == null || nums.toString().trim().isEmpty();
            if (lotStr.isEmpty() || "0".equals(lotStr) || numbersEmpty) {
                markDelete(row, delete, deleteJunk, deleteReasons,
                        numbersEmpty ? "пустой набор номеров" : "отсутствует код партии заказа (LotCode)");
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
        // Шаг 3. Разбор групп: в каждой группе дубликатов (>=2 строк) остаётся
        //        ОДНА строка - с реальным кодом извещения, а при нескольких
        //        (или без них) - с большим ID (последняя добавленная в БД).
        //**********************************************************************************
        for (Map.Entry<String, ArrayList> e : groups.entrySet()) {
            ArrayList group = e.getValue();
            if (group.size() == 1) {
                keep.add(group.get(0));
                continue;
            }
            // кандидат: среди строк с реальным кодом извещения - с большим ID;
            // если извещений нет ни у одной - просто строка с большим ID
            HashMap noticeWinner = null;
            long noticeWinnerID = Long.MIN_VALUE;
            HashMap anyWinner = null;
            long anyWinnerID = Long.MIN_VALUE;
            for (Object rowObj : group) {
                HashMap row = (HashMap) rowObj;
                long idNum = idNumber(row.get(keyField));
                if (hasRealNotice(row.get(noticeField)) && idNum > noticeWinnerID) {
                    noticeWinnerID = idNum;
                    noticeWinner = row;
                }
                if (idNum > anyWinnerID) {
                    anyWinnerID = idNum;
                    anyWinner = row;
                }
            }
            HashMap winner = noticeWinner != null ? noticeWinner : anyWinner;
            if (winner == null) {
                winner = (HashMap) group.get(0); // все ключи нечисловые - первая по порядку
            }
            String winnerKey = winner.get(keyField) == null ? "" : winner.get(keyField).toString();
            for (Object rowObj : group) {
                HashMap row = (HashMap) rowObj;
                if (row == winner) {
                    keep.add(row);
                } else {
                    markDelete(row, delete, deleteDups, deleteReasons,
                            "дубликат набора номеров (осталась строка ID " + winnerKey + ")");
                }
            }
        }

        //**********************************************************************************
        // Шаг 4. Сворачивание одинаковых первичных ключей (ID / Код) по тому же
        //        правилу: остаётся строка с реальным кодом извещения, при
        //        нескольких (или без него) - с большим ID
        //**********************************************************************************
        HashMap<String, HashMap> byKey = new HashMap<String, HashMap>();
        HashMap<String, Long> winnerIDNum = new HashMap<String, Long>();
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
                winnerIDNum.put(key, Long.valueOf(idNumber(row.get(keyField))));
                keepOrdered.add(row);
            } else {
                // дубликат первичного ключа - выбираем "лучшую" строку:
                // сначала наличие реального извещения, затем больший ID
                HashMap winner = first;
                long winnerNum = winnerIDNum.get(key).longValue();
                boolean winnerNotice = hasRealNotice(first.get(noticeField));
                boolean rowNotice = hasRealNotice(row.get(noticeField));
                long rowNum = idNumber(row.get(keyField));
                if ((rowNotice && !winnerNotice)
                        || (rowNotice == winnerNotice && rowNum > winnerNum)) {
                    winner = row;
                    winnerNum = rowNum;
                    int idx = keepOrdered.indexOf(first);
                    if (idx >= 0) {
                        keepOrdered.set(idx, winner);
                    }
                    byKey.put(key, winner);
                    winnerIDNum.put(key, Long.valueOf(winnerNum));
                }
                markDelete((winner == first) ? row : first, delete, deleteDups,
                        deleteReasons, "повтор первичного ключа " + key);
            }
        }

        return result;
    }

    private static void markDelete(HashMap row, ArrayList delete, ArrayList category,
            LinkedHashMap<Object, String> reasons, String reason) {
        delete.add(row);
        category.add(row);
        if (!reasons.containsKey(row)) {
            reasons.put(row, reason);
        }
    }
}
