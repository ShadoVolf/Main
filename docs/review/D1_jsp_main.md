# Review: D1 — main JSP pages (web/syncData.jsp, sync.jsp, index.jsp, monitor.jsp, DB_SYNC.jsp, psiInstallations*.jsp, w2200*.jsp, registration*.jsp, login.jsp, head.jspf)

Scope read completely: 15 JSP/JSPF files (7046 lines). Backends traced as needed: `Login/User.java`,
`Login/UserClass.java`, `servlets/Login/Servlets/{AddUser,Registration,CheckUser}.java`, both copies of
`GetElementsArray`, `Admin.DB.Write.SaveIntoBase`, `Admin.DB.Connect.Connect`, `Admin.Servers.Servers`,
`Admin.DB.BDService` (resolveTableLocation / TestTable / normalizeServerColumns / registerStructureTableInSqlDbTables),
`Admin.DB.Sync.{SyncLogHub,SyncProgress,DB_Sync}`, `Admin.DB.Sync.MSSQL.SyncLotTimer`, `servlets.service.{Loging,W2200Status}`,
`servlets.{GetPrograms,ListChanges,GetAddressBook}`, `servlets.psijournal.{GetMskByID,GetMachineByID}`.

Runtime facts verified empirically (not guessed): a throwaway Tomcat 8.0.27 instance (the project's runtime) was
started on a free port with three probe JSPs, then stopped and deleted. Results are quoted in F-JSP-14 and F-JSP-10.

## Summary
- **Passwords leave the server.** `psiInstallationsData.jsp` reads the current user's `Password` column (plaintext —
  the pages say so) and returns it in JSON on every 10-second poll; `psiInstallations.jsp` then POSTs it to a URL built
  from a DB column. `login.jsp` links a public servlet (`GetAddressBook`) that dumps every user's `morion_email` and `Email_pass`.
- **Authorization is wrong in three places.** `DB_SYNC.jsp` (and the dead `head.jspf`) check an *application-scoped*
  bean = the last logged-in user, so anonymous visitors get admin pages when an admin is logged in. The GET endpoint
  `syncData.jsp?mode=status_check` runs `BDService.TestTable` for any user with level ≤ 10 (self-registered guests
  included) and that path INSERTs into `sql_db_tables`/`bd_sync_tables`, ALTERs `sql_db_tables`, creates tables on
  slaves and on errors rebuilds them (DROP+RENAME). The login servlet reached from `login.jsp` concatenates
  `user`/`password` into SQL (`Password='' OR '1'='1'` logs in as the first row) — out of my file set, but it is the
  direct backend of my page, so it is reported here.
- **Resource leaks on exception paths**: `index.jsp` (public page) and `monitor.jsp` close JDBC connections only on
  the success path; the `servlets.service.GetElementsArray` copy used by the W2200/PSI polling pages does the same, and
  the W2200 pages poll it every 10–15 s precisely while tables may be missing.
- **Heavy polling**: `sync.jsp` polls three endpoints every 2–5 s; each poll re-resolves table locations with
  `SHOW TABLES` per call (no cache, 6–15 fresh `DriverManager` connections per poll), and `mode=log` does
  `Select *` of 200 log rows including `Detail` (up to 4000 chars each) even when nothing changed. Every
  `sync.jsp` page load and every POST action runs the MySQL write-speed test (`getMYSQLServers()`).
- **Threads per request** in `syncData.jsp` (`start_mysql`, `test_mssql`, `check_columns`, `check_dups`): no
  re-entrancy guard, unnamed daemon threads never tracked; `DB_Sync(true)` only starts replication for a hardcoded
  server name "D-0215".
- **XSS**: `DB_SYNC.jsp` prints log lines and names unescaped; `successRegistration.jsp` and `sync.jsp:297` print
  user names unescaped (self-XSS); `sync.jsp` `esc()` does not escape `'` inside `onclick` JS strings.
- **Encoding** (verified on Tomcat 8.0.27): a form POST without charset is decoded as ISO-8859-1, and
  `Registration`/`CheckUser` never call `setCharacterEncoding`, while `AddUser` stores UTF-8 → Cyrillic passwords can
  never log in. `head.jspf` is dead and its Cyrillic text is irreversibly `?`. `contentType="text/html"` without
  charset is harmless (Jasper appends the `pageEncoding` charset — verified).
- **Console unusable when it is needed most**: every POST action of `syncData.jsp` first runs the server speed test,
  which throws an NPE when one listed server is unreachable → all buttons fail with 500.
- Smaller: comparator returns `NaN` for live log rows, a selector hides the wrong dialog's tabs, `update()` result
  ignored ("saved" for 0 rows), N+1 MSSQL lookups on the public dashboard, thumbnails re-encoded per poll with `no-store`.

Counts: HIGH 5, MED 10, LOW 11 (two of the LOW ones are out-of-area observations).

## Findings (ordered by severity)

### F-JSP-01 [HIGH] [CONFIRMED] Plaintext password of the logged-in user is returned in JSON and auto-POSTed to installation web UIs
- Where: `web/psiInstallationsData.jsp:104-124` (read), `:256-257` (output); `web/psiInstallations.jsp:463-488` (`openWeb`), `:492-501` (click handler), `:356` (`href`).
- Category: security
- Evidence:
  ```jsp
  // psiInstallationsData.jsp:111-122
  GetElementsArray tu = new GetElementsArray("mySql", "пользователи");
  uusl.put("ID", String.valueOf(loginuser.getUserID()));
  ufields.addElement("Password");
  ...
  webPass = nv(u.get("Password"));
  // :256-257
  j.append("\"webLogin\":{\"user\":\"").append(jesc(webUser)).append("\",\"pass\":\"").append(jesc(webPass)).append("\"},");
  ```
  ```js
  // psiInstallations.jsp:481-485
  mk('username', wl.user); mk('password', wl.pass); mk('next', '/'); f.action = base + '/login'; f.submit();
  ```
  Passwords are stored unhashed: `UserClass.findUserHashMap` compares the raw `Password` column, and
  `successRegistration.jsp:113` says "Пароль передаётся и хранится в системе без хеширования".
- Failure scenario: every logged-in user (including self-registered guests, level 8 ≤ 10) polls this endpoint every
  10 s and receives their cleartext password in the response — visible in devtools, in browser/proxy caches, to any
  script injected into the page. The dashboard also POSTs the credentials to `http://<IP>:<port>/login` where
  `<IP>` comes from the DB column `Program_Options_ID.IP`: anyone who can write that column redirects the victim's
  credentials to an arbitrary host (`IP = "10.0.0.5@evil.example/"`).
- Proposed fix (psiInstallationsData.jsp): delete lines 104-124 and 254-257 (`webUser`/`webPass`/`webLogin`).
  (psiInstallations.jsp): delete `openWeb` (463-488) and the listener (492-501); keep the plain link:
  ```js
  h += '<a class="btn webbtn" href="' + esc(i.webUrl) + '" target="_blank" rel="noopener noreferrer">Открыть web установки &#8599;</a>';
  ```
  If password-less entry to the installation UIs is a hard requirement, it must be a server-side, single-use,
  short-lived ticket (random token stored in a table with TTL ≤ 60 s, URL `/login?ticket=…`, invalidated after
  first use) issued to the user's session — never the password. Testable seam: `JsonUtil.jesc` (see Testable units).

### F-JSP-02 [HIGH] [CONFIRMED] `GET syncData.jsp?mode=status_check` performs writes/DDL for non-admin users, is CSRF-able, and has no concurrency guard
- Where: `web/syncData.jsp:504` (auth), `:709-951` (`status_check`), `:759` (`normalizeServerColumns`), `:881-885` (`TestTable` per slave per table); `web/sync.jsp:259-262` (button not disabled for viewers), `:1086-1123` (`openStatusCheck`).
- Category: security / logic
- Evidence:
  ```jsp
  boolean authOk = (loginuser != null && loginuser.getName() != null && loginuser.getAccessLevel() <= 10);   // :504
  boolean admin  = (loginuser.getAccessLevel() <= 1);                                                         // :510 (POST only)
  if (mode.equals("status_check")) { ... db.normalizeServerColumns(control, slaveList); ...                  // :709, :759
      HashMap r1 = db.TestTable(name, slave, mainS, control);                                                  // :883
  ```
  `BDService.TestTable` (1639-1749) calls `registerStructureTableInSqlDbTables` (1858+: `ALTER TABLE sql_db_tables ADD COLUMN BD`,
  `st.insert(row)`, `UPDATE … SET BD='…' WHERE Name='…'` by concatenation), `getTableSyncOptions` (2109-2143:
  `st.insert(result)` into `bd_sync_tables` with `SyncType=FULL`), `bindSlaveServerToFreeSlot` (2015-2028: `st.update`),
  `createSlaveTableFromRegistry` (DDL on the slave), and on any exception `recreateTableFromMain` (DROP+RENAME rebuild
  of the slave table), then `st.update(usl, result)` into `bd_sync_tables`. `normalizeServerColumns` erases
  "extra" `ServerN_*` columns' data. Everything is reached by a plain GET for any level ≤ 10; self-registered
  users get level 8 (`NPK2ServerConstants.USER_DEFAULT_ACCESS_LEVEL="8"`).
- Failure scenario: (a) a guest clicks "Проверка статуса mySQL" — or merely visits any page containing
  `<img src="/syncData.jsp?mode=status_check">` while logged in — the server registers every new structure table in
  `bd_sync_tables` with FULL (so the replication loop starts copying them), binds/erases server columns, creates
  tables on slaves, and on a transient error (read timeout, lock) rebuilds a slave table from the master. (b) Two
  users (or two tabs) trigger it concurrently: both run `TestTable` on the same tables and both may enter
  `recreateTableFromMain`; `SyncProgress` messages interleave. (c) The request runs for minutes on a Tomcat worker
  (the client's 15-minute abort does not stop the server work).
- Proposed fix (syncData.jsp): move the operation under the existing POST/admin gate and add a JVM-wide guard:
  ```jsp
  <%! private static final java.util.concurrent.atomic.AtomicBoolean STATUS_CHECK_RUNNING =
          new java.util.concurrent.atomic.AtomicBoolean(false); %>
  ...
  /* in the POST section, next to the other actions (after the !admin check at :971) */
  if (action.equals("status_check")) {
      if (!STATUS_CHECK_RUNNING.compareAndSet(false, true)) {
          response.setStatus(409);
          out.print("{\"error\":\"Проверка статуса уже выполняется - дождитесь её завершения\"}");
          return;
      }
      try {
          /* existing body of the status_check branch (lines 710-950) */
      } finally {
          STATUS_CHECK_RUNNING.set(false);
      }
      return;
  }
  ```
  and delete the GET branch at 709-951. Client (sync.jsp `openStatusCheck`): `fetch('syncData.jsp', {method:'POST',
  credentials:'same-origin', headers:{'Content-Type':'application/x-www-form-urlencoded; charset=UTF-8'},
  body:'action=status_check'})` plus `if (!ADMIN) { showBanner('…', 'warn'); return; }`, and render the button with
  `<%= syncAdmin ? "" : "disabled" %>` like `btnMyStart`. (Note: `BDService.TestTable` itself should also stop
  doing DDL/INSERT in a "check" — other reviewer's area.)

### F-JSP-03 [HIGH] [CONFIRMED] DB_SYNC.jsp authorizes on an application-scoped bean = the LAST logged-in user
- Where: `web/DB_SYNC.jsp:12-16`, `:238`; `web/head.jspf:8-11`, `:24`.
- Category: security
- Evidence:
  ```jsp
  <jsp:useBean id='loginuser' class='Login.User' scope="application"/>
  <% if(loginuser.getAccessLevel()>1 || loginuser.getName()==null){%> <META http-equiv="refresh" content="0; URL=login.jsp"> <%} %>
  ```
  `CheckUser.service` (`servlets/Login/Servlets/CheckUser.java:34`) does `ctx.setAttribute("loginuser", user)` on every
  login, so the bean is whoever logged in last (any level).
- Failure scenario: an admin logs in → for as long as they are the last login, every anonymous visitor of
  `DB_SYNC.jsp` passes the check and sees the sync logs/menu (and can follow the action links). Conversely, when a
  guest logs in, every admin gets redirected to login from this page. The bean's FIO (`:238`) is printed to all
  visitors unescaped. 10 other pages outside my area use the same pattern (`psi.jsp, psiOld.jsp, psiOld_1.jsp,
  psiChanges.jsp, psi_m_Changes.jsp, nomenklatura.jsp, documents.jsp, search.jsp, SoftDetail.jsp, DB_SYNC_1.jsp`).
- Proposed fix (DB_SYNC.jsp): replace the useBean with the session check used in `sync.jsp:19-22`:
  ```jsp
  <%@page import="Login.User"%>
  <%
     User lu = (User) session.getAttribute("loginuser");
     if (lu == null || lu.getName() == null || lu.getAccessLevel() > 1) { response.sendRedirect("login.jsp"); return; }
  %>
  ```
  and escape names at output: `<%= org.apache.commons.lang.StringEscapeUtils.escapeHtml(String.valueOf(lu.getFName())) %>`
  (commons-lang 2.6 is on the class path). Once the 12 pages are converted, `CheckUser`/`CheckUserBarCode` should
  stop writing the application-scope attribute (other area). `head.jspf` is dead — delete it (F-JSP-19).

### F-JSP-04 [HIGH] [CONFIRMED] Login form posts to a servlet whose query concatenates `user`/`password` → SQL injection / authentication bypass
- Where: `web/login.jsp:197-227` (form `action="Registration"`), `:229` (`RegistrationBarCode`); backend (outside my file set):
  `servlets/Login/Servlets/Registration.java:22` → `CheckUser.java:27` → `Login/UserClass.java:75-81,150-168` → `Admin/DB/Read/GetElementsArray.java:341-357, addUslString 114-131`.
- Category: security
- Evidence:
  ```java
  // CheckUser.java:27
  User user = t.findUser(request.getParameter("user"),request.getParameter("password"));
  // UserClass.java:77-79
  data.put("ID", name); data.put("Password", pass); HashMap user = getUser(data);
  // UserClass.java:156   ArrayList temp=tt.GetArray(usl, null, 0, 0);
  // Admin.DB.Read.GetElementsArray.addUslString:128
  sql.append(uslkey).append(sep1).append(sign).append("'").append(usl.get(uslkey).toString()).append("' and ").append(sep0);
  ```
- Failure scenario: `POST /Registration` with `login=1&user=1&password=' OR '1'='1` builds
  `` WHERE `ID`='1' and `Password`='' OR '1'='1' `` — true for every row; `GetArray(…,0,0)` returns all rows and
  `temp.get(0)` is taken, so the client is logged in as the first user of «пользователи» (typically the
  administrator) with that user's `AccessLevel`. Every page in this review that trusts
  `session.getAttribute("loginuser")` inherits the bypass. Not executed (no DB in the sandbox); the code path is unconditional.
- Proposed fix (backend, `UserClass.getUser`): prepared statement, Java 7:
  ```java
  public HashMap getUser(HashMap data){
      HashMap user = new HashMap();
      Connection base=null; PreparedStatement ps=null; ResultSet rs=null;
      try {
          base = Admin.DB.Connect.Connect.getConnection("mySql");
          StringBuilder sql = new StringBuilder("Select * from `пользователи` where 1=1");
          for (Object k : data.keySet()) sql.append(" and `").append(k.toString()).append("` = ?");
          ps = base.prepareStatement(sql.toString());
          int i=1;
          for (Object k : data.keySet()) ps.setString(i++, data.get(k.toString()).toString());
          rs = ps.executeQuery();
          ResultSetMetaData meta = rs.getMetaData();
          if (rs.next()){
              for (int c=1;c<=meta.getColumnCount();c++) user.put(meta.getColumnLabel(c), rs.getString(c));
          }
      } catch (SQLException ex) {
          Logger.getLogger(UserClass.class.getName()).log(Level.SEVERE, null, ex);
      } finally {
          try { if (rs!=null) rs.close(); } catch (SQLException ignore) {}
          try { if (ps!=null) ps.close(); } catch (SQLException ignore) {}
          try { if (base!=null) base.close(); } catch (SQLException ignore) {}
      }
      return user;
  }
  ```
  The same `addUslString` concatenation backs `GetArray` everywhere (`Admin.DB.Read` copy) and the
  `servlets.service` copy (lines 93/195/433/450/606) — recommend a single escaping helper for the other reviewers:
  ```java
  public static String sqlLit(String v){ return v==null ? "NULL" : "'"+v.replace("\\","\\\\").replace("'","''")+"'"; }
  ```
  (mysql needs `\` escaping too; MSSQL does not — keep per-DB variants.)

### F-JSP-05 [HIGH] [CONFIRMED] Public login page links `GetAddressBook`, an unauthenticated servlet that prints every user's mailbox password
- Where: `web/login.jsp:250-253`; backend (outside my file set) `src/java/servlets/GetAddressBook.java:38-50`.
- Category: security
- Evidence:
  ```jsp
  <a href="GetAddressBook"> … Список адресатов</a>
  ```
  ```java
  // GetAddressBook.java (no session check anywhere)
  GetElementsArray a_Book= new GetElementsArray("mySql","пользователи");
  Fields.addElement("morion_email"); Fields.addElement("Email_pass"); ... out.println("<table border=1 ...>");
  ```
- Failure scenario: an anonymous visitor of `login.jsp` follows the link and receives a table of all logins, names,
  corporate mail addresses and `Email_pass` values.
- Proposed fix: remove the link from `login.jsp` (250-253). In the servlet (other area): require the session
  (`User lu=(User)request.getSession().getAttribute("loginuser"); if (lu==null||lu.getAccessLevel()>1){response.sendError(403);return;}`)
  and never select/output `Email_pass`.

### F-JSP-06 [MED] [CONFIRMED] POST actions of syncData.jsp build WHERE from request parameters (SQL injection / breakage on quotes; admin-only)
- Where: `web/syncData.jsp:1033-1043` (`table`), `:1086-1096` (`table`), `:1151-1158`, `:1202` (`ip`); SQL built in `Admin.DB.Read.GetElementsArray.addUslString:123` and `Admin.DB.Write.SaveIntoBase.update(HashMap,HashMap,Connection):999`.
- Category: security
- Evidence:
  ```jsp
  uslChk.put("Name", tableParam);                     // :1033
  if (tg.GetArray(uslChk, null, 0, 1).isEmpty()) {...}
  HashMap usl = new HashMap(); usl.put("Name", tableParam); ... st.update(usl, data);   // :1040-1043
  ```
  ```java
  // SaveIntoBase.java:999   sql_b.append(" = ").append("'").append(usl.get(uslkey1).toString()).append("'").append(" and ");
  ```
- Failure scenario: `table = "LotRK' OR '1'='1"` passes the existence check (same injected WHERE) and the UPDATE becomes
  `UPDATE synctablesrq SET Timer='…' WHERE Name='LotRK' OR '1'='1'` → every table's timer changes. The same for
  `ip` in `save_mysql_settings` and `Table_Name` in `save_mysql_table`/`force_mysql_sync`. An honest typo containing `'`
  yields an SQL error text to the client. Requires level 0-1 (admin) — hence MED, not HIGH.
- Proposed fix: validate against the rows actually read, then update through the prepared-statement variant
  (`UpdatePR` uses `?` placeholders, lines 803-811):
  ```jsp
  ArrayList all = tg.GetArray(null, null, 0, 0);           // read all names once
  String matched = null;
  for (Object o : all) { String nm = nv(((HashMap) o).get("Name")); if (nm.equals(tableParam)) { matched = nm; break; } }
  if (matched == null) { out.print("{\"ok\":false,\"message\":\"Таблица " + jesc(tableParam) + " не найдена в synctablesrq\"}"); return; }
  SaveIntoBase st = controlWriter("synctablesrq", control);
  HashMap usl = new HashMap(); usl.put("Name", matched);
  HashMap data = new HashMap(); data.put("Timer", String.valueOf(timer));
  if (!st.UpdatePR(usl, data, "control")) { out.print("{\"ok\":false,\"message\":\"synctablesrq: строка не изменена\"}"); return; }
  ```
  Apply the same to `save_mysql_table` (`Table_Name`, schema `"control"`), `force_mysql_sync`, and `save_mysql_settings`
  (`IP` must first be found among `slave_servers_list` rows).

### F-JSP-07 [MED] [CONFIRMED] index.jsp (public) and monitor.jsp leak a JDBC connection on every SQL error
- Where: `web/index.jsp:25-41` (`dashCount`, `getConnection` :28), `:45-67` (`dashYield` :48), `:71-94` (`dashRecentPsi` :74); `web/monitor.jsp:50-71` (`moRows` :53), `:75-91` (`moOne` :78).
- Category: leak
- Evidence:
  ```jsp
  Connection base = Connect.getConnection("mySql");
  ... ResultSet rs = st.executeQuery(sql); ...
  rs.close(); st.close(); base.close();          // only reached on success
  } catch (Exception ignored) { }                // :39 — connection never closed on SQLException
  ```
- Failure scenario: a dropped/renamed table or column, a lock timeout (`socketTimeout` 180 s) or any SQLException on the
  **public** dashboard (6 connections per hit, 2–6 on monitor.jsp) leaks the connection until GC finalization. With a
  steady traffic of hits while the DB is in an error state, MySQL's `max_connections` is reached ("Too many connections")
  and the whole portal goes down. `DriverManager` connections are not pooled (`Connect.getConnection` creates a new one).
- Proposed fix: try/finally (or try-with-resources, Java 7), one connection per page:
  ```jsp
  long dashCount(String sql) {
      Connection base = null;
      try {
          base = Connect.getConnection("mySql");
          if (base == null) return -1;
          Statement st = base.createStatement();
          try {
              ResultSet rs = st.executeQuery(sql);
              try { return rs.next() ? rs.getLong(1) : -1; } finally { rs.close(); }
          } finally { st.close(); }
      } catch (Exception ignored) { return -1; }
      finally { if (base != null) try { base.close(); } catch (Exception ignore) {} }
  }
  ```
  Same shape for `dashYield`, `dashRecentPsi`, `moRows`, `moOne` (or better: a single helper
  `Vector query(String sql, int cols)` and reuse it from both pages — see Testable units). Also close `ResultSet`
  before the loop breaks (currently `rs.next()` exhaustion is relied on).

### F-JSP-08 [MED] [CONFIRMED] The W2200 / PSI pages poll helper methods that leak connections on SQL errors
- Where: `web/psiInstallationsData.jsp:118` (`GetElementsHashMap`), `:137,145,153,161` (`GetTable()`), `:174` (`GetColumnNames`), `:182,205,233` (`GetElementsHashMapDesc`); `web/w2200Data.jsp:96-102`, `:139-155`, `:180-193`; `web/w2200Shot.jsp:75-86`. Helper (outside my file set): `src/java/servlets/service/GetElementsArray.java:517-552` (`GetTable`), `:553-578` (`GetColumnNames`), `:704-720` (`GetElementsHashMap*`).
- Category: leak
- Evidence:
  ```java
  // servlets/service/GetElementsArray.java:704-712
  Connection base=getConnection(DBType);
  Vector result=GetElementsHashMap(usl,Fields,Begin,Limit,base);   // executeQuery may throw
  if (!base.isClosed()){ base.close(); }                           // never reached on SQLException
  ```
  (The `Admin.DB.Read` copy was already fixed with `finally` at 1021-1085; this copy was not.)
- Failure scenario: the pages' own comments say the tables "могут ещё не существовать (миграция не выполнена)" and the
  client polls every 15 s (`w2200.jsp:311`), 30 s (`psiInstallations.jsp:319`) and 10 s (`:503`): with one or both
  W2200 tables missing, each poll leaks 1–2 connections; each tab → 4–8 leaked connections per minute until GC.
  `GetTable()` on `Program_Options_ID`/`Program_Status`/`files`/`ErrorLog`/`Sync_LOG` leaks the same way whenever one
  of those queries fails.
- Proposed fix (helper, other area — same pattern as the Admin copy):
  ```java
  public Vector GetElementsHashMap(HashMap usl ,Vector Fields, Integer Begin,Integer Limit) throws SQLException{
      Connection base=getConnection(DBType);
      try {
          return GetElementsHashMap(usl,Fields,Begin,Limit,base,"ASC");
      } finally {
          try { base.close(); } catch (SQLException ignore) {}
      }
  }
  ```
  and wrap `GetTable()`/`GetColumnNames()` bodies in `try { … } finally { close st, rs, base }`.
  In the pages, nothing must change; optionally prefer `Admin.DB.Read.GetElementsArray` (fixed copy).

### F-JSP-09 [MED] [CONFIRMED] Unescaped output / fragile escaping (XSS)
- Where: `web/DB_SYNC.jsp:238` (FIO of the shared bean), `:306-307`, `:340-341` (`rec.get("log")`); `web/successRegistration.jsp:105-111`; `web/sync.jsp:297`; `web/sync.jsp:611-612` + `esc` `:475-477`; `web/registration.jsp:171,178,192,197,203,208,215,220,226` (values pre-escaped by the servlet — safe today, fragile); `web/head.jspf:24`.
- Category: security
- Evidence:
  ```jsp
  <td><%=rec.get("log").toString()%> </td>                          <!-- DB_SYNC.jsp:307 -->
  <div class="v"><%= user != null && user.getUser() != null ? user.getUser() : "" %></div>   <!-- successRegistration.jsp:105 -->
  <span class="who">пользователь: <%= loginuser.getFName() != null ? loginuser.getFName() : "" %> <%= loginuser.getName() %>…  <!-- sync.jsp:297 -->
  + '<button … onclick="act(\'start_mssql\',\'' + esc(t.name) + '\')" ' + …                  // sync.jsp:611; esc() escapes & < > " only
  ```
  `AddUser` validates length only — `<`, `>`, quotes are allowed in `Name`, `NName`, `FName`.
- Failure scenario: (a) any text that reaches `db_sync_log.log`/`db_mssql_sync_log.log` (e.g. MySQL "Duplicate entry
  '…'" messages that embed replicated values such as a crafted login) is rendered as HTML to the admin in
  `DB_SYNC.jsp` — stored XSS (exact triggering row depends on data: SUSPECTED exploitation, CONFIRMED unescaped
  sink). (b) `AddUser` stores HTML in `NName`/`FName`; `successRegistration.jsp` and `sync.jsp:297` render it raw —
  self-XSS today; it becomes cross-user as soon as any page prints another user's name raw (the shared-bean pages
  do, F-JSP-03). (c) `esc()` leaves `'` and `\` unescaped, so a name with `'` breaks the inline `onclick` JS
  string (`Lot'RK` → SyntaxError, button dead; a hostile name → `');alert(1);//` executes on click).
- Proposed fix: escape at every sink with the same helper (commons-lang is available):
  `<%= org.apache.commons.lang.StringEscapeUtils.escapeHtml(String.valueOf(rec.get("log"))) %>` (same for `time`, FIO);
  in `successRegistration.jsp` and `sync.jsp:297` wrap every getter in `escapeHtml`. In `sync.jsp` replace the
  inline `onclick` with delegation:
  ```js
  th += '<tr data-tname="' + esc(t.name) + '">' … '<button class="btn sm run" data-act="start_mssql" data-tname="' + esc(t.name) + '"' + (ADMIN ? '' : ' disabled') + '>Запустить</button>'
  ```
  ```js
  document.getElementById('tableBox').addEventListener('click', function (e) {
      var b = e.target.closest('button[data-act]'); if (!b || b.disabled) return;
      act(b.getAttribute('data-act'), b.getAttribute('data-tname'));
  });
  ```
  and extend `esc` with `.replace(/'/g,'&#39;')`. For `registration.jsp`: keep escaping in exactly one place —
  escape in the JSP (`<%= rEsc(fUser) %>`) and drop the `esc()` calls in `AddUser.back` (otherwise `&amp;` in an input is
  double-escaped on re-display).

### F-JSP-10 [MED] [CONFIRMED] Thumbnails are re-encoded on every request with `no-store`, clients re-request them every 10–15 s; error path writes to `out` after `getOutputStream()` (verified 500)
- Where: `web/w2200Shot.jsp:36`, `:109` (`Cache-Control: no-store`), `:119-149` (thumb from BLOB), `:139-147` (`out.print` after `getOutputStream()`), `:183-209`; `web/w2200.jsp:242-254` (`innerHTML` re-render every 15 s, `:311`), `web/psiInstallations.jsp:297-301`, `:319`, `:381-383`.
- Category: performance / logic
- Evidence:
  ```jsp
  response.setHeader("Cache-Control", "no-store");                  // :109
  BufferedImage src = ImageIO.read(new ByteArrayInputStream(pngBytes));   // :122 — decode of a full-screen PNG
  ... ImageIO.write(dst, "png", os);                                 // :141 — re-encode per request
  } catch (Throwable t) { response.setStatus(500); … out.print("thumbnail error: " + t); }   // :143-147
  ```
- Failure scenario: each open tab rebuilds the gallery markup every 10–15 s → new `<img>` nodes → because of `no-store`
  the browser re-downloads up to 12 thumbnails (w2200) + 1 per card (psi) → each request loads the MEDIUMBLOB
  (`findScreenBytes`), decodes and rescales the screenshot, encodes PNG — N × CPU + BLOB traffic per 15 s per tab.
  If `ImageIO.write` throws after the output stream was obtained (e.g. `ClientAbortException` when the browser
  cancels the image during a re-render), `out.print` triggers "getOutputStream() has already been called" →
  Tomcat error report instead of the message (reproduced on Tomcat 8.0.27: HTTP 500).
- Proposed fix (w2200Shot.jsp): keep the stream for the error path and allow private browser caching:
  ```jsp
  response.setHeader("Cache-Control", "private, max-age=60");     // :109 — browsers may reuse for 60 s
  ...
  OutputStream os = response.getOutputStream();                   // obtained once, before the try
  try {
      BufferedImage src = ImageIO.read(new ByteArrayInputStream(pngBytes));
      if (src == null) { response.setStatus(404); os.write("screenshot not decodable".getBytes("UTF-8")); return; }
      ...
      ImageIO.write(dst, "png", os);
      os.flush();
  } catch (Throwable t) {
      try { os.write(("thumbnail error: " + t).getBytes("UTF-8")); os.flush(); } catch (Throwable ignore) {}
  }
  ```
  Client (w2200.jsp `render`, psiInstallations.jsp `cardHtml`/`w2200Html`): do not rebuild `innerHTML` when the list
  of screen IDs is unchanged — e.g. `var sig = d.screens.map(function(s){return s.id;}).join(','); if (sig === lastSig) { /* skip gallery */ }`.
  A server-side thumbnail cache (disk file per screen ID) removes the re-encode entirely.

### F-JSP-11 [MED] [CONFIRMED] sync.jsp polling cost: per-call `SHOW TABLES` resolution, `Select *` with `Detail` on every poll, speed test on every page load/POST
- Where: `web/syncData.jsp:162-180` (`controlReader/controlWriter` → `BDService.resolveTableLocation`), `:397-404` (`controlServerLight`), `:205-238` (`appendLog`, `GetArray(usl,null,0,limit)` :212, `cut(…,4000)` :230), `:445-498` (`compareLotsJson`, full tables :455-456), `:661` and `:977` (`new Servers().getMYSQLServers()`); `web/sync.jsp:554`, `:629`, `:747`, `:1329-1335`.
- Category: performance
- Evidence:
  ```java
  // BDService.searchTableOnServer:117-121 — a new connection + SHOW TABLES on EVERY call, no cache
  Connection base=Connect.getConnection("mySql", server); … ResultSet rs=st.executeQuery("SHOW TABLES");
  public static HashMap getControlServerLight(){ … listServers + hasControlTables(master/Control) }   // 3-4 more SHOW TABLES
  ```
  `appendLog` reads `Select * … LIMIT 100` for both log tables every 2 s per tab and only afterwards cuts `Detail` to
  4000 chars; `mode=status` resolves three tables + `buildMysqlSummary` resolves `slave_servers_list` again.
  `sync.jsp:1335` calls `loadServers()` on page load, and `syncData.jsp:977` runs `getMYSQLServers()` (write test on
  every server: `CREATE TABLE IF NOT EXISTS test` + two UPDATEs) before **every** POST action, including `clear_log`.
- Failure scenario: per open console tab per 5 s: `mode=status` ≈ 11–13 new MySQL connections (each with
  `Class.forName().newInstance()`), `mode=log` ≈ 6–8 per 2 s, plus up to ~800 KB of JSON when `Detail` columns are
  large (the JSP's own comment warns of "мегабайты"), re-sent although nothing changed. `mode=compare` loads the
  whole `LotRK` table from both MySQL and MSSQL into memory on each click. 5 tabs ≈ 40 connections/s of pure
  overhead on the control server.
- Proposed fix:
  1. Select only the needed columns and drop `Detail` from the poll (serve it on demand):
     ```jsp
     ArrayList log = t.GetArray(usl, java.util.Arrays.asList("ID", "time", "log"), 0, limit);   // :212
     ```
     plus a new `mode=detail&table=db_sync_log&ID=…` that returns `Detail` of one row; client fetches it when the user
     expands "подробности".
  2. Only newer rows: send `lastId` from the client (`&my=<lastId.my>&ms=<lastId.ms>`) and in `appendLog` skip
     `id <= Math.max(afterId, lastId)` — on first load (`lastId==0`) keep the current LIMIT.
  3. Cache table locations in the JSP (or in `BDService`, better) for 60 s:
     ```jsp
     <%! private static final HashMap LOC_CACHE = new HashMap();
         private static BDService.TableLocation locate(String wanted, HashMap control) {
             String key = (control == null ? "" : String.valueOf(control.get("IP"))) + "|" + wanted.toLowerCase();
             long now = System.currentTimeMillis();
             synchronized (LOC_CACHE) {
                 Object[] c = (Object[]) LOC_CACHE.get(key);
                 if (c != null && now - ((Long) c[1]).longValue() < 60000L) return (BDService.TableLocation) c[0];
             }
             BDService.TableLocation loc = BDService.resolveTableLocation(wanted, control, new StringBuilder());
             if (loc != null) synchronized (LOC_CACHE) { LOC_CACHE.put(key, new Object[]{loc, Long.valueOf(now)}); }
             return loc;
         } %>
     ```
     and use it in `controlReader`/`controlWriter`; invalidate (clear) on any SQLException.
  4. Replace `new Servers().getMYSQLServers()` at `syncData.jsp:977` with `Servers.listServers("mySql")` +
     `Servers.getControlServerLight()` (as `mode=status` already does), and delete `loadServers()` from the startup
     block in `sync.jsp` (keep it on the button only — the UI hint already says so at `:302`).

### F-JSP-12 [MED] [CONFIRMED] Threads started per request without re-entrancy guard, name, or lifecycle; `start_mysql` replication only for a hardcoded server
- Where: `web/syncData.jsp:1218-1226` (`start_mysql`), `:1340-1391` (`test_mssql`), `:1419-1441` (`check_columns`), `:1454-1495` (`check_dups`); backend `Admin/DB/Sync/DB_Sync.java:178-300` (`:272` hardcoded `"D-0215"`), `:270-276`.
- Category: hang / thread-safety
- Evidence:
  ```jsp
  Thread th = new Thread(new DB_Sync(true)); th.setDaemon(true); th.start();     // :1219-1221
  out.print("{\"ok\":true,\"message\":\"Проверка и синхронизация mySQL запущены в фоне …"});   // returns at once
  ```
  `DB_Sync.run()` has no running flag; the UI only disables the buttons until the HTTP response (sync.jsp `busy()`),
  so a second click a second later starts a second full check.
- Failure scenario: two `DB_Sync` threads (or two `test_mssql` scans) run concurrently: both do `test_server` writes
  and `CreateTableIfNotExist`, both call `TestTable` on every table and both call `DB_SYNC_SERVER_Timer.RunTimer`
  for "D-0215" → duplicated replication passes and interleaved progress. The threads are unnamed daemon threads,
  never tracked or stopped on redeploy; a thread mid-run pins the old webapp class loader until it ends
  (`start_mssql` additionally relies on `SyncLotTimer.ACTIVE`, which is filled after the scheduler is created —
  `SyncLotTimer.java:89-115`, a check-then-act race; other area). Separately, "Запустить проверку и синхронизацию"
  starts replication only when the slave's `Name`/`IP` equals the literal `"D-0215"` — on any other deployment the
  button is a silent no-op after the check.
- Proposed fix: one JVM-wide flag per background action, named threads, flag cleared in `finally`:
  ```jsp
  <%! private static final java.util.concurrent.atomic.AtomicBoolean MYSQL_SYNC_RUNNING =
          new java.util.concurrent.atomic.AtomicBoolean(false); %>
  if (action.equals("start_mysql")) {
      if (!MYSQL_SYNC_RUNNING.compareAndSet(false, true)) {
          out.print("{\"ok\":false,\"message\":\"Проверка и синхронизация mySQL уже выполняется\"}"); return;
      }
      final String whoF = who;
      Thread th = new Thread(new Runnable() { public void run() {
          try { new DB_Sync(true).run(); } finally { MYSQL_SYNC_RUNNING.set(false); }
      } }, "db-sync-manual-" + whoF);
      th.setDaemon(true); th.start(); …
  ```
  (and drop the daemon flag if the work must survive container shutdown — or keep daemon + a context listener that
  waits for the flags). Repeat with `MSSQL_TEST_RUNNING`, `CHECK_COLUMNS_RUNNING`, `CHECK_DUPS_RUNNING` for the
  three other actions. In `DB_Sync.run` (other area) the hardcoded `"D-0215"` must become a configuration
  flag per slave row.

### F-JSP-13 [MED] [CONFIRMED] Public dashboard does N+1 remote lookups, loads whole tables for one row, and recomputes everything per hit
- Where: `web/index.jsp:98-124` (`dashMskName` → MSSQL `GetMskByID.getMsk` :117), `:126-141` (`dashMachineName` :135), `:206-222` (four `COUNT(*)`, a `SUM` scan, recent rows — six connections), `:227-245` (`GetPrograms.getType()` + `ListChanges.list(pid)` per program), `:538-548` (per-row lookups in the render loop).
- Category: performance / hang (SUSPECTED for the hang part)
- Evidence:
  ```jsp
  for (int i = 0; i < progs.size(); i++) { … Vector lines = lc.list(pid); if (lines.size() > 0) { Vector last = (Vector) lines.get(lines.size() - 1); … } }
  ```
  ```java
  // ListChanges.list: SELECT * from programs_changes where ProgramID='N'   — all rows, to take the last one
  // GetMskByID.getMsk: new GetElementByID("MSSql","МСК").get(ID,"мскРеал","мск") — one MSSQL round trip per numeric row
  ```
  No caching: the page is anonymous, so every hit (crawlers, monitoring, the auto-refresh button) repeats 6 MySQL
  connections, ≤ 5 MSSQL + ≤ 5 MySQL lookups, 1 + N program queries, two full scans of `psi_journal`
  (`COUNT(DISTINCT MSK)`, `SUM(Good),SUM(alln)`).
- Failure scenario: with MSSQL unreachable each of the up-to-5 lookups blocks until the driver's login/socket
  timeout → the public portal start page takes tens of seconds (up to 5×180 s at worst) and Tomcat workers pile up
  on it; with many program types, 1+N queries each loading the full history just for the last row.
- Proposed fix: cache the whole snapshot in application scope for 30 s and fetch the last change with `LIMIT 1`:
  ```jsp
  // in the declaration block
  private static final long DASH_TTL_MS = 30000L;
  HashMap dashSnapshot() {
      HashMap c = (HashMap) application.getAttribute("dash.snapshot");
      long now = System.currentTimeMillis();
      if (c != null && now - ((Long) c.get("__at")).longValue() < DASH_TTL_MS) return c;
      c = new HashMap();
      try { c.put("stActiveMsk", Long.valueOf(dashCount("SELECT COUNT(DISTINCT MSK) FROM psi_journal"))); } catch (Exception ignored) {}
      … /* the other counts, yield, recent rows and the "updates" vector — existing code moved here */
      c.put("__at", Long.valueOf(now));
      application.setAttribute("dash.snapshot", c);
      return c;
  }
  ```
  For "updates": `SELECT Text, Date FROM programs_changes WHERE ProgramID=? ORDER BY ID DESC LIMIT 1` with a
  prepared statement (other area: `ListChanges`), and a single connection for the whole snapshot (F-JSP-07 helper).
  `dashMskName`: skip the MSSQL lookup when it failed recently (remember the failure for 60 s) or batch the ≤5 IDs into one query.

### F-JSP-14 [MED] [CONFIRMED] Login POST is decoded as ISO-8859-1 while registration stores UTF-8 → non-ASCII passwords can never log in; failed login goes to the registration form with no message
- Where: `web/login.jsp:197-227` (form → `Registration`), `:191` (`#err` never filled); backend (other area): `Registration.java:22` reads `getParameter` before any `setCharacterEncoding`, `CheckUser.java:27`; `AddUser.java:81` does call `request.setCharacterEncoding("UTF-8")`.
- Category: logic / encoding
- Evidence (verified on Tomcat 8.0.27 with a probe JSP printing the parameter chars):
  ```
  form POST WITHOUT charset (browser default), value "пароль" in UTF-8 → Ð¿Ð°ÑÐ¾Ð»Ñ  chars: d0 bf d0 b0 d1 80 d0 be d0 bb d1 8c   (ISO-8859-1 decoding)
  same POST with "charset=UTF-8" (fetch() in sync.jsp)                 → пароль  chars: 43f 430 440 43e 43b 44c
  ```
  `web.xml` has no `<request-character-encoding>` and no encoding filter.
- Failure scenario: a user registers with a Cyrillic password (stored correctly in UTF-8 by `AddUser`), then types it
  on `login.jsp`: `CheckUser` compares the ISO-8859-1-decoded string → no match → `forward("/registration.jsp")` —
  the user lands on the registration form with no explanation (the `#err` banner of `login.jsp` is never used).
  `syncData.jsp` POSTs are fine because the JS sets `charset=UTF-8`.
- Proposed fix: an encoding filter in `web.xml` (covers every servlet; other area to apply):
  ```xml
  <filter><filter-name>utf8</filter-name><filter-class>filters.Utf8Filter</filter-class></filter>
  <filter-mapping><filter-name>utf8</filter-name><url-pattern>/*</url-pattern></filter-mapping>
  ```
  ```java
  public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
      req.setCharacterEncoding("UTF-8"); res.setCharacterEncoding("UTF-8"); chain.doFilter(req, res);
  }
  ```
  Minimal in-servlet alternative: `request.setCharacterEncoding("UTF-8");` as the first statement of
  `Registration.doPost` (before the first `getParameter` — setting it later in `CheckUser` has no effect once the
  parameters are parsed). On `login.jsp`, show the error: let `CheckUser` forward to `/login.jsp` with
  `request.setAttribute("loginError","Неверный пароль")` and add `<%= esc(String.valueOf(request.getAttribute("loginError"))) %>` inside `<div class="err" id="err">` plus `class="err show"` when set.

### F-JSP-26 [MED] [CONFIRMED] Every POST action of syncData.jsp first runs `getMYSQLServers()`; with one unreachable server it NPEs and all admin actions fail with 500
- Where: `web/syncData.jsp:977-985` (before every action, including `clear_log`/`stop_mysql`); `:661` (`mode=servers`); `web/DB_SYNC.jsp:295-297`; backend `Admin/Servers/Servers.java:288-291`, `:436-478`.
- Category: logic / robustness
- Evidence:
  ```jsp
  HashMap serv = new Servers().getMYSQLServers();                       // syncData.jsp:977 — throws when any tested server is down
  HashMap mainH = (HashMap) serv.get("Main"); … if (mainH == null || ctrlH == null) { … }
  ```
  ```java
  // Servers.java:449-453 / :473-475
  if (ReadStr!=null) { result.put("Read", ml); } else { result.put("Read", "Error"); }
  } catch (SQLException ex) { Logger…log(SEVERE…); }       // "Read"/"Write" never put
  // Servers.java:289
  result.put("ReadTime",speed.get("Read").toString());      // NullPointerException
  ```
  `GetElementByID.get` throws as soon as the TCP connect/read to the listed server fails (`connectTimeout` 15 s,
  `socketTimeout` 180 s per server) — and `test_server` runs for Master, every Slave and Control.
- Failure scenario: a slave marked `Online=1` in `ServerList` is powered off / rebooting (exactly the situation in which
  the admin opens the console): the first `getMYSQLServers()` blocks for up to 15 s (×servers), then throws NPE →
  Jasper's HTML error page → `act()` in sync.jsp shows "Ошибка запроса: SyntaxError: Unexpected token '<'" for
  **every** button (start, stop, clear log, settings), and `mode=servers`/`DB_SYNC.jsp` give 500 as well.
  Side note in the same helper (other area): `Test_mySQL_Server` builds `usl1` ("Write") but calls `st.update(usl, data)`
  with the "Read" condition twice (lines 459-472), so the write-test row is never updated.
- Proposed fix (syncData.jsp POST): do not run the speed test at all for actions — the light readers already exist:
  ```jsp
  HashMap mainS  = Admin.Servers.Servers.getMainServerLight();      // exists (Servers.java:302)
  HashMap control = Admin.Servers.Servers.getControlServerLight();  // exists (Servers.java:339)
  if (mainS == null || control == null) {
      out.print("{\"ok\":false,\"message\":\"Основной или контрольный сервер mySQL не найден (ServerList) - выполнение команды невозможно\"}");
      return;
  }
  ```
  (the `mainS`/`control` HashMaps carry `IP`/`Port`/`Login`/`Password`, which is all `Loging.DB_LOG` needs). In
  `mode=servers` (661-700) and `DB_SYNC.jsp:295` wrap the call in `try { … } catch (RuntimeException e) { out.print("{\"error\":\"…\"}" or a text) }`.
  In `Servers.test_server` (other area) replace `speed.get("Read").toString()` with `String.valueOf(speed.get("Read"))`.

### F-JSP-15 [LOW] [SUSPECTED] monitor.jsp takes a lexicographic MAX of concatenated date parts and slices fixed offsets
- Where: `web/monitor.jsp:170`, `:188` (`MAX(CONCAT(Year,'-',Month,'-',Date))`), `:95-103` (`moFmtDay`), `:107-119` (`moDaysAgo`).
- Category: logic
- Evidence:
  ```jsp
  return ymd.substring(8, 10) + "." + ymd.substring(5, 7) + "." + ymd.substring(2, 4);   // assumes "yyyy-MM-dd"
  if (ymd == null || ymd.length() < 10) { return -1; }                                   // "2026-12-1" (9 chars) → "Нет данных"
  ```
- Failure scenario: the only writer (`CompressFile.java:127-132`) stores `MM`/`dd` strings, so with VARCHAR columns the
  values are padded and the code is correct. If `archive_files.Year/Month/Date` are INT columns (schema not in the
  repository), MySQL returns `2026-1-5`: lexicographic MAX prefers month 9 over December, `moFmtDay` prints `5.1-.26`,
  and on the 1st–9th day of a month every machine shows "Нет данных" instead of "Активна".
- Proposed fix (robust regardless of column type): let MySQL build a DATE:
  ```jsp
  Vector machines = moRows("SELECT `Machine`, COUNT(*), DATE_FORMAT(MAX(STR_TO_DATE(CONCAT(`Year`,'-',`Month`,'-',`Date`),'%Y-%m-%d')),'%Y-%m-%d') FROM archive_files GROUP BY `Machine` ORDER BY 3 DESC", 3);
  ```
  (same for `:170`), and in `moDaysAgo` use a ` SimpleDateFormat("yyyy-M-d")` lenient parse of the first 10 chars instead of the length check.

### F-JSP-16 [LOW] [CONFIRMED] sync.jsp JavaScript defects: NaN comparator, wrong tab selector, no in-flight guard, 401 ignored
- Where: `web/sync.jsp:534-539` (sort), `:975-976` (selector), `:554-565`, `:629-636`, `:747-751`, `:1329-1331` (pollers), `:838` vs `:557` (401).
- Category: logic / performance
- Evidence:
  ```js
  var na = Number(a.replace(/^(my|ms)/, '')), nb = Number(b.replace(/^(my|ms)/, ''));   // live keys are 'myL123' → Number('L123') = NaN
  var tabs = document.querySelectorAll('.settab');                                     // also matches #chkTabAll / #chkTabBad
  ```
- Failure scenario: (a) live-log rows are never ordered by id (comparator returns NaN → order stays arrival order =
  oldest first), while DB rows are newest first — the newest live entries sit at the bottom of the live block.
  (b) Clicking a tab in the "Настройки" dialog removes `active` from the check dialog's tabs (`.settab` is shared
  CSS), so the "Проверка статуса" dialog later shows an empty body until its own tab is clicked again (the reverse
  selector at `:1136` is correctly scoped). (c) `loadLog`/`loadProgress`/`loadStatus`/`openStatusCheck` are fired on
  timers without checking whether the previous request finished: when the control DB is slow (> 2 s), requests pile
  up, each doing the heavy work of F-JSP-11. (d) GET polls ignore `401 unauthorized` (the JSON parses fine) — after
  session expiry the dot stays green and the console silently freezes; only `act()` redirects.
- Proposed fix:
  ```js
  var na = Number(a.replace(/^(my|ms)L?/, '')), nb = Number(b.replace(/^(my|ms)L?/, ''));   // (a)
  var tabs = document.querySelectorAll('#setBox .settab');                                   // (b)
  function loadLog() {                                   // (c)+(d): same shape for loadProgress / loadStatus
      if (loadLog.busy) return;
      loadLog.busy = true;
      fetch('syncData.jsp?mode=log&live_my=' + lastLive.my + '&live_ms=' + lastLive.ms, { credentials: 'same-origin' })
        .then(function (r) { if (r.status === 401) { location.href = 'login.jsp'; throw new Error('401'); } return r.json(); })
        .then(function (d) { /* existing merge code */ })
        .catch(function () { document.getElementById('liveDot').className = 'live off'; })
        .then(function () { loadLog.busy = false; });
  }
  ```

### F-JSP-17 [LOW] [CONFIRMED] status_check JSON gets a leading comma when early rows are skipped
- Where: `web/syncData.jsp:833-837`.
- Evidence: `if (name.length() == 0) continue; if (i > 0) j.append(",");` — comma keyed to the index, not to "is this the first emitted row".
- Failure scenario: the first `bd_sync_tables` row has an empty `Table_Name` and the second is emitted → `"tables":[{,…]` → invalid JSON, the whole check window shows a parse error.
- Proposed fix: `boolean firstRow = true;` … `if (!firstRow) j.append(","); firstRow = false;` right before each emitted object (and the same for the `continue` branches at 850/865).

### F-JSP-18 [LOW] [CONFIRMED] DB_SYNC.jsp: NPE on NULL log time, speed test per view, action links via GET, contradictory charset meta
- Where: `web/DB_SYNC.jsp:18`, `:257-269`, `:294-297`, `:306`, `:340`.
- Category: logic / performance / security
- Evidence: `<%=rec.get("time").toString()%>` (:306, :340); `HashMap Servers=sr.getMYSQLServers();` (:295);
  `<meta http-equiv="Content-Type" content="text/html; charset=windows-1251">` (:18) while the page is UTF-8;
  `<a href="DB_Sync_Start" …>` etc.
- Failure scenario: a NULL `time` → NPE → Tomcat 500 for the admin page; each view performs write tests on all servers;
  the action links are GET requests with side effects (prefetch/CSRF by any page the admin visits — the servlets are
  other area); the meta is ignored because the HTTP header (verified: `text/html;charset=UTF-8`) wins — misleading only.
- Proposed fix: `String.valueOf(rec.get("time"))` (or the escaped helper of F-JSP-09); replace `:294-298` with
  `HashMap Control = Admin.Servers.Servers.getControlServerLight(); if (Control == null) { …message… }`; delete the
  `windows-1251` meta; add `onclick="return confirm('Запустить синхронизацию mySQL?')"` to the action links until they
  become POST servlets.

### F-JSP-19 [LOW] [CONFIRMED] head.jspf is dead, its text is irreversibly corrupted, and it carries the shared-bean hole
- Where: `web/head.jspf:8-11`, `:14`, `:24`, `:32-33`, `:46`.
- Category: logic / encoding
- Evidence: `od -c` shows literal `?` (0x3F) bytes, e.g. `<h1>??</h1>`, `["???????????", …]` — ASCII, not cp1251:
  the Cyrillic was lost in a lossy conversion and cannot be recovered from the file. `grep -rn head.jspf web` finds no
  include of it. `setInterval(time, 1);` (:46) would run every millisecond if included.
- Proposed fix: delete the file (it is referenced nowhere); if a header include is still wanted, create it from
  `sync.jsp:19-22` (session check) + an escaped FIO + `setInterval(time, 1000)`.

### F-JSP-20 [LOW] [CONFIRMED] login.jsp lists all accounts on the public page
- Where: `web/login.jsp:35`, `:201-211`.
- Category: security (information disclosure) / performance
- Evidence: `Vector userNames = new UserClass().listAllUsers();` → `<option value="ID">Name</option>` for every row of «пользователи» (the field is "Фамилия" or "Имя" depending on the row; `listAllUsers` itself swallows SQLExceptions and returns a partial list).
- Failure scenario: anonymous visitors obtain the full list of valid account IDs and names (user enumeration,
  targeted password guessing — F-JSP-04 makes that worse); every hit of the login page reads the whole users table.
- Proposed fix: replace the `<select>` by a text input for the login and let `CheckUser` use the existing
  `UserClass.findUserByLogin(name, pass)` (prepared after F-JSP-04); until then, keep the select but build it from
  `GetElementsHashMap` with explicit columns (`ID`,`Name`) and cache it for 60 s as in F-JSP-13.

### F-JSP-21 [LOW] [CONFIRMED pattern / SUSPECTED impact] psiInstallationsData.jsp: `Select *` of four tables per 10-s poll, narrow "last file" window, raw DB errors to the client
- Where: `web/psiInstallationsData.jsp:137,145,153,161` (`GetTable()` = `Select *`), `:182`, `:205`, `:233` (limits 800/300/300), `:155` + `:249` (`dbError` returned), `:113` (`ID` condition dropped for `0`), `:124,142,150,166,190,218,246` (silent catches); `web/psiInstallations.jsp:503`, `:426`.
- Category: performance / logic
- Evidence: `ArrayList ps = new GetElementsArray("mySql", "Program_Status").GetTable();` every poll;
  `if (pid.length() > 0 && !lastFile.containsKey(pid))` over the last 800 rows only.
- Failure scenario: eight fresh connections and full-table reads every 10 s per tab (the `servlets.service`
  `selectColumns` comment documents an OutOfMemoryError caused by `Select *` on BLOB tables — `Program_Options_ID` is
  read with `*` here). A busy site (>800 uploads per window) makes slow installations show "записей файлов нет"
  although they have files; older errors vanish ("Ошибок нет"). SQL error text (`dbError`) is sent to the browser.
- Proposed fix: explicit column lists via `GetElementsHashMap(new HashMap(){{put("Sort","0");}}, fields, 0, 0)`; a
  server-side 10-s cache keyed by table (as in F-JSP-13) so N tabs cost one read; for "last file" use
  `SELECT ProgramID, MAX(ID) … GROUP BY ProgramID` (or `ORDER BY ID DESC LIMIT n`) and fetch names for those IDs;
  return a generic error text instead of `e.getMessage()`.

### F-JSP-22 [LOW] [CONFIRMED] w2200Data.jsp drops cameras when numeric keys collide
- Where: `web/w2200Data.jsp:231-238`.
- Evidence: `try { camNo = Integer.parseInt(nv(k)); } catch (Exception e) { camNo = 99; } sorted.put(Integer.valueOf(camNo), k);`
- Failure scenario: two cameras named "1" and "01", or two non-numeric names (both → 99): the second overwrites the first in the `TreeMap` → a camera disappears from the page and from the KPI counts.
- Proposed fix: key by string with a numeric-aware comparator:
  ```jsp
  java.util.TreeMap sorted = new java.util.TreeMap(new java.util.Comparator() { public int compare(Object a, Object b) {
      try { return Integer.valueOf(Integer.parseInt(((String) a).replaceAll("\\D", ""))).compareTo(Integer.valueOf(Integer.parseInt(((String) b).replaceAll("\\D", "")))); }
      catch (Exception e) { return ((String) a).compareTo((String) b); } } });
  ```

### F-JSP-23 [LOW] [CONFIRMED] `save_mysql_settings` reports success without checking that the IP exists / rows changed
- Where: `web/syncData.jsp:1200-1210`.
- Evidence: `st.update(usl, data); … out.print("{\"ok\":true,\"message\":\"Настройки сервера " + jesc(ipParam) + " сохранены\"}");`
- Failure scenario: an IP not present in `slave_servers_list` → 0 rows updated, the admin is told it was saved.
  (`update()` returns false for 0 rows, but also for "values unchanged", so it cannot be used alone.)
- Proposed fix: before the update, read `slave_servers_list` rows (`controlReader("slave_servers_list", control).GetArray(null, null, 0, 0)`) and require an exact `IP` match (also removes the injection of F-JSP-06 for this action).

### F-JSP-24 [LOW] [SUSPECTED — out-of-area observation] `AccessLevel` NULL → 0 (= super-admin) in the session user
- Where: backend `Login/UserClass.java:229-231` (`if (userhash.get("AccessLevel")!=null) user.setAccessLevel(...)`, default `int AccessLevel = 0` in `Login/User.java:58`); affects every `getAccessLevel() <= 1` check in this review.
- Failure scenario: a row of «пользователи» with NULL/empty `AccessLevel` logs in as level 0 — full administrator of the sync console — instead of being rejected or getting the guest level.
- Proposed fix (other area): `int lvl; try { lvl = Integer.parseInt(String.valueOf(userhash.get("AccessLevel")).trim()); } catch (Exception e) { lvl = 8; } if (lvl < 0 || lvl > 10) lvl = 8; user.setAccessLevel(lvl);` — and refuse login when the level is missing.

### F-JSP-25 [LOW] [SUSPECTED — out-of-area observation] Screenshots under the web root are served by Tomcat without authentication
- Where: documented by `web/w2200Shot.jsp:22-27`, `:32-33` ("файлы в папке W2200_screens в КОРНЕ сервера — Tomcat отдаёт их по HTTP напрямую, без входа"); `servlets/service/W2200Status.java:35-50`, `:101-104`, `:510-513`.
- Failure scenario: every PNG written by `storeScreen` into `<docroot>/W2200_screens/` is downloadable by anyone who can guess/enumerate the file name, bypassing the `AccessLevel <= 10` check that `w2200Shot.jsp` enforces for the same image.
- Proposed fix (other area): write the folder outside the docroot (as before 58a67ae) and serve only through `w2200Shot.jsp`; or restrict the folder with a `security-constraint` in `web.xml`.

## Sweeps

### S1 — static non-final / mutable state (touched by the pages)
| Where | Field | Written by | Thread-safety | Note |
|---|---|---|---|---|
| syncData.jsp `<%! … %>` | none declared (static methods only) | — | — | relies on static state below |
| Admin.DB.Sync.SyncLogHub | `nextID`, `MYSQL_LOG`, `MSSQL_LOG`, `DB_MARK` | `log`, `clear`, `setDbMark` (any thread incl. JSP-created ones) | `synchronized(LOCK)`, ring trimmed to 2000 | OK; "Очистить" mark is global for all console users |
| Admin.DB.Sync.SyncProgress | `PROGRESS`, `NOTICES`, `CHECKS`, `checksTime` | `set/done/error/putNotice/putCheck` | `synchronized(LOCK)` | OK; concurrent status checks interleave messages (F-JSP-02) |
| Admin.DB.Sync.MSSQL.SyncLotTimer | `ACTIVE`, `STOP_REQUESTED` | `RunTimer`, `requestStop`, `unregister` | `LOCK`, but `ACTIVE.put` after scheduler creation | check-then-act race (other area) |
| Admin.DB.Write.SaveIntoBase | `NumericDateColumnsCache` | `numericDateColumns` | `synchronized` | unbounded but bounded by table count |
| servlets.Options.NPK2ServerConstants | `BlockTables` (lazy from `sql_block_tables`) | `getBlokTables` | not synchronized; a failed read caches an EMPTY list for the JVM lifetime | used by syncData.jsp:802 |
| psi/w2200 pages | `static final int` constants only | — | — | OK |
| head.jspf | instance method `getFormattedDate()`, no fields | — | — | dead file |
| JSP scriptlet declarations (`dashCount`, `moRows`, …) | instance methods of the JSP servlet, no instance fields | — | stateless | OK |

### S2 — JDBC connection acquisition and whether `close()` is guaranteed
| Call site (page) | How obtained | Closed on all paths? |
|---|---|---|
| index.jsp:28 `dashCount`, :48 `dashYield`, :74 `dashRecentPsi` | `Connect.getConnection("mySql")` (×6 per hit) | **NO** — close only after success, `catch (Exception ignored) {}` (F-JSP-07) |
| index.jsp:230 `GetPrograms.getType()` | helper `Connect.getConnection` | **NO** — no finally (helper, other area) |
| index.jsp:235 `ListChanges.list(pid)` | helper | **NO** on exception |
| index.jsp:540/542 `GetMskByID.getMsk`, `GetMachineByID.get` → `GetElementByID.get` | helper, per row (MySQL + MSSQL) | **NO** on exception (no finally) |
| monitor.jsp:53 `moRows`, :78 `moOne` | `Connect.getConnection("mySql")` | **NO** (F-JSP-07) |
| monitor.jsp:132 `GetMachineByID.get` (per machine) | helper | NO on exception |
| DB_SYNC.jsp:295 `new Servers().getMYSQLServers()` | `Admin.DB.Read.GetElementByID` / `Admin.DB.Write.SaveIntoBase` (finally-based copies) | YES, but the call throws NPE when a server is down (F-JSP-26) |
| DB_SYNC.jsp:298, :332 `Admin.DB.Read.GetElementsArray.GetArray` | `Connect.getConnection(DBType, Server)` in try-with-resources | YES |
| syncData.jsp `controlReader` → `GetArray` | try-with-resources + `setQueryTimeout(60)` | YES |
| syncData.jsp `controlWriter` → `SaveIntoBase.update/UpdatePR` | try-with-resources | YES |
| syncData.jsp:164/175 `BDService.resolveTableLocation` → `searchTableOnServer` | finally-closed | YES (but uncached, F-JSP-11) |
| syncData.jsp:410 `Servers.listServers` | try-with-resources | YES |
| syncData.jsp:399 `getControlServerLight` → `hasControlTables` | finally-closed | YES |
| syncData.jsp:661/:977 `getMYSQLServers` → `test_server` → `CreateTableIfNotExist`, `Test_mySQL_Server` | `Admin.DB.Read.GetElementByID` / `Admin.DB.Write.SaveIntoBase` (finally-based) | YES, but NPE when a server is down (F-JSP-26) |
| syncData.jsp `Loging.DB_LOG/MS_DB_LOG` → `SaveIntoBase.insert(HashMap)` | try-with-resources | YES (but `MainServer.get("IP")` NPE possible when a map is empty) |
| syncData.jsp `TestTable`/`normalizeServerColumns`/`SyncLots`/`MSSQLStateCheck` (BDService, 2315 lines) | not exhaustively swept (other reviewer's area) | — |
| syncData.jsp:107 `W2200Status.findScreenBytes` (w2200Shot.jsp:107) | explicit `Connection` with finally | YES |
| w2200Shot.jsp:86, psiInstallationsData.jsp:118 `GetElementsHashMap(usl, fields, 0, 1)` | `servlets.service` copy | **NO** on SQLException (F-JSP-08) |
| psiInstallationsData.jsp:137,145,153,161 `GetTable()` | same copy | **NO** (`st.close(); base.close();` after the loop only) |
| psiInstallationsData.jsp:174 `GetColumnNames()` | same copy | NO on exception |
| psiInstallationsData.jsp:182,205,233; w2200Data.jsp:155,193 `GetElementsHashMapDesc` | same copy | **NO** on SQLException |

### S3 — threads / executors / timers created from the pages
| Where | Kind | Daemon? | Shut down? | Redeploy effect |
|---|---|---|---|---|
| syncData.jsp:1219 `start_mysql` | `new Thread(new DB_Sync(true))` | yes | never (runs to completion) | running thread pins old class loader until it ends; `DB_Sync(true)` starts `DB_SYNC_SERVER_Timer` for "D-0215" only |
| syncData.jsp:1340 `test_mssql` | `new Thread(Runnable)` | yes | never | same; concurrent runs unbounded |
| syncData.jsp:1419 `check_columns` | `new Thread(Runnable)` | yes | never | same; `checkAndAddMissingColumns` performs `ALTER TABLE` on mySQL |
| syncData.jsp:1454 `check_dups` | `new Thread(Runnable)` | yes | never | same |
| SyncLotTimer:89 (via `start_mssql`) | `Executors.newScheduledThreadPool(1)` per table, non-daemon default factory | **no** | only via `stop_mssql`/`shutdownAll`; never on undeploy | class-loader leak on every redeploy while timers run (other area) |
| sync.jsp:1329-1331, psiInstallations.jsp:319/503, w2200.jsp:311, monitor.jsp:578, head.jspf:46 | browser `setInterval` | — | monitor.jsp clears; others until page unload; no in-flight guard (F-JSP-16) | — |

### S4 — file / stream I/O
| Where | Resource | Closed on all paths? |
|---|---|---|
| w2200Shot.jsp:167-179 `FileInputStream fis` | file | YES (`finally` :175), but `os.flush()` inside `finally` can mask the original exception |
| w2200Shot.jsp:122, :184 `ImageIO.read(…)` | `ByteArrayInputStream` / `File` | stream not closed (harmless) |
| w2200Shot.jsp:114, :140, :167, :202 `response.getOutputStream()` | response stream | flushed; error path after stream acquisition uses `out` → 500 (F-JSP-10) |
| `W2200Status.findScreenBytes` (w2200Shot.jsp:107) | `Connection`/`PreparedStatement`/`ResultSet` | YES |
| all other pages | no file I/O | — |

### S5 — SQL built from request parameters or DB values (quote handling)
| Where | Source | Built | Escaped? |
|---|---|---|---|
| index.jsp:77 | `limit` (int literal 5 from code) | `" … LIMIT " + limit` | n/a (not user input) |
| index.jsp:206-210, :51; monitor.jsp:170,180,188,192-194 | none (constants) | literal SQL | yes |
| syncData.jsp:1033-1043, :1086-1096, :1151-1158 | `request.getParameter("table")` | `… WHERE Name='<v>'` / `UPDATE … WHERE Table_Name='<v>'` | **NO** (F-JSP-06) |
| syncData.jsp:1202 | `request.getParameter("ip")` | `UPDATE slave_servers_list … WHERE IP='<v>'` | **NO** |
| syncData.jsp:1011-1028, :1174-1199, :1056-1080 | `timer`, `start`, `sync`, `syncType`, `force` | validated (ranges/whitelist/regex) then written through `update()` as `'…'` | values are integers / whitelisted → safe |
| syncData.jsp:537-545 | `live_my`, `live_ms` | `Long.parseLong`, no SQL | safe |
| syncData.jsp:955 (`compare`), :512-513 (`mode`) | compared with `equals` only | no SQL | safe |
| syncData.jsp:1044, :1131, :1162, :1207, :1294, :1312, :1496 (`Loging.DB_LOG/MS_DB_LOG`) | message text with `tableParam`/`ipParam`/`who` | `SaveIntoBase.insert(HashMap)` → PreparedStatement `setString` | yes |
| syncData.jsp:1279-1283, :1253 (`start_mssql`) | `name` read from `synctablesrq` | `WHERE Name='<db value>'` | not escaped (DB value) |
| syncData.jsp:1031… `controlReader` | table names are literals | `Table` from `TableLocation` | safe |
| psiInstallationsData.jsp:113 | `loginuser.getUserID()` (int from DB) | `WHERE ID='<n>'` | digits; value "0" is treated as "no condition" by the helper (`GetElementsArray.java:416`) |
| w2200Shot.jsp:81 | `request.getParameter("ID")` validated `\d+` (:64) | `WHERE ID='<n>'` | digits; "0" → condition dropped → first row served |
| w2200Data.jsp:100-101 | none (`Sort=0`) | no WHERE | safe |
| index.jsp:117 `GetMskByID.getMsk` / :135 `GetMachineByID.get` | DB values, `Long.parseLong` guard for MSK | `GetElementByID.get` concatenation | MSK guarded by numeric parse; `Machine` value goes to MySQL unescaped (DB data) |
| `BDService.registerStructureTableInSqlDbTables` (via F-JSP-02 path) | `Table_Name` from `bd_sync_tables` | `UPDATE … SET BD='…' WHERE Name='…'` (:1919) | not escaped (other area) |

### S6 — swallowed exceptions (user left without an error)
| Where | Catch | Consequence |
|---|---|---|
| index.jsp:39, :65, :92 | `catch (Exception ignored) {}` (counts, yield, recent rows) | cards show "—" / "Нет записей" — indistinguishable from "no data"; leaks (F-JSP-07) |
| index.jsp:114, :121, :136 | `NumberFormatException` / `Exception` in name lookups | raw ID shown instead of name (acceptable) |
| index.jsp:245 | `catch (Exception ignored) {}` around programs/changes | "Нет данных об обновлениях" |
| monitor.jsp:69, :89, :116, :136 | same | same |
| DB_SYNC.jsp | no try at all (:294-302, :330-336) | SQLException/NPE → Tomcat 500 page (opposite extreme) |
| syncData.jsp:195-197 `maxLogID` | `catch (Exception e) {}` | clear mark not set → old rows reappear (by design, silent) |
| syncData.jsp:400-402 `controlServerLight`, :278-289, :298-300, :307-309 (reflection) | `catch (Throwable)` | "класс не развёрнут" — by design |
| syncData.jsp:233-236, :257-260, :581-584, :606-609, :633-635, :923-932 | reported inside JSON | OK (visible in UI) |
| syncData.jsp:1315-1318 (`start_mssql`) | `catch (Exception e) { res = "ошибка: " + e.toString(); }` | visible in banner — OK |
| syncData.jsp:1047-1049, :1135-1137, :1166-1168, :1197-1199, :1211-1213, :1239-1241 | message in JSON | OK (no logging to server log — nothing in catalina.out) |
| syncData.jsp background Runnables (1342-1491) | `catch (Exception e)` → live log only | OK; but threads die silently on `Error` |
| psiInstallations.jsp:312, :316, :446-449 | `catch` → banner / silent | W2200 module silently absent; OK |
| w2200.jsp:284-287, :299-302 | JSON parse / fetch | banner — OK |
| psiInstallationsData.jsp:124 | password lookup failure | auto-login silently unavailable (remove anyway, F-JSP-01) |
| psiInstallationsData.jsp:142, :150, :166, :190, :218, :246 | `catch (Exception e) { }` | panels stale/empty without any hint; `dbError` only for Program_Options_ID (:155) |
| w2200Data.jsp:107-110 `readSerials` | `catch (Throwable)` | serials silently missing |
| w2200Data.jsp:174, :199 | reported in `error` | OK |
| w2200Shot.jsp:92-94 | `catch (Exception e) { /* 404 */ }` | DB outage reported as "not found" |
| login.jsp:44 | sort failure | unsorted list |
| successRegistration.jsp / errorRegistration.jsp | none (static) | — |

### S7 — loops depending on external input
| Where | Exit condition | Guaranteed? |
|---|---|---|
| index.jsp:78 `while (rs.next())` | result set (LIMIT 5) | yes |
| index.jsp:231, :538, :584 `for` over `Vector` | size | yes |
| monitor.jsp:57 `while (rs.next())` | LIMIT 10 / GROUP BY | yes |
| monitor.jsp:419, :463, :486, :511 | sizes | yes |
| syncData.jsp:214, :246, :331, :364 (`while (it.hasNext())` over `checks.keySet()`), :411, :425, :570, :595, :619, :715, :733, :789, :797, :817, :822, :833, :881, :1273, :1406-1467 (background `while (it.hasNext())`) | collection sizes | yes — collections are finite; `:822` is O(saved × structTables) |
| syncData.jsp:802 `for (Object bl : getBlokTables())` | list non-null (verified :125-140) | yes |
| w2200Data.jsp:218-269 `while` over map keys | finite | yes |
| sync.jsp:540 `while (order.length > MAX * 4)` | deletes per iteration | yes |
| psiInstallations.jsp:494 `while (t && t !== this)` | DOM walk up to the container | yes |
| sync.jsp:1329-1331 / psiInstallations.jsp:319,503 / w2200.jsp:311 `setInterval` | page lifetime | not on unload (browser) — no in-flight guard (F-JSP-16) |
| head.jspf:46 `setInterval(time, 1)` | page lifetime | dead file; 1-ms interval |

## AUTHZ table
| page | check used | who can access | actions allowed |
|---|---|---|---|
| index.jsp | `session.getAttribute("loginuser")` only for display (:184-202) | **everyone (public by design)** | read-only: counts, recent PSI rows, module changes; no authz needed |
| monitor.jsp | session user, `getAccessLevel() > 1 → sendRedirect("login.jsp")` (:144-149) | admins (0-1) | read-only dashboard; 30-s auto reload (client) |
| DB_SYNC.jsp | `<jsp:useBean … scope="application">` (:12) + `getAccessLevel()>1 \|\| getName()==null` | **whoever logged in last** (F-JSP-03): anonymous visitors while an admin is the last login | view logs; links to action servlets (`DB_Sync_Start`, `DB_mySQL_SYNC_STOP`, `SyncMSSQL`, `SyncLotsData`, `SyncMSKRQ`, `SyncNomenklatura`, `SyncRTypes`, `SuncLotsRK`, `Sync1CZakaz`, `DB_MSSQL_SYNC_STOP`) — authorization of those servlets not in this area |
| sync.jsp | session, `<= 10` else redirect page (:19-33) | any registered user incl. self-registered guests (level 8) | view console; buttons `btnSrv` (speed test = writes `test` tables), `btnStatusCheck` (F-JSP-02 writes/DDL), `btnCompare`, `btnMsTest/btnCols/btnDups` not disabled for viewers (POST returns 403 — but see F-JSP-02 for the GET path) |
| syncData.jsp | session, `<= 10` for all GET modes (:503-504); `<= 1` for POST (:971) | GET: any registered user; POST: admins | GET `log`, `status`, `progress`, `compare`, `servers` (writes to `test` tables), **`status_check` (DDL/DML on mySQL + slaves)**; POST: start/stop MySQL & MSSQL sync, diagnostics, clear log, save settings (all admin; no CSRF token) |
| psiInstallations.jsp | session, `<= 10` (:21-23) | any registered user | view; auto-login POST of the user's password to installation UI (F-JSP-01) |
| psiInstallationsData.jsp | session, `<= 10` → 401 (:94-101) | any registered user | read 8 tables every 10 s + **returns `webLogin.pass`** |
| w2200.jsp / w2200Data.jsp / w2200Shot.jsp | session, `<= 10` → 401 (:27-40 / :116-124 / :53-60) | any registered user | read status/screens; download PNG by ID (any user may fetch any installation's screenshot) |
| registration.jsp | none (public) | everyone | POST `AddUser` → creates a level-8 account (names/emails with HTML accepted; F-JSP-09) |
| successRegistration.jsp | none; shows `request` attribute "reguser" (direct access → empty page) | everyone (own data only) | — |
| errorRegistration.jsp | none | everyone | static text |
| login.jsp | none | everyone | lists all accounts (F-JSP-20); POST to `Registration` (F-JSP-04, F-JSP-14); links public `GetAddressBook` (F-JSP-05) |
| head.jspf | application bean (if ever included) | last logged-in user | dead file (F-JSP-19) |

Access-level semantics seen in code: 0-1 = administrator (`<= 1` checks), 8 = self-registered guest (`USER_DEFAULT_ACCESS_LEVEL`), `<= 10` = any registered user.

## Testable units (pure helpers currently declared inside the pages — candidates to move to a Java class and unit-test)
| Unit (file:line) | Signature | What to assert |
|---|---|---|
| `jesc` — syncData.jsp:108, psiInstallationsData.jsp:57, w2200Data.jsp:53 (three identical copies) | `String jesc(Object)` | `null→""`; `"`→`\"`, `\`→`\\`, `\n\r\t`→escapes, other `<0x20`→`\u00XX`; non-BMP chars unchanged; round-trip through `JSON.parse` for strings with `</script>`, `&#`, quotes; surrogate pairs kept intact |
| `nv` (same three files) | `String nv(Object)` | `null→""`, trims, `toString` for numbers |
| `cut` — syncData.jsp:134 | `String cut(String, int)` | `null→""`; shorter/equal returned unchanged; longer → prefix + marker contains original length; `max<0` behaviour documented (currently `substring(0,-1)` throws) |
| `serverBrief` — syncData.jsp:141 | `String serverBrief(String ip, String status)` | empty ip → `""`; null/empty status → `"?%"`; `"95"` → `"ip 95%"` |
| `appendChecks` key iteration — syncData.jsp:357-382 | (uses `progressChecks()`) | extract `String checksJson(HashMap)`; `__time` skipped; `ok` values `"true"/"false"` only; empty map → `{"checks":{},"time":""}` |
| percent formatting — syncData.jsp:901, :904 | extract `String fmtPercent(double)` | `100.0→"100"`, `66.666→"66.666"`, `-1` handled before call |
| `startParam.matches(...)` — syncData.jsp:1196 | extract `boolean isValidStart(String)` | `"03:00"` true, `"3:00"` true, `"24:00"`/`"03:60"`/`"abc"` false |
| `timer` range checks — syncData.jsp:1022-1028, :1186-1195 | extract `Integer parseTimer(String, int min, int max)` (null when invalid) | `"1"`,`"1440"` ok, `"0"`,`"1441"`,`"-5"`,`"abc"` invalid |
| blocked-table check — syncData.jsp:801-805 | extract `boolean isBlocked(String name, List patterns)` | substring semantics documented (currently `indexOf`, e.g. pattern `log` blocks `catalog`) |
| `compareLotsJson` truncation — syncData.jsp:464-477 | extract `int shownCount(int rows, int max)` | 5000 boundary |
| `parseDate(String, SimpleDateFormat)` — psiInstallationsData.jsp:83, w2200Data.jsp:78 | `long parseDate(String, SimpleDateFormat)` | 18-char string → 0; valid 19-char → ms; garbage → 0 (not exception) |
| freshness rule — psiInstallationsData.jsp:310-312, w2200Data.jsp:251 | `boolean statusFresh(long ms, long now, long maxAgeMs, String status)` | 10-min boundary, only ONLINE/OPEN fresh |
| camera sorting — w2200Data.jsp:231-238 | `List sortCameras(Set<String>)` (after F-JSP-22) | "2" < "10"; collisions kept |
| `webUrl` builder — psiInstallationsData.jsp:284-297 | `String[] webTypeAndUrl(String web, String ip, int pyPort, int javaPort)` | `python`→`PythonHTTP`+`http://ip:8000/`; `java`→`JavaHTTP`+`:18080/`; other → `(web, "")`; empty ip → no URL |
| `dashEsc`/`moEsc` (index.jsp:143, monitor.jsp:26), `esc(String)` (login.jsp:20) | `String escHtml(String)` (one class) | `<>&"` escaped, `'` escaped after F-JSP-09, null → `""` |
| `dashFmtCount` — index.jsp:165 | `String fmtCount(long)` | `-1→"—"`, `0→"0"`, `123→"123"` |
| `dashFmtInt` — index.jsp:169 | `String fmtInt(String)` | `null/""→"0"`, `" 7 "→"7"`, non-numeric kept (document) |
| numeric-MSK rule — index.jsp:110-114 | `boolean isNumericMsk(String)` | `"126-215-25"`→false, `"123"`→true, `" 12 "`→true |
| `moFmtDay` — monitor.jsp:95 | `String fmtDay(String ymd)` | null/""→"—"; `"2026-12-31"→"31.12.26"`; shorter → unchanged; after F-JSP-15 `"2026-1-5"` too |
| `moDaysAgo` — monitor.jsp:107 | `int daysAgo(String ymd, long nowMs)` | fixed `nowMs` for determinism: today→0, yesterday→1, 9 chars→-1, garbage→-1 |
| `getFormattedDate` — head.jspf:16 | delete with the file (or `String nowFormatted()`) | pattern `dd.MM.yyyy hh:mm:ss` |
| JS `esc` (sync.jsp:475, psiInstallations.jsp:182, w2200.jsp:153) | one shared `esc.js` | after F-JSP-09: `'` → `&#39;`; `null` → `""` |
| JS `mergeLog` comparator (sync.jsp:534-539) | `logKeyComparator(a,b)` | after F-JSP-16: `msL9` < `myL10`, live before DB, NaN never returned |
| JS `fmtDate`/`ago`/`fmtBytes` (psiInstallations.jsp:186-210), `fmtAgo`/`fmtSize` (w2200.jsp:154-168) | pure | boundaries 1/60 min, 1024 bytes, `p.length<6` |
| JDBC helper extracted in F-JSP-07 | `long scalar(Connection, String sql)`, `Vector query(Connection, String sql, int cols)` | connection closed on SQL error (test with a stub `Connection` whose `createStatement` throws) |
| `sqlLit` (F-JSP-04) | `String sqlLit(String)` | quotes/backslashes doubled per DB type |
