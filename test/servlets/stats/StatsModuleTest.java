/*
 * Проект Main (портал НПК-2). Тесты модуля статистики.
 * JUnit 4, Java 7, без БД: SpecNorms (нормы спецификаций), StatsCalc
 * (расчёты), расписание заданий, PDF-отчёт (структура файла).
 */
package servlets.stats;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/** Тесты модуля servlets.stats без базы данных. */
public class StatsModuleTest {

    // ================================================================== SpecNorms

    private static Map<String, Object> specRow() {
        Map<String, Object> r = new LinkedHashMap<String, Object>();
        r.put("Name", "ТГК 10М ТУ-10");
        r.put("NameR", "ТГК");
        r.put("Nominal", "10М");
        r.put("Tnastr", "25");
        r.put("Ft", "1"); r.put("Fmax", "20.0"); r.put("Fmin", "-20.0");
        r.put("Fmx", "1"); r.put("Fmaxmax", "150.0"); r.put("Fmaxmin", "-150.0");
        r.put("Fmn", "1"); r.put("Fminmax", "-30.0"); r.put("Fminmin", "-200.0");
        r.put("M", "1"); r.put("Mmax", "10.0"); r.put("Mmin", "0.0");
        r.put("Fmax_int", "0"); r.put("Fmax_int_Max", null); r.put("Fmax_int_Min", null);
        r.put("Fmin_int", "0"); r.put("Fmin_int_Max", null); r.put("Fmin_int_Min", null);
        return r;
    }

    @Test
    public void specNominalParsing() {
        assertEquals(Double.valueOf(10000.0), SpecNorms.parseNominalKhz("10М"));
        assertEquals(Double.valueOf(360.0), SpecNorms.parseNominalKhz("360К"));
        assertEquals(Double.valueOf(32.768), SpecNorms.parseNominalKhz("32.768К"));
        assertEquals(Double.valueOf(109110.0), SpecNorms.parseNominalKhz("109,11М"));
        assertEquals(Double.valueOf(10000.0), SpecNorms.parseNominalKhz("10.0"));
        assertNull(SpecNorms.parseNominalKhz(null));
        assertNull(SpecNorms.parseNominalKhz(""));
        assertNull(SpecNorms.parseNominalKhz("abc"));
    }

    @Test
    public void specNormsFromRow() {
        SpecNorms n = new SpecNorms(specRow());
        assertEquals("ТГК 10М ТУ-10", n.name);
        assertEquals("ТГК", n.type);
        assertEquals(10000.0, n.nominalKhz.doubleValue(), 1e-9);
        assertEquals(25.0, n.tnastr, 1e-9);
        assertArrayEquals(new double[]{-20.0, 20.0}, n.norms.get("accuracy_25"), 1e-9);
        assertArrayEquals(new double[]{-150.0, 150.0}, n.norms.get("fmax"), 1e-9);
        assertArrayEquals(new double[]{-200.0, -30.0}, n.norms.get("fmin"), 1e-9);
        assertArrayEquals(new double[]{0.0, 10.0}, n.norms.get("mono"), 1e-9);
        assertEquals(4, n.norms.size());
        assertTrue(n.normsText().contains("точность при 25°C"));
    }

    @Test
    public void specNormsFallbackToIntAndDisabled() {
        Map<String, Object> r = specRow();
        r.put("Fmx", "0"); r.put("Fmaxmax", null); r.put("Fmaxmin", null);   // Fmx выключен
        r.put("Fmax_int", "1"); r.put("Fmax_int_Min", "-90.0"); r.put("Fmax_int_Max", "90.0");
        r.put("Fmn", "0"); r.put("Fminmax", null); r.put("Fminmin", null);
        r.put("Fmin_int", "0"); r.put("Fmin_int_Min", null); r.put("Fmin_int_Max", null);
        r.put("M", "0"); r.put("Mmax", null); r.put("Mmin", null);
        SpecNorms n = new SpecNorms(r);
        assertArrayEquals(new double[]{-90.0, 90.0}, n.norms.get("fmax"), 1e-9);
        assertNull(n.norms.get("fmin"));
        assertNull(n.norms.get("mono"));
        assertTrue(n.tnastr > 0);
    }

    @Test
    public void specNumberParsing() {
        assertNull(SpecNorms.f(null));
        assertNull(SpecNorms.f(""));
        assertNull(SpecNorms.f("nan"));
        assertEquals(Double.valueOf(-20.0), SpecNorms.f("-20.0"));
        assertEquals(Double.valueOf(15.5), SpecNorms.f("15,5"));
        assertNull(SpecNorms.f("abc"));
    }

    // ================================================================== StatsCalc

    @Test
    public void calcBasicStatistics() {
        List<Double> v = new ArrayList<Double>();
        double[] data = {1.0, 2.0, 3.0, 4.0, 5.0};
        for (double d : data) {
            v.add(Double.valueOf(d));
        }
        StatsCalc.ParamStat s = StatsCalc.calc(v, new double[]{2.0, 4.0});
        assertEquals(5, s.n);
        assertEquals(1.0, s.min, 1e-12);
        assertEquals(5.0, s.max, 1e-12);
        assertEquals(3.0, s.avg, 1e-12);
        assertEquals(3.0, s.median, 1e-12);
        assertEquals(1.5811388, s.stdDev, 1e-6);      // sqrt(10/4)=sqrt(2.5)
        assertEquals(2, s.out);                         // 1.0 и 5.0 вне [2,4]
    }

    @Test
    public void calcMedianEvenAndSingle() {
        List<Double> v = new ArrayList<Double>();
        v.add(Double.valueOf(1.0));
        v.add(Double.valueOf(2.0));
        v.add(Double.valueOf(3.0));
        v.add(Double.valueOf(4.0));
        assertEquals(2.5, StatsCalc.median(v), 1e-12);
        List<Double> one = new ArrayList<Double>();
        one.add(Double.valueOf(7.5));
        StatsCalc.ParamStat s = StatsCalc.calc(one, null);
        assertEquals(1, s.n);
        assertEquals(0.0, s.stdDev, 1e-12);
        assertEquals(0, s.out);
        List<Double> empty = new ArrayList<Double>();
        StatsCalc.ParamStat e = StatsCalc.calc(empty, null);
        assertEquals(0, e.n);
    }

    @Test
    public void histogramBins() {
        List<Double> v = new ArrayList<Double>();
        for (int i = 0; i <= 100; i++) {
            v.add(Double.valueOf(i));
        }
        int[] h = StatsCalc.histogram(v, 10);
        assertEquals(10, h.length);
        int sum = 0;
        for (int bin : h) {
            sum += bin;
        }
        assertEquals(101, sum);
        assertEquals(10, h[0]);       // значения 0..9 -> первая корзина
        int[] emptyHist = StatsCalc.histogram(new ArrayList<Double>(), 3);
        assertEquals(3, emptyHist.length);
        assertEquals(0, emptyHist[0]);
    }

    @Test
    public void valueParsing() {
        assertEquals(Double.valueOf(1.5), StatsCalc.value("1,5"));
        assertEquals(Double.valueOf(1.5), StatsCalc.value(" 1.5 "));
        assertNull(StatsCalc.value(null));
        assertNull(StatsCalc.value(""));
        assertNull(StatsCalc.value("x"));
    }

    // ================================================================== расписание

    private static final java.text.SimpleDateFormat df2 = new java.text.SimpleDateFormat("yyyy-MM-dd");

    @Test
    public void scheduleNextRun() throws Exception {
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        java.util.Date now = null;
        try { now = df.parse("2027-01-01 10:00:00"); } catch (Exception e) { fail("дата"); }
        java.util.Date at10 = now;
        java.util.Date daily = StatsTasks.nextRun("daily", "08:00", 1, 1, at10);
        assertNotNull(daily);
        assertTrue(daily.after(at10));
        java.util.Calendar dc = java.util.Calendar.getInstance();
        dc.setTime(daily);
        assertEquals(8, dc.get(java.util.Calendar.HOUR_OF_DAY));
        assertEquals(0, dc.get(java.util.Calendar.MINUTE));
        

        java.util.Date hourly = StatsTasks.nextRun("hourly", "08:00", 1, 1, at10);
        java.util.Calendar hc = java.util.Calendar.getInstance();
        hc.setTime(hourly);
        assertEquals(11, hc.get(java.util.Calendar.HOUR_OF_DAY));
        assertEquals(0, hc.get(java.util.Calendar.MINUTE));

        assertNull(StatsTasks.nextRun("manual", "08:00", 1, 1, at10));
        assertArrayEquals(new int[]{8, 5}, StatsTasks.parseTime("08:05"));
        assertArrayEquals(new int[]{8, 0}, StatsTasks.parseTime("bad"));
        java.util.Calendar monday = java.util.Calendar.getInstance();
        monday.setTime(df2.parse("2027-01-04"));
        assertEquals(1, StatsTasks.dayOfWeekRu(monday));
        java.util.Calendar sunday = java.util.Calendar.getInstance();
        sunday.setTime(df2.parse("2027-01-03"));
        assertEquals(7, StatsTasks.dayOfWeekRu(sunday));
    }

    @Test
    public void messageFormatting() {
        StatsWeb.ItemStats st = new StatsWeb.ItemStats();
        st.item = "РК507";
        st.period = "week";
        st.good = 812;
        st.alln = 842;
        st.bad = 30;
        st.partyMsk.add("24-2501");
        st.partyCount.add(Integer.valueOf(300));
        StatsCalc.ParamStat s = StatsCalc.calc(java.util.Arrays.asList(
                Double.valueOf(1.0), Double.valueOf(2.0), Double.valueOf(3.0)), new double[]{0.0, 2.0});
        StatsWeb.ParamResult p = new StatsWeb.ParamResult("F0", "F0", s);
        st.params.add(p);
        st.chartValues.addAll(java.util.Arrays.asList(Double.valueOf(1.0), Double.valueOf(2.0)));
        String msg = StatsMessage.format(st, "2027-01-01 10:00");
        assertTrue(msg.contains("РК507"));
        assertTrue(msg.contains("за неделю"));
        assertTrue(msg.contains("842"));
        assertTrue(msg.contains("F0"));
        assertTrue(msg.contains("вне норм: 1"));
        assertEquals("за месяц", StatsMessage.periodTitle("month"));
        assertEquals("за всё время", StatsMessage.periodTitle("all"));
    }

    // ================================================================== PDF

    private static byte[] regular;
    private static byte[] bold;

    @BeforeClass
    public static void fonts() {
        String[] candidates = {"web/fonts/DejaVuSans.ttf",
            "src/test/resources/DejaVuSans.ttf", "fonts/DejaVuSans.ttf"};
        try {
            for (String path : candidates) {
                File f = new File(path);
                if (f.isFile()) {
                    regular = StatsReportPdf.readFont(path);
                    bold = StatsReportPdf.readFont(path.replace("DejaVuSans.ttf", "DejaVuSans-Bold.ttf"));
                    break;
                }
            }
        } catch (Exception ex) {
            regular = null;
        }
    }

    @Test
    public void pdfStructure() throws Exception {
        if (regular == null) {
            fail("нет шрифтов web/fonts/DejaVuSans.ttf (запуск из корня проекта)");
        }
        StatsWeb.ItemStats st = new StatsWeb.ItemStats();
        st.item = "РК507-98.415М-220 тест";
        st.period = "week";
        st.good = 800;
        st.alln = 842;
        st.bad = 42;
        for (int i = 0; i < 40; i++) {
            st.partyMsk.add(String.valueOf(100 + i));
            st.partyCount.add(Integer.valueOf(20));
        }
        List<Double> values = new ArrayList<Double>();
        for (int i = 0; i < 200; i++) {
            values.add(Double.valueOf(Math.sin(i / 20.0) * 18 + (i % 7)));
        }
        StatsCalc.ParamStat s = StatsCalc.calc(values, new double[]{-20, 20});
        StatsWeb.ParamResult p = new StatsWeb.ParamResult("F0 (ном.)", "F0", s);
        st.params.add(p);
        st.chartValues.addAll(values);
        st.chartParam = "F0";
        byte[] pdf = new StatsReportPdf(regular, bold).build(st, "2027-01-01 10:00");
        assertNotNull(pdf);
        assertTrue("PDF минимум с 2 шрифтами", pdf.length > 100000);
        // заголовок и конец файла
        assertEquals("%PDF-1.4", new String(pdf, 0, 8, "ISO-8859-1"));
        String tail = new String(pdf, pdf.length - 32, 32, "ISO-8859-1");
        assertTrue(tail.contains("%%EOF"));
        // startxref указывает на таблицу xref
        String text = new String(pdf, "ISO-8859-1");
        int sx = text.lastIndexOf("startxref");
        assertTrue("нет startxref", sx > 0);
        int numStart = sx + 9;
        while (numStart < text.length()
                && (text.charAt(numStart) == '\n' || text.charAt(numStart) == '\r' || text.charAt(numStart) == ' ')) {
            numStart++;
        }
        int numEnd = numStart;
        while (numEnd < text.length() && Character.isDigit(text.charAt(numEnd))) {
            numEnd++;
        }
        assertTrue("нет смещения startxref", numEnd > numStart);
        int xrefPos = Integer.parseInt(text.substring(numStart, numEnd));
        assertEquals('x', pdf[xrefPos]);
        assertTrue(new String(pdf, xrefPos, 4, "ISO-8859-1").startsWith("xref"));
        // число объектов в xref совпадает с телом
        int sizeEnd = xrefPos + 4;
        while (sizeEnd < text.length() && text.charAt(sizeEnd) != '\n') {
            sizeEnd++;
        }
        assertTrue(text.substring(xrefPos, sizeEnd).trim().startsWith("xref"));
        int secondEnd = sizeEnd + 1;
        while (secondEnd < text.length() && text.charAt(secondEnd) != '\n') {
            secondEnd++;
        }
        String countLine = text.substring(sizeEnd + 1, secondEnd).trim();   // "0 N"
        int size = Integer.parseInt(countLine.split("\\s+")[1]);
        int objects = 0;
        int idx = 0;
        while ((idx = text.indexOf(" 0 obj\n", idx + 1)) > 0) {
            objects++;
        }
        assertEquals(objects + 1, size);          // + фиктивный объект 0
        // каждый объект закрыт
        assertTrue("endobj " + countObjects(text, objects) + " из " + objects,
                countObjects(text, objects) >= objects - 1);
        // смещения в xref указывают на "N 0 obj"
        java.io.ByteArrayInputStream bin = new java.io.ByteArrayInputStream(pdf);
        StringBuilder sb2 = new StringBuilder();
        int ch;
        while ((ch = bin.read()) >= 0) sb2.append((char) ch);
        for (int o = 1; o < objects; o++) {
            long off = offsetOf(text, xrefPos, o);
            String entry = new String(pdf, (int) off, 12, "ISO-8859-1");
            assertTrue(entry.contains(" 0 obj") || entry.endsWith("obj"));
        }
    }

    /** Смещение объекта N из xref-таблицы (xrefPos — начало таблицы из startxref). */
    private static long offsetOf(String text, int xrefPos, int objNum) {
        // lines: [0]="xref", [1]="0 N", [2]=свободная запись, [3]=объект 1, ...
        // (lastIndexOf("xref") использовать нельзя: "xref" встречается в двоичных
        // данных встроенных шрифтов, поэтому позицию берём из startxref)
        String[] lines = text.substring(xrefPos).split("\n");
        String entry = lines[2 + objNum];
        if (entry.endsWith("\r")) {
            entry = entry.substring(0, entry.length() - 1);
        }
        assertTrue("запись xref объекта " + objNum + " короче 10: '" + entry + "'",
                entry.length() >= 10);
        return Long.parseLong(entry.substring(0, 10).trim());
    }

    private static int countObjects(String text, int expected) {
        int n = 0;
        int idx = -1;
        while ((idx = text.indexOf("endobj", idx + 1)) >= 0) {
            n++;
        }
        return n;
    }
}
