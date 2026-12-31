/*
 * Проект Main (портал НПК-2). Модуль локального журнала операций и ошибок.
 */
package servlets.oplog;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;

/**
 * Перехват System.err в локальный журнал.
 *
 * В проекте ~140 мест, где ошибки выводятся через printStackTrace() /
 * System.err.println(); искать каждое место и править вручную рискованно,
 * поэтому журнал «подсматривает» за stderr: всё, что печатается в stderr,
 * по-прежнему попадает в catalina.out (обтекатель пишет в исходный поток) и
 * одновременно складывается в базу журнала.
 *
 * Правила:
 *  - строка, начинающаяся не с пробела/табуляции и не с "Caused by:"/"...",
 *    начинает новое событие (source = "stderr", action = начало строки);
 *    следующие за ней строки стека ("\tat ...", "\t... 23 more", "Caused by: ...")
 *    дописываются в поле error этого события;
 *  - событие с продолжением стека получает уровень ERROR, одиночная строка — WARN;
 *  - защита от шторма: не более stderrMaxLinesPerMinute строк в минуту,
 *    лишние строки отбрасываются и учитываются счётчиком;
 *  - сам журнал в System.err не пишет (диагностика — в исходный поток), поэтому
 *    рекурсии нет.
 *
 * Класс загружается загрузчиком веб-приложения; при остановке приложения
 * вызывается uninstall() — исходный поток возвращается на место.
 */
final class StderrTap extends PrintStream {

    private static final Charset CHARSET = Charset.defaultCharset();
    private static final int PARTIAL_LIMIT = 64 * 1024;

    private final OpLog log;
    private final PrintStream previous;
    private final ByteArrayOutputStream partial = new ByteArrayOutputStream(256);
    private final int maxLinesPerMinute;

    /** Событие, к которому относятся следующие строки стека. */
    private OpLogEvent pending;
    private StringBuilder pendingError;
    private boolean pendingTrace;
    private long pendingSince;

    private long windowStartMs;
    private int windowLines;
    private long windowDropped;
    private boolean limitReported;

    private StderrTap(PrintStream previous, OpLog log) {
        // autoFlush=true: как у исходного System.err, строки сразу уходят в catalina.out
        super(previous, true);
        this.previous = previous;
        this.log = log;
        this.maxLinesPerMinute = log.getConfig() != null ? log.getConfig().stderrMaxLinesPerMinute : 300;
    }

    /** Устанавливает перехват (если уже установлен тем же журналом — возвращает существующий). */
    static StderrTap install(OpLog log) {
        PrintStream prev = System.err;
        if (prev instanceof StderrTap) {
            // остался перехват от предыдущего запуска журнала: снять его, иначе строки
            // уходили бы в остановленный экземпляр и терялись
            ((StderrTap) prev).uninstall();
            prev = System.err;
        }
        StderrTap tap = new StderrTap(prev, log);
        System.setErr(tap);
        return tap;
    }

    /** Возвращает исходный поток (после записи незавершённого события). */
    void uninstall() {
        synchronized (this) {
            flushPending();
            flushPartial();
            reportDropped();
            if (System.err == this) {
                System.setErr(previous);
            }
        }
    }

    PrintStream getPrevious() {
        return previous;
    }

    @Override
    public void write(int b) {
        synchronized (this) {
            try {
                captureByte(b);
            } catch (Throwable ignored) {
                // перехват не должен мешать выводу
            }
            super.write(b);
        }
    }

    @Override
    public void write(byte[] b, int off, int len) {
        synchronized (this) {
            try {
                capture(b, off, len);
            } catch (Throwable ignored) {
                // перехват не должен мешать выводу
            }
            super.write(b, off, len);
        }
    }

    private void captureByte(int b) {
        if (b == '\n') {
            flushPartial();
        } else {
            partial.write(b);
            if (partial.size() >= PARTIAL_LIMIT) {
                flushPartial();
            }
        }
    }

    private void capture(byte[] b, int off, int len) {
        int start = off;
        int end = off + len;
        for (int i = off; i < end; i++) {
            if (b[i] == '\n') {
                if (partial.size() > 0) {
                    partial.write(b, start, i - start + 1);
                    flushPartial();
                } else {
                    onLine(new String(b, start, i - start + 1, CHARSET));
                }
                start = i + 1;
            }
        }
        if (start < end) {
            partial.write(b, start, end - start);
            if (partial.size() >= PARTIAL_LIMIT) {
                flushPartial();
            }
        }
    }

    /** Накопленные байты без перевода строки -> событие (очень длинная строка или конец вывода). */
    private void flushPartial() {
        if (partial.size() == 0) {
            return;
        }
        byte[] bytes = partial.toByteArray();
        partial.reset();
        onLine(new String(bytes, CHARSET));
    }

    private void onLine(String rawLine) {
        if (log == null || !log.isActive()) {
            return;
        }
        String line = rawLine;
        if (line.endsWith("\n")) {
            line = line.substring(0, line.length() - 1);
        }
        if (line.endsWith("\r")) {
            line = line.substring(0, line.length() - 1);
        }
        long now = System.currentTimeMillis();
        if (now - windowStartMs >= 60000L) {
            reportDropped();
            windowStartMs = now;
            windowLines = 0;
        }
        windowLines++;
        if (windowLines > maxLinesPerMinute) {
            windowDropped++;
            return;
        }
        boolean continuation = line.startsWith(" ") || line.startsWith("\t")
                || line.startsWith("Caused by:") || line.startsWith("...");
        if (continuation && pending != null) {
            pendingTrace = true;
            if (pendingError.length() < 4000) {
                pendingError.append(line).append('\n');
            }
            return;
        }
        flushPending();
        pendingSince = now;
        pendingError = new StringBuilder(256);
        pending = new OpLogEvent(now, OpLogEvent.LEVEL_WARN, OpLogEvent.TYPE_STDERR, "stderr",
                OpLogConfig.limit(line, 120), 0, 0L, null, null,
                "[" + Thread.currentThread().getName() + "] " + line, null);
    }

    /** Записывает событие, к которому относились последние строки стека. */
    void flushPending() {
        OpLogEvent e = pending;
        StringBuilder err = pendingError;
        pending = null;
        pendingError = null;
        if (e == null || log == null) {
            return;
        }
        boolean exception = pendingTrace || looksLikeException(e.action);
        pendingTrace = false;
        OpLogEvent out = new OpLogEvent(e.ts, exception ? OpLogEvent.LEVEL_ERROR : OpLogEvent.LEVEL_WARN,
                OpLogEvent.TYPE_STDERR, e.source, e.action, 0, 0L, null, null, e.message,
                err != null && err.length() > 0 ? err.toString() : null);
        log.event(out);
    }

    /** Вызывается потоком журнала: дожившие до предела события без продолжения записываются. */
    void flushPendingIfOlderThan(long ageMs) {
        synchronized (this) {
            if (pending != null && System.currentTimeMillis() - pendingSince >= ageMs) {
                flushPending();
            }
            reportDropped();
        }
    }

    private void reportDropped() {
        if (windowDropped > 0 && log != null) {
            long n = windowDropped;
            windowDropped = 0;
            log.warn(OpLogEvent.TYPE_STDERR, "stderr", "limit",
                    "превышен предел строк stderr (" + maxLinesPerMinute + "/мин): отброшено " + n, null);
        }
    }

    /** Первая строка стека обычно содержит "Exception"/"Error" в имени класса. */
    static boolean looksLikeException(String firstLine) {
        if (firstLine == null) {
            return false;
        }
        int i = firstLine.indexOf("Exception");
        int j = firstLine.indexOf("Error");
        if (i < 0 && j < 0) {
            return false;
        }
        // имя класса: буквы/цифры/точки/$ перед словом Exception/Error
        int pos = i < 0 ? j : (j < 0 ? i : Math.min(i, j));
        int k = pos;
        while (k > 0 && (Character.isLetterOrDigit(firstLine.charAt(k - 1)) || firstLine.charAt(k - 1) == '.' || firstLine.charAt(k - 1) == '$')) {
            k--;
        }
        return k == 0;
    }
}
