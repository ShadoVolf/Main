/*
 * Проект Main (портал НПК-2). Тесты журналов ПСИ/угла и точности настройки.
 * JUnit 4, Java 7, без БД: чистые функции PsiWeb и TuningStats.
 */
package servlets.psijournal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

/** Тесты модуля servlets.psijournal без базы данных. */
public class PsiWebModuleTest {

    // ================================================================== TuningStats

    @Test
    public void ppmDeviation() {
        assertEquals(0.0, TuningStats.ppm(10000, 10000), 1e-9);
        assertEquals(25.0, TuningStats.ppm(10000.25, 10000), 1e-9);
        assertEquals(-50.0, TuningStats.ppm(9999.5, 10000), 1e-9);
        // ppm не зависит от масштаба, пока единицы совпадают
        assertEquals(25.0, TuningStats.ppm(10000250, 10000000), 1e-6);
    }

    @Test
    public void scaleDetectsHzAndMhz() {
        // значения в Гц при номинале в кГц: отношение ~1000 -> делим на 1000
        assertEquals(0.001, TuningStats.scaleFor(1001.0), 1e-12);
        assertEquals(0.001, TuningStats.scaleFor(900.0), 1e-12);
        // значения в МГц при номинале в кГц: отношение ~1/1000 -> умножаем
        assertEquals(1000.0, TuningStats.scaleFor(1.0 / 950), 1e-9);
        assertEquals(1000.0, TuningStats.scaleFor(1.0 / 1050), 1e-9);
        // одинаковые единицы
        assertEquals(1.0, TuningStats.scaleFor(1.0), 1e-12);
        assertEquals(1.0, TuningStats.scaleFor(1.2), 1e-12);
        assertEquals(1.0, TuningStats.scaleFor(0.8), 1e-12);
        // «не похоже» на сдвиг единиц — не трогаем
        assertEquals(1.0, TuningStats.scaleFor(1500), 1e-12);
        assertEquals(1.0, TuningStats.scaleFor(0.0005), 1e-12);
    }

    @Test
    public void medianOddEvenEmpty() {
        List<Double> odd = new ArrayList<Double>();
        odd.add(Double.valueOf(3.0));
        odd.add(Double.valueOf(1.0));
        odd.add(Double.valueOf(2.0));
        assertEquals(2.0, TuningStats.median(odd).doubleValue(), 1e-12);
        List<Double> even = new ArrayList<Double>();
        even.add(Double.valueOf(1.0));
        even.add(Double.valueOf(2.0));
        even.add(Double.valueOf(3.0));
        even.add(Double.valueOf(4.0));
        assertEquals(2.5, TuningStats.median(even).doubleValue(), 1e-12);
        assertNull(TuningStats.median(new ArrayList<Double>()));
        // исходный порядок не меняется
        assertEquals(3.0, odd.get(0).doubleValue(), 1e-12);
        assertEquals(1.0, odd.get(1).doubleValue(), 1e-12);
    }

    @Test
    public void pickF0Parameter() {
        List<Map<String, Object>> cod = new ArrayList<Map<String, Object>>();
        cod.add(row("Частота 2", "F1"));
        cod.add(row("F0 номинал", "F0"));
        cod.add(row("Ток", "T2"));
        assertEquals("F0", TuningStats.pickF0(cod));
        // точного нет — начинается с F0
        List<Map<String, Object>> cod2 = new ArrayList<Map<String, Object>>();
        cod2.add(row("Ток", "T1"));
        cod2.add(row("F0 (ном.)", "F0_1"));
        assertEquals("F0_1", TuningStats.pickF0(cod2));
        // ни того ни другого — содержит «част»
        List<Map<String, Object>> cod3 = new ArrayList<Map<String, Object>>();
        cod3.add(row("Ток", "T1"));
        cod3.add(row("Частота резонатора", "CF"));
        assertEquals("CF", TuningStats.pickF0(cod3));
        // ничего не подходит
        List<Map<String, Object>> cod4 = new ArrayList<Map<String, Object>>();
        cod4.add(row("Ток", "T1"));
        assertNull(TuningStats.pickF0(cod4));
        assertNull(TuningStats.pickF0(new ArrayList<Map<String, Object>>()));
    }

    private static Map<String, Object> row(String name, String parametr) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("Name", name);
        m.put("Parametr", parametr);
        return m;
    }

    @Test
    public void normAndNumberFormat() {
        assertEquals("-20.0", TuningStats.fmt(-20));          // |v| >= 10 -> 1 знак
        assertEquals("100.0", TuningStats.fmt(100.04));
        assertEquals("5.25", TuningStats.fmt(5.25));           // |v| < 10 -> 2 знака
        assertEquals("0.05", TuningStats.fmt(0.05));
        assertEquals("-20.0…20.0 ppm", TuningStats.normText(new double[]{-20, 20}));
        assertEquals("нет", TuningStats.normText(null));
    }

    // ================================================================== PsiWeb

    @Test
    public void brakDetailFormat() {
        Map<String, Object> r = new HashMap<String, Object>();
        r.put("N1", "5");
        r.put("Count1", "3");
        r.put("N2", "7");
        r.put("Count2", "2");
        r.put("Anomal", "4");
        r.put("Nezamer", "1");
        PsiWeb.Lookup lk = new PsiWeb.Lookup() {
            @Override
            public String brakName(String code) {
                return "5".equals(code) ? "Уход частоты" : ("7".equals(code) ? "Ток" : code);
            }
        };
        String detail = PsiWeb.brakDetail(lk, r);
        assertTrue(detail, detail.contains("Уход частоты (5) = 3"));
        assertTrue(detail, detail.contains("Ток (7) = 2"));
        assertTrue(detail, detail.contains("аномальных = 4"));
        assertTrue(detail, detail.contains("незамер = 1"));
        // нулевые счётчики не попадают в расшифровку
        Map<String, Object> empty = new HashMap<String, Object>();
        r.put("N3", "9");
        r.put("Count3", "0");
        assertEquals("", PsiWeb.brakDetail(lk, empty));
    }

    @Test
    public void kleiNames() {
        assertEquals("Ток", PsiWeb.kleiName("2"));
        assertEquals("Ablebond", PsiWeb.kleiName("3"));
        assertEquals("-", PsiWeb.kleiName(""));
        assertEquals("1", PsiWeb.kleiName("1"));
    }

    @Test
    public void numbersForJson() {
        assertEquals("42", PsiWeb.num("42"));
        assertEquals("12.5", PsiWeb.num("12,5"));
        assertEquals("0", PsiWeb.num(null));
        assertEquals("0", PsiWeb.num("abc"));
        assertEquals("0", PsiWeb.num(""));
        assertEquals("-3", PsiWeb.num("-3"));
    }

    @Test
    public void jsonEscaping() {
        StringBuilder sb = new StringBuilder();
        PsiWeb.str(sb, "а \"q\" </script>\n");
        String json = sb.toString();
        assertTrue(json, json.startsWith("\"") && json.endsWith("\""));
        assertTrue(json, json.contains("\\\"q\\\""));
        assertTrue(json, json.contains("\\u003c/script\\u003e"));
        assertTrue(json, json.contains("\\n"));
        StringBuilder sb2 = new StringBuilder();
        PsiWeb.str(sb2, (String) null);
        assertEquals("null", sb2.toString());
        StringBuilder sb3 = new StringBuilder();
        PsiWeb.str(sb3, "plain");
        assertEquals("\"plain\"", sb3.toString());
    }
}
