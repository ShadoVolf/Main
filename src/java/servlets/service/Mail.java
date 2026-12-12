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
 *  - SMTP AUTH: P Mail Server при smtp_auth_required=true требует AUTH PLAIN/
 *    LOGIN перед отправкой; Main авторизуется ящиком-отправителем (main);
 *  - кодировка UTF-8 (кириллица в текстах сообщений), content-type задан явно;
 *  - таймауты соединения/чтения, чтобы зависший сервер не блокировал поток;
 *  - Session.getInstance вместо getDefaultInstance: настройки меняются
 *    динамически (IP может обновиться из БД без перезапуска);
 *  - при сбое ошибка отправки не рассылается почтой повторно (раньше
 *    Error() мог вызвать бесконечный цикл ErrorMail при недоступном сервере).
 */
import java.io.UnsupportedEncodingException;
import java.util.HashMap;
import java.util.Properties;
import javax.activation.DataHandler;
import javax.activation.DataSource;
import javax.activation.FileDataSource;
import javax.mail.Authenticator;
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

    /**
     * Отправка текстового письма. Сервер берётся из MailServerConfig
     * (ServerList -> config-файл -> резерв); параметры Server в вызове
     * сохранены для совместимости и используются только как явное
     * переопределение адреса.
     */
    public boolean sendText(String Server, String adress, String Name, String Subject, String MessageText) {
        boolean t = false;
        try {
            HashMap<String, String> cfg = MailServerConfig.get();
            String host = (Server != null && !Server.isEmpty()) ? Server : cfg.get(MailServerConfig.KEY_IP);
            Properties properties = new Properties();
            properties.setProperty("mail.smtp.host", host);
            properties.setProperty("mail.smtp.port", cfg.get(MailServerConfig.KEY_PORT));
            properties.setProperty("mail.smtp.connectiontimeout", "5000");
            properties.setProperty("mail.smtp.timeout", "10000");
            properties.setProperty("mail.mime.charset", "UTF-8");
            properties.setProperty("mail.smtp.allow8bitmime", "true");
            //SMTP AUTH (ящик-отправитель main); пароль пустой -> AUTH не отправляем
            final String login = cfg.get(MailServerConfig.KEY_LOGIN);
            final String password = cfg.get(MailServerConfig.KEY_PASSWORD);
            Authenticator auth = null;
            if (password != null && !password.isEmpty()) {
                properties.setProperty("mail.smtp.auth", "true");
                auth = new javax.mail.Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        return new PasswordAuthentication(login, password);
                    }
                };
            }

            Session session = Session.getInstance(properties, auth);

            MimeMessage message = new MimeMessage(session); // email message

            message.setFrom(new InternetAddress(Name)); // setting header fields

            message.setRecipient(Message.RecipientType.TO, new InternetAddress(adress));

            message.setSubject(Subject, "UTF-8"); // subject line
            message.setText(MessageText, "UTF-8", "plain");

            // Send message
            Transport.send(message);
            t = true;
        } catch (MessagingException mex) {
            t = false;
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
    public boolean sendMultiMessage(String from, String to, String content, String subject, String attachment, String smtpHost) {
        boolean f = false;
        try {
            HashMap<String, String> cfg = MailServerConfig.get();
            String host = (smtpHost != null && !smtpHost.isEmpty()) ? smtpHost : cfg.get(MailServerConfig.KEY_IP);
            Properties props = new Properties();
            props.setProperty("mail.smtp.host", host);
            props.setProperty("mail.smtp.port", cfg.get(MailServerConfig.KEY_PORT));
            props.setProperty("mail.smtp.connectiontimeout", "5000");
            props.setProperty("mail.smtp.timeout", "10000");
            props.setProperty("mail.mime.charset", "UTF-8");
            props.setProperty("mail.smtp.allow8bitmime", "true");
            final String login = cfg.get(MailServerConfig.KEY_LOGIN);
            final String password = cfg.get(MailServerConfig.KEY_PASSWORD);
            Authenticator auth = null;
            if (password != null && !password.isEmpty()) {
                props.setProperty("mail.smtp.auth", "true");
                auth = new javax.mail.Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        return new PasswordAuthentication(login, password);
                    }
                };
            }

            Session session = Session.getInstance(props, auth);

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
            attachmentBodyPart.setFileName(MimeUtility.encodeText(source.getName(), "UTF-8", null));
            multipart.addBodyPart(attachmentBodyPart);

            msg.setContent(multipart);

            Transport.send(msg);
            f = true;
        } catch (MessagingException ex) {
            String Mes = "Ошибка отправки сообщения с файлом" + attachment;
            ErrorLogOnly(Mes);
        } catch (UnsupportedEncodingException ex) {
            String Mes = "Ошибка отправки сообщения с файлом" + attachment;
            ErrorLogOnly(Mes);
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
     * при сбое самой отправки почты, чтобы не зациклиться.
     */
    private void ErrorLogOnly(String mes) {
        LogError er = new LogError();
        er.ErrorLog(mes);
    }
}
