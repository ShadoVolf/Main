/*
 * To change this license header, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.Servers;

import java.util.HashMap;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Юнит-тесты Server_Options: явное указание схемы БД ключом Schema_Override
 * (см. docs/db_sync_changes.md раздел 32). Тесты не требуют соединения с БД -
 * проверяется только построение URL/учетных данных из HashMap сервера.
 *
 * @author dima
 */
public class Server_OptionsTest {

    public Server_OptionsTest() {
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

    /** Строка Control без Schema_Override - БД control (прежнее поведение) */
    @Test
    public void testControlRoleDefaultDatabase() {
        HashMap row = new HashMap();
        row.put("IP", "10.0.0.1");
        row.put("Port", "3306");
        row.put("Role", "Control");
        row.put("Login", "user");
        row.put("Password", "pass");
        Server_Options so = new Server_Options("mySql", row);
        assertEquals("jdbc:mysql://10.0.0.1:3306/control", so.getURL());
    }

    /** Роль Control + Schema_Override - соединение идет в указанную БД */
    @Test
    public void testSchemaOverrideControl() {
        HashMap row = new HashMap();
        row.put("IP", "10.0.0.1");
        row.put("Port", "3306");
        row.put("Role", "Control");
        row.put("Login", "user");
        row.put("Password", "pass");
        row.put("Schema_Override", "coordinator");
        Server_Options so = new Server_Options("mySql", row);
        assertEquals("jdbc:mysql://10.0.0.1:3306/coordinator", so.getURL());
    }

    /** Пустой/пробельный Schema_Override игнорируется - БД по роли */
    @Test
    public void testSchemaOverrideBlankIgnored() {
        HashMap row = new HashMap();
        row.put("IP", "10.0.0.1");
        row.put("Port", "3306");
        row.put("Role", "Master");
        row.put("Login", "user");
        row.put("Password", "pass");
        row.put("Schema_Override", "   ");
        Server_Options so = new Server_Options("mySql", row);
        assertEquals("jdbc:mysql://10.0.0.1:3306/coordinator", so.getURL());
    }

    /** Роль Master + Schema_Override на другом сервере (клон строки) */
    @Test
    public void testSchemaOverrideMaster() {
        HashMap row = new HashMap();
        row.put("IP", "10.0.0.2");
        row.put("Port", "3307");
        row.put("Role", "Master");
        row.put("Login", "user");
        row.put("Password", "pass");
        row.put("Schema_Override", "control");
        Server_Options so = new Server_Options("mySql", row);
        assertEquals("jdbc:mysql://10.0.0.2:3307/control", so.getURL());
        assertEquals("user", so.getUser());
        assertEquals("pass", so.getPassword());
    }
}
