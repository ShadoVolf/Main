/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates.
 * and open the template in the editor.
 */
package servlets.service;

import java.util.HashMap;
import servlets.Options.NPK2ServerConstants;

/**
 * Ящики для логов в соответствии с логикой обработки сообщений почтового
 * сервера (P Mail Server): сервер ведёт системные ящики log / warnings /
 * errors и раскладывает письма по категориям (report/warning/error).
 *
 * Main использует ту же логику, но разделяет источники:
 *  - сообщения от САМОГО СЕРВЕРА (обработка/синхронизация Main) идут в ящики
 *    main_log / main_warning / main_error;
 *  - сообщения от ПРИЛОЖЕНИЙ-клиентов (сервлеты Log_Servlet/ErrorLog_Servlet,
 *    Loging.LogMail от установок) идут в ящики app_log / app_warning / app_error.
 *
 * Категории сообщений (как у почтового сервера):
 *  - log (report)    - штатные отчёты и логи;
 *  - warning          - предупреждения;
 *  - error            - ошибки.
 *
 * @author dima
 */
public class MailBoxes {

    //Категории писем (аналог функций системных ящиков почтового сервера)
    public static final String CATEGORY_LOG = "log";
    public static final String CATEGORY_WARNING = "warning";
    public static final String CATEGORY_ERROR = "error";

    //Ящики сервера (main): сообщения от самого сервера Main
    public static final String BOX_MAIN_LOG = "main_log";
    public static final String BOX_MAIN_WARNING = "main_warning";
    public static final String BOX_MAIN_ERROR = "main_error";

    //Ящики приложений (app): сообщения от клиентских программ
    public static final String BOX_APP_LOG = "app_log";
    public static final String BOX_APP_WARNING = "app_warning";
    public static final String BOX_APP_ERROR = "app_error";

    public static final String[] SERVER_BOXES = {BOX_MAIN_LOG, BOX_MAIN_WARNING, BOX_MAIN_ERROR};
    public static final String[] APP_BOXES = {BOX_APP_LOG, BOX_APP_WARNING, BOX_APP_ERROR};

    //Категория warning по тексту сообщения (как классификатор LLM на
    //почтовом сервере, но детерминированно): предупреждения содержат
    //"предупрежд"/"warning" или "Внимание"
    private static final String[] WARNING_PATTERNS = {"предупрежд", "warning", "Внимание"};

    /**
     * Полный адрес ящика main_log/main_warning/main_error/app_*
     * (логин@домен из настроек почтового сервера).
     *
     * @param box логин ящика (main_log, app_error, ...)
     * @return адрес ящика для поля TO
     */
    public static String getAddress(String box) {
        //Настройки домена актуальны (MailServerConfig.get их подгружает)
        MailServerConfig.get();
        return box + "@" + NPK2ServerConstants.MAIL_DOMAIN;
    }

    /**
     * Выбор ящика по источнику и категории.
     *
     * @param fromServer true - сообщение от самого сервера Main (ящики main_*),
     *                   false - от приложения-клиента (ящики app_*)
     * @param category    категория CATEGORY_LOG / CATEGORY_WARNING / CATEGORY_ERROR
     * @return логин ящика
     */
    public static String box(boolean fromServer, String category) {
        String prefix = fromServer ? "main_" : "app_";
        String suffix;
        if (CATEGORY_ERROR.equals(category)) {
            suffix = "error";
        } else if (CATEGORY_WARNING.equals(category)) {
            suffix = "warning";
        } else {
            suffix = "log";
        }
        return prefix + suffix;
    }

    /**
     * Категория по LogType, как в старой маршрутизации Loging.LogMail:
     * ErrorLog -> error, Sync_LOG -> log, остальное -> log.
     * Предупреждения определяются по тексту сообщения.
     *
     * @param logType LogType записи лога (ErrorLog, Sync_LOG, ...)
     * @param message текст сообщения
     * @return категория CATEGORY_*
     */
    public static String category(String logType, String message) {
        if (logType != null && logType.trim().equalsIgnoreCase("ErrorLog")) {
            return CATEGORY_ERROR;
        }
        if (message != null) {
            String lower = message.toLowerCase();
            for (String pattern : WARNING_PATTERNS) {
                if (lower.contains(pattern.toLowerCase())) {
                    return CATEGORY_WARNING;
                }
            }
        }
        return CATEGORY_LOG;
    }

    /**
     * Адрес ящика-получателя для записи по логу Loging.LogMail/LogError.ErrorMail.
     * Сообщения от установок (приложений) - в app_*, от сервера - в main_*.
     *
     * @param temp HashMap записи лога (LogType, Message, ...)
     * @param fromServer источник сообщения
     * @return адрес ящика
     */
    public static String addressForLog(HashMap temp, boolean fromServer) {
        String logType = temp.get("LogType") == null ? "" : temp.get("LogType").toString();
        String message = temp.get("Message") == null ? "" : temp.get("Message").toString();
        String cat = category(logType, message);
        return getAddress(box(fromServer, cat));
    }

    /**
     * Адрес ящика для сообщений об ошибках сервера (main_error при
     * fromServer=true).
     */
    public static String errorAddress(boolean fromServer) {
        return getAddress(box(fromServer, CATEGORY_ERROR));
    }

    /**
     * Домен почтового сервера (для отправителей установок serial@domain).
     */
    public static String domain() {
        MailServerConfig.get();
        return NPK2ServerConstants.MAIL_DOMAIN;
    }
}
