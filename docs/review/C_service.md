# Review: service / auth / mail

Repository: `/home/z/projects/Main_Old/Main` (branch `work`). All paths below are relative to that directory.
Environment facts used while tracing: Tomcat 8.0.27 / Java 7, Connector/J 5.1.23 (`ConnectionImpl` has **no finalizer**: a connection that is not `close()`d stays open until GC/`wait_timeout`), no `security-constraint`, no `error-page`, no `listener` in `web/WEB-INF/web.xml`, no `Filter` in the whole app.

## Summary
- Every file of the area (11,372 lines in 70 files) plus the tracing context (`Admin.DB.Connect.Connect`, `Admin.DB.Read.GetElementsArray`, `Admin.DB.Write.SaveIntoBase`, `Admin.Servers.Servers`, `SyncLotTimer`, `DB_SYNC_SERVER_Timer`, `DB_Sync.run`, `login.jsp`, `web.xml`) was read completely.
- **Authentication is broken at several layers.** (1) Portal login is SQL-injectable (`UserClass.getUser` → raw `addUslString`): `user="' or 1=1 -- "` logs in as the first user. (2) The logged-in `User` is stored in application scope (`CheckUser.java:34`) — 11 JSPs and 4 delete-servlets apply the rights of the *last* user who logged in (ever) to every anonymous visitor; there is no logout and no session rotation. (3) 25+ machine servlets (`Delete`, `SaveTable`, `ReadTable`, `ActiveServer`, sync start/stop…) have no auth at all and deserialize the request body with a raw `ObjectInputStream`.
- **Credentials:** `ServerList` rows including `Password` are returned by unauthenticated `ActiveServer`/`ListServers`; full `пользователи` rows (plaintext `Password`, `BarCodeData`, `eKey`, `Email_pass`) are returned by `CheckUser_Post`("false"), `GetLogin`, `GetUserLogin`. Passwords are stored and compared in plaintext (`WebAuthCheck` additionally accepts unsalted MD5/SHA-1/SHA-256) and `WebAuthCheck` is an unauthenticated password oracle with rate limiting only on the client. Hard-coded DB/mailbox passwords sit in `NPK2ServerConstants.java:26-78`.
- **One apostrophe kills DB error logging for the whole server until restart** (`LogError.ErrorLog` concatenates SQL; on SQLException it sets static `LOG_ERRORS_DB=false`; leak of the connection on the same path). Any client can trigger it through `ErrorLog_Servlet`.
- JDBC: `GetElementsCount`, `GetList`, `DeleteAll`, `Trancate`, `InsertList` never close (leak on *every* call); almost every other helper closes only on the success path. `GetElementByID.getData` returns N references to one map holding the last row.
- Mail/alerting: SMTP and HTTP timeouts are set (good), JSON escaping is correct (good); but the two mail executors have unbounded queues and a single-slot throttle, are never shut down (redeploy classloader leak), config is never refreshed from DB after the first successful load (`reload()` has no callers, docs promise 60 s), a corrupt `mail_server.config` throws `IllegalArgumentException` out of `get()`.
- `AlertSender` spawns one daemon thread per message and serialises them on a global lock (thread backlog while the alert server is slow); `W2200Status` never sends the "started" alert when the chamber alarm is OK.
- Findings: **9 HIGH** (8 CONFIRMED, 1 SUSPECTED), **12 MED** (11 CONFIRMED, 1 SUSPECTED), **9 LOW** (8 CONFIRMED, 1 SUSPECTED). Sweeps S1–S7 and testable units are at the end. Pure-logic claims marked "verified" were reproduced with a scratch Java run (`Search` integer division, `W2200Status` level branch, 12-hour stamps, `Properties.load` failure type, `File.getName` behaviour).

## Findings (ordered by severity)

### F-C-01 [HIGH] [CONFIRMED] SQL injection in the portal login — authentication bypass
- Where: `src/java/Login/UserClass.java:75-81,82-88,105-110,112-118,150-168`; `src/java/servlets/Login/Servlets/CheckUser.java:27`; `src/java/Admin/DB/Read/GetElementsArray.java:111-130` (`addUslString`), `:289-296,308-434` (`GetArray`)
- Category: security / logic
- Evidence:
```java
// UserClass.findUserHashMap(name, pass)
data.put("ID", name); data.put("Password", pass);   HashMap user = getUser(data);
// UserClass.getUser
HashMap usl = new HashMap(); usl.putAll(data); ArrayList temp = tt.GetArray(usl, null, 0, 0);
// Admin.DB.Read.GetElementsArray.addUslString — no escaping, no "0" special case
sql.append(uslkey).append(sep[1]).append(sign).append("'").append(usl.get(uslkey).toString()).append("' and ")...
```
- Failure scenario: POST `/CheckUser` (via `/Registration`) with `user=%27+or+1%3D1+--+` (`' or 1=1 -- `) and any password → SQL `Select * from `пользователи` where `ID`='' or 1=1 -- ' and `Password`='x'` → first row → `HashMapToUser` → `session.setAttribute("loginuser", admin)`. Verified that `HashMap{ID,Password}` iterates `[ID, Password]` in that order, so the injected comment is placed last; the payload also works in the other order (`Password='x' and ID='' or 1=1`). Same injectable path for `findUserByLogin` (`GetUserLogin`), `findUserHashMap(barcode)` (`CheckUser_Post`, `CheckUserBarCode`), `findUserEKey` (`authorization`). No brute-force protection either.
- Proposed fix (Java 7, prepared statement, keys whitelisted):
```java
private static final java.util.Set<String> USER_COLS = new java.util.HashSet<String>(
        java.util.Arrays.asList("ID","Name","Password","BarCodeData","eKey","Role"));
public HashMap getUser(HashMap data){
    HashMap user = new HashMap();
    Connection base = null; PreparedStatement st = null; ResultSet rs = null;
    try {
        base = Connect.getConnection("mySql");
        StringBuilder sql = new StringBuilder("SELECT * FROM `пользователи` WHERE 1=1");
        java.util.List<String> vals = new java.util.ArrayList<String>();
        for (Object k : data.keySet()) {
            if (!USER_COLS.contains(String.valueOf(k))) continue;          // unknown column -> ignored
            sql.append(" AND `").append(k).append("`=?");
            vals.add(data.get(k) == null ? "" : data.get(k).toString());
        }
        st = base.prepareStatement(sql.toString());
        for (int i = 0; i < vals.size(); i++) st.setString(i + 1, vals.get(i));
        rs = st.executeQuery();
        if (rs.next()) {
            java.sql.ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) user.put(md.getColumnLabel(i), rs.getString(i));
        }
    } catch (SQLException ex) {
        Logger.getLogger(UserClass.class.getName()).log(Level.SEVERE, null, ex);
    } finally {
        Utils.JdbcClose.close(rs, st, base);        // shared quiet-close helper (try/finally inside)
    }
    return user;
}
```
Also fix the generic `addUslString`/`GetElementsArray` builders (F-C-10) so that every helper builds `PreparedStatement` with `?` for values; values must never be concatenated.

### F-C-02 [HIGH] [CONFIRMED] Unauthenticated generic DB servlets: arbitrary read / insert / delete of any table, SQL injection, raw Java deserialization of the request body
- Where: `src/java/servlets/service/Servlet/Ajax/Delete.java:45-54,63-78`; `SaveTable.java:45-52,62-74`; `ReadTable.java:45-53,63-78`; `ReadList.java:45-53,61-82`; `ReadElement.java:45-53,62-76`; `ReadCount.java:42-50,59-71`; `ReadTableDistinct.java:42-50,59-68`; helpers `src/java/servlets/service/SaveIntoBase.java:362-375,414-440`; `GetElementByID.java:40-59`; `GetElementsArray.java:396-501`
- Category: security / logic
- Evidence:
```java
InputStream in = request.getInputStream();
ObjectInputStream inputFromApplet = new ObjectInputStream(in);     // raw readObject, no filter, no auth
HashMap echo = (HashMap) inputFromApplet.readObject();
String Table = data.get("Table").toString(); String Db = data.get("DB").toString();
HashMap usl = (HashMap) data.get("Usl");
result = t.delete(usl.get("ID").toString(), usl.get("Value").toString());   // Delete.java:70-72
// SaveIntoBase.delete(id, idValue): "Delete from `"+Table+"` where "+id+"='"+idValue+"'"
```
- Failure scenario (anonymous GET-less POST of a serialized HashMap): `{Table:"пользователи", DB:"mySql", Usl:{ID:"ID", Value:"1' or '1'='1"}}` → `Delete from пользователи where ID='1' or '1'='1'` → all users deleted; `{Table:"ServerList", Usl:{ID:"ID", Value:"1"}}` deletes the server registry. `SaveTable` inserts into any table (e.g. a `пользователи` row with `AccessLevel=1` = admin, or a `ServerList` row). `ReadTable`/`ReadElement`/`ReadList` read any column incl. `пользователи.Password`, `ServerList.Password` (`USL`/`Fields`/`Sort` are concatenated raw: `Sort` is wrapped in backticks, a backtick inside breaks out → subquery in ORDER BY). `ReadCount` works likewise. No `security-constraint`, no filter, no session check in any of them; `catch` covers only `IOException`/`ClassNotFoundException`, so NPEs (`data.get("Table")==null`) end as HTTP 500 with Tomcat's default stack-trace page.
- Java deserialization (SUSPECTED HIGH, CWE-502): every listed servlet runs `new ObjectInputStream(request.getInputStream()).readObject()` on an unauthenticated body with Java 7 (no `ObjectInputFilter`). WEB-INF/lib contains commons-fileupload 1.2.2 + commons-io 2.4 + commons-lang 2.6 (the ysoserial `FileUpload1` file-write gadget uses the same classes) — at minimum a crafted stream is an OOM/DoS primitive (e.g. `UploadScreenShot`: a 1 GB `byte[]`; `maxPostSize` does not apply to raw streams). Treat RCE/file-write as possible until a whitelist is in place.
- Proposed fix (Java 7): (a) a `Filter` that requires a session `loginuser` (and `AccessLevel<=1` for write/delete endpoints) for all machine servlets; machine clients that cannot hold a session must present a shared token header — until then keep the write endpoints admin-only. (b) A whitelisting `ObjectInputStream` used by all of them. (c) Prepared statements in `SaveIntoBase`/`GetElementByID`/`GetElementsArray`.
```java
public final class RestrictedObjectInputStream extends ObjectInputStream {
    private static final java.util.Set<String> ALLOWED = new java.util.HashSet<String>(java.util.Arrays.asList(
            "java.util.HashMap", "java.util.LinkedHashMap", "java.util.Hashtable",
            "java.util.Vector", "java.util.ArrayList", "java.lang.String",
            "java.lang.Integer", "java.lang.Long", "java.lang.Short", "java.lang.Byte",
            "java.lang.Boolean", "java.lang.Double", "java.lang.Float", "java.lang.Number",
            "java.util.Date"));
    public RestrictedObjectInputStream(InputStream in) throws IOException { super(in); }
    @Override protected Class<?> resolveClass(ObjectStreamClass desc) throws IOException, ClassNotFoundException {
        Class<?> c = desc.forClass();
        if (c != null && (c.isArray() && c.getComponentType().isPrimitive() || ALLOWED.contains(c.getName()))) return c;
        throw new InvalidClassException("deserialisation of " + desc.getName() + " is not allowed");
    }
}
// in every servlet:
ObjectInputStream in = new RestrictedObjectInputStream(
        new org.apache.commons.io.input.BoundedInputStream(request.getInputStream(), 5L * 1024 * 1024)); // commons-io 2.4
```

#### Servlets of the area with NO auth check (read or modify data) — trace result
| Servlet (mapping) | Reads/modifies | Notes |
|---|---|---|
| `Delete` | deletes any table row(s), SQL injection | always MySQL regardless of `DB` |
| `SaveTable` | inserts any table | answers `"OK"` even on failure (`SaveTable.java:47-50`) |
| `ReadTable`, `ReadList`, `ReadTableDistinct`, `ReadElement`, `ReadCount` | any table/column, `Select *` incl. BLOBs (`ReadTable` with `Fields=null`, Limit 0 → whole table in heap) | `ReadCount` leaks a connection per call |
| `ActiveServer`, `ListServers` | full `ServerList` rows **with `Password`** | F-C-04 |
| `TestServer`, `test`, `getServerDate`, `getServerDateTime` | read-only probes | `TestServer` triggers `ErrorMail` when no server row |
| `DB_Sync_Start`, `DB_MSSQL_SYNC_STOP`, `DB_mySQL_SYNC_STOP`, `SyncMSSQL`, `SuncLotsRK`, `Sync1CZakaz`, `SyncLotsData`, `SyncMSKRQ`, `SyncNomenklatura`, `SyncRTypes` | start/stop replication & MSSQL timers | F-C-03 |
| `Get_DB_Tables_Sync_Status`, `GET_MSSQL_DB_SYNC_STATUS` | run sync check, print DB values unescaped | F-C-03 |
| `UploadScreenShot` | writes files + rows, no size limit | F-C-09/F-C-14 |
| `Log_Servlet`, `ErrorLog_Servlet` | insert into client-named table / `ErrorLog`, send mail & chat | F-C-05 |
| `CheckUser_Post`, `GetLogin`, `GetUserLogin`, `Get_UserRole`, `ListUserPost` | user records | F-C-04 |
| `WebAuthCheck` | password oracle | F-C-06 |
| `AddUser` (public self-registration, level `USER_DEFAULT_ACCESS_LEVEL=8`), `CheckUser`, `CheckUserBarCode`, `Registration`, `RegistrationBarCode`, `CheckUserEKey` (stub page), `test_logger` (prints any deserialized string to stdout) | – | `showEmailPassword` (outside the area) prints the session user's `Email_pass` in HTML; NPE→500 when not logged in |
| `ServerCheck` | **the only servlet of the area with an auth check** (`ServerCheck.java:74-80`: session `loginuser`, `getAccessLevel() > 1` → 403) | uses the session attribute (correct), not the application one |

### F-C-03 [HIGH] [CONFIRMED] Unauthenticated replication control and status pages (start/stop MSSQL and MySQL sync, XSS of DB values)
- Where: `src/java/servlets/service/DB/Servlet/DB_Sync_Start.java:38-39`; `DB_MSSQL_SYNC_STOP.java:48-62`; `DB_mySQL_SYNC_STOP.java:49-69`; `SyncMSSQL.java:50-60`; `SuncLotsRK.java:47-49`; `Sync1CZakaz.java:47-48`; `SyncLotsData.java:48-50`; `SyncMSKRQ.java:47-48`; `SyncNomenklatura.java:47-48`; `SyncRTypes.java:47-48`; `Get_DB_Tables_Sync_Status.java:46-48,76-104,119-154,186-224`; `GET_MSSQL_DB_SYNC_STATUS.java:50-59,105-113,134-155`
- Category: security
- Evidence:
```java
DB_Sync sync= new DB_Sync(true); sync.run();                         // DB_Sync_Start: starts timers on the request thread
st.UpdatePR(null, Data,"control");  Admin.DB.Sync.MSSQL.SyncLotTimer.shutdownAll();   // STOP: no WHERE → all rows
```
- Failure scenario: any intranet user can `GET /DB_mySQL_SYNC_STOP` or `/DB_MSSQL_SYNC_STOP` → replication and all table timers are stopped (`UpdatePR(null, …)` = UPDATE without WHERE), or `GET /DB_Sync_Start` → starts the replication timer (`DB_SYNC_SERVER_Timer`, non-daemon thread) and the timer of every table through `/SyncMSSQL`. Repeated hits race with the registry (F-C-21). Both status pages print DB values straight into HTML (`out.println("<td>"+tempData.get("Table_Name").toString()+"</td>")`) → stored XSS through table/server names, and NPE (HTTP 500) when there is no Master (`Serv.get("Main")` → `main.get("Server")`) or no MSSQL row (`mssqlServer.get(0)`). Each call also runs `getMYSQLServers()` → speed tests with `INSERT/UPDATE` on a `test` table of every MySQL server and an MSSQL `SELECT *` (`Admin.Servers.Servers.test_server`/`testMSSQLServer`), 15 s connect timeout per dead server.
- Proposed fix: a common auth helper + escaping:
```java
// servlets.service.Auth — Java 7
public static final boolean isAdmin(HttpServletRequest req){
    Login.User u = (Login.User) req.getSession().getAttribute("loginuser");   // session, never application scope
    return u != null && u.getName() != null && u.getAccessLevel() <= 1;
}
public static final String html(String s){
    if (s == null) return "";
    return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");
}
// first lines of every DB servlet / Admin page servlet:
if (!servlets.service.Auth.isAdmin(request)) { response.sendError(HttpServletResponse.SC_FORBIDDEN); return; }
```
Then wrap each `out.println("<td>"+x+"</td>")` in `html(x)` and guard `main==null`/`mssqlServer.isEmpty()` with a readable message.

### F-C-04 [HIGH] [CONFIRMED] Credential disclosure by unauthenticated servlets (`ServerList.Password`, user passwords, bar codes, e-keys, mailbox passwords)
- Where: `src/java/servlets/service/Servlet/Ajax/ActiveServer.java:39-48` → `Servers.java:182-213`; `ListServers.java:40-49` → `Servers.java:214-241`; `src/java/servlets/Login/Servlets/Ajax/CheckUser_Post.java:56-64`; `GetLogin.java:84-92`; `GetUserLogin.java:45-50` (`UserClass.java:150-168` returns the whole row); `Get_UserRole.java:45`
- Category: security
- Evidence:
```java
// Servers.getActiveServer / listServers
usl.put("Online","1"); usl.put("Active","1"); usl.put("Type", Type);
Vector res = t.GetElementsHashMap(usl, null, 0, 0);   // Fields=null → Select * (all columns: Login, Password, ...)
oos.writeObject(t);                                   // HashMap/List of full rows back to the caller
// CheckUser_Post: first element "false" → lookup by BARCODE ONLY, no password:
if (echo.get(0).toString().equals("false")) user=temp.findUserHashMap(echo.get(1).toString());
t.addElement(user); oos.writeObject(t);               // user = full row: Password, BarCodeData, eKey, Email_pass
```
- Failure scenario: POST a serialized `String` `"Mail"` to `/ActiveServer` → the mail server row with its SMTP password; `"mySql"` → DB credentials. POST `["false","<barcode>"]` to `/CheckUser_Post` (annotation-mapped, web.xml has no `metadata-complete`) → full `пользователи` row including the plaintext portal password and the mailbox password `Email_pass`; `/GetLogin` returns the row for any criteria in the submitted HashMap. `Get_UserRole` leaks role rights for any user ID; `ListUserPost` enumerates all logins/IDs (also rendered to every anonymous visitor of the welcome page `web/login.jsp:201-209`).
- Proposed fix: project explicit columns and strip secrets before serialising:
```java
// Servers.java — never Select * for ServerList
Vector<String> cols = new Vector<String>(java.util.Arrays.asList("ID","Name","IP","Port","Online","Active","Type","ServerN","Role","Domain"));
Vector res = t.GetElementsHashMap(usl, cols, 0, 0);
// and in every servlet that returns a user row: remove passwords
user.remove("Password"); user.remove("Email_pass"); user.remove("eKey"); user.remove("BarCodeData");
```
`CheckUser_Post` "false" branch must return only `{"Name","ID","AccessLevel","authorization"}` and should require the same checks as `GetUserLogin`; add the session/token filter from F-C-02.

### F-C-05 [HIGH] [CONFIRMED] One apostrophe disables DB error logging for the whole application until restart (`LOG_ERRORS_DB=false`), with a connection leak
- Where: `src/java/servlets/service/LogError.java:113-150` (SQL 116-121, flag 129-130, close 126-127 only on success); `src/java/servlets/service/Loging.java:40-62` (table name from client 42); callers `ErrorLog_Servlet.java:45-56`, `Log_Servlet.java:43-53`
- Category: logic / leak / security
- Evidence:
```java
sql=sql+temp.get("Message").toString()+"','";          // no escaping
try { Connection base = Connect.getConnection("mySql"); Statement st=base.createStatement();
      st.executeUpdate(sql); st.close(); base.close(); t=true;
} catch (SQLException ex) {
    NPK2ServerConstants.LOG_ERRORS_DB=false;           // global, never reset
```
- Failure scenario: any error text containing `'` — e.g. a logged SQLException `Unknown column 'x' in 'field list'`, or an unauthenticated POST to `/ErrorLog_Servlet` with `Message="it's"` — makes the INSERT fail once; from then on `ErrorLog(HashMap)` returns `true` without writing (line 146-148), every later error is lost until Tomcat restarts. Commit `c7896a3` already works around it elsewhere ("message without apostrophes ≤500 chars"). On the same path `st` and `base` are not closed (connection stays until GC / `wait_timeout`). `Loging.Log` additionally concatenates the *table name* from the client: `LogType="ErrorLog (...) values ('1'); #"` turns the client into the author of the whole INSERT statement.
- Proposed fix (prepared statement, no global flag, leak-free; Java 7):
```java
public boolean ErrorLog(HashMap temp){
    boolean t = false;
    if (NPK2ServerConstants.LOG_ERRORS_DB) {
        String sql = "insert into ErrorLog (`Type`,`Program_ID`,`Message`,`Date`,`IP`) values (?,?,?,?,?)";
        Connection base = null; PreparedStatement st = null;
        try {
            base = Connect.getConnection("mySql");
            st = base.prepareStatement(sql);
            String mes = String.valueOf(temp.get("Message"));          // null-safe
            if (mes.length() > 500) mes = mes.substring(0, 500);       // column size guard
            st.setString(1, String.valueOf(temp.get("Type")));
            st.setString(2, String.valueOf(temp.get("ID")));
            st.setString(3, mes);
            st.setString(4, String.valueOf(temp.get("Date")));
            st.setString(5, String.valueOf(temp.get("IP")));
            st.executeUpdate(); t = true;
        } catch (SQLException ex) {
            if (!inLogFailure.get()) { inLogFailure.set(Boolean.TRUE); try { ErrorMail("Ошибка записи Лога Ошибок в БД: " + ex); } finally { inLogFailure.set(Boolean.FALSE); } }
        } finally { Utils.JdbcClose.close(st, base); }
    } else { t = true; }
    return t;
}
// Loging.Log: whitelist the table
private static final java.util.Set<String> LOG_TABLES = new java.util.HashSet<String>(
        java.util.Arrays.asList("ErrorLog","Sync_LOG","Log","program_log","db_sync_log","db_mssql_sync_log"));
String table = String.valueOf(temp.get("LogType"));
if (!LOG_TABLES.contains(table)) throw new SQLException("Недопустимый LogType");
```

### F-C-06 [HIGH] [CONFIRMED] Plaintext passwords, unsalted hashes accepted, unauthenticated password oracle without server-side rate limit, open self-registration
- Where: `src/java/Login/UserClass.java:78,84,253,284-298`; `src/java/servlets/Login/Servlets/AddUser.java:98-101,136,144-145`; `src/java/servlets/WebAuth/Servlets/WebAuthCheck.java:57-66,128-131,144-198,341-359`; `docs/web_auth.md:27` ("Лимит перебора — на клиенте")
- Category: security
- Evidence:
```java
data.put("Password", pass);                          // compared as a string in SQL
newUser.setPassword(password);  …  userhash.put("Password", user.getPassword());   // stored as is
// WebAuthCheck.verifyPassword
if (s.equals(given)) return true;
if ((h.length()==32||h.length()==40||h.length()==64) && isHex(h)) { … digest.equalsIgnoreCase(h); }
```
- Failure scenario: `/WebAuthCheck` is callable by anyone (GET also allowed → password in the URL/access log); each request loads up to 5000 users with their passwords and tells whether a login/password pair is valid — a dictionary attack can run at full request rate because the only limit is in the client. A 32/40/64-char hex password stored as hex hash can be used as the password itself (pass-the-hash). DB dumps expose every password in clear; `AddUser` registers anyone with level 8 and a ≥4-char password; the login page lists all users.
- Proposed fix (Java 7: PBKDF2 via `SecretKeyFactory`, transparent migration on login, simple server-side limiter):
```java
private static final int ITER = 20000;
static String hashPassword(String pw, byte[] salt) throws Exception {
    return "pbkdf2$" + ITER + "$" + hex(salt) + "$" + hex(pbkdf2(pw, salt, ITER));
}
static byte[] pbkdf2(String pw, byte[] salt, int iter) throws Exception {
    SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");       // javax.crypto, Java 7
    return f.generateSecret(new PBEKeySpec(pw.toCharArray(), salt, iter, 256)).getEncoded();
}
static boolean checkPassword(String stored, String given) throws Exception {
    if (stored.startsWith("pbkdf2$")) {                 // "pbkdf2$<iter>$<saltHex>$<digestHex>"
        String[] p = stored.split("\\$");
        byte[] d = pbkdf2(given, unhex(p[2]), Integer.parseInt(p[1]));
        return MessageDigest.isEqual(d, unhex(p[3]));  // constant-time
    }
    return stored.equals(given);                        // legacy plaintext (re-hash after a successful login)
}
// per-IP limiter for WebAuthCheck: 8 attempts / minute
private static final java.util.concurrent.ConcurrentHashMap<String, int[]> ATTEMPTS = new java.util.concurrent.ConcurrentHashMap<String, int[]>();
boolean allow(String ip, long now) { int[] a = ATTEMPTS.get(ip); if (a == null || now - a[1] > 60000) { ATTEMPTS.put(ip, new int[]{1, now}); return true; }
    a[0]++; return a[0] <= 8; }   // and answer 429 with "too many attempts"
```
(The `checkPassword` body above is intentionally schematic: compare `MessageDigest.isEqual(unhex(p[3]), pbkdf2Digest(given, salt, iter))`.) Replace `System.out.println` of every login with a count-only line; reject GET.

### F-C-07 [HIGH] [CONFIRMED] Logged-in user stored in application scope: last login's rights applied to all visitors; no logout; no session rotation
- Where: `src/java/servlets/Login/Servlets/CheckUser.java:34-36`; `CheckUserBarCode.java:41-43`; consumers: `web/psi.jsp:9`, `web/psiOld.jsp:9`, `web/psiOld_1.jsp:9`, `web/psiChanges.jsp:13`, `web/psi_m_Changes.jsp:13`, `web/DB_SYNC.jsp:12`, `web/DB_SYNC_1.jsp:12`, `web/documents.jsp:9`, `web/search.jsp:9`, `web/nomenklatura.jsp:9`, `web/SoftDetail.jsp:37` (`<jsp:useBean id="loginuser" class="Login.User" scope="application"/>`); servlets `src/java/servlets/psijournal/DeleteRowPsiJ.java:65-66`, `src/java/servlets/SelectUpload.java:60-61`, `servlets/temperature/DeleteTempRow.java:38-39`, `servlets/Ugol/DeleteUgolRow.java:67-68` (`if (ctx.getAttribute("loginuser")!=null)`)
- Category: security / thread-safety
- Evidence:
```java
ServletContext ctx = getServletContext();
ctx.setAttribute("loginuser", user);               // application scope: ONE object for ALL visitors
HttpSession session = request.getSession();        // existing (pre-login) session id is kept
session.setAttribute("loginuser", user);
```
- Failure scenario: after the first admin login the attribute is set forever (nothing removes it: no logout servlet, `removeAttribute("loginuser")`/`invalidate()` are not called anywhere). Every later anonymous visitor opening `DB_SYNC.jsp`, `psi.jsp`, `search.jsp`, … is treated as that admin (menu, `<%=loginuser.getAccessLevel()%>` checks), and the four delete servlets pass their `!= null` check for anyone. The same mutable `User` object is shared by all sessions (its public setters and `getPassword()`/`getEmailPass()` are reachable from every JSP). Session fixation: the attacker-chosen `JSESSIONID` is kept across login.
- Proposed fix:
```java
// CheckUser.service / CheckUserBarCode.processRequest
User user = t.findUser(request.getParameter("user"), request.getParameter("password"));
if (user == null) { this.forward("/registration.jsp", request, response); return; }
HttpSession old = request.getSession(false);
if (old != null) { old.invalidate(); }                 // rotation: fixation defence
HttpSession session = request.getSession(true);
session.setAttribute("loginuser", user);
this.forward("/index.jsp", request, response);
// remove ctx.setAttribute("loginuser", user); change the 11 JSPs to scope="session";
// change the 4 servlets to (User) request.getSession().getAttribute("loginuser") + access-level check;
// add a Logout servlet: session.removeAttribute("loginuser"); session.invalidate();
```
(If some legacy page really needs a global "someone is logged in" flag, keep it as a *count*, never as the rights source.)

### F-C-08 [HIGH] [CONFIRMED] Hard-coded production credentials in source and in plaintext config caches
- Where: `src/java/servlets/Options/NPK2ServerConstants.java:26-38,41-49,52-60` (MySQL `xampp/43FP…`, MSSQL `msql/Mknd…`), `:70-78` (mailbox `main/Qwer…`); `src/java/servlets/service/MailServerConfig.java:203-225` (`props.setProperty(KEY_PASSWORD, …)` → `mail_server.config`); `src/java/servlets/service/AlertSender.java:836-853` (alert token → `alert_server.config`); the same values sit in `Main.rar`, `dist/Main.war`
- Category: security
- Evidence:
```java
MYSQL_Main_Server.put("Login", "xampp");  MYSQL_Main_Server.put("Password", "43FP…");  MSSQL_Server.put("Password", "Mknd…");
public static String MAIL_SENDER_PASSWORD="Qwer…";
```
- Failure scenario: anyone with read access to the repo, WAR, backups or the Tomcat `bin/` directory (config files are written with default OS permissions next to the CWD) obtains DB and mailbox credentials; rotation requires a rebuild/redeploy.
- Proposed fix: keep only the fallback shape in code and load real values from JNDI / a properties file outside the webapp (Tomcat `context.xml` `<Environment>` or `conf/`), then rotate all four credentials. For the caches: write to a file with restrictive permissions or keep only non-secret keys there.
```xml
<!-- conf/Catalina/localhost/Main.xml -->
<Context><Environment name="jdbc/mainProps" type="java.util.Properties" ... /></Context>
```
```java
static { Properties p = new Properties();
  try { p.load(new FileInputStream(System.getProperty("main.config", "conf/main.properties"))); } catch (IOException e) { throw new ExceptionInInitializerError(e); }
  MYSQL_Main_Server.put("Password", p.getProperty("mysql.password", "")); }
```

### F-C-09 [HIGH] [SUSPECTED] Java native deserialization of unauthenticated request bodies (no look-ahead filter on Java 7) + unbounded upload
- Where: `servlets/service/Servlet/Ajax/{ActiveServer:40, Delete:46, ErrorLog_Servlet:44, ListServers:41, Log_Servlet:42, ReadCount:42, ReadElement:45, ReadList:45, ReadTable:45, ReadTableDistinct:42, SaveTable:45, UploadScreenShot:57}.java`, `test/test_logger.java:43`, `Login/Servlets/Ajax/{CheckUser_Post:47, GetLogin:83, GetMskRQ:127, GetUserLogin:41, Get_UserRole:41, ListUserPost:82}.java`
- Category: security
- Evidence: `new ObjectInputStream(request.getInputStream()).readObject()` — class is taken from the stream.
- Failure scenario: DoS is certain (deeply nested collections, huge arrays — `UploadScreenShot` accepts a `byte[]` of any size, there is no `maxSwallowSize`/content-length check, raw streams are not covered by `maxPostSize`). RCE/file-write is possible if a gadget chain is available on the classpath (commons-fileupload 1.2.2 / commons-io 2.4 / commons-lang 2.6 are present; commons-collections is not).
- Proposed fix: `RestrictedObjectInputStream` + `BoundedInputStream` from F-C-02 (applied to the 25 call sites), plus `response.sendError(413)` when `request.getContentLengthLong()` exceeds the cap.

### F-C-10 [MED] [CONFIRMED] `servlets.service.GetElementsArray`: connections/statements not closed on exception paths, three methods never close at all, "0" filter trap, `Limit==null` NPE, raw SQL building
- Where: `src/java/servlets/service/GetElementsArray.java:81-123` (Count), `137-312` (Vector), `396-501` (HashMap), `502-516` (GetList), `517-552` (GetTable), `553-661` (ColumnNames), `662-720`
- Category: leak / logic / performance
- Evidence:
```java
// 105-112: no close at all, even on success
Statement st = base.createStatement(); ResultSet rsg=st.executeQuery(sql); rsg.next(); n=rsg.getInt(1);
// 277-298: closes only after the happy path
Statement st=base.createStatement(); ResultSet rs=st.executeQuery(sql); … st.close(); base.close();
// 193: value "0" means "no filter" — a WHERE for the value 0 is impossible
if (!usl.get(te[i].toString()).equals("0") & !te[i].toString().equals("Sort"))
// 274 / 477: NPE when Limit is null; 275: MySQL LIMIT syntax also emitted for MSSQL/Access
if (Limit>0){ sql=sql+" Limit "+Begin+","+Limit; }
```
- Failure scenario: any SQLException after `createStatement` (unknown column, deadlock, table locked → `socketTimeout` 180 s then exception) leaks the connection (no pool, no finalizer in Connector/J 5.1.23). `ReadCount` → `GetElementsCount(HashMap)` leaks on **every** call; `GetList` (used by `Delivery/RK/getData.java:30`) never closes `base`; `GetColumnNames(Connection, HashMap)` closes the *caller's* connection (`base.close()` at 655) and swallows the exception with an empty `catch` (656-658); `GetDistinctElements(usl, id, base)` and `GetElementsVector(…, base, …)` also close the caller's connection (298) — `GetElements` then closes it a second time. `GetTable()` = `Select *` of the whole table into a `HashMap` list (used 4× per load of `psiInstallationsData.jsp`); `GetColumnNames(Connection, …)` runs `Select * … where …` only to read metadata. `usl` values, keys and `Sort` are concatenated raw (195-198, 433-450, 606-609) → SQL injection via `ReadTable`'s `USL`/`Sort`; `DBType==null` (constructor with one arg) → NPE at 142/174/399. `listNew` (731-780): empty `catch (SQLException)`, `te[0]` on an empty `usl`, case 2 uses `index1` keys while cases 1/3 ignore `index1`, `&` instead of `&&`.
- Proposed fix (Java 7, one helper, prepared values):
```java
// Utils.JdbcClose
public static void close(AutoCloseable... cs) { for (AutoCloseable c : cs) if (c != null) try { c.close(); } catch (Exception ignore) {} }
// pattern for every method of the class
String sql; java.util.List<String> vals = new java.util.ArrayList<String>();
StringBuilder b = new StringBuilder("Select ").append(selectColumns(Fields)).append(" from ").append(q(Table));
if (usl != null) { String sep = " where ";
    for (Object k : usl.keySet()) { String key = String.valueOf(k); Object v = usl.get(k);
        if (v == null || "0".equals(v.toString()) || "Sort".equals(key) || "SortWay".equals(key)) continue;
        b.append(sep).append(q(key)).append("=?"); vals.add(v.toString()); sep = " and "; } }
Object sort = usl == null ? null : usl.get("Sort");
if (sort != null && !"0".equals(sort.toString())) b.append(" Order by ").append(q(String.valueOf(sort))).append(' ').append(SortWay == null ? "ASC" : SortWay);
if (Limit != null && Limit > 0) b.append(" Limit ").append(Begin == null ? 0 : Begin).append(",").append(Limit);
Connection base = null; PreparedStatement st = null; ResultSet rs = null;
try { base = getConnection(DBType); st = base.prepareStatement(b.toString());
      for (int i = 0; i < vals.size(); i++) st.setString(i + 1, vals.get(i));
      rs = st.executeQuery(); … }
finally { Utils.JdbcClose.close(rs, st, base); }            // single exit, no leak
```
`GetElementsCount(HashMap)`, `GetList` and `GetColumnNames(Connection, …)` must use the same `finally`; the latter must **not** close a connection it did not open (use `where 1=0` for metadata). `selectColumns` already quotes identifiers by DB type — keep it, but reject identifiers containing a quote character.

### F-C-11 [MED] [CONFIRMED] `servlets.service.SaveIntoBase`: `DeleteAll`/`Trancate` never close, everything else closes only on success, `insertByBlock` unescaped, `delete(HashMap)` always false, NULL → "0"
- Where: `src/java/servlets/service/SaveIntoBase.java:441-459` (DeleteAll), `460-479` (Trancate), `81-122`, `188-260`, `261-305`, `306-336`, `337-361`, `362-393`, `406-440`, `480-546`; `71-80` (`InsertList`)
- Category: leak / security / logic
- Evidence:
```java
public void DeleteAll() throws SQLException {
     Connection base=Connect.getConnection(DBType); Statement st = base.createStatement();  … st.executeUpdate(sql);
}                                                                                     // nothing closed
builder1.append(temp).append("','");        // insertByBlock 226-236: no escaping (insert() got it 22.12)
public boolean delete(HashMap usl) throws SQLException { boolean s=false; … return s; }   // 377, 392: never true
if (Data.get(te[i])!=null) temp=Data.get(te[i]).toString(); else temp="0";               // 97-102: NULL becomes 0
```
- Failure scenario: `Trancate()`/`DeleteAll()` are called by the sync engine every cycle (`Admin/DB/Sync/MSSQL/SyncLots.java:1071,1079`, `BDService.java:432`) → one leaked connection per cycle → "Too many connections" between GCs. `insertByBlock(sqldata,500)` (WriteRunsTTS100/WriteRunsW2200) loses a 500-row block whenever one value contains `'` (O'Connor) → SQLException + leak. `W2200Status.storeStatus` passes `null` for empty temperatures expecting NULL ("числа: пустая строка -> NULL") but gets `0`. `insert(Data, file, Field)` NPEs on a null value and leaks the statement; `insert(Data, File, Field)` never closes the `FileInputStream` when `insert` throws (297-299); `update(usl,data,base)` with `usl==null` updates the whole table, and `delete(id,value)`/`update`/`getInsertString` (MSSQL) are unescaped. `InsertList` opens a connection and returns without closing it (dead code today).
- Proposed fix (Java 7):
```java
public void DeleteAll() throws SQLException { execSimple("Delete from " + q(Table)); }
private void execSimple(String sql) throws SQLException {
    Connection base = null; Statement st = null;
    try { base = Connect.getConnection(DBType); st = base.createStatement(); st.executeUpdate(sql); }
    finally { Utils.JdbcClose.close(st, base); }
}
// insertByBlock: escape exactly like insert()
String temp = Data1.get(te[j]) == null ? "0" : Data1.get(te[j]).toString().replace("\\","\\\\").replace("'","\\'");
// delete(HashMap): report the real result
int k = st.executeUpdate(sql); s = k > 0;   // and close in finally
// null handling: keep "" for strings, NULL for numeric — caller decides: null value → SQL NULL
```
Better: build the batch as a `PreparedStatement` with `addBatch()` and `setString`/`setNull` (no escaping at all).

### F-C-12 [MED] [CONFIRMED] `servlets.service.GetElementByID.getData` returns N references to ONE map holding the last row; `getFile` never closes the statement; `Select *` and raw concatenation everywhere
- Where: `src/java/servlets/service/GetElementByID.java:229-284` (258 `HashMap Data` outside the loop, 273), `104-125`, `134-156`, `188-228`, `40-102`
- Category: logic / leak / performance / security
- Evidence:
```java
HashMap Data = new HashMap();                 // line 258 — before the while
while (r.next()){ for (Object Field:FieldKey){ … Data.put(Field, …); } result.addElement(Data); }   // same object N times
```
- Failure scenario: a query matching several rows yields a `Vector` whose elements are all the *last* row; `Files.Get_Setup_File` (`servlets/SyncFiles/Files.java:283`) takes `temp.get(0)` → wrong file/BLOB delivered to the client. `getFile` (104-125) closes only `base` and only on success; `getRow`/`getRowHash` use `Select *` (138, 201) and read every column into memory (NULL → "0"); all methods concatenate `ID`/`usl` values and `Field`/`IDName` names raw (46, 49, 77-90, 111-114, 138, 201, 249) → `ReadElement` is a raw SQL builder for anonymous callers.
- Proposed fix:
```java
while (r.next()) {
    HashMap Data = new HashMap();               // per row
    … result.addElement(Data);
}                                               // + try/finally { Utils.JdbcClose.close(rs, st, base); }
```
and replace `Select *` in `getRow/getRowHash` with the explicit `Names`/`Fields` list (or `where 1=0` for metadata), use `PreparedStatement` with `?` for all values.

### F-C-13 [MED] [CONFIRMED] `servlets.service.Search`: wrong variable (`resultJPsi.get(0)` on an empty vector), integer division, N+1 queries, NPE on NULL columns, injection + leak in `SearchByN`
- Where: `src/java/servlets/service/Search.java:140-145,153-157,175-182` (SearchPSI), `190-274` (SearchByN), `28-41` (SearchSimple)
- Category: logic / leak / performance / security
- Evidence:
```java
resultJPsi_1 = psi1.GetElementsHashMap(uslPsi, FieldsPSI,0,0);        // 140: uslPsi_1 built but never used
if (resultJPsi_1.size()>0){  HashMap psiHash = (HashMap)resultJPsi.get(0);   // 145: resultJPsi is EMPTY here
float per=(good/all)*100;                                              // 156: 5/10 → 0.0
```
- Failure scenario: when `psi_journal` has no row for a measurement but `psi` has one, `resultJPsi.get(0)` throws `IndexOutOfBoundsException` out of `SearchPSI` (uncaught → HTTP 500) — the fallback path can never succeed. When both are empty, `resultData.get("Dater").toString()` (175) NPEs. `Per` is "0" for any share < 100% (verified: `(Integer 5 / Integer 10) * 100 == 0`). Per `data` element: 1 query on `psidata`, then per row 1 on `psi_journal` + 1 on `machines` or `psi`, each with a new connection (N+1+M). `SearchByN`: `N.substring(0,2)` is concatenated into `like '%..%'` (212) from client input (`SearchServlet.java:90-102`), `Integer.parseInt(N.substring(2))`/`begin.substring(2)` throw `NumberFormatException` which is caught at the *outer* level → all remaining items are silently dropped; `begin==null` → NPE/`StringIndexOutOfBounds` → `con`/`st` leaked (261, 264 only on success).
- Proposed fix (Java 7):
```java
HashMap psiHash = (HashMap) resultJPsi_1.get(0);                        // line 145
float per = all == 0 ? 0f : (100f * good) / all;                        // line 156
// SearchByN: per-item try/catch + prepared statement + finally
String sql = "Select * from `marker` where `begin` like ? or `end` like ?";
try (Connection con = Connect.getConnection(db); PreparedStatement st = con.prepareStatement(sql)) {
    for (Object item : data) {
        String n = String.valueOf(item); if (n.length() < 3) continue;
        st.setString(1, "%" + n.substring(0,2) + "%"); st.setString(2, "%" + n.substring(0,2) + "%");
        try (ResultSet rs = st.executeQuery()) { … if (begin == null || begin.length() < 3) continue; … }
    }                                                                    // NumberFormatException caught per item
} catch (SQLException e) { Logger.getLogger(Search.class.getName()).log(Level.SEVERE, null, e); }
```

### F-C-14 [MED] [CONFIRMED] `W2200Status`: "installation started" alert is never sent when the chamber alarm is OK; unbounded status cache keyed by client data; screenshots kept forever in the webapp root and served without auth
- Where: `src/java/servlets/service/W2200Status.java:225-231,241-246` (level logic), `93-96,262-268` (cache), `300-340` (load), `350-406` (storeScreen), `159-237` (loop)
- Category: logic / performance / security
- Evidence:
```java
if ("ERROR".equals(alarm)) { alertLevel = "error"; }
else if (alertLevel == null || (!"error".equals(alertLevel) && ("WARNING".equals(alarm) || "STOP".equals(status)))) {
    alertLevel = "WARNING".equals(alarm) ? "warning" : ("STOP".equals(status) ? "warning" : alertLevel);
}
if (alertText.length() > 0 && alertLevel != null) { AlertSender.sendInstallationMessage(...) }   // 241
```
- Failure scenario (verified by running the branch): chamber status changes STOP→RUN with `Alarm=OK` → `detectChamberEvent` returns "Установка запущена (камера 1, было stop)" but `alertLevel` stays `null` → message dropped; only RUN→STOP and WARNING/ERROR alarms reach Rocket.Chat. `LAST_STATUS` (ConcurrentHashMap) is keyed by `Program_ID` sent by the anonymous client → unbounded growth under a hostile/buggy sender; each chamber row is a separate `SaveIntoBase` connection, and the loop runs over the whole client `Chambers` list (no cap → N inserts/connections per request). Screenshots are written into `getRealPath("/")/W2200_screens` — Tomcat serves them to anyone without login (by design, commit 58a67ae) and the expanded webapp directory is deleted on redeploy; `w2200_screens` and the folder grow without any retention. `loadStatusCache()` uses `GetElementsHashMapDesc` → leaks a connection on each failure (first requests after a restart when the table is missing).
- Proposed fix (Java 7):
```java
if (chamberAlert.length() > 0) {                                   // replace 225-231
    String chamberLevel = "ERROR".equals(alarm) ? "error"
            : ("WARNING".equals(alarm) || "STOP".equals(status)) ? "warning" : "info";
    int rank = "error".equals(chamberLevel) ? 3 : "warning".equals(chamberLevel) ? 2 : 1;
    int cur   = alertLevel == null ? 0 : "error".equals(alertLevel) ? 3 : "warning".equals(alertLevel) ? 2 : 1;
    if (rank > cur) alertLevel = chamberLevel;
    alertText… (append as before)
}
if (alertText.length() > 0) { String level = alertLevel == null ? "info" : alertLevel; AlertSender.sendInstallationMessage(level, source, …); }
```
Cap the list: `for (int i = 0; i < chambers.size() && stored < 2 * MAX_CHAMBERS; i++)`; cap `LAST_STATUS` (evict entries older than 24 h or keep ≤ 5000 keys); move the folder out of the docroot and add a retention job (delete files/rows older than N days).

### F-C-15 [MED] [CONFIRMED] Mail queues of `LogError`/`Loging`: unbounded single-thread executors, single-slot throttle, never shut down; the `ThreadLocal` recursion guard cannot work
- Where: `src/java/servlets/service/LogError.java:59-71,74-79,152-193`; `src/java/servlets/service/Loging.java:28-38,95-121`
- Category: leak / hang
- Evidence:
```java
private static final ExecutorService MAIL_QUEUE = Executors.newSingleThreadExecutor(…daemon "log-error-mail"…);   // unbounded LinkedBlockingQueue
String last = lastMailMessage;
if (message.equals(last) && now - lastMailMs < MAIL_REPEAT_MS) { return true; }   // ONE slot
lastMailMessage = message; lastMailMs = now;                                       // check-then-set race
```
- Failure scenario: SMTP down/slow (5 s connect + 10 s read per attempt, up to 2 attempts = 30 s per mail, one mail at a time). Distinct messages alternate (two installations alternating "unregistered IP …" texts, or every `Servers.Error()` message) → every one passes the single-slot throttle and is queued; with more than ~2–4 distinct errors per minute the queue grows for the whole outage (each task keeps a `HashMap` copy) → heap growth → OOM. The check-then-set of `lastMailMessage`/`lastMailMs` is not atomic (two threads may both send or one may overwrite the other's timestamp). `inLogFailure` is set on the *request* thread while the mail runs on the executor thread, so it guards nothing (the recursion it protects against does not exist: `ErrorMail` never calls `ErrorLog`). Neither executor is shut down: the daemon thread keeps the `LogError`/`Loging` classes and the webapp classloader alive on every redeploy (PermGen leak), no `ServletContextListener`.
- Proposed fix (Java 7, bounded queue, bounded dedupe, shutdown hook):
```java
private static final java.util.concurrent.ConcurrentHashMap<String, Long> LAST_SENT = new java.util.concurrent.ConcurrentHashMap<String, Long>();
private static final int QUEUE_CAP = 200;
private static final ThreadPoolExecutor MAIL_QUEUE = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<Runnable>(QUEUE_CAP), new ThreadFactory() { public Thread newThread(Runnable r) { Thread t = new Thread(r, "log-error-mail"); t.setDaemon(true); return t; } },
        new ThreadPoolExecutor.DiscardOldestPolicy());                    // bounded: oldest queued mail is dropped, never OOM
public static void shutdown() { MAIL_QUEUE.shutdownNow(); LAST_SENT.clear(); }      // call from ServletContextListener.contextDestroyed
// throttle: per-message timestamps, cleaned periodically
Long prev = LAST_SENT.put(message, now);
if (prev != null && now - prev < MAIL_REPEAT_MS) return true;
if (LAST_SENT.size() > 1000) for (java.util.Map.Entry<String, Long> e : LAST_SENT.entrySet()) if (now - e.getValue() > MAIL_REPEAT_MS) LAST_SENT.remove(e.getKey());
```
(`Executors.newSingleThreadExecutor` returns an `ExecutorService` with an unbounded queue — the declared `RejectedExecutionException` branch can only ever fire after shutdown.)

### F-C-16 [MED] [CONFIRMED] `MailServerConfig`/`AlertSender`: settings are never refreshed from DB after the first successful load; `dbAvailable` is stale; corrupt config file throws out of `get()`; secret cache written non-atomically; static constants without `volatile`
- Where: `src/java/servlets/service/MailServerConfig.java:59-92,97-101,108-152,157-197,203-225`; `src/java/servlets/service/AlertSender.java:716-737,865-870`; `src/java/servlets/Options/NPK2ServerConstants.java:70-78`; `docs/mail_server.md:41-44` ("подождать MailServerConfig.RETRY_INTERVAL_MS … настройки перечитаются")
- Category: logic / hang / security / thread-safety
- Evidence:
```java
if (!loaded) { loadFromDB(); if (!dbAvailable) { loadFromFile(); … } else { applyToConstants(); loaded = true; } }
else if (!dbAvailable && System.currentTimeMillis() - lastAttempt >= RETRY_INTERVAL_MS) { loadFromDB(); … }   // only while DB is DOWN
if (!rows.isEmpty()) { … dbAvailable = true; saveToFile(); }   // rows empty / IP empty → dbAvailable is NOT reset to false
} catch (IOException ex) { return; }                            // Properties.load throws IllegalArgumentException on "Malformed \uxxxx"
fos = new FileOutputStream(f); props.store(new OutputStreamWriter(fos, "UTF-8"), …);   // truncates first
```
- Failure scenario: after the first successful read (`dbAvailable=true`, `loaded=true`) the branch at line 75 is never entered — a changed mail server row in `ServerList` is ignored until Tomcat restarts (`MailServerConfig.reload()`/`AlertSender.reload()` have no callers; `SaveTable`/`ActiveServer` do not call them) although the docs promise a 60 s refresh. `dbAvailable` is not reset when the active row disappears/deactivated after `reload()`. A `mail_server.config` damaged by a crash during the non-atomic `store` (or hand-edited) → `IllegalArgumentException` (verified: `Properties.load` throws it for `\uZZZZ`) is not an `IOException` → escapes `get()` → `Log_Servlet.processRequest` (line 51 `MailBoxes.domain()`), `MailBoxes.getAddress` in `LogError.ErrorMail`, `Mailing` — the servlet has no `catch(RuntimeException)` → HTTP 500 and the client log is lost. `NPK2ServerConstants.MAIL_*`/`EMAIL` are plain statics written under `LOCK` but read by every thread without synchronisation (visibility not guaranteed). The cache files contain the SMTP password / alert token in clear.
- Proposed fix (Java 7):
```java
public static HashMap<String, String> get() {
    synchronized (LOCK) {
        long now = System.currentTimeMillis();
        if (!loaded || now - lastAttempt >= RETRY_INTERVAL_MS) {      // refresh periodically ALWAYS (60 s)
            loadFromDB();                                             // sets dbAvailable=false when no usable row
            if (!dbAvailable && !loaded) { loadFromFile(); }
            if (dbAvailable) saveToFile();
            applyToConstants(); loaded = true; lastAttempt = now;
        }
    }
    …
}
private static void loadFromFile() {
    File f = configFile(); if (!f.exists()) return;
    Properties props = new Properties(); java.io.Reader r = null;
    try { r = new java.io.InputStreamReader(new FileInputStream(f), "UTF-8"); props.load(r); }
    catch (Exception ex) { Logger.getLogger(MailServerConfig.class.getName()).log(Level.WARNING, "mail_server.config unreadable: {0}", ex.toString()); return; }
    finally { if (r != null) try { r.close(); } catch (IOException ignore) {} }
    …
}
private static void saveToFile() {                                     // atomic write
    File f = configFile(); File tmp = new File(f.getAbsolutePath() + ".tmp"); FileOutputStream fos = null;
    try { fos = new FileOutputStream(tmp); props.store(new OutputStreamWriter(fos, "UTF-8"), "…"); fos.close(); fos = null; tmp.renameTo(f); }
    catch (IOException ex) { } finally { if (fos != null) try { fos.close(); } catch (IOException ignore) {} }
}
// NPK2ServerConstants: public static volatile String MAIL_SERVER_IP, MAIL_SERVER_PORT, MAIL_DOMAIN, MAIL_SENDER_LOGIN, MAIL_SENDER_PASSWORD, EMAIL;
```
The same `if (!enabled || interval elapsed)` refresh applies to `AlertSender.ensureLoaded()` (716-737); `AlertSender.loadFromDB` must reset `enabled=false` when no usable row is found (it does at 798, keep) and both `loadFromDB` must not swallow `RuntimeException`.

### F-C-17 [MED] [SUSPECTED] `AlertSender`: thread-per-message serialised on one global lock (backlog while the bot is slow), DB access under `LOCK` on the request thread, non-ASCII token not blocked in the working path
- Where: `src/java/servlets/service/AlertSender.java:95-110,144-158` (thread per message), `478-481` (`synchronized (SEND_LOCK)`), `536-540` (timeouts), `543-545` (token header), `716-737` (`ensureLoaded`), `384-399` (`translateStatuses`), `209-222` (ASCII check only for the test message)
- Category: hang / performance / logic
- Evidence:
```java
if (!ensureLoaded()) { … return; }                       // synchronized(LOCK) → loadFromDB() → DB query on the caller thread
Thread t = new Thread(…, "psi-alert-sender"); t.setDaemon(true); t.start();     // one thread per message, no queue/limit
private static boolean postPsi(…) { synchronized (SEND_LOCK) { return postOnce(…).delivered; } }
con.setConnectTimeout(5000); con.setReadTimeout(20000);  // timeouts ARE set — good
```
- Failure scenario: when RoketBot accepts TCP but answers slowly (Rocket.Chat hanging, 20 s read timeout) the serialized drain rate is ≤ 3 messages/minute; `Log_Servlet`/`ErrorLog_Servlet`/`W2200Status` events above that rate pile up as blocked daemon threads for the whole outage (memory growth, `unable to create new native thread`). `ensureLoaded()` runs a DB query on the HTTP thread while holding `LOCK` (first call of every restart and every 60 s while unconfigured: every other sender thread blocks behind it; `getConnection` connect timeout is 15 s). A non-ASCII token from `ServerList.Login` is sent as `X-Alert-Token` in working sends (rejected as 401 forever) although `sendTestAlert` refuses it — inconsistent. `translateStatuses` searches in `out.toLowerCase()` but replaces in `out` (index mismatch for chars whose lowercase form is longer, e.g. `İ` → length 2). JSON building and escaping (`jsonEsc`) and `jsonField` parsing are correct; no retry storm exists (no retries).
- Proposed fix (Java 7): one bounded worker + queue instead of a thread per message; ASCII check shared:
```java
private static final ThreadPoolExecutor ALERT_QUEUE = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<Runnable>(200), new ThreadFactory() { public Thread newThread(Runnable r) { Thread t = new Thread(r, "psi-alert-sender"); t.setDaemon(true); return t; } },
        new ThreadPoolExecutor.DiscardOldestPolicy());   // SEND_LOCK becomes unnecessary
public static void sendInstallationMessage(final String level, final String source, final String text) {
    … if (!ensureLoaded()) return;
    try { ALERT_QUEUE.execute(new Runnable() { public void run() { postPsi(level, source, text); } }); }
    catch (RejectedExecutionException ignore) { }
}
private static boolean postPsi(String level, String source, String text) {
    if (token != null && !isAscii(token)) { System.err.println("[AlertSender] токен содержит не-ASCII символы — отправка невозможна"); return false; }
    return postOnce(level, source, text, "psi", host, port, token, PSI_PATH, null).delivered;
}
```
and in `translateStatuses` compare on the original string: `String lower = out.toLowerCase(java.util.Locale.ROOT); int idx = lower.indexOf(en);` is still wrong for length-changing case maps — iterate with `regionMatches(true, i, en, 0, en.length())` instead.

### F-C-18 [MED] [CONFIRMED] `Servers`: reverse DNS lookup on every error log, "host/ip" written to the `IP` column, fragile server identification
- Where: `src/java/servlets/service/Servers.java:57-91` (`getServerID`), `123-159` (`getHostName`), `161-180` (`getIPLocal`), `97-118` (`getSyncDirectory`); same code in `src/java/Admin/Servers/Servers.java:96-126,157-215` (used by `LogError.ErrorLog/ErrorMail` through `s.getServerID()`/`s.getIPLocal()`)
- Category: hang / logic / performance
- Evidence:
```java
InetAddress i = (InetAddress) ee.nextElement(); String tr = i.getHostAddress();
if (tr.contains("172")) { in=i; }                // substring match, also on IPv6 text; last match wins
if (in != null) { return in.getHostName(); }      // REVERSE DNS, no timeout
if (iplocal.contains(temp.get("Name").toString())) { ID = temp.get("ID").toString(); }   // substring, last match
return in.toString();                            // "MES1/172.16.20.5"
```
- Failure scenario: every `LogError.ErrorLog(...)`/`ErrorMail(...)` builds `Admin.Servers.Servers` → `getServerID()` = `ServerList` query + `getHostName()` = reverse lookup for every network address containing "172" (new `InetAddress` objects each time, so nothing is cached by the JDK) and `getIPLocal()` = another `getLocalHost()`. With a slow/dead DNS each error log blocks the request thread for the resolver timeout twice (JDK cannot time-limit `getHostName()`), and every call also costs 2–3 fresh DB connections (commit 7aa2dff already counted "20-30 new MySQL connections" per registration). `IP` in `ErrorLog` receives "MES1/172.16.20.5" instead of an address. Substring matching picks a wrong row when one server name is a prefix/suffix of another ("MAIN" vs "MAIN2") or an address like "fe80::…:172…" exists; `temp.get("Name")` NULL → NPE not caught (only `SQLException`) → breaks the `catch` blocks of `W2200Status.receive`/`InstallationStateLog.receive` → HTTP 500.
- Proposed fix (Java 7, cache once — the server does not change at runtime):
```java
private static volatile int cachedId = -1; private static volatile String cachedIp = null;
public int getServerID() {
    if (cachedId >= 0) return cachedId;
    synchronized (Servers.class) {
        if (cachedId >= 0) return cachedId;
        String ip = getIPLocal();                                  // numeric address
        … if (temp.get("Name") != null && ip.equals(temp.get("Name").toString().trim())) ID = …  // exact match, first match
        cachedId = (ID == null || ID.length() == 0) ? 0 : Integer.parseInt(ID);
        return cachedId;
    }
}
public String getHostName() {                       // no reverse DNS at all
    Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
    while (ifs.hasMoreElements()) { NetworkInterface n = ifs.nextElement(); Enumeration<InetAddress> as = n.getInetAddresses();
        while (as.hasMoreElements()) { InetAddress a = as.nextElement(); if (!a.isLoopbackAddress() && a.getAddress().length == 4 && (a.getAddress()[0] & 0xff) == 172) return a.getHostAddress(); } }
    return "127.0.0.1";
}
public String getIPLocal() { try { return InetAddress.getLocalHost().getHostAddress(); } catch (UnknownHostException ex) { return "127.0.0.1"; } }
```
Do not call `Error()` (ErrorLog + mail) on every `getSyncDirectory()` miss — log once.

### F-C-19 [MED] [CONFIRMED] `NPK2ServerConstants` / `ClassConstants`: permanent caches of a failed load, mutable public static maps, unsynchronized static HashMap keyed by client input, non-volatile flags
- Where: `src/java/servlets/Options/NPK2ServerConstants.java:95-115` (`SERVER_DIRECTORY`), `125-140` (`BlockTables`), `26,41,52` (`public static final HashMap`), `64-65,70-78` (statics); `src/java/servlets/Options/ClassConstants.java:15-31`
- Category: thread-safety / logic
- Evidence:
```java
if (BlockTables==null){ BlockTables = new ArrayList(); if (BlockTables.isEmpty()){ … GetArray … catch (SQLException ex) { log } } }   // stays EMPTY forever
return BlockTables;                                                    // shared list handed out to everyone
private static HashMap sync = new HashMap();                           // ClassConstants: HashMap, no sync, ID from client
```
- Failure scenario: first `getBlokTables()` during a DB hiccup → empty list is cached → "blocked tables" never block anything until restart; `get_SERVER_DIRECTORY()` caches an **empty** map the same way (first call while `servers_options` is unreadable → `getSyncDirectory()` returns `new HashMap()` on error) → `W2200Status.screensDirectoryLegacy` and file sync paths fall back silently forever. `ClassConstants.getSyncFiles(echo)` (`servlets/SyncFiles/Ajax/getSyncStatus.java:42`) is called with the deserialized client string: unsynchronized `HashMap.put/get` from many Tomcat threads (corruption / resize livelock on Java 7) and unbounded growth with distinct IDs. `MYSQL_Main_Server` etc. are `public static final HashMap`s (anyone may `put`), `LOG_ERRORS_DB/MAIL`, `MAIL_*` are written on request threads without `volatile`.
- Proposed fix (Java 7):
```java
private static volatile ArrayList BlockTables;  private static volatile HashMap SERVER_DIRECTORY; private static volatile long lastBlockTry, lastDirTry;
public static synchronized ArrayList getBlokTables() {
    if (BlockTables != null) return BlockTables;
    if (System.currentTimeMillis() - lastBlockTry < 60000) return new ArrayList();           // retry at most once a minute
    lastBlockTry = System.currentTimeMillis();
    try { … BlockTables = Utility.Table_To_ArrayList(t.GetArray(null, null, 0, 0), "Name"); }
    catch (SQLException ex) { Logger…; }
    return new ArrayList(BlockTables == null ? java.util.Collections.EMPTY_LIST : BlockTables);  // defensive copy
}
// ClassConstants
private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> SYNC = new java.util.concurrent.ConcurrentHashMap<String, Boolean>();
public static boolean getSyncFiles(String id) { Boolean v = SYNC.putIfAbsent(id, Boolean.TRUE); return v == null ? true : v; }   // and cap size / TTL
```
Make the three server maps unmodifiable (`Collections.unmodifiableMap`) at class init and the statics `volatile`.

### F-C-20 [MED] [CONFIRMED] `ServerCheck`: sequential network checks on the request thread (minutes), MSSQL timeouts in the wrong unit / absent, no streaming, test message posted to chat on every page load
- Where: `src/java/servlets/service/Servlet/ServerCheck.java:135-143,250-276,283-309,316-357,367-451,459-484`
- Category: hang / performance
- Evidence:
```java
for (int i = 0; i < servers.size(); i++) { … checkServer(srv); … }       // one by one on the HTTP thread
props.setProperty("connectTimeout", String.valueOf(TCP_TIMEOUT));         // 4000 — sqljdbc4 expects SECONDS (→ 66 min); no socketTimeout
int code = con.getResponseCode();                                       // /health 6+6 s; sendTestAlert up to 2×(5+20) s
```
- Failure scenario: worst case per server: Aplication 4+6+6 s, DB 15 s connect (+ unbounded `SELECT 1` without `socketTimeout` for MSSQL, connect timeout interpreted as seconds), Alert 4 + 12 + 50 s → a page with several dead servers takes minutes on a Tomcat worker; the whole JSON is written only at the end, so the "live log" is not live. Every load posts a real "Проверка связи…" message into the production Rocket.Chat channel. `findServerRow` re-reads `Select *` (incl. `Password`) per DB/Alert row (not output). The auth check itself is correct (session, level ≤ 1 → 403).
- Proposed fix (Java 7):
```java
DriverManager.setLoginTimeout(4);                                           // seconds, driver-independent
props.setProperty("connectTimeout", String.valueOf(TCP_TIMEOUT / 1000));     // MSSQL: seconds
props.setProperty("socketTimeout", String.valueOf(TCP_TIMEOUT));              // MySQL/MariaDB: ms
// run checks in a small pool with a total budget, then stream each result as it finishes
ExecutorService pool = Executors.newFixedThreadPool(4, daemonFactory);
java.util.List<Future<?>> fs = new ArrayList<Future<?>>();
for (final HashMap srv : servers) fs.add(pool.submit(new Runnable() { public void run() { try { checkServer(srv); } catch (Throwable t) { … } } }));
pool.shutdown(); if (!pool.awaitTermination(60, TimeUnit.SECONDS)) pool.shutdownNow();
```
and give `sendTestAlert` a `dryRun` flag used by a "health only" button.

### F-C-21 [MED] [CONFIRMED] Sync servlets start timers through a non-atomic registry (duplicate schedulers), non-daemon scheduler threads are never stopped on redeploy
- Where: `src/java/Admin/DB/Sync/MSSQL/SyncLotTimer.java:78-115` (context) and `DB_SYNC_SERVER_Timer.java:34-67`; callers `src/java/servlets/service/DB/Servlet/SyncMSSQL.java:56-60`, `SuncLotsRK.java:47-53`, `Sync1CZakaz.java:47-49`, `SyncLotsData.java:48-51`, `SyncMSKRQ.java:47-49`, `SyncNomenklatura.java:47-49`, `SyncRTypes.java:47-49`, `DB_Sync_Start.java:38-39`
- Category: thread-safety / leak
- Evidence:
```java
synchronized (LOCK) { existing = ACTIVE.get(Table); if (existing != null && !existing.isShutdown()) return; ACTIVE.remove(Table); }
ScheduledExecutorService ses = Executors.newScheduledThreadPool(1);        // NON-daemon default thread factory
scheduledFuture = ses.scheduleWithFixedDelay(work, 0, time, TimeUnit.MINUTES);   // task starts NOW
synchronized (LOCK) { ACTIVE.put(Table, ses); }                             // registered AFTER the start
```
- Failure scenario: two near-simultaneous requests (e.g. `/SyncMSSQL` twice, or the servlet and the UI button) both pass the first check (nothing registered yet) → two schedulers sync the same table concurrently (the "двойной запуск" the comment claims to have fixed). `Executors.newScheduledThreadPool(1)` creates non-daemon threads that keep the JVM and the webapp classloader alive after `stop`/redeploy until `Status=Stop` is read; `DB_Sync.run()` has no re-entrancy guard, so `/DB_Sync_Start` and `/Get_DB_Tables_Sync_Status` run in parallel with the timers.
- Proposed fix (in `SyncLotTimer`, Java 7):
```java
ScheduledExecutorService ses = Executors.newScheduledThreadPool(1, new ThreadFactory() { public Thread newThread(Runnable r) { Thread t = new Thread(r, "sync-lot-" + Table); t.setDaemon(true); return t; } });
synchronized (LOCK) {
    ScheduledExecutorService existing = ACTIVE.get(Table);
    if (existing != null && !existing.isShutdown()) { ses.shutdownNow(); logWarn(…); return; }
    ACTIVE.put(Table, ses);                                               // register BEFORE scheduling
    try { ses.scheduleWithFixedDelay(work, 0, time, TimeUnit.MINUTES); } catch (RuntimeException ex) { ACTIVE.remove(Table); ses.shutdownNow(); throw ex; }
}
```
plus a `ServletContextListener.contextDestroyed` calling `SyncLotTimer.shutdownAll()` and `DB_SYNC_SERVER_Timer.shutdownAll()`; `RunTimer` must return a boolean ("started"/"already running") that the servlets print instead of the unconditional "Синхронизация запущена".

### F-C-22 [LOW] [CONFIRMED] `servlets.Login.Servlets.Ajax.GetMskRQ.getMsk`: SQL string concatenation with `spc` fed to a "PreparedStatement", `spcrs.next()` ignored, connection leak, `catch (Exception e) {}`
- Where: `src/java/servlets/Login/Servlets/Ajax/GetMskRQ.java:57-96,122-139` (not mapped in `web.xml` — the mapped `/GetMskRQ` is `servlets.nomenklatura.Servlets.Ajax.GetMskRQ`)
- Category: security / leak
- Evidence: `String sql2="Select * from Номенклатура  where наименование='"+spc+"'"; PreparedStatement spcst = base.prepareStatement(sql2); … spcrs.next();` / `catch (Exception e) { }`
- Failure scenario: classic MSSQL injection through the nomenclature name; no row → `spcrs.getInt` throws after the first `next()` was ignored → `base` (MSSQL) leaked; the servlet's `catch (Exception)` returns an empty 200 so the client sees "no МСК" for every failure.
- Proposed fix:
```java
try (Connection base = Connect.getConnection("MSSql");
     PreparedStatement st = base.prepareStatement("SELECT мскРеал FROM МСК WHERE КодНоменклатуры=(SELECT TOP 1 номенклатура FROM Номенклатура WHERE наименование=?) Order by мскРеал")) {
    st.setString(1, spc); try (ResultSet rs = st.executeQuery()) { while (rs.next()) msk.addElement(rs.getString(1)); }
} catch (SQLException ex) { System.err.println("Error get msk RQ: " + ex); }
```

### F-C-23 [LOW] [CONFIRMED] `getServerData`: 12-hour clock in "date-time" formats
- Where: `src/java/servlets/service/getServerData.java:23` (`yyMMddhhmmss`), `:45` (`dd.MM.yy hh:mm:ss`) — served to clients by `/getServerDate`, `/getServerDateTime`
- Category: logic
- Evidence: `new SimpleDateFormat("yyMMddhhmmss")` — `hh` is 1–12 hour without AM/PM.
- Failure scenario: 13:05:07 yields `261231010507` (verified) — identical to 01:05:07; stamps used as unique names/ordering collide, the date-time string shown to operators is ambiguous by 12 h.
- Proposed fix: `new SimpleDateFormat("yyMMddHHmmss")` and `new SimpleDateFormat("dd.MM.yy HH:mm:ss")` (check the client accepts 24 h; the same `hh` pattern is in `Admin.Servers.ServerDate.get()/getDateStamp()/getTime()`).

### F-C-24 [LOW] [CONFIRMED] `SplitString`, `DataConverter`: silent wrong results at the edges
- Where: `src/java/servlets/service/SplitString.java:20-33` (multi-char `symbol` never matches: compared with `substring(i,i+1)`, verified `split("a::b::c","::")` → one element); `DataConverter.java:46-62` (`CreateSerNum("N",-1)` → `N000-1`, verified); `:20-36` (`ChangeHashMapToVectorDB` emits values in `HashMap` order, not in the requested column order; nulls kept); `:37-45` (`getVectorSingle` → `ArrayIndexOutOfBounds` on short rows)
- Category: logic
- Proposed fix: `String.split(Pattern.quote(symbol), -1)` with a null check; `CreateSerNum` = `Ser + String.format("%04d", N)` after `if (N < 0 || N > 9999) throw new IllegalArgumentException("N=" + N)`; `ChangeHashMapToVectorDB` → pass the key order as a parameter.

### F-C-25 [LOW] [CONFIRMED] `ConnectAccess.ConnectAccessFile`: swallowed `ClassNotFoundException`, whole MDB in memory, unchecked path
- Where: `src/java/servlets/service/Connect/ConnectAccess.java:20-33`
- Category: robustness / performance
- Evidence: `catch (ClassNotFoundException ex) { }` then `DriverManager.getConnection("jdbc:ucanaccess://"+path+"//"+filename+";memory=true")`.
- Failure scenario: driver missing → misleading "No suitable driver" instead of the real cause; `memory=true` copies the `.mdb` into RAM on every open (HSQLDB/`memory=true`) — a large file is OOM/latency; `path`/`filename` from the sync job (`WriteDataFiles.java:409`) are concatenated unchecked (`;` in a name changes options).
- Proposed fix: `if (!path.endsWith("/") && !path.endsWith("\\")) path += "/"; … ";memory=false"` and log the `ClassNotFoundException`.

### F-C-26 [LOW] [CONFIRMED] Utility/test servlets deployed in production: `test_logger`, `test`, `CheckUserEKey` stub, `WebAuthCheckTest` in `src/java`
- Where: `src/java/servlets/service/test/test_logger.java:42-53` (deserializes any string, `System.out.println(echo)` → log injection); `Servlet/Ajax/test.java:35-48` (unauthenticated `ApplicationTest` → `ErrorMail` on miss); `src/java/servlets/Login/Servlets/CheckUserEKey.java:30-45` (hello page); `src/java/servlets/WebAuth/Servlets/WebAuthCheckTest.java:18,85` (`main` + `System.exit`, compiled into WEB-INF/classes with the application); `test/servlets/service/LogErrorAsyncTest.java:95`, `SelectColumnsTest.java:107` (`System.exit` in classes named `*Test` under `test/`)
- Category: security / robustness
- Failure scenario: `/test_logger` is an unauthenticated stdout writer; `WebAuthCheckTest` is harmless as long as nobody calls `main`, but `System.exit` in a `*Test` class kills the surefire/Ant fork if a runner picks it up; `Registration` has no `doGet` → GET `/Registration` → 405.
- Proposed fix: remove `test`, `test_logger`, `CheckUserEKey` mappings (and classes) from `web.xml`/`src`; move `WebAuthCheckTest` under `test/` and drop `System.exit` (throw an `AssertionError` instead) in the three `main`-based tests.

### F-C-27 [LOW] [CONFIRMED] `SaveTable` answers "OK" when nothing was saved; `Delete` always answers `false`
- Where: `src/java/servlets/service/Servlet/Ajax/SaveTable.java:47-50,67-71`; `src/java/servlets/service/Servlet/Ajax/Delete.java:48,72` + `SaveIntoBase.java:376-393`
- Category: logic
- Evidence: `Save(echo); … oos.writeObject("OK");` with `catch (SQLException ex) { log }` inside `Save`; `delete(HashMap)` returns a `boolean s` that is never set to `true`.
- Failure scenario: the client believes the data were saved (sync of results silently lost) / a successful `delete` is reported as failure (the `Delete` servlet uses `delete(id,value)` which is fine, but any caller of `delete(HashMap)` gets `false`).
- Proposed fix: `Save` returns `boolean` and the servlet writes `"OK"` or `"ERROR: " + ex`; `delete(HashMap)`: `s = st.executeUpdate(sql) > 0`.

### F-C-28 [LOW] [SUSPECTED] Screenshot file names: only `/` is stripped on non-Windows, Windows device names, files in the docroot vanish on redeploy
- Where: `src/java/servlets/service/W2200Status.java:366-376` (`new File(fileName).getName()`), `:359-382`
- Category: security / robustness
- Evidence: `String safeName = new File(fileName).getName(); File out = new File(folder, safeName);`
- Failure scenario: on Linux `new File("..\\..\\x.png").getName()` keeps the backslashes (verified on this host; the production server is Windows where it is stripped) — the code is not portable to a Linux Tomcat. Names like `CON.png`/`NUL` open a device, `name.png:ads` writes an NTFS alternate stream; each failure triggers `ErrorMail`. Files written under `getRealPath("/")` are deleted by Tomcat when the app is redeployed.
- Proposed fix: `String safeName = fileName.replaceAll("[^0-9A-Za-z_.-]", "_"); if (safeName.startsWith(".")) safeName = "w" + safeName;` and resolve the output dir outside the docroot (or exclude `W2200_screens/` from deployment deletion).

### F-C-29 [LOW] [CONFIRMED] `GetElementsArray.listNew`: copy-paste asymmetry and empty catch
- Where: `src/java/servlets/service/GetElementsArray.java:731-780`
- Category: logic
- Evidence: `case 2: if (dbtemp.get(index.get(0)…).equals(intemp.get(index1.get(0)…)) & …)` vs cases 1 and 3 that use `index` for both sides; `catch (SQLException ex) { }` at 776-778; `te[0]` for an empty `usl`.
- Failure scenario: with two keys the comparison silently uses `index1` (ignored for 1 and 3 keys); `dbtemp.get(...)` is `null` for NULL columns → NPE; `&` evaluates `index1.get(1)` even when the first comparison is false.
- Proposed fix: use `index` for the DB side and `index1` (defaulting to `index`) for `all` in **all** cases, `String.valueOf` for both sides, `&&`, log the `SQLException`.

### F-C-30 [LOW] [CONFIRMED] `ReadTableDistinct` NPE on a NULL value; `GetElementByID.get(HashMap, …)` / `Servers.ApplicationTest` NPE when nothing is found
- Where: `src/java/servlets/service/GetElementsArray.java:365` (`temp.get(0).toString()` — NULL column → NPE, uncaught in `ReadTableDistinct`); `src/java/servlets/service/Servers.java:38-39` (`status.equals("1")` on `null`)
- Category: logic
- Proposed fix: `String s = temp.get(0) == null ? "" : temp.get(0).toString(); if (s.length() > 0) data.addElement(s);` and `test = "1".equals(status);`.

## Sweeps

### S1 — static non-final / mutable fields (who writes, which thread, synchronized?)
| Where | Field | Written by (thread) | Synchronised? | Read by | Verdict |
|---|---|---|---|---|---|
| `servlets/service/AlertSender.java:66-72` | `enabled`(volatile), `host`, `port`, `token`, `loaded`, `lastAttempt` | `loadFromDB`/`loadFromFile`/`ensureLoaded`/`reload` — first HTTP thread (Log_Servlet, UploadScreenShot) under `LOCK` | writes: yes (`synchronized (LOCK)`); `host/port/token/loaded/lastAttempt` are not volatile | `postPsi` on the daemon thread **outside** `LOCK` (safe only thanks to `Thread.start()` happens-before); `settings()` unsynchronised | MED (refresh never happens after success — F-C-16) |
| `AlertSender.java:78-79` | `testMode`, `lastTestRequest` (volatile) | unit tests | n/a | — | test-only; must stay package-private |
| `servlets/service/W2200Status.java:93-94` | `LAST_STATUS` (ConcurrentHashMap) | HTTP threads (`detectChamberEvent:268`, `loadStatusCache:329`) | atomic ops | HTTP threads | unbounded by client `ID` (F-C-14) |
| `W2200Status.java:96` | `statusCacheLoaded` volatile, DCL on `LAST_STATUS` (300-339) | HTTP threads | yes | — | OK |
| `W2200Status.java:113` | `WEBAPP_ROOT` volatile | `UploadScreenShot.init` once | n/a | HTTP threads | OK |
| `servlets/service/LogError.java:59` | `MAIL_QUEUE` (static final executor, unbounded queue, daemon) | lazy, first `ErrorMail` | thread-safe executor | — | never shut down (F-C-15) |
| `LogError.java:70-71` | `lastMailMessage`, `lastMailMs` volatile | HTTP threads, `ErrorMail:162-168` check-then-set | **no** (race) | HTTP threads | MED (F-C-15) |
| `LogError.java:74-79` | `inLogFailure` ThreadLocal | HTTP threads 134-141, reset in `finally` | per-thread | — | harmless, ineffective |
| `servlets/service/Loging.java:28` | `MAIL_QUEUE` (static final executor, daemon) | lazy | — | — | never shut down (F-C-15) |
| `servlets/service/Mail.java:82` | `lastError` volatile | mail threads | — | `getLastError()` | OK (diagnostic) |
| `servlets/service/MailServerConfig.java:42-49` | `dbAvailable`, `loaded`, `lastAttempt` | `get`/`reload`/`loadFromDB` under `LOCK` | yes | `isDbAvailable()` unsynchronised | logic bug (F-C-16) |
| `servlets/Options/NPK2ServerConstants.java:26,41,52` | `MYSQL_Main_Server`, `MYSQL_Control_Server`, `MSSQL_Server` — `public static final HashMap` | static init only (no `put` elsewhere found) | n/a | everyone | mutable by contract (public) — make unmodifiable |
| `NPK2ServerConstants.java:64-65` | `LOG_ERRORS_DB`, `LOG_ERRORS_MAIL` (boolean) | `LogError.java:130` (HTTP thread) | **not volatile** | all threads | MED (F-C-05) |
| `NPK2ServerConstants.java:70-78` | `MAIL_SERVER_IP/PORT/DOMAIN`, `MAIL_SENDER_LOGIN/PASSWORD`, `EMAIL` | `MailServerConfig` under its `LOCK` | **not volatile**, read unsynchronised everywhere (`Loging:88,108`, `LogError:107`, `MailBoxes`, `Mail.sendText`) | all threads | data race (LOW) |
| `NPK2ServerConstants.java:95-96` | `BlockTables`, `SERVER_DIRECTORY` | lazy init by HTTP threads 101-115, 125-140 | **no** | all threads | MED (F-C-19) |
| `servlets/Options/ClassConstants.java:15` | `sync` (HashMap) | HTTP threads via `getSyncStatus` with client ID 17-29 | **no** | HTTP threads | MED (F-C-19) |
| `servlets/service/InstallationStateLog.java`, `ServerCheck.java`, `MailBoxes.java`, `DataConverter`, `SplitString`, `getServerData`, `ConnectAccess`, `Search`, `Servers`, `GetElementByID`, `SaveIntoBase`, `GetElementsArray`, `Loging`(other), servlets of `Ajax/`, `DB/Servlet/`, `Login/`, `WebAuth/` | none (instance state only) | — | — | — | OK |
| context: `Admin/DB/Sync/MSSQL/SyncLotTimer.java:33,39`, `DB_SYNC_SERVER_Timer.java:27` | `ACTIVE`, `STOP_REQUESTED` | HTTP threads + timer threads | each block synchronised, but check and `put` are in different blocks (78-86 vs 113-115) | — | race (F-C-21) |

### S2 — every JDBC connection obtained in the area and whether `close()` is guaranteed on ALL paths
Driver: `Admin.DB.Connect.Connect.getConnection` (new `DriverManager` connection, `connectTimeout=15000`, `socketTimeout=180000`). "Success only" = closed after the last statement, not in `finally`.
| # | Where | Resource | Closed on success? | Closed on exception? | Verdict |
|---|---|---|---|---|---|
| 1 | `GetElementsArray.java:118` `GetElementsCount(HashMap)` | conn, Statement, ResultSet | **never** | never | LEAK every call (`ReadCount`) |
| 2 | `GetElementsArray.java:277-298` `GetElementsVector(…,base,…)` | st (+rs) | yes | no | LEAK on SQLException; also closes the caller's `base` |
| 3 | `GetElementsArray.java:304-306,326-333,377,506` (Vector/GetElements/GetDistinct/GetList overloads) | conn | only in 306/333 (success); `:377`, `:506` never | no | LEAK (GetList every call) |
| 4 | `GetElementsArray.java:396-501` `GetElementsHashMap(…,base,…)` | st | yes (try-with-resources 480) | yes | OK (connection is the caller's) |
| 5 | `GetElementsArray.java:518-551` `GetTable`, `:554-577` `GetColumnNames()`, `:664-666,686-689,694-697,706-709,715-718` | conn+st | yes | no | LEAK on SQLException |
| 6 | `GetElementsArray.java:615-655` `GetColumnNames(Connection,…)` | st | no; `base.close()` inside (closes caller's) | no | LEAK + wrong owner + empty catch |
| 7 | `GetElementByID.java:42-57,62-100,136-153,190-225,232-277` | conn+st(+rs) | yes | no | LEAK on SQLException |
| 8 | `GetElementByID.java:107-123` `getFile` | st never; conn success only | no | LEAK |
| 9 | `SaveIntoBase.java:84-120,163-171,190-252,264-291,308-334,338-360,365-373,378-391,408-411,486-501,505-511,515-544` | conn+st | yes | no | LEAK on SQLException |
| 10 | `SaveIntoBase.java:442-459` `DeleteAll`, `:461-479` `Trancate` | conn+st | **never** | never | LEAK every call (sync engine) |
| 11 | `SaveIntoBase.java:73` `InsertList` | conn | never | never | LEAK (dead code) |
| 12 | `SaveIntoBase.java:294-305` `insert(Data,File,Field)` | FileInputStream | yes | no (`insert` throws → stream stays open) | LEAK |
| 13 | `Search.java:205-264` `SearchByN` | conn + st per item | yes | no (NPE/NumberFormatException/StringIndexOutOfBounds) | LEAK |
| 14 | `Loging.java:49-53` `Log`, `LogError.java:123-127` `ErrorLog(HashMap)` | conn+st | yes | no | LEAK (F-C-05) |
| 15 | `Loging.java:148-164` `LOG_ALL` → `Admin.DB.Write.SaveIntoBase.insert` | try-with-resources | yes | yes | OK |
| 16 | `InstallationStateLog.java:46-67` `ensureTable`, `:122-128` insert | try/finally | yes | yes | OK |
| 17 | `InstallationStateLog.java:164` `isLastStop` → `GetElementsHashMapDesc` | via #5 | yes | no | LEAK on failure |
| 18 | `W2200Status.java:431-456` `storeLastScreen`, `:482-504` `findScreenBytes` | try/finally | yes | yes | OK |
| 19 | `W2200Status.java:211,392` `SaveIntoBase.insert`, `:314` `GetElementsHashMapDesc` | via #9/#5 | yes | no | LEAK on failure |
| 20 | `AlertSender.java:742-782`, `MailServerConfig.java:111-120`, `ReadList.java:75`, `UserClass.java:156,183`, `Servers.java:62,99`, `NPK2ServerConstants.java:131` | `Admin.DB.Read.GetArray` 4-arg | try-with-resources | yes | OK |
| 21 | `UserClass.java:37,274,288,301`, `Servers.java:33,184,217,246`, `ServerCheck.java:93-103,488-491`, `ReadTable.java:71`, `ReadElement.java:71`, `ReadTableDistinct.java:66`, `Delete.java:72`, `SaveTable.java:68`, `Log_Servlet`→`Loging.Log`, `ErrorLog_Servlet`→`LogError.ErrorLog` | via #5/#7/#9/#14 | yes | no | LEAK on failure |
| 22 | `ReadCount.java:68` | via #1 | never | never | LEAK every call |
| 23 | `ServerCheck.java:341-355` `DriverManager.getConnection` | try/finally | yes | yes | OK |
| 24 | `WebAuthCheck.java:104-116` | try/finally | yes | yes | OK |
| 25 | `GetMskRQ.java (Login pkg):63-81` | conn+2 statements | yes | no | LEAK |
| 26 | `LogError.ErrorLog(String)/ErrorMail(String)`, `Servers.Error()` → `Admin.Servers.Servers.getServerID/getIPLocal` | Admin `GetArray` (TWR) | yes | yes | OK, but +1–2 connections and reverse DNS per log line (F-C-18) |
Summary: 6 code paths never close (#1, #3 for `:377`/`:506`, #10, #11, #22 as #1), ~15 close only on success; per request `UploadScreenShot` opens up to 4 connections, `LogError.ErrorLog(String)+ErrorMail(String)` up to 5.

### S3 — every thread / timer / executor created
| Where | What | Daemon? | Shut down? | Redeploy | Notes |
|---|---|---|---|---|---|
| `AlertSender.java:103-110,151-158` | `new Thread` per message (`psi-alert-sender`, `psi-alert-msg`) | yes | dies after the POST (≤25 s) | OK | unbounded count, serialised by `SEND_LOCK` (F-C-17) |
| `LogError.java:59-67` | `Executors.newSingleThreadExecutor` (`log-error-mail`) | yes | **never** (no listener, no `shutdown`) | thread holds `LogError` class → classloader leak | unbounded queue (F-C-15) |
| `Loging.java:28-38` | `Executors.newSingleThreadExecutor` (`loging-mail-N`) | yes | never | same | unbounded queue |
| context, started by area servlets: `SyncLotTimer.java:89` (`Executors.newScheduledThreadPool(1)`), `DB_SYNC_SERVER_Timer.java:44` | scheduled pools per table / per slave server | **no** (default factory) | only on `Status=Stop` or `shutdownAll()` (no listener) | survive redeploy as zombies with old classes | F-C-21 |
| `ServerCheck.java`, all `Ajax`/`DB`/`Login` servlets, `WebAuthCheck` | none | — | — | — | no `ServletContextListener`/`HttpSessionListener` exists anywhere in `src/java` |

### S4 — every file / stream I/O and whether it is closed on all paths
| Where | Resource | Closed on success | Closed on exception | Notes |
|---|---|---|---|---|
| `AlertSender.java:814-822` `loadFromFile` | `FileInputStream` (+`InputStreamReader`) | yes (finally) | yes | OK |
| `AlertSender.java:837-852` `saveToFile` | `FileOutputStream` | yes | yes | non-atomic, writes the token in clear |
| `AlertSender.java:546-550` | `OutputStream`/`Writer` to HttpURLConnection | yes | no (only `disconnect()`) | LOW |
| `AlertSender.java:554-558,671-684` | response `InputStream`/`BufferedReader` | yes | no (`catch (Throwable ignore)`) | LOW |
| `MailServerConfig.java:163-176` `loadFromFile` | `FileInputStream` | yes (finally) | yes | `IllegalArgumentException` escapes |
| `MailServerConfig.java:211-224` `saveToFile` | `FileOutputStream` | yes | yes | non-atomic; secret in clear |
| `SaveIntoBase.java:297-299` `insert(Data,File,Field)` | `FileInputStream` | yes | **no** | LEAK when `insert` throws |
| `W2200Status.java:377-382` | `FileOutputStream` screenshot | yes | yes | OK |
| `ServerCheck.java:260-270,386-404` | `Socket` | yes (finally) | yes | OK |
| `ServerCheck.java:286-307,459-482` | `HttpURLConnection` | `disconnect()` in finally | yes | OK |
| all `Ajax`/`Login` servlets (`ObjectInputStream in = …`) | request stream | never | never | container closes it at the end of the request — harmless, inconsistent |
| same servlets (`ObjectOutputStream oos`) | response stream | yes | no | container handles the rest |
| `RegistrationBarCode.java:31-44`, DB servlets (`try (PrintWriter …)`), `WebAuthCheck.java:94-97` | `PrintWriter` | yes | yes (TWR) | OK |
| `Mail.java:289-331` `FileDataSource` attachment | file stream opened by JavaMail | by JavaMail | by JavaMail | OK |
| `ConnectAccess.java` | none (UCanAccess `memory=true` loads the MDB into RAM) | — | — | performance LOW |
| `getServerData`, `DataConverter`, `SplitString`, `Loging`, `LogError`, `InstallationStateLog`, `UserClass`, `NPK2ServerConstants` | none | — | — | — |

### S5 — every SQL concatenation containing request parameters / DB values (quote handling)
| Where | What is concatenated | Source | Escaping | Risk |
|---|---|---|---|---|
| `Admin/DB/Read/GetElementsArray.java:111-130` (`addUslString`) via `UserClass.java:78,84,107,114,156` | `usl` keys and values (login, password, barcode, eKey) | HTTP parameters / serialized body | **none** | HIGH: auth bypass (F-C-01) |
| `GetElementsArray.java:84-103` `GetElementsCount` | `Table`, usl keys/values | `ReadCount` body | none | HIGH (F-C-02) |
| `GetElementsArray.java:140-253` `GetElementsVector` | `Table`, field names (quoted by DB type, not escaped), usl keys/values 195-198, `Sort` 265, `SortWay` 272 | `Search.SearchSimple` / other | none for values | HIGH |
| `GetElementsArray.java:398-479` `GetElementsHashMap` | `selectColumns(Fields)`, `Table`, usl 433/450, `Sort`, `SortWay`, `Begin/Limit` | `ReadTable` body (`USL`, `Fields`, `Sort`) | none | HIGH; `Sort` wrapped in backticks but a backtick inside breaks out |
| `GetElementsArray.java:520,561,565,582-614` | `Table` (`OBJECT_ID('…')`, `SHOW COLUMNS FROM …`), usl | constructor (code) | none | LOW (code-controlled) |
| `GetElementByID.java:46,49,68-91,111,114,138,201,249` | names (`Name`, `IDName`, `Field`), values (`ID`, `Usl_Value`, usl) | `ReadElement`/`ReadTable`-like servlets | none | HIGH |
| `SaveIntoBase.java:90-113` `insert` | keys (backtick-quoted, unescaped), values | `SaveTable`/`W2200Status` | values `\` and `'` escaped (22.12), keys not | MED: backtick in a key |
| `SaveIntoBase.java:142-157` `getInsertString`/`insertMSSQL`, `:198-245` `insertByBlock`, `:311-329`, `:343-355`, `:367`, `:381-388`, `:417-431` | column names and values | `Delete`, `insertByBlock` callers, `update`/`delete` callers | **none** | HIGH/MED |
| `Search.java:212` | `N.substring(0,2)` in `LIKE '%…%'` | serialized input | none | MED (F-C-13) |
| `LogError.java:116-121` | `Type`,`Program_ID`,`Message`,`Date`,`IP` | `ErrorLog_Servlet` body / every error text | none | HIGH (F-C-05) |
| `Loging.java:42-47` | **table name** `LogType` + all values | `Log_Servlet` body | none | HIGH (F-C-05) |
| `GetMskRQ.java (Login):64,70` | `spc` | serialized input | none | LOW (unmapped) |
| `InstallationStateLog.java:111-118` | all values via `esc()` (`''`, control chars) | `Programs` client | yes | OK |
| `W2200Status.java:433-440,483-485` | `PreparedStatement` with `?`, constants only | — | n/a | OK |
| `WebAuthCheck.java:144,254,276-277` | `LIMIT` constant, `?` parameters | — | n/a | OK |
| `ServerCheck.java:101` `usl.put("ID", onlyId)` | digits only (`parseId`) | HTTP parameter | digits | OK |
| `Servers.java:184,223,252` (`Type` constants), `NPK2ServerConstants.java:129` | code constants | — | — | OK |
| `SaveIntoBase.java:444-477,508,517-537` (`DeleteAll`/`Trancate`/`DropTable`/`create`) | `Table` / DDL map from code | code | none | LOW (code-controlled) |

### S6 — every swallowed exception
| Where | What is swallowed | Consequence |
|---|---|---|
| `GetElementsArray.java:656-658` | `SQLException` in `GetColumnNames(Connection, …)` | empty type map returned, connection not closed |
| `GetElementsArray.java:776-778` | `SQLException` in `listNew` | empty result = "all files are new/old" |
| `GetElementByID.java:174-176` (`isNew`), `279-281` (`getData`) | `SQLException` | `false` / empty vector — data "not found" |
| `Search.java:266-271` | `SQLException`, `NumberFormatException` | partial result, remaining items dropped |
| `Loging.java:161-163` | `SQLException` in `LOG_ALL` | sync-log line lost (logged to java.util.logging only) |
| `MailServerConfig.java:148-151,167-169,171-175,215-217,219-223` | `Exception` on DB read; `IOException` on read/write | silent fallback to stale constants / no cache (F-C-16) |
| `AlertSender.java:794-796,831-832,846-847,851,681-682` | diagnostics, config load/store, `readAll` | acceptable (non-critical) but hides why alerts are off |
| `W2200Status.java:333-337,455-456,499-504,553-554,590-591` | cache load, DB close, `findScreenBytes`, dirs | cannot tell "table missing" from "DB down"; each retry of `loadStatusCache` leaks a connection |
| `InstallationStateLog.java:171-173` | any error in `isLastStop` | duplicate `Stop` rows written (acceptable) |
| `ConnectAccess.java:26-28` | `ClassNotFoundException` | later "No suitable driver" |
| `UserClass.java:291-296` | `Exception` in `saveUser` → "Cannot connect to database server" | wrong cause for validation/SQL errors |
| `NPK2ServerConstants.java:133-135` | `SQLException` | empty `BlockTables` cached forever (F-C-19) |
| all `Ajax` servlets `catch (IOException e) { }` (+`ClassNotFoundException`): `ActiveServer:50`, `Delete:55`, `ErrorLog_Servlet:77`, `ListServers:51`, `Log_Servlet:73`, `ReadCount:51`, `ReadElement:54`, `ReadList:54`, `ReadTable:54`, `ReadTableDistinct:51`, `SaveTable:54`, `TestServer:51`, `UploadScreenShot:66`, `getServerDate:44`, `getServerDateTime:45`, `test:50`, `test_logger:55,62`; `CheckUser_Post:71`, `GetLogin:94`, `GetUserLogin:52`, `Get_UserRole:52`, `ListUserPost:94` | network/parse errors | empty 200 response; RuntimeExceptions (NPE) not caught → 500 with stack trace (no `error-page` in web.xml) |
| `GetMskRQ.java (Login):137-139` `catch (Exception e) { }` | everything | empty vector |
| `Mail.java:349-352` | `RuntimeException` of `ErrorLog` | logged — OK |
| `SaveTable.java:69-71`, `Delete.java:73-75`, `ReadTable.java:73-75`, … | `SQLException` → java.util.logging only | client gets `"OK"` / empty data |
| `DB_MSSQL_SYNC_STOP.java:67-69`, `DB_mySQL_SYNC_STOP.java:72-74` | `SQLException` → logged | page ends before "Выполнена", `shutdownAll()` skipped |

### S7 — externally bounded loops (result sets / collections / network)
| Where | Bounded by | Limit | Risk |
|---|---|---|---|
| `GetElementsArray.java:288-296,491-498,543-548,571-574` (`while (rs.next())`), `GetTable()` | result set | none when `Limit==0` (ReadTable, GetTable, psiInstallationsData.jsp 4× per page) | whole table (with `Select *` BLOBs) in heap → OOM |
| `GetElementsArray.java:192-203,415-456` | `usl.size()` (client HashMap) | none | huge SQL string (LOW) |
| `GetElementByID.java:259-274,213-222` | result set | none | `Select *` incl. BLOB per row |
| `Search.java:85-187` (`data` × `resultPSI` × `resultJPsi`), `207-263` (`data` × `rs`) | client Vector, tables | none | N+1+M queries, each a new connection (MED) |
| `W2200Status.java:175-237` `chambers.size()` | client list | **none** | each element → new connection + insert; hostile client = N inserts per request (MED) |
| `W2200Status.java:316-331` `loadStatusCache` | 500 rows | ok | — |
| `WebAuthCheck.java:147-155` | `LIMIT 5000` | ok | users beyond 5000 can never log in (LOW) |
| `AlertSender.java:389-397,677,786-791` | 10 statuses, 4096 chars, ServerList rows | ok | — |
| `ServerCheck.java:135-143,104,156,174` | ServerList rows | sequential | N × up to ~60 s on one request thread (F-C-20) |
| `UploadScreenShot.java:58` (`readObject` of `byte[]`) | body size | **none** | OOM (F-C-09) |
| `LogError.MAIL_QUEUE`, `Loging.MAIL_QUEUE` | none | **unbounded** | heap growth under SMTP outage (F-C-15) |
| `ClassConstants.sync`, `W2200Status.LAST_STATUS` | client IDs | **unbounded** | maps grow forever (F-C-14/19) |
| `SaveIntoBase.java:176-186,210-249` | `Data.size()`, `BlockSize` (callers pass 500) | `BlockSize<=0` → SQL error (no infinite loop) | LOW |
| `ServerCheck.java:511-521` `parseId` | 10 chars | ok | — |
| `Get_DB_Tables_Sync_Status.java:94-153,186-224`, `GET_MSSQL_DB_SYNC_STATUS.java:58-61,134-155` | sync tables / servers | none | HTML size only |

## Testable units (pure, no DB) — candidates for JUnit4
| Unit (signature) | Where | What to assert |
|---|---|---|
| `static String ServerCheck.parseId(String)` | `servlets/service/Servlet/ServerCheck.java:503` (package-private) | `"8"→"8"`, `"08"→"8"`, `null/""/"abc"/"12345678901"→null`, `" 7 "→"7"` (already covered by `ServerCheckTest`) |
| `static String ServerCheck.jsonEsc(String)` (make package-private) | `ServerCheck.java:535` | `"`/`\`/newlines/control chars escaped, `null→"\"\""` |
| `static String AlertSender.serialFrom(Object)`, `translateStatuses(String)`, `isAscii(String)`, `shortMsg(String)`, `jsonField(String,String)`, `jsonEsc(String)` | `AlertSender.java:355-455,615-709` | `"1234@npk2"→"1234"`, `"app@x"→""`; `"Run Finished"→"Установка завершила работу"`, both statuses in one message; `jsonField("{\"ok\":false,\"error\":\"x\\\"y\"}","error")`; escapes `\n` and `"` (most already in `AlertSenderTest`; add the `İ` lowercase-length case) |
| `static boolean sendTestAlert(String,String,String,HashMap)` with `testMode=true` | `AlertSender.java:203` | non-ASCII token → `false`, `request` says "НЕ отправлен", `channel=""`; empty host → false; default port 8085 in the request line |
| `static Properties Mail.buildSmtpProperties(String,String[,String])` | `Mail.java:102-126` | `mail.smtp.port` default `8010`, timeouts 5000/10000, mechanisms string (covered by `MailTest`) |
| `static String Mail.describe(MessagingException)` (make package-private) | `Mail.java:202` | nested `getNextException` joined with `"; "`, empty → class name, no password text |
| `static String MailBoxes.category(String,String)`, `box(boolean,String)` | `MailBoxes.java:97,75` | `"ErrorLog"→"error"`, `"Внимание…"→"warning"` (case-insensitive, incl. `"WARNING"`), otherwise `"log"`; `box(true,"error")=="main_error"`, `box(false,null)=="app_log"`; add a Turkish-locale case (`Locale.setDefault(new Locale("tr"))`) — currently fails |
| `static String WebAuthCheck.normalizeLogin(String)`, `loginKey(String)`, `verifyPassword(String,String)`, `storedType(String)`, `isHex(String)` | `WebAuthCheck.java:299-410` | NBSP collapse, `"Прокофьев Д.В."`==`"ПРОКОФЬЕВ д.в."` key; plaintext, 32/40/64 hex, empty stored → false, pass-the-hash case; `storedType("…")` text; (the H2 `checkOn` suite exists in `WebAuthCheckTest` — move it under `test/` and drop `System.exit`) |
| `static String InstallationStateLog.esc(String)` (make package-private) | `InstallationStateLog.java:177` | `'`→`''`, `\n`/`\u0000`→space, null → `""` |
| `static User UserClass.HashMapToUser(HashMap)`, `HashMap UserToHashMap(User)` | `UserClass.java:198-255` | empty map/`ID==null` → `null`; every mapped field; `AccessLevel="x"` → `NumberFormatException` |
| `static String AddUser.esc(String)` (make static) | `AddUser.java:43` | `<>&"` escaped, null → `""` |
| `static Vector DataConverter.ChangeHashMapToVectorDB(Vector)`, `getVectorSingle(Vector,int)`, `CreateSerNum(String,int)` | `DataConverter.java` | padding `7→N0007`, `99→N0099`, `1000→N1000`, negative → exception (after fix) |
| `static Vector SplitString.split(String[,String])` | `SplitString.java` | `"a,,b"` keeps the empty token, trailing separator, multi-char symbol (after fix) |
| `static String getServerData.getDateStamp()/getDateTimeString()` | `getServerData.java` | inject a fixed `Date` (seam: add `format(Date)` overloads) → 24-hour output after fix |
| `String GetElementsArray.selectColumns(Vector)` (private) and SQL building of `GetElementsVector/GetElementsHashMap` | `GetElementsArray.java:52-479` | already exercised through the proxy-Connection seam in `test/servlets/service/SelectColumnsTest.java`; extend with: `usl` value `"0"` skipped, `Sort` null, `Limit` null (after fix: no NPE), values bound as parameters |
| `boolean LogError.ErrorLog(HashMap)` SQL building | `LogError.java:113` | seam: extract `static String buildInsert(HashMap)` / after fix use a proxy `Connection` that records `PreparedStatement` parameters: apostrophe in `Message` must not disable the flag |
| `static boolean WebAuthCheck.checkOn(Connection,String,String,String)` | `WebAuthCheck.java:125` | H2-based (needs `h2` on the test classpath; `hsqldb` is in `WEB-INF/lib`) |
| `static HashMap Servers.getHostName()/getServerID()` | `Servers.java` | not pure (network + DB) — add seams `lookupServerId(String hostName)` and `pickAddress(Enumeration<NetworkInterface>)`, then test substring/exact matching |
Not pure (DB-bound) and therefore not unit-testable without a proxy seam: `Search.*`, `SaveIntoBase.*`, `GetElementByID.*`, `UserClass.getUser/loginExists/listAllUsers`, `MailServerConfig.get()`, `NPK2ServerConstants.getBlokTables/get_SERVER_DIRECTORY`, `AlertSender.ensureLoaded`.
