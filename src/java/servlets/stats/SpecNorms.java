/*
 * Проект Main (портал НПК-2). Спецификации: разбор строк таблицы specification.
 */
package servlets.stats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Нормы спецификации из строки таблицы `specification` (MySQL, coordinator).
 *
 * Порт логики DashBoard_New (FrequencyMeasure/specs.py, класс SpecInfo):
 * номинал и нормы разбраковки ТГК в ppm:
 *   точность настройки при 25°C   Ft  -> Fmax / Fmin
 *   макс. частота в интервале T    Fmx -> Fmaxmax / Fmaxmin (резерв Fmax_int)
 *   мин. частота в интервале T     Fmn -> Fminmax / Fminmin (резерв Fmin_int)
 *   монотонность (и скачки)        M   -> Mmax / Mmin
 *
 * Чистый класс без БД — тестируется без сервера (SpecNormsTest).
 */
public final class SpecNorms {

    /** Колонки specification, нужные для разбраковки и каскадного выбора. */
    public static final String[] SPEC_COLUMNS = {
        "Name", "NameR", "Nominal", "Tnastr",
        "Ft", "Fmax", "Fmin",
        "Fmx", "Fmaxmax", "Fmaxmin",
        "Fmn", "Fminmax", "Fminmin",
        "M", "Mmax", "Mmin",
        "Fmax_int", "Fmax_int_Max", "Fmax_int_Min",
        "Fmin_int", "Fmin_int_Max", "Fmin_int_Min"
    };

    public final String name;
    public final String type;
    public final Double nominalKhz;
    public final double tnastr;
    /** {параметр: (min, max)}: accuracy_25, fmax, fmin, mono. */
    public final Map<String, double[]> norms;

    public SpecNorms(Map<String, Object> row) {
        this.name = str(row.get("Name"));
        this.type = str(row.get("NameR"));
        this.nominalKhz = parseNominalKhz(str(row.get("Nominal")));
        Double t = f(str(row.get("Tnastr")));
        this.tnastr = (t != null && t > -100 && t < 200) ? t.doubleValue() : 25.0;
        this.norms = buildNorms(row);
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    /** Значение колонки спецификации в Double или null (как specs._f). */
    public static Double f(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        String low = s.toLowerCase(java.util.Locale.ENGLISH);
        if (s.length() == 0 || low.equals("nan") || low.equals("none")
                || low.equals("null") || low.equals("no") || low.equals("-")) {
            return null;
        }
        try {
            return Double.valueOf(Double.parseDouble(s.replace(',', '.')));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Колонка-флаг включённой нормы: '1'. */
    static boolean flag(String v) {
        return v != null && v.trim().equals("1");
    }

    private static final String[][] FREQ_SUFFIXES = {
        {"МГЦ", "1000"}, {"MHZ", "1000"}, {"МГц", "1000"},
        {"КГЦ", "1"}, {"KHZ", "1"}, {"кГц", "1"},
        {"ГЦ", "0.001"}, {"HZ", "0.001"},
        {"М", "1000"}, {"M", "1000"},
        {"К", "1"}, {"K", "1"}
    };

    /**
     * Номинал из specification.Nominal в кГц.
     * «10М»/«10МГц»/«10.0» -> 10000 кГц; «360К» -> 360 кГц.
     * Без суффикса значение трактуется как МГц (как в DashBoard_New).
     */
    public static Double parseNominalKhz(String nominal) {
        if (nominal == null) {
            return null;
        }
        String s = nominal.trim().replace(',', '.');
        if (s.length() == 0) {
            return null;
        }
        String up = s.toUpperCase(java.util.Locale.ENGLISH);
        for (String[] suf : FREQ_SUFFIXES) {
            if (up.endsWith(suf[0])) {
                String num = s.substring(0, s.length() - suf[0].length()).trim();
                try {
                    return Double.valueOf(Double.parseDouble(num) * Double.parseDouble(suf[1]));
                } catch (NumberFormatException ex) {
                    return null;
                }
            }
        }
        try {
            return Double.valueOf(Double.parseDouble(s) * 1000.0);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** (min, max) если норма включена (флаг или границы), иначе null. */
    private static double[] norm(String enabled, String vmin, String vmax) {
        Double mn = f(vmin);
        Double mx = f(vmax);
        if (flag(enabled) || mn != null || mx != null) {
            return new double[]{
                mn == null ? -1e12 : mn.doubleValue(),
                mx == null ? 1e12 : mx.doubleValue()};
        }
        return null;
    }

    private Map<String, double[]> buildNorms(Map<String, Object> row) {
        Map<String, double[]> res = new LinkedHashMap<String, double[]>();
        double[] n = norm(str(row.get("Ft")), str(row.get("Fmin")), str(row.get("Fmax")));
        if (n != null) {
            res.put("accuracy_25", n);
        }
        n = norm(str(row.get("Fmx")), str(row.get("Fmaxmin")), str(row.get("Fmaxmax")));
        if (n == null) {
            n = norm(str(row.get("Fmax_int")), str(row.get("Fmax_int_Min")), str(row.get("Fmax_int_Max")));
        }
        if (n != null) {
            res.put("fmax", n);
        }
        n = norm(str(row.get("Fmn")), str(row.get("Fminmin")), str(row.get("Fminmax")));
        if (n == null) {
            n = norm(str(row.get("Fmin_int")), str(row.get("Fmin_int_Min")), str(row.get("Fmin_int_Max")));
        }
        if (n != null) {
            res.put("fmin", n);
        }
        n = norm(str(row.get("M")), str(row.get("Mmin")), str(row.get("Mmax")));
        if (n != null) {
            res.put("mono", n);
        }
        return res;
    }

    /** Человекочитаемые названия норм (для сообщений и PDF). */
    public static String normTitle(String key) {
        if ("accuracy_25".equals(key)) {
            return "точность при 25°C";
        }
        if ("fmax".equals(key)) {
            return "макс. частота в интервале";
        }
        if ("fmin".equals(key)) {
            return "мин. частота в интервале";
        }
        if ("mono".equals(key)) {
            return "монотонность";
        }
        return key;
    }

    /** Список норм одной строкой: «точность при 25°C: -20..20; mono: 0..10». */
    public String normsText() {
        List<String> parts = new ArrayList<String>();
        for (Map.Entry<String, double[]> e : norms.entrySet()) {
            parts.add(normTitle(e.getKey()) + ": "
                    + fmt(e.getValue()[0]) + ".." + fmt(e.getValue()[1]));
        }
        return parts.isEmpty() ? "нормы не заданы" : join(parts, "; ");
    }

    /** Проверка значения по норме; null если нормы нет. */
    public static Boolean inNorm(double[] bounds, double v) {
        if (bounds == null) {
            return null;
        }
        return Boolean.valueOf(v >= bounds[0] && v <= bounds[1]);
    }

    /** Сборка строки с разделителем (Java 7 без String.join). */
    public static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder(64);
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /** Число для текста: целое без дробной части. */
    public static String fmt(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return String.valueOf((long) v);
        }
        return String.valueOf(Math.round(v * 1e4) / 1e4);
    }
}
