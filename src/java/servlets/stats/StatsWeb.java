/*
 * Проект Main (портал НПК-2). Сбор данных и статистика по изделиям.
 */
package servlets.stats;

import java.io.IOException;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Сбор данных ПСИ и статистика по изделиям для страниц sbor.jsp/stats.jsp.
 *
 * Данные (как в servlets.Statistic.statistik):
 *   marker            — партии МСК по изделию (Name, MSK, Begin, End, Date, Year...);
 *   psidata           — измерения: N (номер резонатора), DateR, DateMarker
 *                       и колонки параметров из psi_codificator (Parametr);
 *   Stat_Numbers_<ID> — соответствие номеров партии (SN -> psidata.N), Status2='Good';
 *   psi_journal       — сводные колонки Good/alln/Bad по изделию (Spc).
 *
 * Нормы разбраковки берутся из specification (SpecNorms) — как в
 * DashBoard_New (FrequencyMeasure/specs.py) и RoketBot (stats_service).
 *
 * Период: day|week|month|all — фильтр по marker.Date (если колонки нет или
 * формат не сравнивается — по Year, при ошибке — без фильтра, что отмечается
 * в ответе). Значения в SQL — только параметрами PreparedStatement.
 */
public final class StatsWeb {

    public static final int MAX_LIMIT = 2000;
    public static final int MAX_PARAMS = 40;

    /** Действия: items, parties, params, measures, stats, snapshot. */
    public void handle(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String action = SpecWeb.param(req, "action");
        if (action.length() == 0) {
            action = "stats";
        }
        try {
            if ("items".equals(action)) {
                items(resp);
            } else if ("parties".equals(action)) {
                parties(req, resp);
            } else if ("params".equals(action)) {
                params(resp);
            } else if ("measures".equals(action)) {
                measures(req, resp);
            } else if ("stats".equals(action)) {
                stats(req, resp);
            } else if ("snapshot".equals(action)) {
                snapshot(req, resp);
            } else {
                SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Неизвестное действие: " + action);
            }
        } catch (SQLException ex) {
            SpecWeb.error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка базы данных: " + ex.getMessage());
        } catch (RuntimeException ex) {
            SpecWeb.error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Ошибка обработки: " + ex);
        }
    }

    // ------------------------------------------------------------------ справочники

    /** Изделия (DISTINCT marker.Name) с числом партий МСК. */
    void items(HttpServletResponse resp) throws SQLException, IOException {
        List<Map<String, Object>> rows = Db.query("SELECT Name, COUNT(*) AS Parties FROM marker"
                + " WHERE Name IS NOT NULL AND Name <> '' GROUP BY Name ORDER BY Name LIMIT 1000");
        StringBuilder sb = new StringBuilder(2048);
        sb.append("{\"ok\":true,\"items\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":");
            StatsJson.str(sb, rows.get(i).get("Name"));
            sb.append(",\"parties\":");
            StatsJson.val(sb, rows.get(i).get("Parties"));
            sb.append('}');
        }
        sb.append("]}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    /** Параметры измерений (psi_codificator): имя -> колонка psidata. */
    void params(HttpServletResponse resp) throws SQLException, IOException {
        List<Map<String, Object>> rows = Db.query("SELECT Name, Parametr FROM psi_codificator ORDER BY ID");
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\"ok\":true,\"params\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":");
            StatsJson.str(sb, rows.get(i).get("Name"));
            sb.append(",\"column\":");
            StatsJson.str(sb, rows.get(i).get("Parametr"));
            sb.append('}');
        }
        sb.append("]}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    /** Партии МСК изделия (маркер), период — по возможности. */
    void parties(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String item = SpecWeb.param(req, "item");
        String period = period(req);
        if (item.length() == 0) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Не задано изделие");
            return;
        }
        PeriodSql psql = periodSql(period);
        List<Map<String, Object>> rows;
        if (psql.filtered()) {
            rows = Db.query("SELECT MSK, Begin, End, Number, Date, NomKod FROM marker"
                    + " WHERE Name = ?" + psql.where + " ORDER BY ID DESC LIMIT 500",
                    item, psql.dateFrom, psql.yearFrom);
        } else {
            rows = Db.query("SELECT MSK, Begin, End, Number, Date, NomKod FROM marker"
                    + " WHERE Name = ? ORDER BY ID DESC LIMIT 500", item);
        }
        StringBuilder sb = new StringBuilder(2048);
        sb.append("{\"ok\":true,\"item\":");
        StatsJson.str(sb, item);
        sb.append(",\"period\":");
        StatsJson.str(sb, period);
        sb.append(",\"dateFiltered\":").append(psql.filtered());
        sb.append(",\"parties\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"msk\":");
            StatsJson.val(sb, rows.get(i).get("MSK"));
            sb.append(",\"begin\":");
            StatsJson.str(sb, rows.get(i).get("Begin"));
            sb.append(",\"end\":");
            StatsJson.str(sb, rows.get(i).get("End"));
            sb.append(",\"number\":");
            StatsJson.str(sb, rows.get(i).get("Number"));
            sb.append(",\"date\":");
            StatsJson.str(sb, rows.get(i).get("Date"));
            sb.append(",\"nomKod\":");
            StatsJson.str(sb, rows.get(i).get("NomKod"));
            sb.append('}');
        }
        sb.append("]}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    // ------------------------------------------------------------------ сбор данных

    /**
     * Измерения партии: psidata + Stat_Numbers_<ID> (как statistik.getSelectSqlStr):
     * SELECT psidata.N, DateR, DateMarker, <колонки параметров...>
     * FROM psidata, Stat_Numbers_<ID> WHERE SN=psidata.N AND Status2='Good' ORDER BY N.
     */
    void measures(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String msk = SpecWeb.param(req, "msk");
        int limit = intParam(req, "limit", 500, 1, MAX_LIMIT);
        if (!msk.matches("[0-9]{1,9}")) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "МСК партии должен быть числом");
            return;
        }
        List<String> cod = paramColumns();
        StringBuilder cols = new StringBuilder(64);
        for (String pc : cod) {
            cols.append("`").append(Db.ident(pc)).append("`,");
        }
        cols.setLength(cols.length() - 1);
        String table = "`Stat_Numbers_" + msk + "`";
        List<Map<String, Object>> rows;
        try {
            rows = Db.query("SELECT `psidata`.`N`,`psidata`.`DateR`,`psidata`.`DateMarker`," + cols
                    + " FROM `psidata`," + table + " WHERE " + table + ".`SN`=`psidata`.`N`"
                    + " AND `Status2`='Good' ORDER BY `psidata`.`N` LIMIT " + limit);
        } catch (SQLException ex) {
            SpecWeb.error(resp, HttpServletResponse.SC_NOT_FOUND,
                    "Нет данных партии " + msk + " (" + ex.getMessage() + ")");
            return;
        }
        StringBuilder sb = new StringBuilder(8192);
        sb.append("{\"ok\":true,\"msk\":\"").append(msk).append("\",\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            SpecWeb.rowJson(sb, rows.get(i));
        }
        sb.append("]}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    // ------------------------------------------------------------------ статистика

    /**
     * Статистика изделия за период: по каждой партии МСК собираются значения
     * всех параметров (psidata), по каждому параметру — N/min/max/ср/медиана/СКО
     * и брак по нормам specification (SpecNorms). Good/alln/Bad — из psi_journal.
     */
    void stats(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String item = SpecWeb.param(req, "item");
        String period = period(req);
        if (item.length() == 0) {
            SpecWeb.error(resp, HttpServletResponse.SC_BAD_REQUEST, "Не задано изделие");
            return;
        }
        ItemStats st = computeItemStats(item, period, null);
        StringBuilder sb = new StringBuilder(8192);
        sb.append("{\"ok\":true,\"item\":");
        StatsJson.str(sb, item);
        sb.append(",\"period\":");
        StatsJson.str(sb, period);
        sb.append(",\"dateFiltered\":").append(st.dateFiltered);
        sb.append(",\"good\":").append(st.good);
        sb.append(",\"alln\":").append(st.alln);
        sb.append(",\"bad\":").append(st.bad);
        sb.append(",\"parties\":[");
        for (int i = 0; i < st.partyMsk.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"msk\":");
            StatsJson.val(sb, st.partyMsk.get(i));
            sb.append(",\"count\":").append(st.partyCount.get(i).intValue());
            sb.append('}');
        }
        sb.append("],\"params\":[");
        for (int i = 0; i < st.params.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            ParamStatsJson(sb, st.params.get(i));
        }
        sb.append("],\"values\":");
        ValuesJson(sb, st.chartValues);
        sb.append("}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    static void ParamStatsJson(StringBuilder sb, ParamResult p) {
        sb.append("{\"name\":");
        StatsJson.str(sb, p.name);
        sb.append(",\"column\":");
        StatsJson.str(sb, p.column);
        sb.append(",\"n\":").append(p.stat.n);
        sb.append(",\"min\":");
        StatsJson.num(sb, p.stat.min);
        sb.append(",\"max\":");
        StatsJson.num(sb, p.stat.max);
        sb.append(",\"avg\":");
        StatsJson.num(sb, p.stat.avg);
        sb.append(",\"median\":");
        StatsJson.num(sb, p.stat.median);
        sb.append(",\"stdDev\":");
        StatsJson.num(sb, p.stat.stdDev);
        sb.append(",\"out\":").append(p.stat.out);
        sb.append(",\"bounds\":");
        if (p.stat.bounds == null) {
            sb.append("null");
        } else {
            sb.append('[');
            StatsJson.num(sb, p.stat.bounds[0].doubleValue());
            sb.append(',');
            StatsJson.num(sb, p.stat.bounds[1].doubleValue());
            sb.append(']');
        }
        sb.append('}');
    }

    static void ValuesJson(StringBuilder sb, List<Double> values) {
        sb.append('[');
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            StatsJson.num(sb, values.get(i).doubleValue());
        }
        sb.append(']');
    }

    // ------------------------------------------------------------------ снимки

    /** Последние снимки статистики изделия (автоматический сбор). */
    void snapshot(HttpServletRequest req, HttpServletResponse resp) throws SQLException, IOException {
        String item = SpecWeb.param(req, "item");
        List<Map<String, Object>> rows = Db.query("SELECT * FROM item_stats WHERE Item = ?"
                + " ORDER BY Period='day' DESC, ID DESC LIMIT 100", item);
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"ok\":true,\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            SpecWeb.rowJson(sb, rows.get(i));
        }
        sb.append("]}");
        SpecWeb.writeJson(resp, sb.toString());
    }

    // ================================================================== расчёт

    /** Результат статистики одного параметра. */
    public static final class ParamResult {
        public String name;
        public String column;
        public StatsCalc.ParamStat stat;

        ParamResult(String name, String column, StatsCalc.ParamStat stat) {
            this.name = name;
            this.column = column;
            this.stat = stat;
        }
    }

    /** Результат статистики по изделию. */
    public static final class ItemStats {
        public String item;
        public String period;
        public boolean dateFiltered;
        public long good;
        public long alln;
        public long bad;
        public List<Object> partyMsk = new ArrayList<Object>();
        public List<Integer> partyCount = new ArrayList<Integer>();
        public List<ParamResult> params = new ArrayList<ParamResult>();
        /** Значения выбранного параметра (для графика). */
        public List<Double> chartValues = new ArrayList<Double>();
        public String chartParam;
        public String error;
    }

    /**
     * Расчёт статистики изделия за период.
     *
     * @param item   изделие (marker.Name)
     * @param period day|week|month|all
     * @param chartParam имя параметра, чьи значения попадут в chartValues (null = первый)
     */
    public ItemStats computeItemStats(String item, String period, String chartParam) throws SQLException {
        ItemStats st = new ItemStats();
        st.item = item;
        st.period = period;
        PeriodSql psql = periodSql(period);
        st.dateFiltered = psql.filtered();
        List<Map<String, Object>> parties;
        if (psql.filtered()) {
            parties = Db.query("SELECT MSK, Year FROM marker WHERE Name = ?" + psql.where
                    + " ORDER BY ID DESC LIMIT 200", item, psql.dateFrom, psql.yearFrom);
        } else {
            parties = Db.query("SELECT MSK, Year FROM marker WHERE Name = ? ORDER BY ID DESC LIMIT 200", item);
        }
        List<String> columns = paramColumns();
        // колонки psidata, которые реально есть в таблице
        List<String> realColumns = new ArrayList<String>();
        {
            Connection con = null;
            try {
                con = Db.open();
                for (String c : columns) {
                    if (Db.columnExists(con, "psidata", c)) {
                        realColumns.add(c);
                    }
                }
            } finally {
                Db.close(con);
            }
        }
        List<List<Double>> acc = new ArrayList<List<Double>>(realColumns.size());
        for (int i = 0; i < realColumns.size(); i++) {
            acc.add(new ArrayList<Double>());
        }
        for (Map<String, Object> party : parties) {
            Object mskObj = party.get("MSK");
            if (mskObj == null) {
                continue;
            }
            String msk = String.valueOf(mskObj).trim();
            if (!msk.matches("[0-9]{1,9}")) {
                continue;
            }
            StringBuilder cols = new StringBuilder(64);
            for (String c : realColumns) {
                cols.append("`").append(c).append("`,");
            }
            if (cols.length() > 0) {
                cols.setLength(cols.length() - 1);
            }
            String table = "`Stat_Numbers_" + msk + "`";
            List<Map<String, Object>> rows;
            try {
                rows = Db.query("SELECT " + (cols.length() > 0 ? cols.toString() : "`DateR`")
                        + " FROM `psidata`," + table + " WHERE " + table + ".`SN`=`psidata`.`N`"
                        + " AND `Status2`='Good' ORDER BY `psidata`.`N` LIMIT " + MAX_LIMIT);
            } catch (SQLException ex) {
                st.error = "партия " + msk + " пропущена: " + ex.getMessage();
                continue;
            }
            st.partyMsk.add(msk);
            st.partyCount.add(Integer.valueOf(rows.size()));
            for (Map<String, Object> row : rows) {
                for (int c = 0; c < realColumns.size(); c++) {
                    Object v = row.get(realColumns.get(c));
                    Double d = v == null ? null : StatsCalc.value(String.valueOf(v));
                    acc.get(c).add(d);
                }
            }
        }
        // нормы из specification
        SpecNorms norms = null;
        try {
            List<Map<String, Object>> spec = Db.query("SELECT * FROM specification WHERE Name = ? LIMIT 1", item);
            if (!spec.isEmpty()) {
                norms = new SpecNorms(spec.get(0));
            }
        } catch (SQLException ex) {
            st.error = "нормы не прочитаны: " + ex.getMessage();
        }
        String[] normKeys = {"accuracy_25", "fmax", "fmin", "mono"};
        for (int c = 0; c < realColumns.size() && st.params.size() < MAX_PARAMS; c++) {
            String col = realColumns.get(c);
            double[] bounds = null;
            if (norms != null) {
                for (String k : normKeys) {
                    double[] b = norms.norms.get(k);
                    if (b != null && (col.toLowerCase(java.util.Locale.ENGLISH).contains(
                            k.replace("_", "").substring(0, 3)) || matchesParam(col, k))) {
                        bounds = b;
                        break;
                    }
                }
            }
            StatsCalc.ParamStat s = StatsCalc.calc(acc.get(c), bounds);
            if (s.n == 0) {
                continue;
            }
            ParamResult pr = new ParamResult(columnName(col), col, s);
            st.params.add(pr);
            if (chartParam == null || chartParam.length() == 0 || chartParam.equals(col)
                    || chartParam.equals(pr.name)) {
                if (st.chartValues.isEmpty() && s.n > 0) {
                    st.chartValues.addAll(acc.get(c));
                    st.chartParam = col;
                }
            }
        }
        // Good/alln/Bad из psi_journal
        try {
            Object g = Db.scalar("SELECT COALESCE(SUM(Good),0) FROM psi_journal WHERE Spc = ?", item);
            Object a = Db.scalar("SELECT COALESCE(SUM(alln),0) FROM psi_journal WHERE Spc = ?", item);
            Object b = Db.scalar("SELECT COALESCE(SUM(Bad),0) FROM psi_journal WHERE Spc = ?", item);
            st.good = g == null ? 0 : Long.parseLong(String.valueOf(g));
            st.alln = a == null ? 0 : Long.parseLong(String.valueOf(a));
            st.bad = b == null ? 0 : Long.parseLong(String.valueOf(b));
        } catch (SQLException ex) {
            st.error = "psi_journal: " + ex.getMessage();
        }
        return st;
    }

    /** Грубое соответствие колонки psidata и нормы. */
    static boolean matchesParam(String col, String normKey) {
        String c = col.toLowerCase(java.util.Locale.ENGLISH);
        if ("accuracy_25".equals(normKey)) {
            return c.contains("f0") || c.contains("accuracy") || c.contains("f_") || c.contains("откл");
        }
        if ("fmax".equals(normKey)) {
            return c.contains("fmax") || c.contains("макс");
        }
        if ("fmin".equals(normKey)) {
            return c.contains("fmin") || c.contains("мин");
        }
        if ("mono".equals(normKey)) {
            return c.contains("mono") || c.contains("мск") || c.contains("delt");
        }
        return false;
    }

    /** Человекочитаемое имя колонки: из psi_codificator (Parametr -> Name). */
    String columnName(String parametr) {
        try {
            Object v = Db.scalar("SELECT Name FROM psi_codificator WHERE Parametr = ? LIMIT 1", parametr);
            if (v != null && String.valueOf(v).trim().length() > 0) {
                return String.valueOf(v).trim();
            }
        } catch (SQLException ex) {
            // покажем техническое имя колонки
        }
        return parametr;
    }

    /** Колонки параметров psidata (psi_codificator.Parametr). */
    List<String> paramColumns() throws SQLException {
        List<Map<String, Object>> rows = Db.query("SELECT Parametr FROM psi_codificator ORDER BY ID");
        List<String> cols = new ArrayList<String>();
        for (Map<String, Object> r : rows) {
            Object v = r.get("Parametr");
            if (v != null && String.valueOf(v).trim().length() > 0) {
                cols.add(String.valueOf(v).trim());
            }
        }
        return cols;
    }

    // ------------------------------------------------------------------ период

    static String period(HttpServletRequest req) {
        String p = SpecWeb.param(req, "period");
        if ("day".equals(p) || "week".equals(p) || "month".equals(p) || "all".equals(p)) {
            return p;
        }
        return "week";
    }

    /** SQL условия периода: marker.Date, фолбэк marker.Year. */
    static PeriodSql periodSql(String period) {
        long now = System.currentTimeMillis();
        long from = now;
        if ("day".equals(period)) {
            from = now - 1L * 86400000L;
        } else if ("week".equals(period)) {
            from = now - 7L * 86400000L;
        } else if ("month".equals(period)) {
            from = now - 30L * 86400000L;
        }
        if (from == now) {
            return new PeriodSql("", "", "");
        }
        String date = new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date(from));
        String year = new java.text.SimpleDateFormat("yyyy").format(new java.util.Date(from));
        return new PeriodSql(" AND (Date >= ? OR (Date IS NULL AND Year >= ?))", date, year);
    }

    /** Условие периода + его значения (два параметра). */
    static final class PeriodSql {
        final String where;
        final String dateFrom;
        final String yearFrom;

        PeriodSql(String where, String dateFrom, String yearFrom) {
            this.where = where;
            this.dateFrom = dateFrom;
            this.yearFrom = yearFrom;
        }

        boolean filtered() {
            return where.length() > 0;
        }
    }

    static int intParam(HttpServletRequest req, String name, int def, int min, int max) {
        try {
            long v = Long.parseLong(SpecWeb.param(req, name));
            return (int) Math.max(min, Math.min(max, v));
        } catch (RuntimeException ex) {
            return def;
        }
    }
}
