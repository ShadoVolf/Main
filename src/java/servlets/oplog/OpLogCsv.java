/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.io.IOException;
import java.io.Writer;

/**
 * Строка CSV для выгрузки журнала (разделитель ";", все поля в кавычках,
 * UTF-8 с BOM ставит вызывающий код). Значение, начинающееся с "=", "+", "-",
 * "@", табуляции или CR, получает префикс ' — защита от выполнения формул
 * в Excel при открытии выгрузки.
 */
final class OpLogCsv {

    private OpLogCsv() {
    }

    /** Пишет строку: null -> пустое поле. */
    static void writeRow(Writer out, String... cells) throws IOException {
        StringBuilder sb = new StringBuilder(256);
        appendRow(sb, cells);
        sb.append("\r\n");
        out.write(sb.toString());
    }

    /** Пишет строку в PrintWriter (исключений не бросает — как сам PrintWriter). */
    static void writeRow(java.io.PrintWriter out, String... cells) {
        StringBuilder sb = new StringBuilder(256);
        appendRow(sb, cells);
        sb.append("\r\n");
        out.write(sb.toString());
    }

    /** Строка CSV без завершающего перевода. */
    static String row(String... cells) {
        StringBuilder sb = new StringBuilder(256);
        appendRow(sb, cells);
        return sb.toString();
    }

    private static void appendRow(StringBuilder sb, String[] cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                sb.append(';');
            }
            String v = cells[i] == null ? "" : cells[i];
            // LF/CR внутри поля заменяем пробелом: одна запись — одна строка файла
            v = v.replace("\r", " ").replace("\n", " ");
            sb.append('"').append(neutralize(v).replace("\"", "\"\"")).append('"');
        }
    }

    /** true, если значение может быть воспринято Excel как формула. */
    static boolean looksLikeFormula(String v) {
        if (v == null || v.length() == 0) {
            return false;
        }
        char c = v.charAt(0);
        return c == '=' || c == '+' || c == '@' || c == '\t' || c == '\r';
    }

    /** Защита от формул: добавляет апостроф в начало опасного значения. */
    static String neutralize(String v) {
        return looksLikeFormula(v) ? "'" + v : v;
    }
}
