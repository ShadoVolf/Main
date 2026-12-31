/*
 * Проект Main (портал НПК-2). JSON для страниц спецификаций/статистики.
 */
package servlets.stats;

/** JSON-строки без сторонних библиотек (Java 7). */
final class StatsJson {

    private StatsJson() {
    }

    /** Экранированная строка в кавычках; null -> JSON null. */
    static void str(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
            return;
        }
        String s = String.valueOf(v);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '<':
                    sb.append("\\u003c");
                    break;
                case '>':
                    sb.append("\\u003e");
                    break;
                case '&':
                    sb.append("\\u0026");
                    break;
                default:
                    if (c < 0x20 || c == 0x7f || c == '\u2028' || c == '\u2029') {
                        sb.append(String.format("\\u%04x", Integer.valueOf(c)));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    /** Число без NaN/Inf (иначе ломается JSON.parse). */
    static void num(StringBuilder sb, double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            sb.append("null");
        } else {
            sb.append(Math.round(v * 1e6) / 1e6);
        }
    }

    /** Значение: null | Boolean | Number | String. */
    static void val(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof Boolean) {
            sb.append(v.toString());
        } else if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                sb.append("null");
            } else {
                sb.append(v.toString());
            }
        } else {
            str(sb, v);
        }
    }
}
