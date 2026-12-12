/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.service;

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
     * Test of sendText method, of class Mail.
     * Письмо от самого сервера в серверный ящик main_log.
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
        assertEquals(expResult, result);
    }
    
}
