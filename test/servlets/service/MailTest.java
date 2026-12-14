/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates.
 * and open the template in the editor.
 */
package servlets.service;

import java.util.Properties;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;
import servlets.Options.NPK2ServerConstants;
import servlets.service.MailBoxes;

/**
 *
 * @author dima
 */
public class MailTest {

    public MailTest() {
    }

    @BeforeClass
    public static void setUpClass() {
    }

    @AfterClass
    public static void tearDownClass() {
    }

    @Before
    public void setUp() {
    }

    @After
    public void tearDown() {
    }

    /**
     * SMTP-свойства: порт, таймауты, кодировка и порядок механизмов AUTH -
     * как в клиенте P_mail_client (smtp_client.py): сначала AUTH PLAIN,
     * при отказе - AUTH LOGIN. Проверка без сети.
     */
    @Test
    public void testBuildSmtpProperties() {
        Properties p = Mail.buildSmtpProperties("D-0215", "8010");
        assertEquals("D-0215", p.getProperty("mail.smtp.host"));
        assertEquals("8010", p.getProperty("mail.smtp.port"));
        assertEquals("PLAIN LOGIN", p.getProperty("mail.smtp.auth.mechanisms"));
        assertEquals("5000", p.getProperty("mail.smtp.connectiontimeout"));
        assertEquals("10000", p.getProperty("mail.smtp.timeout"));
        assertEquals("UTF-8", p.getProperty("mail.mime.charset"));
    }

    /**
     * Пустой порт в ServerList -> порт SMTP P Mail Server по умолчанию
     * (8010, config.example.json P_Mail_Server_console).
     */
    @Test
    public void testBuildSmtpPropertiesDefaultPort() {
        Properties p = Mail.buildSmtpProperties("172.16.20.20", "");
        assertEquals("8010", p.getProperty("mail.smtp.port"));
    }

    /**
     * Test of sendText method, of class Mail.
     * Письмо от самого сервера в серверный ящик main_log.
     * Интеграционный тест: требует доступный P Mail Server и БД.
     */
    @Test
    public void testSendText() {
        System.out.println("sendText");
        //Адрес и порт берутся из MailServerConfig (ServerList/config-файл)
        String Server = NPK2ServerConstants.MAIL_SERVER_IP;
        String adress = MailBoxes.getAddress(MailBoxes.BOX_MAIN_LOG);
        String Name = NPK2ServerConstants.EMAIL;
        String Subject = "Test";
        String MessageText = "test";
        boolean expResult = true;
        Mail m = new Mail();
        boolean result = m.sendText(Server, adress, Name, Subject, MessageText);
        //При отказе сервера текст SMTP-ответа (например 535 при несовпадении
        //пароля ящика main с ServerList) доступен для диагностики
        if (!result) {
            System.out.println("sendText failed: " + Mail.getLastError());
        }
        assertEquals(expResult, result);
    }

}
