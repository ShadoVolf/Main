/*
 * Проект Main (портал НПК-2). Точность настройки по последним МСК.
 */
package servlets.psijournal;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import servlets.stats.Db;
import servlets.stats.SpecNorms;

/**
 * Статистика точности настройки по последним измеренным МСК для первой
 * страницы портала (index.jsp). Смысл как в DashBoard_New/FrequencyMeasure:
 *
 *   точность настройки (ppm) = (F_измер - F_номин) / F_номин * 10^6,
 *
 * где номинал берётся из спецификации изделия (specification.Nominal —
 * «10М» -> 10000 кГц, разбор как SpecNorms.parseNominalKhz), норма —
 * точность настройки при 25°C (флаг Ft, границы Fmin..Fmax, в ppm).
 *
 * «Последние измеренные МСК» — последние записи psi_journal (как в
 * «Последние выполненые измерения»): МСК -> партия (МСК.мскРеал),
 * marker -> изделие, Stat_Numbers_&lt;МСК&gt; + psidata -> значения частоты
 * (параметр F0 из psi_codificator).
 *
 * Единицы значений psidata могут отличаться от кГц: отношение медианы
 * значений к номиналу ~1000 (Гц) или ~1/1000 (МГц) распознаётся
 * автоматически (scaleFor), поэтому ppm не «улетает» на три порядка.
 */
public final class TuningStats {

    /** Одна МСК (партия): номинал и статистика отклонений. */
    public static final class Party {
        public String mskId = "";      // числовой ID МСК (psi_journal.MSK)
        public String partyNo = "";    // номер партии (МСК.мскРеал, «24-2501»)
        public String item = "";       // изделие (marker.Name)
        public String spec = "";       // спецификация
        public double nominalKhz;     // номинал из спецификации, кГц
        public double[] norm;          // норма точности настройки [min,max], ppm
        public int n;                  // годных измерений
        public double meanPpm;        // среднее отклонение, ppm (со знаком)
        public double minPpm;
        public double maxPpm;
        public int inNorm;             // измерений в норме (-1 — нормы нет)
    }

    /** Результат: партии + пояснение, если посчитать не удалось. */
    public static final class Result {
        public List<Party> parties = new ArrayList<Party>();
        public String note = "";
        public String parametr = "";   // колонка psidata с частотой
    }

    /** Сколько МСК и значений читать по умолчанию. */
    public static final int DEFAULT_PARTIES = 10;
    public static final int DEFAULT_VALUES = 300;

    // ================================================================== расчёт

    /**
     * Статистика по последним измеренным МСК.
     *
     * @param want сколько партий показать
     * @param valuesLimit сколько значений брать на партию
     */
    public static Result lastMeasured(int want, int valuesLimit) {
        Result res = new Result();
        if (want <= 0) {
            want = DEFAULT_PARTIES;
        }
        if (valuesLimit <= 0) {
            valuesLimit = DEFAULT_VALUES;
        }
        try {
            String f0 = f0Parametr();
            if (f0 == null) {
                res.note = "параметр частоты (F0) не найден в psi_codificator";
                return res;
            }
            res.parametr = f0;
            String col = "`" + Db.ident(f0) + "`";

            // последние записи журнала ПСИ: уникальные числовые МСК
            List<Map<String, Object>> journal = Db.query(
                    "SELECT `MSK` FROM `psi_journal` WHERE `MSK` IS NOT NULL"
                    + " AND `MSK` <> '' ORDER BY `ID` DESC LIMIT " + (want * 4));
            Map<String, String> mskNames = new HashMap<String, String>();

            for (int i = 0; i < journal.size() && res.parties.size() < want; i++) {
                String mskId = str(journal.get(i).get("MSK"));
                if (!isNumeric(mskId)) {
                    continue;   // значение из скана штрихкода, не ID
                }
                boolean seen = false;
                for (Party p : res.parties) {
                    if (p.mskId.equals(mskId)) {
                        seen = true;
                        break;
                    }
                }
                if (seen) {
                    continue;
                }
                Party p = party(mskId, col, valuesLimit, mskNames);
                if (p != null) {
                    res.parties.add(p);
                }
            }
            if (res.parties.isEmpty()) {
                res.note = "нет измеренных МСК с данными партий";
            }
        } catch (Exception ex) {
            res.note = "БД недоступна: " + ex.getMessage();
        }
        return res;
    }

    /** Статистика одной МСК: партия -> изделие -> значения -> ppm. */
    private static Party party(String mskId, String col, int valuesLimit,
                               Map<String, String> mskNames) {
        try {
            List<Map<String, Object>> marker = Db.query(
                    "SELECT `Name` FROM `marker` WHERE `MSK` = ?"
                    + " ORDER BY `ID` DESC LIMIT 1", mskId);
            if (marker.isEmpty()) {
                return null;
            }
            String item = str(marker.get(0).get("Name"));
            if (item.length() == 0) {
                return null;
            }

            String table = "`Stat_Numbers_" + Db.ident(mskId) + "`";
            List<Map<String, Object>> values = Db.query(
                    "SELECT `psidata`." + col + " AS v FROM `psidata`, " + table
                    + " WHERE " + table + ".`SN` = `psidata`.`N`"
                    + " AND `psidata`.`Status2` = 'Good'"
                    + " ORDER BY `psidata`.`N` LIMIT " + valuesLimit);

            List<Double> fs = new ArrayList<Double>(values.size());
            for (Map<String, Object> row : values) {
                Double v = val(row.get("v"));
                if (v != null && v.doubleValue() > 0) {
                    fs.add(v);
                }
            }
            if (fs.isEmpty()) {
                return null;
            }

            Party p = new Party();
            p.mskId = mskId;
            p.partyNo = PsiWeb.mskName(mskNames, mskId);
            p.item = item;

            // спецификация изделия: номинал и норма точности настройки
            List<Map<String, Object>> spec = Db.query(
                    "SELECT * FROM `specification` WHERE `Name` = ? LIMIT 1", item);
            if (!spec.isEmpty()) {
                SpecNorms norms = new SpecNorms(spec.get(0));
                p.spec = norms.name;
                p.nominalKhz = norms.nominalKhz == null ? 0 : norms.nominalKhz.doubleValue();
                p.norm = norms.norms.get("accuracy_25");
            }
            if (p.nominalKhz <= 0) {
                p.n = fs.size();
                p.inNorm = -1;
                return p;   // номинала нет — показываем только n
            }

            // единицы psidata могут быть Гц/кГц/МГц: сверяем медиану с номиналом
            double scale = scaleFor(median(fs).doubleValue() / p.nominalKhz);
            List<Double> ppms = new ArrayList<Double>(fs.size());
            for (Double f : fs) {
                ppms.add(Double.valueOf(ppm(f.doubleValue() * scale, p.nominalKhz)));
            }
            p.n = ppms.size();
            double sum = 0;
            p.minPpm = Double.MAX_VALUE;
            p.maxPpm = -Double.MAX_VALUE;
            for (Double d : ppms) {
                double v = d.doubleValue();
                sum += v;
                if (v < p.minPpm) {
                    p.minPpm = v;
                }
                if (v > p.maxPpm) {
                    p.maxPpm = v;
                }
            }
            p.meanPpm = sum / p.n;
            if (p.norm != null) {
                int ok = 0;
                for (Double d : ppms) {
                    double v = d.doubleValue();
                    if (v >= p.norm[0] && v <= p.norm[1]) {
                        ok++;
                    }
                }
                p.inNorm = ok;
            } else {
                p.inNorm = -1;
            }
            return p;
        } catch (Exception ex) {
            return null;   // партии нет/таблицы нет — тихо пропускаем
        }
    }

    // ================================================================== чистые функции

    /** Отклонение от номинала в ppm. */
    public static double ppm(double value, double nominal) {
        return (value - nominal) / nominal * 1e6;
    }

    /**
     * Масштаб единиц psidata по отношению медианы к номиналу (кГц):
     * ~1000 -> значения в Гц (0.001), ~1/1000 -> в МГц (1000), иначе 1.
     */
    public static double scaleFor(double ratio) {
        if (ratio >= 900 && ratio <= 1100) {
            return 0.001;
        }
        if (ratio >= 1.0 / 1100 && ratio <= 1.0 / 900) {
            return 1000;
        }
        return 1;
    }

    /**
     * Колонка частоты из psi_codificator (строки Name/Parametr):
     * точное «F0», затем начинается с «F0», затем содержит «F0»/«част».
     */
    public static String pickF0(List<Map<String, Object>> codificator) {
        String starts = null;
        String contains = null;
        for (Map<String, Object> row : codificator) {
            String name = str(row.get("Name"));
            String parametr = str(row.get("Parametr"));
            if (name.length() == 0 || parametr.length() == 0) {
                continue;
            }
            if (name.equalsIgnoreCase("F0")) {
                return parametr;
            }
            String low = name.toLowerCase(java.util.Locale.ENGLISH);
            if (starts == null && name.toUpperCase(java.util.Locale.ENGLISH).startsWith("F0")) {
                starts = parametr;
            }
            if (contains == null && (low.contains("f0") || low.contains("част"))) {
                contains = parametr;
            }
        }
        return starts != null ? starts : contains;
    }

    /** Медиана списка (без сортировки исходного). */
    public static Double median(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        List<Double> sorted = new ArrayList<Double>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        int mid = n / 2;
        if (n % 2 == 1) {
            return sorted.get(mid);
        }
        return Double.valueOf((sorted.get(mid - 1).doubleValue() + sorted.get(mid).doubleValue()) / 2);
    }

    /** Нормы одной строкой для подписи: «-20..20 ppm». */
    public static String normText(double[] norm) {
        if (norm == null) {
            return "нет";
        }
        return fmt(norm[0]) + "…" + fmt(norm[1]) + " ppm";
    }

    /** Число: 1 знак после запятой (|v| >= 10) или 2 знака. */
    public static String fmt(double v) {
        return String.format(Math.abs(v) >= 10 ? "%.1f" : "%.2f", Double.valueOf(v));
    }

    // ================================================================== утилиты

    private static String f0Parametr() throws SQLException {
        List<Map<String, Object>> cod = Db.query("SELECT `Name`, `Parametr` FROM `psi_codificator`");
        return pickF0(cod);
    }

    private static boolean isNumeric(String s) {
        try {
            Long.parseLong(s.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static Double val(Object v) {
        if (v == null) {
            return null;
        }
        try {
            return Double.valueOf(String.valueOf(v).trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private TuningStats() {
    }
}
