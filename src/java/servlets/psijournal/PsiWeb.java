/*
 * Проект Main (портал НПК-2). Журналы ПСИ и угла — данные для psi.jsp.
 */
package servlets.psijournal;

import java.io.IOException;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import servlets.GetSpcRq;
import servlets.stats.Db;

/**
 * Веб-данные журналов (вместо старых страниц Journal.jsp / Ugol.jsp,
 * открывавшихся через MeasurePsiSelect):
 *
 *   action=journal  — журнал ПСИ (psi_journal): постранично, фильтры
 *                     МСК/год/месяц; расшифровка брака (psi_codificator),
 *                     имена МСК/спецификаций/операторов/установок;
 *   action=ugol     — журнал угла (psi_ugol): постранично, фильтр МСК;
 *                     углы с допусками, комплектация и корпуса (MSSQL).
 *
 * Данные читаются SELECT'ами с параметрами (servlets.stats.Db);
 * имена из справочников — существующие статические lookup'ы
 * (GetMskByID/GetSpcRq/GetLoginByID/GetMachineByID/GetBrakCode),
 * результаты кэшируются на время запроса — по одной связи на уникальный
 * ключ, а не на каждую ячейку.
 */
public final class PsiWeb {

    private static final int JOURNAL_PAGE = 100;   // строк ПСИ на страницу
    private static final int UGOL_PAGE = 50;      // строк угла на страницу (MSSQL-lookup'ы)

    public void handle(HttpServletRequest request, HttpServletResponse response)
            throws IOException, SQLException {
        String action = param(request, "action");
        if ("ugol".equals(action)) {
            ugol(request, response);
        } else if ("filters".equals(action)) {
            filters(request, response);
        } else {
            journal(request, response);
        }
    }

    /** Списки фильтра журнала ПСИ: годы и месяцы из psi_journal. */
    private void filters(HttpServletRequest request, HttpServletResponse response)
            throws IOException, SQLException {
        List<Map<String, Object>> years = Db.query(
                "SELECT DISTINCT `yearrr` AS v FROM `psi_journal`"
                + " WHERE `yearrr` IS NOT NULL AND `yearrr` <> '' ORDER BY `yearrr` DESC");
        List<Map<String, Object>> mounths = Db.query(
                "SELECT DISTINCT `mounth` AS v FROM `psi_journal`"
                + " WHERE `mounth` IS NOT NULL AND `mounth` <> '' ORDER BY `mounth`*1");
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ok\":true,\"years\":[");
        for (int i = 0; i < years.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            str(sb, str(years.get(i).get("v")));
        }
        sb.append("],\"mounths\":[");
        for (int i = 0; i < mounths.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            str(sb, str(mounths.get(i).get("v")));
        }
        sb.append("]}");
        send(response, sb.toString());
    }

    // ================================================================== журнал ПСИ

    /** Журнал ПСИ: psi_journal + расшифровка брака (как GetPsiJournal). */
    private void journal(HttpServletRequest request, HttpServletResponse response)
            throws IOException, SQLException {
        String msk = param(request, "msk");
        String year = param(request, "year");
        String mounth = param(request, "mounth");
        int page = pageNum(request);

        StringBuilder where = new StringBuilder(64);
        java.util.ArrayList<Object> params = new java.util.ArrayList<Object>(3);
        where.append(" WHERE 1=1");
        if (msk.length() > 0) {
            where.append(" AND CAST(`MSK` AS CHAR) LIKE ?");
            params.add("%" + msk + "%");
        }
        if (year.length() > 0) {
            where.append(" AND `yearrr` = ?");
            params.add(year);
        }
        if (mounth.length() > 0) {
            where.append(" AND `mounth` = ?");
            params.add(mounth);
        }
        String w = where.toString();

        long total = total("SELECT COUNT(*) FROM `psi_journal`" + w, params.toArray());
        int pages = (int) ((total + JOURNAL_PAGE - 1) / JOURNAL_PAGE);

        List<Map<String, Object>> rows = Db.query(
                "SELECT `ID`,`MSK`,`Spc`,`Operator`,`Dater`,`alln`,`Good`,`Bad`,"
                + "`Anomal`,`Nezamer`,`Per`,`Machine`,"
                + "`N1`,`Count1`,`N2`,`Count2`,`N3`,`Count3`,`N4`,`Count4`,"
                + "`N5`,`Count5`,`N6`,`Count6`,`N7`,`Count7`,`N8`,`Count8`,"
                + "`N9`,`Count9`,`N10`,`Count10`"
                + " FROM `psi_journal`" + w + " ORDER BY `ID` DESC LIMIT " + offset(page, JOURNAL_PAGE) + "," + JOURNAL_PAGE,
                params.toArray());

        Lookup lk = new Lookup();
        StringBuilder sb = new StringBuilder(16 * 1024);
        sb.append("{\"ok\":true,\"page\":").append(page).append(",\"pages\":").append(Math.max(pages, 1))
                .append(",\"total\":").append(total).append(",\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> r = rows.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":").append(num(r.get("ID")))
                    .append(",\"msk\":");
            str(sb, lk.msk(str(r.get("MSK"))));
            sb.append(",\"spc\":");
            str(sb, lk.spc(str(r.get("Spc"))));
            sb.append(",\"oper\":");
            str(sb, lk.login(str(r.get("Operator"))));
            sb.append(",\"dater\":");
            str(sb, str(r.get("Dater")));
            sb.append(",\"alln\":").append(num(r.get("alln")))
                    .append(",\"good\":").append(num(r.get("Good")))
                    .append(",\"bad\":").append(num(r.get("Bad")));
            sb.append(",\"anomal\":").append(num(r.get("Anomal")))
                    .append(",\"nezamer\":").append(num(r.get("Nezamer")));
            sb.append(",\"per\":");
            str(sb, str(r.get("Per")));
            sb.append(",\"machine\":");
            str(sb, lk.machine(str(r.get("Machine"))));
            sb.append(",\"brak\":");
            str(sb, brakDetail(lk, r));
            sb.append('}');
        }
        sb.append("]}");
        send(response, sb.toString());
    }

    /** Расшифровка брака: «Название (код) = количество» по N1..N10/Count1..10. */
    static String brakDetail(Lookup lk, Map<String, Object> r) {
        StringBuilder b = new StringBuilder(96);
        for (int i = 1; i <= 10; i++) {
            long cnt = longOf(r.get("Count" + i));
            String code = str(r.get("N" + i));
            if (cnt > 0 && code.length() > 0 && !"0".equals(code)) {
                String name = lk.brakName(code);
                if (b.length() > 0) {
                    b.append("; ");
                }
                b.append(name).append(" (").append(code).append(") = ").append(cnt);
            }
        }
        long anomal = longOf(r.get("Anomal"));
        if (anomal > 0) {
            if (b.length() > 0) {
                b.append("; ");
            }
            b.append("аномальных = ").append(anomal);
        }
        long nezamer = longOf(r.get("Nezamer"));
        if (nezamer > 0) {
            if (b.length() > 0) {
                b.append("; ");
            }
            b.append("незамер = ").append(nezamer);
        }
        return b.toString();
    }

    // ================================================================== журнал угла

    /** Журнал угла: psi_ugol + комплектация/корпуса из MSSQL (как GetUgolTable). */
    private void ugol(HttpServletRequest request, HttpServletResponse response)
            throws IOException, SQLException {
        String msk = param(request, "msk");
        int page = pageNum(request);

        StringBuilder where = new StringBuilder(48);
        java.util.ArrayList<Object> params = new java.util.ArrayList<Object>(1);
        where.append(" WHERE 1=1");
        if (msk.length() > 0) {
            where.append(" AND CAST(`MSK` AS CHAR) LIKE ?");
            params.add("%" + msk + "%");
        }
        String w = where.toString();

        long total = total("SELECT COUNT(*) FROM `psi_ugol`" + w, params.toArray());
        int pages = (int) ((total + UGOL_PAGE - 1) / UGOL_PAGE);

        List<Map<String, Object>> rows = Db.query(
                "SELECT `ID`,`MSK`,`Spc`,`Daterr`,`Ugol1`,`DopuskUgol1`,`Ugol2`,`DopuskUgol2`,"
                + "`Zaiavka`,`Konvert`,`CrystalData`,`Electrod`,`ElectrodW`,`Klei`,`Osnovanie`,"
                + "`Korpus`,`Per`,`Fmax`,`Tmax`,`Fmin`,`Tmin`,`Fptp`,`TurnOver`"
                + " FROM `psi_ugol`" + w + " ORDER BY `ID` DESC LIMIT " + offset(page, UGOL_PAGE) + "," + UGOL_PAGE,
                params.toArray());

        Lookup lk = new Lookup();
        StringBuilder sb = new StringBuilder(16 * 1024);
        sb.append("{\"ok\":true,\"page\":").append(page).append(",\"pages\":").append(Math.max(pages, 1))
                .append(",\"total\":").append(total).append(",\"rows\":[");
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> r = rows.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"id\":").append(num(r.get("ID")))
                    .append(",\"msk\":");
            str(sb, lk.msk(str(r.get("MSK"))));
            sb.append(",\"spc\":");
            // Spc=0 -> строка про резонатор без спецификации не выводится (как в старом журнале)
            String spcRaw = str(r.get("Spc"));
            str(sb, "0".equals(spcRaw) ? "" : lk.spc(spcRaw));
            sb.append(",\"daterr\":");
            str(sb, str(r.get("Daterr")));
            sb.append(",\"ugol1\":");
            str(sb, cut(str(r.get("Ugol1")), 12));
            sb.append(",\"dopusk1\":").append(num(r.get("DopuskUgol1")));
            sb.append(",\"ugol2\":");
            str(sb, cut(str(r.get("Ugol2")), 12));
            sb.append(",\"dopusk2\":").append(num(r.get("DopuskUgol2")));
            sb.append(",\"zaiavka\":").append(num(r.get("Zaiavka")));
            sb.append(",\"konvert\":");
            str(sb, str(r.get("Konvert")));
            sb.append(",\"crystal\":");
            str(sb, cut(str(r.get("CrystalData")), 11));
            sb.append(",\"electrod\":");
            str(sb, str(r.get("Electrod")));
            sb.append(",\"electrodW\":");
            str(sb, str(r.get("ElectrodW")));
            sb.append(",\"klei\":");
            str(sb, kleiName(str(r.get("Klei"))));
            sb.append(",\"osnovanie\":");
            str(sb, lk.osnovanie(str(r.get("Osnovanie"))));
            sb.append(",\"korpus\":");
            str(sb, lk.korpus(str(r.get("Korpus"))));
            sb.append(",\"per\":");
            str(sb, cut(str(r.get("Per")), 11));
            sb.append(",\"fmax\":");
            str(sb, str(r.get("Fmax")));
            sb.append(",\"tmax\":");
            str(sb, str(r.get("Tmax")));
            sb.append(",\"fmin\":");
            str(sb, str(r.get("Fmin")));
            sb.append(",\"tmin\":");
            str(sb, str(r.get("Tmin")));
            sb.append(",\"fptp\":");
            str(sb, str(r.get("Fptp")));
            sb.append(",\"turnover\":");
            str(sb, str(r.get("TurnOver")));
            sb.append('}');
        }
        sb.append("]}");
        send(response, sb.toString());
    }

    /** Клей: 2 — ток, 3 — Ablebond, иначе не указан (как в старом журнале). */
    static String kleiName(String klei) {
        if ("2".equals(klei)) {
            return "Ток";
        }
        if ("3".equals(klei)) {
            return "Ablebond";
        }
        return klei.length() > 0 ? klei : "-";
    }

    // ================================================================== справочники

    /**
     * Имена из справочников с кэшем на время запроса: каждый уникальный
     * ключ читается один раз (lookup'ы открывают по соединению на вызов —
     * в старом журнале это было по каждой ячейке).
     */
    public static class Lookup {

        private final Map<String, String> mskCache = new HashMap<String, String>();
        private final Map<String, String> spcCache = new HashMap<String, String>();
        private final Map<String, String> loginCache = new HashMap<String, String>();
        private final Map<String, String> machineCache = new HashMap<String, String>();
        private final Map<String, String> brakCache = new HashMap<String, String>();
        private final Map<String, String> osnCache = new HashMap<String, String>();
        private final Map<String, String> korpusCache = new HashMap<String, String>();

        /** МСК: числовой ID -> номер партии (МСК.мскРеал, MSSQL); не число — как есть. */
        public String msk(String raw) {
            return mskName(mskCache, raw);
        }

        /** Спецификация по ID (GetSpcRq); не число — как есть. */
        public String spc(String raw) {
            if (raw.length() == 0 || "0".equals(raw)) {
                return "";
            }
            String v = spcCache.get(raw);
            if (v == null) {
                boolean numeric = isNumeric(raw);
                String name = "";
                try {
                    name = numeric ? GetSpcRq.getSpcByID(raw) : raw;
                } catch (Exception ignored) {
                    name = raw;
                }
                if (name == null) {
                    name = "";
                }
                v = name.trim().length() > 0 ? name : raw;
                spcCache.put(raw, v);
            }
            return v;
        }

        /** Оператор по ID (пользователи.Name). */
        public String login(String raw) {
            if (raw.length() == 0 || "0".equals(raw)) {
                return "";
            }
            String v = loginCache.get(raw);
            if (v == null) {
                v = "";
                try {
                    String t = GetLoginByID.get(raw);
                    if (t != null) {
                        v = t.trim();
                    }
                } catch (Exception ignored) {
                    v = "";
                }
                if (v.length() == 0) {
                    v = raw;
                }
                loginCache.put(raw, v);
            }
            return v;
        }

        /** Установка по ID (GetMachineByID). */
        public String machine(String raw) {
            if (raw.length() == 0 || "0".equals(raw)) {
                return "";
            }
            String v = machineCache.get(raw);
            if (v == null) {
                v = "";
                try {
                    String t = GetMachineByID.get(raw);
                    if (t != null) {
                        v = t.trim();
                    }
                } catch (Exception ignored) {
                    v = "";
                }
                if (v.length() == 0) {
                    v = raw;
                }
                machineCache.put(raw, v);
            }
            return v;
        }

        /** Название вида брака по коду (psi_codificator.Name, как GetBrakCode). */
        public String brakName(String code) {
            if (code.length() == 0) {
                return "";
            }
            String v = brakCache.get(code);
            if (v == null) {
                v = code;
                try {
                    java.util.Vector t = GetBrakCode.Get(code);
                    if (t != null && t.size() > 1 && t.get(1) != null) {
                        String name = t.get(1).toString().trim();
                        if (name.length() > 0) {
                            v = name;
                        }
                    }
                } catch (Exception ignored) {
                    v = code;
                }
                brakCache.put(code, v);
            }
            return v;
        }

        /** Держатель по коду (Комплектация.Комплектация, MSSQL). */
        public String osnovanie(String code) {
            if (code.length() == 0 || "0".equals(code)) {
                return "";
            }
            String v = osnCache.get(code);
            if (v == null) {
                v = mssqlName("Комплектация", "Комплектация", "Код", code, code);
                osnCache.put(code, v);
            }
            return v;
        }

        /** Корпус по коду (НомКорпусы.Корпус, MSSQL). */
        public String korpus(String code) {
            if (code.length() == 0 || "0".equals(code)) {
                return "";
            }
            String v = korpusCache.get(code);
            if (v == null) {
                v = mssqlName("НомКорпусы", "Корпус", "Код", code, code);
                korpusCache.put(code, v);
            }
            return v;
        }

        private String mssqlName(String table, String field, String key, String code, String fallback) {
            try {
                servlets.service.GetElementByID t =
                        new servlets.service.GetElementByID("MSSql", table);
                String v = t.get(code, field, key);
                if (v != null && v.trim().length() > 0) {
                    return v.trim();
                }
            } catch (Exception ignored) {
                // MSSQL недоступен — показываем код как есть
            }
            return fallback;
        }

        private boolean isNumeric(String s) {
            try {
                Long.parseLong(s.trim());
                return true;
            } catch (NumberFormatException e) {
                return false;
            }
        }
    }

    // ================================================================== утилиты

    /** МСК-имя с кэшем (Lookup.msk вынесен сюда для переиспользования). */
    static String mskName(Map<String, String> cache, String raw) {
        if (raw.length() == 0) {
            return "";
        }
        String v = cache.get(raw);
        if (v == null) {
            v = raw;
            boolean numeric;
            try {
                Long.parseLong(raw.trim());
                numeric = true;
            } catch (NumberFormatException e) {
                numeric = false;
            }
            if (numeric) {
                try {
                    String t = GetMskByID.getMsk(raw);
                    if (t != null && t.trim().length() > 0) {
                        v = t.trim();
                    }
                } catch (Exception ignored) {
                    v = raw;
                }
            }
            cache.put(raw, v);
        }
        return v;
    }

    private static long total(String sql, Object... params) throws SQLException {
        Object v = Db.scalar(sql, params);
        return v == null ? 0 : Long.parseLong(String.valueOf(v));
    }

    private static int offset(int page, int size) {
        return Math.max(page - 1, 0) * size;
    }

    private static int pageNum(HttpServletRequest request) {
        try {
            int p = Integer.parseInt(param(request, "page"));
            return p > 0 ? p : 1;
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static String param(HttpServletRequest request, String name) {
        String v = request.getParameter(name);
        return v == null ? "" : v.trim();
    }

    private static void send(HttpServletResponse response, String json) throws IOException {
        response.setContentType("application/json; charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json);
        response.getWriter().flush();
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static long longOf(Object v) {
        if (v == null) {
            return 0;
        }
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Число для JSON: запятая -> точка, лишние символы убираются, пусто -> 0. */
    static String num(Object v) {
        String s = str(v).replace(',', '.').replaceAll("[^0-9.\\-]", "");
        return s.length() > 0 ? s : "0";
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** JSON-строка с экранированием (в т.ч. &lt;/script&gt;). */
    static void str(StringBuilder sb, String v) {
        if (v == null) {
            sb.append("null");
            return;
        }
        sb.append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '"') {
                sb.append("\\\"");
            } else if (c == '\\') {
                sb.append("\\\\");
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else if (c == '\t') {
                sb.append("\\t");
            } else if (c == '<') {
                sb.append("\\u003c");
            } else if (c == '>') {
                sb.append("\\u003e");
            } else if (c == '&') {
                sb.append("\\u0026");
            } else if (c < 0x20) {
                sb.append(String.format("\\u%04x", Integer.valueOf(c)));
            } else {
                sb.append(c);
            }
        }
        sb.append('"');
    }

}
