/*
 * Проект Main (портал НПК-2). Статистика по измерениям.
 */
package servlets.stats;

import java.util.ArrayList;
import java.util.List;

/**
 * Статистика по выборке значений (как RoketBot stats_service._param_stats):
 * N, минимум, максимум, среднее, медиана, стандартное отклонение, брак.
 *
 * Чистый класс — тестируется без БД (StatsCalcTest).
 */
public final class StatsCalc {

    /** Результат статистики одного параметра. */
    public static final class ParamStat {
        public int n;
        public double min;
        public double max;
        public double avg;
        public double median;
        public double stdDev;
        public int out;          // вне норм
        public Double[] bounds;  // (min, max) норм или null
    }

    private StatsCalc() {
    }

    /**
     * Статистика по списку значений (null-элементы пропускаются).
     * @param bounds нормы (min, max) для подсчёта брака или null
     */
    public static ParamStat calc(List<Double> values, double[] bounds) {
        ParamStat s = new ParamStat();
        List<Double> v = new ArrayList<Double>();
        if (values != null) {
            for (Double d : values) {
                if (d != null && !d.isNaN() && !d.isInfinite()) {
                    v.add(d);
                }
            }
        }
        s.n = v.size();
        s.bounds = bounds == null ? null : new Double[]{Double.valueOf(bounds[0]), Double.valueOf(bounds[1])};
        if (v.isEmpty()) {
            return s;
        }
        double sum = 0;
        double min = v.get(0).doubleValue();
        double max = min;
        for (Double d : v) {
            double x = d.doubleValue();
            sum += x;
            if (x < min) {
                min = x;
            }
            if (x > max) {
                max = x;
            }
        }
        s.min = min;
        s.max = max;
        s.avg = sum / v.size();
        s.median = median(v);
        double sum2 = 0;
        for (Double d : v) {
            double dx = d.doubleValue() - s.avg;
            sum2 += dx * dx;
        }
        s.stdDev = v.size() > 1 ? Math.sqrt(sum2 / (v.size() - 1)) : 0.0;
        if (bounds != null) {
            for (Double d : v) {
                double x = d.doubleValue();
                if (x < bounds[0] || x > bounds[1]) {
                    s.out++;
                }
            }
        }
        return s;
    }

    /** Медиана по копии списка (список не изменяется). */
    public static double median(List<Double> values) {
        List<Double> v = new ArrayList<Double>(values);
        java.util.Collections.sort(v);
        int n = v.size();
        if (n == 0) {
            return 0;
        }
        if (n % 2 == 1) {
            return v.get(n / 2).doubleValue();
        }
        return (v.get(n / 2 - 1).doubleValue() + v.get(n / 2).doubleValue()) / 2.0;
    }

    /** Разбивка значений на корзины гистограммы (для графика/PDF). */
    public static int[] histogram(List<Double> values, int bins) {
        if (values == null || values.isEmpty() || bins < 1) {
            return new int[Math.max(1, bins)];
        }
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (Double d : values) {
            if (d == null || d.isNaN() || d.isInfinite()) {
                continue;
            }
            min = Math.min(min, d.doubleValue());
            max = Math.max(max, d.doubleValue());
        }
        if (max < min) {
            return new int[bins];
        }
        int[] hist = new int[bins];
        double step = (max - min) / bins;
        if (step <= 0) {
            hist[0] = count(values);
            return hist;
        }
        for (Double d : values) {
            if (d == null || d.isNaN() || d.isInfinite()) {
                continue;
            }
            int idx = (int) Math.floor((d.doubleValue() - min) / step);
            if (idx >= bins) {
                idx = bins - 1;
            }
            if (idx < 0) {
                idx = 0;
            }
            hist[idx]++;
        }
        return hist;
    }

    private static int count(List<Double> values) {
        int n = 0;
        for (Double d : values) {
            if (d != null) {
                n++;
            }
        }
        return n;
    }

    /** Минимум/максимум списка (для оси графика). */
    public static double[] range(List<Double> values) {
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (Double d : values) {
            if (d == null || d.isNaN() || d.isInfinite()) {
                continue;
            }
            min = Math.min(min, d.doubleValue());
            max = Math.max(max, d.doubleValue());
        }
        return min == Double.MAX_VALUE ? new double[]{0, 0} : new double[]{min, max};
    }

    /** Округление для вывода. */
    public static double round(double v, int digits) {
        double m = Math.pow(10, digits);
        return Math.round(v * m) / m;
    }

    /** Значение как Double или null (строка с запятой или точкой). */
    public static Double value(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.length() == 0) {
            return null;
        }
        try {
            return Double.valueOf(Double.parseDouble(s.replace(',', '.')));
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
