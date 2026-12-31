/*
 * Проект Main (портал НПК-2). PDF-отчёт статистики по изделию.
 */
package servlets.stats;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * PDF-отчёт «Статистика по изделию»: таблица параметров, гистограмма и
 * график значений, нормы спецификации. Шрифты DejaVuSans встраиваются в PDF
 * целиком (FontFile2): кириллица выводится без сторонних библиотек.
 * PDF 1.4, A4, Java 7.
 *
 * Структура шрифта: Type0/Identity-H + CIDFontType2 + FontDescriptor +
 * FontFile2 (полный TTF) — по образцу отчётов RoketBot/pdf_render.py,
 * но средствами Java 7 без зависимостей.
 */
public final class StatsReportPdf {

    public static final double PAGE_W = 595.0;
    public static final double PAGE_H = 842.0;
    public static final double MARGIN = 42.0;
    private static final double LINE_GAP = 13.0;

    // ================================================================== шрифт

    /** Разобранный TrueType: Unicode -> GID (cmap 3,1 формат 4) и ширины (hmtx). */
    static final class Ttf {

        final byte[] d;
        final int unitsPerEm;
        final int nHMetrics;
        final int hmtx;
        final int cmapSub;
        final int[] bbox;          // xMin yMin xMax yMax
        final int ascent, descent;

        Ttf(byte[] data) throws IOException {
            this.d = data;
            if (data == null || data.length < 12 + 16) {
                throw new IOException("TTF слишком мал");
            }
            int numTables = u16(4);
            int head = 0, hhea = 0, hmtxP = 0, cmapP = 0;
            for (int i = 0; i < numTables; i++) {
                int rec = 12 + i * 16;
                String tag = new String(data, rec, 4, "ISO-8859-1");
                int off = u32(rec + 8);
                if ("head".equals(tag)) {
                    head = off;
                } else if ("hhea".equals(tag)) {
                    hhea = off;
                } else if ("hmtx".equals(tag)) {
                    hmtxP = off;
                } else if ("cmap".equals(tag)) {
                    cmapP = off;
                }
            }
            if (head == 0 || hhea == 0 || hmtxP == 0 || cmapP == 0) {
                throw new IOException("TTF: нет таблиц head/hhea/hmtx/cmap");
            }
            unitsPerEm = u16(head + 18);
            bbox = new int[]{s16(head + 36), s16(head + 38), s16(head + 40), s16(head + 42)};
            ascent = s16(hhea + 4);
            descent = s16(hhea + 6);
            nHMetrics = u16(hhea + 34);
            hmtx = hmtxP;
            int sub = findCmap31(cmapP);
            if (sub < 0) {
                throw new IOException("TTF: нет cmap (3,1) формат 4");
            }
            cmapSub = sub;
        }

        private int u16(int p) {
            return ((d[p] & 0xFF) << 8) | (d[p + 1] & 0xFF);
        }

        private int s16(int p) {
            return (short) u16(p);
        }

        private int u32(int p) {
            return ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16)
                    | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
        }

        private int findCmap31(int cmapPos) {
            int n = u16(cmapPos + 2);
            int found = -1;
            for (int i = 0; i < n; i++) {
                int rec = cmapPos + 4 + i * 8;
                int platform = u16(rec);
                int encoding = u16(rec + 2);
                int off = u32(rec + 4);
                int sub = cmapPos + off;
                if (u16(sub) == 4 && platform == 3 && encoding == 1) {
                    return sub;
                }
                if (u16(sub) == 4 && platform == 0 && found < 0) {
                    found = sub;
                }
            }
            return found;
        }

        /** GID по символу (cmap формат 4). */
        int gid(char c) {
            int sub = cmapSub;
            int segCount = u16(sub + 6) / 2;
            int endPos = sub + 14;
            int startPos = endPos + segCount * 2 + 2;
            int deltaPos = startPos + segCount * 2;
            int rangePos = deltaPos + segCount * 2;
            for (int i = 0; i < segCount; i++) {
                int start = u16(startPos + i * 2);
                int end = u16(endPos + i * 2);
                if (c >= start && c <= end) {
                    int delta = s16(deltaPos + i * 2);
                    int rangeOff = u16(rangePos + i * 2);
                    if (rangeOff == 0) {
                        return (c + delta) & 0xFFFF;
                    }
                    int addr = rangePos + i * 2 + rangeOff + (c - start) * 2;
                    int gid = u16(addr);
                    if (gid == 0) {
                        return 0;
                    }
                    return (gid + delta) & 0xFFFF;
                }
                if (c < start) {
                    break;
                }
            }
            return 0;
        }

        int advance(int gid) {
            if (gid < nHMetrics) {
                return u16(hmtx + gid * 4);
            }
            return u16(hmtx + (nHMetrics - 1) * 4);
        }

        int width1000(int gid) {
            return (int) Math.round(advance(gid) * 1000.0 / unitsPerEm);
        }

        double textWidth(String s, double size) {
            double w = 0;
            for (int i = 0; i < s.length(); i++) {
                w += advance(gid(s.charAt(i)));
            }
            return w * size / unitsPerEm;
        }

        /** Строка как hex 2-байтовых GID (Identity-H). */
        String hex(String s) {
            StringBuilder sb = new StringBuilder(s.length() * 4 + 2);
            for (int i = 0; i < s.length(); i++) {
                int g = gid(s.charAt(i));
                if (g == 0 && s.charAt(i) != ' ') {
                    g = gid(' ');     // нет глифа — пробел (ширина сохраняется)
                }
                sb.append(String.format("%04X", Integer.valueOf(g)));
            }
            return sb.toString();
        }

        /** Массив W для использованных GID: [g1 [w1] g2 [w2] ...]. */
        String wArray(String s) {
            StringBuilder sb = new StringBuilder(64);
            List<Integer> seen = new ArrayList<Integer>();
            for (int i = 0; i < s.length(); i++) {
                int g = gid(s.charAt(i));
                if (!seen.contains(Integer.valueOf(g))) {
                    seen.add(Integer.valueOf(g));
                }
            }
            for (int g : seen) {
                sb.append(' ').append(g).append(" [").append(width1000(g)).append(']');
            }
            return sb.toString();
        }
    }

    // ================================================================== сборка

    private final Ttf regular;
    private final Ttf bold;
    private final StringBuilder c = new StringBuilder(32768);
    private double y = PAGE_H - MARGIN;

    public static final class PdfException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public PdfException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public StatsReportPdf(byte[] regularTtf, byte[] boldTtf) {
        try {
            this.regular = new Ttf(regularTtf);
            this.bold = new Ttf(boldTtf == null ? regularTtf : boldTtf);
        } catch (IOException ex) {
            throw new PdfException("шрифт: " + ex.getMessage(), ex);
        }
    }

    /** Шрифт из каталога (в приложении — web/fonts, в тестах — путь к файлу). */
    public static byte[] readFont(String path) throws IOException {
        InputStream in = null;
        try {
            File f = new File(path);
            if (f.isFile()) {
                in = new FileInputStream(f);
            } else {
                in = StatsReportPdf.class.getResourceAsStream(path);
            }
            if (in == null) {
                throw new IOException("шрифт не найден: " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(750000);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            if (in != null) {
                in.close();
            }
        }
    }

    /**
     * Собирает PDF-отчёт по статистике изделия.
     *
     * @param st          статистика (StatsWeb.computeItemStats)
     * @param generatedAt строка времени формирования
     */
    public byte[] build(StatsWeb.ItemStats st, String generatedAt) {
        List<Integer> fontObjects = new ArrayList<Integer>();
        int f1 = addFont(regular, "MSR");
        int f2 = addFont(bold, "MSB");
        fontObjects.add(Integer.valueOf(f1));
        fontObjects.add(Integer.valueOf(f2));
        // контент
        page(st, generatedAt);
        byte[] stream = c.toString().getBytes(java.nio.charset.Charset.forName("ISO-8859-1"));
        int contents = add("<< /Length " + stream.length + " >>", stream);
        int pageObj = add("<< /Type /Page /MediaBox [0 0 " + PAGE_W + " " + PAGE_H + "]"
                + " /Resources << /Font << /F1 " + f1 + " 0 R /F2 " + f2 + " 0 R >> >>"
                + " /Contents " + contents + " 0 R >>", null);
        int pages = add("<< /Type /Pages /Count 1 /Kids [" + pageObj + " 0 R] >>", null);
        int catalog = add("<< /Type /Catalog /Pages " + pages + " 0 R >>", null);
        return finish(catalog);
    }

    /**
     * Добавляет набор объектов шрифта (Type0 + CIDFont + Descriptor + FontFile2).
     * Возвращает номер объекта Type0.
     */
    private int addFont(Ttf ttf, String tag) {
        String baseName = tag + "0000";
        // FontFile2 — полный TTF
        int fontFile = add("<< /Length " + ttf.d.length + " /Length1 " + ttf.d.length + " >>", ttf.d);
        // дескриптор (в тысячных долях)
        double k = 1000.0 / ttf.unitsPerEm;
        String desc = "<< /Type /FontDescriptor /FontName /" + baseName
                + " /Flags 4"
                + " /FontBBox [" + (int) Math.round(ttf.bbox[0] * k) + " "
                + (int) Math.round(ttf.bbox[1] * k) + " " + (int) Math.round(ttf.bbox[2] * k) + " "
                + (int) Math.round(ttf.bbox[3] * k) + "]"
                + " /ItalicAngle 0 /Ascent " + (int) Math.round(ttf.ascent * k)
                + " /Descent " + (int) Math.round(ttf.descent * k)
                + " /CapHeight " + (int) Math.round(ttf.ascent * k)
                + " /StemV 80 /FontFile2 " + fontFile + " 0 R >>";
        int descriptor = add(desc, null);
        // CIDFontType2
        String used = usedGlyphs();
        String cid = "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /" + baseName
                + " /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >>"
                + " /FontDescriptor " + descriptor + " 0 R"
                + " /DW " + ttf.width1000(ttf.gid(' '))
                + " /CIDToGIDMap /Identity"
                + " /W [" + ttf.wArray(used) + "] >>";
        int cidFont = add(cid, null);
        // ToUnicode: CID (=GID при /Identity) -> Unicode (UTF-16BE), для извлечения текста
        byte[] toUni = toUnicodeCmap(ttf);
        int toUnicode = add("<< /Length " + toUni.length + " >>", toUni);
        // Type0
        String type0 = "<< /Type /Font /Subtype /Type0 /BaseFont /" + baseName
                + " /Encoding /Identity-H /DescendantFonts [" + cidFont + " 0 R]"
                + " /ToUnicode " + toUnicode + " 0 R >>";
        return add(type0, null);
    }

    /** Все символы, использованные в отчёте (для W-массивов). */
    private String usedGlyphs() {
        return c.length() == 0 ? REPORT_TEXTS : REPORT_TEXTS;
    }

    /**
     * ToUnicode CMap для шрифта: CID (=GID, т.к. CIDToGIDMap /Identity) ->
     * Unicode в UTF-16BE. Благодаря ей текст отчёта выделяется и копируется
     * в просмотрщиках (и pdftotext), а не «квадратами».
     */
    private byte[] toUnicodeCmap(Ttf ttf) {
        StringBuilder cm = new StringBuilder(4096);
        cm.append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n");
        cm.append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n");
        cm.append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n");
        cm.append("1 begincodespacerange\n<0000> <ffff>\nendcodespacerange\n");
        // GID -> символ (первый встреченный), дубликаты GID пропускаем
        java.util.Map<Integer, Character> byGid =
                new java.util.LinkedHashMap<Integer, Character>();
        String glyphs = usedGlyphs();
        for (int i = 0; i < glyphs.length(); i++) {
            char ch = glyphs.charAt(i);
            int g = ttf.gid(ch);
            if (g > 0 && !byGid.containsKey(Integer.valueOf(g))) {
                byGid.put(Integer.valueOf(g), Character.valueOf(ch));
            }
        }
        int n = 0;
        StringBuilder bf = new StringBuilder(4096);
        for (java.util.Map.Entry<Integer, Character> e : byGid.entrySet()) {
            if (n % 100 == 0) {
                if (n > 0) {
                    bf.append("endbfchar\n");
                }
                bf.append("100 beginbfchar\n");     // блоки максимум по 100 записей
            }
            bf.append(String.format("<%04x> <%04x>\n",
                    Integer.valueOf(e.getKey().intValue()),
                    Integer.valueOf(e.getValue().charValue())));
            n++;
        }
        // в последнем блоке скорректировать фактическое число записей
        int lastBlock = n % 100 == 0 ? 100 : n % 100;
        if (n > 0) {
            if (lastBlock == 0) {
                // n кратно 100: последний открытый блок пустой — убираем его
                int pos = bf.lastIndexOf("100 beginbfchar");
                bf.delete(pos, pos + "100 beginbfchar\n".length());
            } else {
                int pos = bf.lastIndexOf("100 beginbfchar");
                bf.replace(pos, pos + 3, String.format("%03d", lastBlock));
                bf.append("endbfchar\n");
            }
        }
        cm.append(bf);
        cm.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n");
        return b(cm.toString());
    }

    /** Символы отчёта: шрифт W-массив строится по фактическому тексту. */
    private static final String REPORT_TEXTS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyzАБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя0123456789 .,-—:;()[]%«»/+=№#°…⚠•";

    // ================================================================== разметка

    private void page(StatsWeb.ItemStats st, String generatedAt) {
        // заголовок
        text(MARGIN, y, 16, bold, "Статистика по изделию");
        y -= 20;
        text(MARGIN, y, 13, bold, st.item);
        y -= 16;
        text(MARGIN, y, 9, regular, "Период: " + StatsMessage.periodTitle(st.period)
                + (generatedAt.length() > 0 ? " · сформирован " + generatedAt : ""));
        y -= LINE_GAP;
        int measured = 0;
        for (int i = 0; i < st.partyCount.size(); i++) {
            measured += st.partyCount.get(i).intValue();
        }
        text(MARGIN, y, 9, regular, "Измерений: " + measured + " · партий МСК: " + st.partyMsk.size()
                + " · годных/брак (psi_journal): " + st.good + "/" + st.bad);
        y -= LINE_GAP;
        if (st.error != null && st.error.length() > 0) {
            text(MARGIN, y, 9, regular, "⚠ " + st.error);
            y -= LINE_GAP;
        }
        y -= 6;
        // таблица параметров
        if (st.params.isEmpty()) {
            text(MARGIN, y, 10, regular, "Данных измерений за период нет.");
        } else {
            double[] colX = {MARGIN, MARGIN + 150, MARGIN + 190, MARGIN + 230, MARGIN + 270,
                MARGIN + 310, MARGIN + 350, MARGIN + 390, MARGIN + 440};
            String[] header = {"Параметр", "N", "мин", "макс", "ср", "мед", "СКО", "вне норм", "нормы"};
            y -= 4;
            for (int i = 0; i < header.length; i++) {
                text(colX[i], y, 8, bold, header[i]);
            }
            y -= 3;
            line(MARGIN, y, MARGIN + 505, y);
            y -= LINE_GAP;
            for (StatsWeb.ParamResult p : st.params) {
                StatsCalc.ParamStat s = p.stat;
                text(colX[0], y, 8, regular, cut(p.name, 30));
                text(colX[1], y, 8, regular, String.valueOf(s.n));
                if (s.n > 0) {
                    text(colX[2], y, 8, regular, SpecNorms.fmt(s.min));
                    text(colX[3], y, 8, regular, SpecNorms.fmt(s.max));
                    text(colX[4], y, 8, regular, String.valueOf(StatsCalc.round(s.avg, 3)));
                    text(colX[5], y, 8, regular, String.valueOf(StatsCalc.round(s.median, 3)));
                    text(colX[6], y, 8, regular, String.valueOf(StatsCalc.round(s.stdDev, 3)));
                    text(colX[7], y, 8, regular, s.bounds == null ? "—" : String.valueOf(s.out));
                    text(colX[8], y, 8, regular, s.bounds == null ? "—" : SpecNorms.fmt(s.bounds[0].doubleValue())
                            + ".." + SpecNorms.fmt(s.bounds[1].doubleValue()));
                }
                y -= LINE_GAP;
                if (y < MARGIN + 260) {           // место под графики
                    break;
                }
            }
            y -= 4;
            // графики
            y -= 10;
            drawHistogram(st, y - 100);
            y -= 130;
            drawLineChart(st, y - 100);
        }
        y -= LINE_GAP * 2;
        text(MARGIN, MARGIN / 2, 7, regular, "Портал НПК-2 · автоматический отчёт · "
                + "изделие «" + st.item + "»");
    }

    private static String cut(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    /** Текст: BT /Fn size Tf x y Tm <hex> Tj ET. */
    private void text(double x, double yy, double size, Ttf font, String s) {
        if (s == null || s.length() == 0) {
            return;
        }
        String hex = font.hex(s);
        c.append("BT /").append(font == bold ? "F2" : "F1").append(' ').append(size)
                .append(" Tf 1 0 0 1 ").append(fmt(x)).append(' ').append(fmt(yy))
                .append(" Tm <").append(hex).append("> Tj ET\n");
    }

    private void line(double x1, double y1, double x2, double y2) {
        c.append("0.55 0.57 0.60 RG 0.7 w ").append(fmt(x1)).append(' ').append(fmt(y1))
                .append(" m ").append(fmt(x2)).append(' ').append(fmt(y2)).append(" l S\n");
    }

    private void rect(double x, double yy, double w, double h, double[] rgb) {
        c.append(rgb[0]).append(' ').append(rgb[1]).append(' ').append(rgb[2]).append(" rg ")
                .append(fmt(x)).append(' ').append(fmt(yy)).append(' ').append(fmt(w)).append(' ')
                .append(fmt(h)).append(" re f\n");
    }

    /** Гистограмма значений выбранного параметра. */
    private void drawHistogram(StatsWeb.ItemStats st, double bottom) {
        List<Double> values = st.chartValues;
        if (values == null || values.isEmpty()) {
            text(MARGIN, bottom + 90, 10, bold, "Гистограмма: нет данных");
            return;
        }
        double x0 = MARGIN, w = 505, h = 100;
        int bins = 20;
        int[] hist = StatsCalc.histogram(values, bins);
        int max = 1;
        for (int v : hist) {
            max = Math.max(max, v);
        }
        double[] range = StatsCalc.range(values);
        text(x0, bottom + h + 14, 9, bold, "Распределение значений"
                + (st.chartParam != null ? " (" + cut(st.chartParam, 24) + ")" : ""));
        text(x0, bottom + h + 4, 7, regular, "диапазон " + SpecNorms.fmt(range[0])
                + " … " + SpecNorms.fmt(range[1]) + " · корзин " + bins);
        for (int i = 0; i < bins; i++) {
            double bw = w / bins;
            double bh = h * hist[i] / (double) max;
            if (bh < 0.01 && hist[i] > 0) {
                bh = 0.01;
            }
            rect(x0 + i * bw, bottom, bw - 1.2, bh, new double[]{0.05, 0.45, 0.72});
        }
        line(x0, bottom - 2, x0 + w, bottom - 2);
        text(x0, bottom - 10, 7, regular, SpecNorms.fmt(range[0]));
        rightText(x0 + w, bottom - 10, 7, SpecNorms.fmt(range[1]));
    }

    /** График значений по номеру измерения + линии мин/макс/среднее. */
    private void drawLineChart(StatsWeb.ItemStats st, double bottom) {
        List<Double> values = st.chartValues;
        if (values == null || values.size() < 2) {
            text(MARGIN, bottom + 90, 10, bold, "График: мало точек");
            return;
        }
        double x0 = MARGIN, w = 505, h = 100;
        double[] range = StatsCalc.range(values);
        double min = range[0], max = range[1];
        if (max - min < 1e-9) {
            max = min + 1;
        }
        text(x0, bottom + h + 14, 9, bold, "Значения по измерениям ("
                + values.size() + ")");
        // точки
        c.append("0.05 0.45 0.72 RG 0.5 w\n");
        int step = Math.max(1, values.size() / 500);
        for (int i = 0; i < values.size(); i += step) {
            double px = x0 + w * i / (double) (values.size() - 1);
            double py = bottom + h * (values.get(i).doubleValue() - min) / (max - min);
            c.append(fmt(px)).append(' ').append(fmt(py)).append(" m ")
                    .append(fmt(px + 1)).append(' ').append(fmt(py)).append(" l S\n");
        }
        // среднее
        StatsCalc.ParamStat s = StatsCalc.calc(values, null);
        double avgY = bottom + h * (s.avg - min) / (max - min);
        dashed(avgY, x0, x0 + w);
        text(x0 + w - 150, avgY + 3, 7, regular, "ср " + SpecNorms.fmt(s.avg));
        // ось
        line(x0, bottom - 2, x0 + w, bottom - 2);
        text(x0, bottom - 10, 7, regular, SpecNorms.fmt(min));
        rightText(x0 + w, bottom - 10, 7, SpecNorms.fmt(max));
        text(x0, bottom - 22, 7, regular, "N: 1 … " + values.size());
    }

    private void dashed(double yy, double x1, double x2) {
        c.append("0.6 0.62 0.65 RG [2 2] 0 d ").append(fmt(x1)).append(' ').append(fmt(yy))
                .append(" m ").append(fmt(x2)).append(' ').append(fmt(yy)).append(" l S [] 0 d\n");
    }

    private void rightText(double rightX, double yy, double size, String s) {
        Ttf t = regular;
        double w = t.textWidth(s, size);
        text(rightX - w, yy, size, regular, s);
    }

    private static String fmt(double v) {
        return String.valueOf(Math.round(v * 100.0) / 100.0);
    }

    // ================================================================== файл

    /** Объект PDF: словарь + (опционально) поток. */
    private static final class Obj {

        final byte[] dict;
        final byte[] stream;

        Obj(byte[] dict, byte[] stream) {
            this.dict = dict;
            this.stream = stream;
        }
    }

    private final List<Obj> objs = new ArrayList<Obj>();

    private int add(String head, byte[] stream) {
        objs.add(new Obj(b(head), stream));
        return objs.size();     // номер объекта
    }

    private byte[] finish(int catalogObj) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(objs.size() * 640);
        try {
            out.write(b("%PDF-1.4\n%âãÏÓ\n"));
            int[] offsets = new int[objs.size() + 1];
            for (int i = 0; i < objs.size(); i++) {
                offsets[i + 1] = out.size();
                Obj o = objs.get(i);
                out.write(b((i + 1) + " 0 obj\n"));
                out.write(o.dict);
                if (o.stream != null) {
                    out.write(b(" stream\n"));
                    out.write(o.stream);
                    out.write(b("\nendstream\n"));
                }
                out.write(b("endobj\n"));
            }
            int xrefPos = out.size();
            out.write(("xref\n0 " + (objs.size() + 1) + "\n").getBytes("ISO-8859-1"));
            // каждая запись xref ровно 20 байт: 10 смещение + пробел + 5 поколение
            // + пробел + 'n'/'f' + 2-байтовый конец строки (" \n")
            out.write(b("0000000000 65535 f \n"));
            for (int i = 0; i < objs.size(); i++) {
                out.write((String.format("%010d 00000 n \n",
                        Integer.valueOf(offsets[i + 1]))).getBytes("ISO-8859-1"));
            }
            out.write(("trailer\n<< /Size " + (objs.size() + 1) + " /Root " + catalogObj
                    + " 0 R >>\nstartxref\n" + xrefPos + "\n%%EOF").getBytes("ISO-8859-1"));
            return out.toByteArray();
        } catch (IOException ex) {
            throw new PdfException("pdf: " + ex, ex);
        }
    }

    private static byte[] b(String s) {
        return s.getBytes(java.nio.charset.Charset.forName("ISO-8859-1"));
    }
}
