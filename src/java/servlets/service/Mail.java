/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates.
 * and open the template in the editor.
 */
package servlets.service;

/**
 *
 * @author dima
 *
 * Отправка почты через P Mail Server (https://github.com/ShadoVolf/P_Mail_Server_console).
 *
 * Изменения по сравнению со старой версией:
 *  - адрес/порт сервера берутся из MailServerConfig (ServerList Type='Mail' ->
 *    config-файл -> резерв), а не из захардкоженного IP без порта;
 *  - задан mail.smtp.port (у P Mail Server SMTP по умолчанию 8010, не 25);
 *  - SMTP AUTH выполняется ТОЧНО как в клиенте P_mail_client
 *    (p_mail_client/net/smtp_client.py): попытка 1 - AUTH PLAIN с
 *    initial-response; если сервер отклонил механизм (535 bad credentials,
 *    504 unsupported, ...) - попытка 2 - AUTH LOGIN (два base64-запроса).
 *    JavaMail 1.6 сам не переключается на следующий механизм после отказа
 *    первого, поэтому fallback реализован явно (см. sendWithAuth);
 *  - AUTH выполняется, когда задан логин ящика-отправителя (ServerList
 *    Type='Mail', колонка Login); пароль может быть пустым (открытый ящик
 *    почтового сервера) - как в smtp_client.send_message (user is not None);
 *  - кодировка UTF-8 (кириллица в текстах сообщений), content-type задан явно;
 *  - таймауты соединения/чтения, чтобы зависший сервер не блокировал поток;
 *  - Session.getInstance вместо getDefaultInstance: настройки меняются
 *    динамически (IP может обновиться из БД без перезапуска);
 *  - ошибки отправки больше не "проглатываются": текст SMTP-ответа сервера
 *    (например 535 Authentication credentials invalid при несовпадении
 *    пароля ящика main с паролем в ServerList) пишется в журнал
 *    приложений (Tomcat), в ErrorLog (без почтового уведомления, чтобы
 *    не зациклиться) и доступен через Mail.getLastError();
 *  - при сбое ошибка отправки не рассылается почтой повторно (раньше
 *    Error() мог вызвать бесконечный цикл ErrorMail при недоступном сервере).
 */
import java.io.UnsupportedEncodingException;
import java.util.HashMap;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.activation.DataHandler;
import javax.activation.DataSource;
import javax.activation.FileDataSource;
import javax.mail.Authenticator;
import javax.mail.AuthenticationFailedException;
import javax.mail.BodyPart;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Multipart;
import javax.mail.PasswordAuthentication;
import javax.mail.Session;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;
import javax.mail.internet.MimeUtility;
import servlets.Options.NPK2ServerConstants;

public class Mail {

    //Порядок механизмов SMTP AUTH - как в клиенте P_mail_client
    //(p_mail_client/net/smtp_client.py, _authenticate): сначала AUTH PLAIN
    //с initial-response (\0login\0password в base64), при отказе сервера -
    //AUTH LOGIN (последовательно base64-логин и base64-пароль). ВАЖНО:
    //mail.smtp.auth.mechanisms у JavaMail разделяется ПРОБЕЛАМИ (не запятыми).
    private static final String SMTP_AUTH_MECHANISMS = "PLAIN LOGIN";

    //Вторая попытка после отказа сервером AUTH PLAIN (см. sendWithAuth)
    private static final String SMTP_AUTH_MECHANISM_LOGIN = "LOGIN";

    //Порт SMTP P Mail Server по умолчанию (config.example.json
    //P_Mail_Server_console), используется, если Port в ServerList пуст
    private static final String DEFAULT_SMTP_PORT = "8010";

    //Текст последней ошибки отправки (для диагностики со стороны Main).
    //Пароль в текст ошибки не попадает: JavaMail включает в сообщения
    //только ответы SMTP-сервера (коды 530/535 и т.п.)
    private static volatile String lastError = "";

    /**
     * Текст последней ошибки отправки почты ("" - ошибок не было).
     * Содержит ответы SMTP-сервера (например "535 Authentication
     * credentials invalid") без пароля.
     */
    public static String getLastError() {
        return lastError;
    }

    /**
     * Свойства SMTP-сессии (хост, порт, таймауты, кодировка, порядок
     * механизмов AUTH). Отдельный метод - чтобы поведение можно было
     * проверять тестом без сети.
     *
     * @param host адрес P Mail Server (из MailServerConfig/ServerList)
     * @param port порт SMTP (пустое значение -> DEFAULT_SMTP_PORT)
     * @return Properties для Session.getInstance
     */
    public static Properties buildSmtpProperties(String host, String port) {
        return buildSmtpProperties(host, port, SMTP_AUTH_MECHANISMS);
    }

    /**
     * Свойства SMTP-сессии с явным списком механизмов AUTH.
     *
     * @param host адрес P Mail Server (из MailServerConfig/ServerList)
     * @param port порт SMTP (пустое значение -> DEFAULT_SMTP_PORT)
     * @param authMechanisms список механизмов AUTH (через пробел)
     * @return Properties для Session.getInstance
     */
    public static Properties buildSmtpProperties(String host, String port, String authMechanisms) {
        Properties properties = new Properties();
        properties.setProperty("mail.smtp.host", host);
        properties.setProperty("mail.smtp.port",
                (port == null || port.isEmpty()) ? DEFAULT_SMTP_PORT : port);
        properties.setProperty("mail.smtp.connectiontimeout", "5000");
        properties.setProperty("mail.smtp.timeout", "10000");
        properties.setProperty("mail.mime.charset", "UTF-8");
        properties.setProperty("mail.smtp.allow8bitmime", "true");
        //AUTH PLAIN -> AUTH LOGIN, как в клиенте P_mail_client
        properties.setProperty("mail.smtp.auth.mechanisms", authMechanisms);
        return properties;
    }

    /**
     * Сессия с SMTP AUTH по настройкам почтового сервера. AUTH выполняется,
     * когда задан логин ящика-отправителя (ServerList Type='Mail', Login);
     * пароль может быть пустым (открытый ящик) - так же, как в
     * smtp_client.send_message проекта P_mail_client.
     *
     * @param properties свойства из buildSmtpProperties
     * @param cfg настройки MailServerConfig (Login/Password)
     * @return сессия javax.mail
     */
    private static Session buildSession(Properties properties, HashMap<String, String> cfg) {
        final String login = cfg.get(MailServerConfig.KEY_LOGIN);
        final String password = cfg.get(MailServerConfig.KEY_PASSWORD);
        if (login != null && !login.isEmpty()) {
            properties.setProperty("mail.smtp.auth", "true");
            Authenticator auth = new javax.mail.Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    return new PasswordAuthentication(login, password == null ? "" : password);
                }
            };
            return Session.getInstance(properties, auth);
        }
        //Логин не настроен: AUTH не выполняется. Сервер с
        //smtp_auth_required=true ответит 530 Authentication required -
        //текст ответа попадёт в lastError (см. describe/sendText)
        return Session.getInstance(properties, null);
    }

    /**
     * Сборка MimeMessage под конкретную сессию (письмо пересобирается для
     * каждой попытки AUTH, т.к. MimeMessage привязан к своей сессии).
     */
    private interface MessageBuilder {
        Message build(Session session) throws MessagingException;
    }

    /**
     * Отправка письма с SMTP AUTH по схеме клиента P_mail_client
     * (p_mail_client/net/smtp_client.py, _authenticate):
     * попытка 1 - AUTH PLAIN с initial-response; если сервер отклонил
     * механизм (AuthenticationFailedException: 535 bad credentials,
     * 504 unrecognized mechanism, ...) - попытка 2 - AUTH LOGIN
     * (последовательно base64-логин и base64-пароль). JavaMail 1.6 сам
     * НЕ переключается на следующий механизм после отказа первого,
     * поэтому вторая попытка выполняется здесь явным образом.
     *
     * @param cfg настройки MailServerConfig (Login/Password)
     * @param host адрес сервера
     * @param port порт сервера
     * @param builder сборка письма под сессию попытки
     * @throws MessagingException если отклонены обе попытки (текст ошибки -
     *         ответ сервера на вторую попытку, как в smtp_client)
     */
    private void sendWithAuth(HashMap<String, String> cfg, String host, String port,
            MessageBuilder builder) throws MessagingException {
        try {
            Transport.send(builder.build(
                    buildSession(buildSmtpProperties(host, port, SMTP_AUTH_MECHANISMS), cfg)));
        } catch (AuthenticationFailedException plainRefused) {
            //PLAIN не принят сервером - как в smtp_client._authenticate
            //перебираем к AUTH LOGIN (та же сессия в Python, здесь -
            //повторное соединение с механизмом LOGIN)
            Transport.send(builder.build(
                    buildSession(buildSmtpProperties(host, port, SMTP_AUTH_MECHANISM_LOGIN), cfg)));
        }
    }

    /**
     * Разворачивает цепочку исключений MessagingException в читаемый текст
     * (ответы SMTP-сервера: 530 Authentication required, 535 Authentication
     * credentials invalid, ...). Пароль не включается: в сообщениях JavaMail
     * его нет.
     */
    private static String describe(MessagingException mex) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = mex;
        int depth = 0;
        while (cur != null && depth < 5) {
            String text = cur.getMessage();
            if (text != null && !text.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append("; ");
                }
                sb.append(text);
            }
            Throwable next = null;
            if (cur instanceof MessagingException) {
                next = ((MessagingException) cur).getNextException();
            }
            if (next == null && cur.getCause() != cur) {
                next = cur.getCause();
            }
            cur = next;
            depth++;
        }
        if (sb.length() == 0) {
            sb.append(mex.getClass().getName());
        }
        return sb.toString();
    }

    /**
     * Общая обработка сбоя отправки: текст ошибки в lastError, журнал
     * приложений (Tomcat) и ErrorLog в БД (без почтового уведомления,
     * чтобы не зациклиться при недоступном/отказавшем сервере).
     */
    private void fail(String what, MessagingException mex) {
        String mes = what + ": " + describe(mex);
        lastError = mes;
        Logger.getLogger(Mail.class.getName()).log(Level.SEVERE, mes, mex);
        ErrorLogOnly(what + " " + describe(mex));
    }

    /**
     * Отправка текстового письма. Сервер берётся из MailServerConfig
     * (ServerList -> config-файл -> резерв); параметры Server в вызове
     * сохранены для совместимости и используются только как явное
     * переопределение адреса.
     */
    public boolean sendText(final String Server, final String adress, final String Name, final String Subject, final String MessageText) {
        boolean t = false;
        try {
            HashMap<String, String> cfg = MailServerConfig.get();
            String host = (Server != null && !Server.isEmpty()) ? Server : cfg.get(MailServerConfig.KEY_IP);
            sendWithAuth(cfg, host, cfg.get(MailServerConfig.KEY_PORT), new MessageBuilder() {
                @Override
                public Message build(Session session) throws MessagingException {
                    MimeMessage message = new MimeMessage(session); // email message

                    message.setFrom(new InternetAddress(Name)); // setting header fields

                    message.setRecipient(Message.RecipientType.TO, new InternetAddress(adress));

                    message.setSubject(Subject, "UTF-8"); // subject line
                    message.setText(MessageText, "UTF-8", "plain");
                    return message;
                }
            });
            lastError = "";
            t = true;
        } catch (MessagingException mex) {
            t = false;
            fail("Ошибка отправки письма (TO " + adress + ")", mex);
        }
        return t;
    }

    /**
     *
     * @param from -логин
     * @param password -пароль
     * @param to -Адресат почты
     * @param content - Сообщение
     * @param subject -тема
     * @param attachment -вложение путь к файлу
     * @param smtpPort - порт сервера
     * @param smtpHost - сервер
     * @throws MessagingException
     * @throws UnsupportedEncodingException
     */
    public boolean sendMultiMessage(final String from, final String to, final String content, final String subject, final String attachment, final String smtpHost) {
        boolean f = false;
        try {
            HashMap<String, String> cfg = MailServerConfig.get();
            String host = (smtpHost != null && !smtpHost.isEmpty()) ? smtpHost : cfg.get(MailServerConfig.KEY_IP);
            sendWithAuth(cfg, host, cfg.get(MailServerConfig.KEY_PORT), new MessageBuilder() {
                @Override
                public Message build(Session session) throws MessagingException {
                    MimeMessage msg = new MimeMessage(session);

                    msg.setFrom(new InternetAddress(from));
                    msg.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
                    msg.setSubject(subject, "UTF-8");

                    //MimeBodyPart: setText(String, charset) отсутствует в интерфейсе BodyPart
                    MimeBodyPart messageBodyPart = new MimeBodyPart();
                    messageBodyPart.setText(content, "UTF-8");
                    Multipart multipart = new MimeMultipart();
                    multipart.addBodyPart(messageBodyPart);

                    MimeBodyPart attachmentBodyPart = new MimeBodyPart();
                    DataSource source = new FileDataSource(attachment);

                    attachmentBodyPart.setDataHandler(new DataHandler(source));
                    try {
                        attachmentBodyPart.setFileName(MimeUtility.encodeText(source.getName(), "UTF-8", null));
                    } catch (UnsupportedEncodingException ex) {
                        throw new MessagingException("Ошибка кодирования имени файла " + attachment, ex);
                    }
                    multipart.addBodyPart(attachmentBodyPart);

                    msg.setContent(multipart);
                    return msg;
                }
            });
            lastError = "";
            f = true;
        } catch (MessagingException ex) {
            f = false;
            fail("Ошибка отправки сообщения с файлом " + attachment, ex);
        }
        return f;
    }

    private void Error(String mes) {
        LogError er = new LogError();
        er.ErrorLog(mes);
        er.ErrorMail(mes);
    }

    /**
     * Запись ошибки в БД (ErrorLog) без почтового уведомления: используется
     * при сбое самой отправки почты, чтобы не зациклиться. Любое исключение
     * при записи (нет соединения с БД и т.п.) не должно прерывать работу
     * sendText/sendMultiMessage - только журнал приложений.
     */
    private void ErrorLogOnly(String mes) {
        try {
            LogError er = new LogError();
            er.ErrorLog(mes);
        } catch (RuntimeException ex) {
            Logger.getLogger(Mail.class.getName()).log(Level.WARNING,
                    "Ошибка записи в ErrorLog при обработке сбоя отправки почты", ex);
        }
    }
}
