package servlets.service;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Vector;

/**
 * Проверка генерации SQL в GetElementsArray (ОБЕ копии класса:
 * servlets.service и Admin.DB.Read) после исправления «Select *» на
 * явный список колонок (OutOfMemoryError: Java heap space в
 * Get_Setup_Files_Table / TestSetupFilesServlet, 28.12).
 *
 * Прокси Connection/Statement/ResultSet ЗАПИСЫВАЮТ SQL вместо
 * выполнения: проверяется, что при заданных Fields запрос получает
 * ЯВНЫЙ список колонок (BLOB File не выбирается), а при Fields=null
 * остаётся прежним «Select *» (обратно-совместимый путь).
 *
 * Запуск: java -cp classes servlets.service.SelectColumnsTest
 * (стиль standalone-теста — как LogErrorAsyncTest).
 */
public class SelectColumnsTest {

    static int failures = 0;

    public static void main(String[] args) throws Exception {
        // ---------- servlets.service.GetElementsHashMap ----------
        GetElementsArray svc = new GetElementsArray("mySql", "Setup_Machine_Files");
        Vector f = new Vector();
        f.addElement("ID");
        f.addElement("FileName");
        f.addElement("MD5");
        HashMap usl = new HashMap();
        usl.put("M_Type", "27");
        usl.put("Sort", "0");

        Sql rec = new Sql();
        rec.rows.add(row("ID", "101", "FileName", "setup.mdb", "MD5", "abc"));
        Vector r1 = svc.GetElementsHashMap(usl, f, 0, 0, rec.connection(), "ASC");
        checkEq("service.GetElementsHashMap: колонки явно",
                "Select `ID`,`FileName`,`MD5` from `Setup_Machine_Files` where `M_Type`='27' ", rec.sql);
        checkEq("service.GetElementsHashMap: строки читаются", 1, r1.size());
        HashMap row1 = (HashMap) r1.get(0);
        checkEq("service.GetElementsHashMap: FileName", "setup.mdb", row1.get("FileName"));

        // Fields=null -> прежнее Select * (метаданные результата)
        Sql rec2 = new Sql();
        svc.GetElementsHashMap(usl, null, 0, 0, rec2.connection(), "ASC");
        checkEq("service.GetElementsHashMap: Fields=null -> Select * (как раньше)",
                "Select * from `Setup_Machine_Files` where `M_Type`='27' ", rec2.sql);

        // ---------- servlets.service.GetElementsVector ----------
        // WHERE в ветке Vector исторически БЕЗ кавычек вокруг колонок
        // условия (так было и до исправления — не трогаем), важен сам
        // ЯВНЫЙ список колонок вместо «Select *»
        Sql rec3 = new Sql();
        Vector fv = new Vector();
        fv.addElement("FileName");
        fv.addElement("MD5");
        svc.GetElementsVector(usl, fv, 0, 0, rec3.connection(), "ASC", false);
        checkEq("service.GetElementsVector: колонки явно",
                "Select `FileName`,`MD5` from `Setup_Machine_Files` where M_Type='27' ", rec3.sql);

        // без условий (j==0) — ветка, где раньше тоже подставлялось «Select *»
        HashMap usl0 = new HashMap();
        usl0.put("Sort", "0");
        Sql rec4 = new Sql();
        svc.GetElementsVector(usl0, fv, 0, 0, rec4.connection(), "ASC", false);
        checkEq("service.GetElementsVector без условий: колонки явно",
                "Select `FileName`,`MD5` from `Setup_Machine_Files` ", rec4.sql);

        // ---------- Admin.DB.Read (Files/SetupFilesAdmin) ----------
        Admin.DB.Read.GetElementsArray adm =
                new Admin.DB.Read.GetElementsArray("mySql", "Setup_Machine_Files");
        Sql rec5 = new Sql();
        rec5.rows.add(row("ID", "101", "FileName", "setup.mdb", "MD5", "abc"));
        Vector r5 = adm.GetElementsHashMap(usl, f, 0, 0, rec5.connection(), "ASC");
        checkEq("Admin.GetElementsHashMap: колонки явно",
                "Select `ID`,`FileName`,`MD5` from `Setup_Machine_Files` where `M_Type`='27' ", rec5.sql);
        checkEq("Admin.GetElementsHashMap: строки читаются", 1, r5.size());
        checkEq("Admin.GetElementsHashMap: FileName", "setup.mdb",
                ((HashMap) r5.get(0)).get("FileName"));

        Sql rec6 = new Sql();
        adm.GetElementsHashMap(usl, null, 0, 0, rec6.connection(), "ASC");
        checkEq("Admin.GetElementsHashMap: Fields=null -> Select * (как раньше)",
                "Select * from `Setup_Machine_Files` where `M_Type`='27' ", rec6.sql);

        Sql rec7 = new Sql();
        adm.GetElementsVector(usl, fv, 0, 0, rec7.connection(), "ASC", false);
        checkEq("Admin.GetElementsVector: колонки явно",
                "Select `FileName`,`MD5` from `Setup_Machine_Files` where M_Type='27' ", rec7.sql);

        Sql rec8 = new Sql();
        adm.GetElementsVector(usl0, fv, 0, 0, rec8.connection(), "ASC", false);
        checkEq("Admin.GetElementsVector без условий: колонки явно",
                "Select `FileName`,`MD5` from `Setup_Machine_Files` ", rec8.sql);

        System.out.println(failures == 0 ? "ALL PASS (" + checks + " проверок)"
                : "FAILURES: " + failures);
        if (failures > 0) {
            System.exit(1);
        }
    }

    static int checks = 0;

    static void checkEq(String name, Object expected, Object actual) {
        checks++;
        boolean ok = String.valueOf(expected).equals(String.valueOf(actual));
        if (!ok) {
            failures++;
            System.out.println("FAIL " + name + "\n  expected: " + expected + "\n  actual:   " + actual);
        } else {
            System.out.println("ok " + name);
        }
    }

    /** Запись выполненного SQL. */
    static final class Sql {
        String sql;
        final java.util.ArrayList rows = new java.util.ArrayList(); // [{имя->значение}]
        private int rowIdx = -1;

        Connection connection() {
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class[]{Connection.class}, new ConnH());
        }

        Statement statement() {
            return (Statement) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class[]{Statement.class}, new StmtH());
        }

        ResultSet resultSet() {
            return (ResultSet) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class[]{ResultSet.class}, new RsH());
        }

        ResultSetMetaData metaData() {
            return (ResultSetMetaData) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class[]{ResultSetMetaData.class}, new MetaH());
        }

        class ConnH implements InvocationHandler {
            public Object invoke(Object p, Method m, Object[] a) {
                String n = m.getName();
                if (n.equals("createStatement")) return statement();
                if (n.equals("close") || n.equals("isClosed")) return n.equals("close") ? null : Boolean.FALSE;
                return def(m);
            }
        }

        class StmtH implements InvocationHandler {
            public Object invoke(Object p, Method m, Object[] a) {
                String n = m.getName();
                if (n.equals("executeQuery")) { sql = String.valueOf(a[0]); rowIdx = -1; return resultSet(); }
                if (n.equals("close")) return null;
                return def(m);
            }
        }

        class RsH implements InvocationHandler {
            public Object invoke(Object p, Method m, Object[] a) {
                String n = m.getName();
                if (n.equals("next")) {
                    rowIdx++;
                    return Boolean.valueOf(rowIdx < rows.size());
                }
                if (n.equals("getString")) {
                    HashMap r = (HashMap) rows.get(rowIdx);
                    return r.get(String.valueOf(a[0]));
                }
                if (n.equals("getMetaData")) return metaData();
                if (n.equals("close")) return null;
                return def(m);
            }
        }

        class MetaH implements InvocationHandler {
            public Object invoke(Object p, Method m, Object[] a) {
                String n = m.getName();
                if (n.equals("getColumnCount")) return Integer.valueOf(2);
                if (n.equals("getColumnName") || n.equals("getColumnLabel")) {
                    return ((Integer) a[0]).intValue() == 1 ? "ID" : "FileName";
                }
                return def(m);
            }
        }

        static Object def(Method m) {
            Class<?> rt = m.getReturnType();
            if (rt == boolean.class) return Boolean.FALSE;
            if (rt == int.class) return Integer.valueOf(0);
            if (rt == long.class) return Long.valueOf(0);
            if (rt == double.class) return Double.valueOf(0);
            return null;
        }
    }

    static HashMap row(String... kv) {
        HashMap h = new HashMap();
        for (int i = 0; i + 1 < kv.length; i += 2) h.put(kv[i], kv[i + 1]);
        return h;
    }
}
