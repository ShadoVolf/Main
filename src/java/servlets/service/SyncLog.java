/*
 * Файловый/консольный лог синхронизации файлов (серверная часть).
 * Пишет подробные сообщения в консоль (stdout) и в файл E:\Server\Log\sync_log.log
 * (путь настраивается системным свойством sync.log.file, по умолчанию указан выше).
 * Лог не должен бросать исключений наружу - ошибки записи в лог печатаются в stderr.
 */
package servlets.service;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 *
 * @author dima
 */
public class SyncLog {

    /** Файл лога по умолчанию (Windows-путь сервера). Можно переопределить: -Dsync.log.file=... */
    public static final String DEFAULT_LOG_FILE = "E:\\Server\\Log\\sync_log.log";

    private static final Object LOCK = new Object();
    private static String logFilePath = null;
    private static boolean fileLoggingEnabled = true;

    private SyncLog() {
    }

    /** Путь к файлу лога (системное свойство sync.log.file или путь по умолчанию). */
    public static String getLogFilePath() {
        synchronized (LOCK) {
            if (logFilePath == null) {
                try {
                    logFilePath = System.getProperty("sync.log.file", DEFAULT_LOG_FILE);
                } catch (Throwable t) {
                    logFilePath = DEFAULT_LOG_FILE;
                }
            }
            return logFilePath;
        }
    }

    public static void info(String msg) {
        write("INFO ", msg);
    }

    public static void warn(String msg) {
        write("WARN ", msg);
    }

    public static void severe(String msg) {
        write("SEVERE", msg);
    }

    public static void severe(String msg, Throwable t) {
        StringBuilder sb = new StringBuilder(msg);
        if (t != null) {
            sb.append("\n");
            sb.append(stackTraceToString(t));
        }
        write("SEVERE", sb.toString());
    }

    private static String stackTraceToString(Throwable t) {
        StringBuilder sb = new StringBuilder();
        sb.append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n");
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length; i++) {
            sb.append("\tat ").append(st[i].toString()).append("\n");
        }
        Throwable cause = t.getCause();
        int depth = 0;
        while (cause != null && depth++ < 5) {
            sb.append("Caused by: ").append(cause.getClass().getName())
              .append(": ").append(cause.getMessage()).append("\n");
            StackTraceElement[] cst = cause.getStackTrace();
            for (int i = 0; i < cst.length; i++) {
                sb.append("\tat ").append(cst[i].toString()).append("\n");
            }
            cause = cause.getCause();
        }
        return sb.toString();
    }

    private static void write(String level, String msg) {
        String line;
        try {
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
            line = df.format(new Date()) + " [" + Thread.currentThread().getName() + "] "
                    + level + " [SyncFiles] " + msg;
        } catch (Throwable t) {
            line = level + " [SyncFiles] " + msg;
        }
        // 1. Консоль сервера
        try {
            System.out.println(line);
        } catch (Throwable t) {
            // игнорируем проблемы консоли
        }
        // 2. Файл лога
        synchronized (LOCK) {
            if (!fileLoggingEnabled) {
                return;
            }
            Writer w = null;
            try {
                File f = new File(getLogFilePath());
                File dir = f.getParentFile();
                if (dir != null && !dir.exists()) {
                    if (!dir.mkdirs()) {
                        // возможно нет прав или диск недоступен - пробуем открыть всё равно
                    }
                }
                w = new OutputStreamWriter(new FileOutputStream(f, true), "UTF-8");
                w.write(line);
                w.write("\r\n");
                w.flush();
            } catch (Throwable t) {
                // Не пишем в лог рекурсивно - только в stderr, чтобы не засорять консоль постоянно
                try {
                    System.err.println("SyncLog: не удалось записать в файл лога '" + logFilePath
                            + "': " + t);
                } catch (Throwable ignore) {
                }
            } finally {
                if (w != null) {
                    try {
                        w.close();
                    } catch (Throwable ignore) {
                    }
                }
            }
        }
    }
}
