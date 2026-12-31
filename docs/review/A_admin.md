# Review: `src/java/Admin/**` (DB access layer + MySQL<->MSSQL synchronisation engine)

Area reviewed: `Admin/DB/**` (BDService, Connect, DB_Interface, Read/*, Write/SaveIntoBase, Sync/*, Sync/MSSQL/*),
`Admin/Servers/*`, `Admin/Send/*`. All 25 files (10 299 lines) read line by line; callers in `servlets/**`, `web/*.jsp`,
`WEB-INF/web.xml`, the existing `test/Admin/**`, `docs/db_sync.md` and the driver jars in `build/web/WEB-INF/lib`
were consulted to trace paths. Line numbers refer to the Read tool numbering of the current `work` branch.

Legend: **CONFIRMED** = traced in code; **SUSPECTED** = depends on a runtime fact (schema, server config, driver behaviour).

## Summary

1. **A single failed pass blocks a table forever.** `makeFullSync`, `makeBlob`, `makeRecord` never reset `bd_sync_tables.Work`
   after an error (`BDService.java:467-470, 1051-1054, 1362-1365`); the three "AddRows/RecordIndex" methods do. FULL is the
   type every new table gets, so one transient SQL error (strict mode, timeout, duplicate) leaves the slave table unsynced on
   every later pass, each pass wasting 200 s waiting for the "busy" table (F-A-01).
2. **Periodic tasks die silently and cannot be restarted.** `DB_SYNC_SERVER.run()` starts with `getStatus().equals("Run")`
   (`:109`) → NPE when the control DB is unreachable; `SyncLotsRun`/`LotsRKSyncRun` build `SyncLots` and call
   `GetStatus()` outside any try (`IndexOutOfBounds` when the `synctablesrq` row is missing). `scheduleWithFixedDelay`
   suppresses all further runs after an exception; nothing is logged and the registry still says "timer is running"
   (F-A-02). Nothing stops the non-daemon scheduler threads on redeploy (F-A-13).
3. **Data corruption on the slave.** (a) every BLOB column is written as the `byte[]` identity string by the batch insert/update
   paths and read as a lossy `getString` by `GetTable()`; only one BLOB column of a table can be synced (`makeBlob`) while
   new tables are registered as FULL (F-A-03). (b) `GetArray()` mutates the caller's condition map and removes `Sort`;
   the second and later OFFSET pages of AddRows/AddRowsIndex/RecordIndex runs have no `ORDER BY` → rows skipped/duplicated (F-A-04).
   (c) `SyncLots.ChangeFieldsAR` rewrites every apostrophe in MSSQL data to `*` (F-A-06).
4. **The "Data truncation" incident is only half fixed.** `''` → NULL is applied in `insert(Data, base)`, `update(..., base)`
   and `UpdatePR`, but not in the three `insertByBlockPR` variants or `insert(Data, file, Field)`; `AddRowIndex` (the
   batch path of `заказы1с_новые`) and FULL sync still write `''` into numeric/date columns (F-A-05).
5. **SQL is built by string concatenation everywhere** (`GetElementsArray.addUslString`, `SaveIntoBase.update/delete`,
   `GetElementByID.get/getRow/getFile`, `insertMSSQL`) with no escaping of `'` or `\`: injection from request parameters and
   plain breakage when DB text contains a quote (F-A-07).
6. **JDBC leaks with no pooling.** `Trancate()`/`DeleteAll()` never close (called per BLOB sync); `GetList()` never closes;
   `GetTable`, `GetColumnNames`, `getTablesNames`, `GetElementByID.get/getRow/getFile`, `CreateTable`, `DropTable`, `create`
   leak on the exception path (F-A-08). Every query opens a new `DriverManager` connection after `Class.forName(...).newInstance()`
   (`Connect.java:33,54`); the per-call cost of the `forName/newInstance` is negligible (~10 µs) but the un-pooled connect
   costs 3-10 ms and ~4 round trips per query, and `makeRecordIndex` runs one query + one connection **per row** (F-A-14).
7. **Timers.** Check-then-act race in both `RunTimer`s (double timers), `shutdownAll()` neither stops the running cycle nor
   keeps stop requests, `Start_Time` is ignored, replication is only started for the hard-coded slave `D-0215`, and a restart
   is refused while `Sync=Run` is persisted (F-A-10..F-A-12, F-A-16).
8. `GetElementByID.getDataList` returns N references to **one** HashMap (the last row) (F-A-09). `ServerDate.get()/getTime()/
   getDateStamp()` use 12-hour `hh` → ambiguous times written to DB columns and log names (F-A-17).

Counts: **HIGH 6, MED 28, LOW 18** (52 findings).

---

## Findings (ordered by severity)

### F-A-01 [HIGH] [CONFIRMED] FULL / BLOB / Record sync never release `Work=1` after a failure — table is blocked for all later passes
- Where: `src/java/Admin/DB/BDService.java:467-470` (makeBlob), `:1051-1054` (makeRecord), `:1362-1365` (makeFullSync); consumer `DB_SYNC_SERVER.java:236-253`.
- Category: logic / hang
- Evidence (makeFullSync):
  ```java
  setSyncStatus(ControlServer,CurrentTable);          // :1276 Work=1
  ...
  } catch (SQLException ex) {
      setLog(ex.toString());
      Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);   // :1362-1364 — no resetWorkStatus
  }
  ```
  Only `makeAddRows`/`makeAddRowsIndex`/`makeRecordIndex` call `resetWorkStatus` (`:554-558, 677-681, 855-859`). Any
  `RuntimeException` (NPE on `.toString()`, `Utility.ArrayList_To_HashMap` on a table without PK `:1006`) escapes every method.
- Failure scenario: a FULL-synced table (every newly discovered table is registered as FULL, `getTableSyncOptions :2142`) hits a
  strict-mode error, a 180 s `socketTimeout` or a duplicate key → `Work` stays 1. On every following pass `DB_SYNC_SERVER`
  sleeps 10×20 s (`:239`), logs "занята другим процессом более 5 минут" and skips the table; nothing but a manual
  `UPDATE bd_sync_tables SET Work=0` resumes replication. For `makeBlob` the slave table is additionally left TRUNCATED/empty
  (`Trancate()` at `:432` is DDL, committed before the copy) and the leaked connection is never closed (F-A-08).
- Proposed fix: in each of the three methods use a completion flag and reset in `finally` (Java 7):
  ```java
  boolean completed = false;
  try {
      setSyncStatus(ControlServer, CurrentTable);
      ...
      clearSyncStatus(ControlServer, CurrentTable, stop, server_N);
      completed = true;
  } catch (SQLException ex) {
      setLog("ОШИБКА синхронизации: " + ex.toString());
      Logger.getLogger(BDService.class.getName()).log(Level.SEVERE, null, ex);
  } finally {
      if (!completed) { resetWorkStatus(ControlServer, CurrentTable); }
  }
  ```
  and replace `makeBlob`'s `Trancate()` with the transactional `DELETE` used by `makeFullSync` (`:1294-1343`).

### F-A-02 [HIGH] [CONFIRMED] One exception before/inside a scheduled task kills the timer silently and blocks its restart
- Where: `DB_SYNC_SERVER.java:108-109`; `SyncLotsRun.java:36-37`; `LotsRKSyncRun.java:54-55`; root causes `BDService.getServerSyncStatus`
  (`:1141-1154`, returns `null` on SQLException), `SyncLots.GetStatus/GetWork` (`:1019-1050`), `SyncLots` constructor (`:49-68, 368-384`).
- Category: logic / hang
- Evidence:
  ```java
  public void run() {
     if (getStatus().equals("Run")){                               // DB_SYNC_SERVER:109 — NPE when null
  ...
     SyncLots lot=new SyncLots(Table);        // SyncLotsRun:36 — heavy constructor, outside try
     if(lot.GetStatus().equals("Run")){        // :37 — IndexOutOfBounds when the row is absent (data.get(0) :1027/1043)
  ...
     HashMap datat= (HashMap)data.get(0);  result=datat.get("Status").toString();   // SyncLots:1027-1028
  ```
  `SyncLotTimer.RunTimer` (`:93-115`) and `DB_SYNC_SERVER_Timer.RunTimer` (`:44-67`) register the pool in `ACTIVE` and
  only reject when `!existing.isShutdown()`; a cancelled periodic task leaves the pool in state "not shutdown".
- Failure scenario: control server is busy for a moment when the replication tick starts (or `getMYSQLServers` NPEs because
  the master is offline, `Servers.java:372-374, 289`) → NPE propagates out of `run()` → `ScheduledThreadPoolExecutor`
  suppresses all subsequent executions of that task; nothing is written to the live log or `db_sync_log`; "Запустить"
  is refused forever with "таймер уже работает". The same applies to `GetStatus()` when `synctablesrq` has no row for
  the table name in that case (`GetTimer :986` got the guard, `GetStatus`/`GetWork` did not).
- Proposed fix (pattern for all three runnables):
  ```java
  @Override
  public void run() {
      try {
          String st = getStatus();
          if (st == null) { log_error("ОШИБКА чтения статуса синхронизации (БД недоступна) — такт пропущен"); return; }
          if ("Run".equals(st)) { ... existing body ... } else { ... }
      } catch (Throwable th) {                 // a periodic task must never let an exception escape
          log_error("КРИТИЧЕСКАЯ ОШИБКА такта: " + th);
      }
  }
  ```
  ```java
  // SyncLots.GetStatus / GetWork
  if (data == null || data.isEmpty()) { return "Stop"; }   // resp. return false
  Object v = ((HashMap) data.get(0)).get("Status"); if (v == null) { return "Stop"; }
  ```
  In `SyncLotsRun.run()` create `SyncLots` inside the try and call `SyncLotTimer.unregister(Table)` when a task dies.

### F-A-03 [HIGH] [CONFIRMED] BLOB columns are destroyed on the slave by every sync type except "BLOB"; "BLOB" handles only one column
- Where: `SaveIntoBase.java:280-281, 363-364, 415-416` (insertByBlockPR ×2, insertBatchMSSQL), `:825` (UpdatePR), `:217-218`
  (insert); `GetElementsArray.java:860-865` (GetTable: `getString` on every column); `BDService.java:447-452, 456` (makeBlob: first BLOB only);
  `:2142` (new tables → FULL).
- Category: logic / data corruption
- Evidence:
  ```java
  if (tempData.get(te1[i])!=null){ st.setString(k1, tempData.get(te1[i]).toString()); }   // byte[] → "[B@1f2a3b4"
  ```
  `GetElementsArray.GetArray` reads BLOB columns as `byte[]` (`:418-420`); `GetTable()` (`:861-865`) returns the lossy
  `getString` of the BLOB; `makeBlob` passes a single `BlobField` (`break` at `:450`) and `insert(Data, file, Field)`
  binds every other column with `setString(... .toString())` (`:559`).
- Failure scenario: a table with a `LONGBLOB` (e.g. `Setup_Machine_Files.File`, `w2200_screens`) is replicated with FULL/AddRows/
  AddRowsIndex/Record/RecordIndex → the slave's BLOB column receives the 10-char identity string or a cp1251-decoded
  string, and `UpdatePR` overwrites existing BLOBs with the same garbage. Tables with two BLOB columns lose the second one
  even in the BLOB type. Because all discovered tables are registered as FULL (`:2135-2142`), this is the default outcome for
  every BLOB table (SUSPECTED only on which tables are in `bd_sync_tables`; commit ed8da37 confirms such tables exist).
- Proposed fix: a single binder used by all batch paths:
  ```java
  private static void bind(PreparedStatement st, int idx, Object v, boolean numericDateCol) throws SQLException {
      if (v == null || (v instanceof String && ((String) v).trim().length() == 0 && numericDateCol)) {
          st.setNull(idx, java.sql.Types.VARCHAR); return;          // numeric/date NULL — see F-A-05
      }
      if (v instanceof byte[]) {
          byte[] b = (byte[]) v; if (b.length == 0) st.setNull(idx, java.sql.Types.BLOB); else st.setBytes(idx, b); return;
      }
      st.setString(idx, v.toString());
  }
  ```
  apply it in `insertByBlockPR(..., Connection)` (`:361-369`), the 3-arg version, `insertBatchMSSQL` and `UpdatePR` (`:824-825`);
  replace `main.GetTable()` in `makeFullSync` (`:1307`) with `main.GetArray(null, null, 0, 0)`; in `makeBlob` collect all
  BLOB columns (`List<String> blobFields`) and insert with a prepared statement that uses `setBytes` for each of them.

### F-A-04 [MED] [CONFIRMED] `GetArray`/`addUslString` mutate the caller's condition map — pages 2..N of OFFSET loops lose their ORDER BY
- Where: `GetElementsArray.java:115-118` (`usl.remove("Sign")`), `:343-347` (`usl.remove("Sort"); usl.remove("SortWay")`);
  reused maps in `BDService.java:523-535` (makeAddRows), `:609-642` (makeAddRowsIndex), `:734-750` (makeRecordIndex), `:910-925` (clearTable);
  `recreateTableFromMain :1811-1822` (no ORDER BY at all); MSSQL `GetArray` `:371-373` ("ORDER BY (SELECT NULL)") used by `SyncLots.java:491`.
- Category: logic / data loss
- Evidence:
  ```java
  if(usl.containsKey("Sort")){ Sort=usl.get("Sort").toString(); usl.remove("Sort"); if (usl.containsKey("SortWay")){ ... usl.remove("SortWay"); } }
  ```
  `makeAddRows`: `HashMap sort= new HashMap(); sort.put("Sort", PrimaryIndex);` then `while(rowCount>0){ ... main.GetArray(sort, null, countSlave+bdCount, 2000); ... }`.
- Failure scenario: first page is ordered, every following page is `SELECT * ... LIMIT n,2000` without ORDER BY. On InnoDB the
  order of an unordered scan is undefined once rows are deleted/updated on the master during the pass → rows skipped (never
  copied) or duplicated (INSERT IGNORE hides it), after which the status is written as 100. `makeRecordIndex` compares the
  master block against the slave per row, so a page shift produces wrong "missing/updated" decisions.
- Proposed fix (non-mutating builders):
  ```java
  private StringBuilder addUslString(StringBuilder sql, HashMap usl){
      HashMap copy = new HashMap(usl);
      Object sg = copy.remove("Sign"); copy.remove("Sort"); copy.remove("SortWay");
      if (copy.isEmpty()) return sql;
      String sign = sg == null ? "=" : sg.toString();
      ... iterate copy as before ...
  }
  // GetArray: never remove from usl — read and skip "Sort"/"SortWay"/"Sign" while building
  ```
  and in `recreateTableFromMain` order by the PK (`GetArray(sortPk, ...)`).

### F-A-05 [HIGH] [CONFIRMED] Empty string still written into numeric/date columns by all batch insert paths ("Data truncation" not fully fixed)
- Where: `SaveIntoBase.java:280-281, 283-285` (insertByBlockPR), `:363-368` (Connection version), `:415-419` (insertBatchMSSQL),
  `:554-559, 563-567` (insert with BLOB). The fix of commit f4301fc exists only in `insert(Data, base) :217-226`, `update(..., base) :985`
  and `UpdatePR :820-823`.
- Category: logic
- Evidence:
  ```java
  if (tempData.get(te1[i])!=null){ st.setString(k1, tempData.get(te1[i]).toString()); } else { st.setNull(k1, java.sql.Types.VARCHAR); }
  ```
- Failure scenario: MSSQL row of `Заказы1СНовые` has `''` in a numeric column (`AddRowIndex :458, :494` → `insertByBlockPR(ChangeFieldsAR(...))`)
  or a FULL copy of a table containing `''` in a DATE column → MySQL strict: "Incorrect integer value: ''" → `BatchUpdateException`
  → whole block lost, `releaseAfterError`, repeated on every tick. The documented incident table (`заказы1с_новые`) uses exactly this path.
- Proposed fix: use the `bind(...)` from F-A-03 (it already turns `''` into NULL for numeric/date columns, columns list from
  `numericDateColumns(base, Table)`); same in `insert(Data, file, Field)`.

### F-A-06 [HIGH] [CONFIRMED] `ChangeFieldsAR` replaces every apostrophe in MSSQL data with `*` (silent corruption MSSQL→MySQL)
- Where: `src/java/Admin/DB/Sync/MSSQL/SyncLots.java:1289-1297`
- Category: logic / data corruption
- Evidence:
  ```java
  if (temp.get(key).toString().contains("'")){ Kkey=temp.get(key).toString().replaceAll("'", "*"); } else { Kkey= temp.get(key).toString(); }
  ```
- Failure scenario: `Номенклатура`/`Извещение` names such as `5'`, `O'Neil`, text with `'` are copied to MySQL as `5*`, `O*Neil`
  (and back to MSSQL as `*` via `writeMSSQL`). The values are bound by `setString`/`PreparedStatement` (`insertByBlockPR`,
  `insert(Data, base)`), so no escaping is needed; the only string-built consumer is `update(usl, data, base)` (`:1390`).
- Proposed fix: delete the branch: `String Kkey = temp.get(key).toString(); out.put(mapped.toString(), Kkey);` and make
  `UpdateSql` use a prepared statement (`UpdatePR(usl, temp, "control")`-style, without `getColumnTypes` per row — see F-A-26).

### F-A-07 [HIGH] [CONFIRMED] SQL built by concatenation with unescaped values in the generic helpers (injection + breakage on quotes/backslashes)
- Where: `GetElementsArray.java:123` (addUslString), `:505, :508` (GetElementsVector), `:741, :758` (GetElementsHashMap),
  `:964, :967` (GetColumnNames(conn, usl)); `SaveIntoBase.java:86-101` (getInsertString(Data, Type) — also used by
  `insertMSSQL` `:105-124`), `:614` (insert fields…), `:648` (update fields…), `:667` (delete by id), `:698` (delete usl),
  `:726` (deleteRQ), `:989, :999` (update(usl, data, base)); `GetElementByID.java:70, :73, :135-147, :170, :173, :198, :285, :344`;
  `BDService.java:1887, :1919` (sql_db_tables registry, table names from DB), `:150-152` (escaped, OK).
- Category: security / robustness
- Evidence:
  ```java
  sql.append(uslkey).append(...).append(sign).append("'").append(usl.get(uslkey).toString()).append("' and ")   // GetElementsArray:123
  sql_b.append(" = ").append("'").append(temp).append("'").append(",").append(" ");                                   // SaveIntoBase:989
  sql="Select `"+Name+"` from "+table+" where "+IDName+"='"+ID+"'";                                                  // GetElementByID:73
  ```
  Values reaching these sites: request parameters (JSPs and servlets call `GetArray(usl…)`, `get(usl, field)`, `update(usl, data)`
  with `request.getParameter` maps — `web/syncData.jsp`, `servlets/service/*`), DB rows (`st.update(usl, result)` in
  `BDService :1625, :1741, :1987, :2028`; `SyncLots :350`; `UpdateSql :1390` writes whole LotRK rows incl. `Извещение`),
  MSSQL data (`JoinData :862` → `Code`), server IPs from `ServerList`.
- Failure scenario: a name containing `'` (`Дверь 5'`) → "You have an error in your SQL syntax" and the whole status update /
  sync fails; a crafted parameter (`x' OR '1'='1`) reads or modifies arbitrary rows (admin JSPs pass raw parameters). In
  `addUslString` a condition map holding only `Sign` (after `Sort` removal) produces `... from `t` wh` (`delete(length-6)`, `:125`)
  → SQLException; a `null` value in the map → NPE (`:123`).
- Proposed fix: add one escaping helper and use it at every site (minimal, Java 7), then migrate the hot paths to the existing
  prepared variants (`UpdatePR`, `insertByBlockPR`):
  ```java
  public static String esc(String dbType, Object v) {           // in Utils.Utility or SaveIntoBase
      if (v == null) return "";
      String s = v.toString().replace("'", "''");
      return "mySql".equals(dbType) ? s.replace("\\", "\\\\") : s;   // MySQL treats \ as escape unless NO_BACKSLASH_ESCAPES
  }
  // GetElementsArray.addUslString:  ... .append(sign).append("'").append(esc(DBType, usl.get(uslkey))).append("' and ")
  // and:  if (copy.isEmpty()) return sql;   (see F-A-04)
  ```
  For `update(usl, data, base)`: bind with a `PreparedStatement` (`UPDATE t SET col=? ... WHERE key=?`, `setString`).

### F-A-08 [MED] [CONFIRMED] JDBC connections/statements not closed (no pooling → every leaked connection is a server-side session until GC)
- Where (hot or certain):
  - `SaveIntoBase.java:1030-1049` `Trancate()` — **never closed, even on success**; called by `makeBlob` (`BDService:432`) and
    `SyncLots.ClearSQLTable :1071`. `:1011-1029` `DeleteAll()` — never closed (`ClearRQTable :1079`).
  - `GetElementsArray.java:816-832` `GetList()` — connection `:822` never closed (on success or error).
  - `GetElementsArray.java:834-868` `GetTable()`, `:871-895` `GetColumnNames()`, `:609-620` + `:447-607` `GetElementsVector`
    (7-arg closes only on success; 5-arg closes after), `:632-643` `GetElements`, `:682-692` `GetDistinctElements(2-arg)`
    (never closed on failure; `base` may be `null` → NPE in the 7-arg) — closed only on the success path.
  - `BDService.java:1374-1387` `getTablesNames()` — closed at the end only.
  - `GetElementByID.java:63-83` `get(ID,Name,IDName)`, `:117-160` `get(usl, Field)`, `:162-184` `getFile`, `:193-216` `getRow`,
    `:271-312` `getRowHash(Vector)` — closed only on success (`rs` never closed).
  - `SaveIntoBase.java:1057-1088` `CreateTable`, `:1090-1098` `DropTable`, `:1099-1132` `create` — closed only on success.
  - `MSSQLStateCheck.java:102-120` `testConnection` — closed only on success.
  - `GetElementsArray.java:937-1020` `GetColumnNames(Connection base, HashMap usl)` — closes the **caller's** connection
    (`:1014`) only on success and never closes `st`/`rs`; `GetElementsVector(7-arg :606)` also closes the caller's connection.
- Category: leak
- Evidence:
  ```java
  public void Trancate() throws SQLException{
       Connection base=Connect.getConnection(DBType, Server);
       Statement st=base.createStatement();
       ... st.executeUpdate(sql);
  }
  ```
- Failure scenario: with `max_connections` = N on a slave, each BLOB pass leaks one connection; after N passes the slave refuses
  new connections ("Too many connections") and every later operation on it fails. Exception-path leaks accumulate during
  outages (exactly when many queries fail). Connector/J closes a connection in `finalize()` only when GC chooses to.
- Proposed fix (same shape everywhere):
  ```java
  public void Trancate() throws SQLException {
      try (Connection base = Connect.getConnection(DBType, Server); Statement st = base.createStatement()) {
          st.executeUpdate(sql);
      }
  }
  // getTablesNames:
  try (Connection base = getConnection(BaseType, Server); Statement st = base.createStatement(); ResultSet rs = st.executeQuery("SHOW TABLES")) {
      while (rs.next()) { result.add(rs.getString(1)); }
  }
  ```
  (`DeleteAll`, `GetList`, `GetTable`, `GetColumnNames`, `GetElementByID.get/getRow/getFile/getRowHash`, `CreateTable`, `DropTable`,
  `create`, `testConnection` analogously; `GetElementsVector(7-arg)` must not close the caller's `base` — close only in the
  3-arg/`GetElements` wrappers with try/finally).

### F-A-09 [MED] [CONFIRMED] `GetElementByID.getDataList` returns N references to one HashMap — all rows show the last row's data
- Where: `src/java/Admin/DB/Read/GetElementByID.java:353-366` (caller `servlets/update/Program_Update.Get_File :158-160`).
- Category: logic
- Evidence: `HashMap Data = new HashMap();` (`:353`) is created once before `while (r.next())` and `result.add(Data)` (`:365`) is
  executed for every row; `Data.put` overwrites the same map. Additionally `Fields.get(Field).toString().equals("Blob")` is case-sensitive
  and the whole `catch (SQLException ex) {}` (`:370-372`) is empty.
- Failure scenario: a condition matching several rows returns a list whose elements are all identical (the last row); a caller
  reading `temp.get(0)` gets the last row, not the first. `usl.get(uslkey).toString()` (`:344`) → NPE on a null value.
- Proposed fix: move `HashMap Data = new HashMap();` inside the loop (first statement of `while (r.next())`); log the exception.

### F-A-10 [MED] [CONFIRMED] Both `RunTimer`s: check-then-act race → two schedulers for the same slave/table
- Where: `DB_SYNC_SERVER_Timer.java:34-43` (check) vs `:65-67` (`ACTIVE.put`); `SyncLotTimer.java:78-88` vs `:113-115`.
- Category: hang / thread-safety
- Evidence: the registry is checked under `LOCK`, released, then seconds of DB work follow (`new SyncLots(...)` constructor,
  `getMYSQLServers`, `SetStatus`, `GetTimer`), and only afterwards `ACTIVE.put(ip, ses)`.
- Failure scenario: double click on "Запустить" or two concurrent requests: the second request passes the check while the first is
  still in the constructor → two `ScheduledExecutorService`s tick the same table → both pass the `Work` check-then-act
  (`SyncLotsRun :39-41`, `DB_SYNC_SERVER :187-263`), concurrent INSERT/DELETE on the same rows, duplicate-key errors and
  deadlocks; "Повторный запуск … отклонён" never triggers.
- Proposed fix: reserve the slot before the slow work:
  ```java
  synchronized (LOCK) {
      ScheduledExecutorService existing = ACTIVE.get(ip);
      if (existing != null && !existing.isShutdown()) { ...; return; }
      ses = Executors.newScheduledThreadPool(1, DAEMON_FACTORY);     // F-A-13
      ACTIVE.put(ip, ses);                                            // reserved
  }
  try { ... schedule ... } catch (RuntimeException ex) { synchronized (LOCK) { ACTIVE.remove(ip); } ses.shutdownNow(); throw ex; }
  ```

### F-A-11 [MED] [CONFIRMED] `shutdownAll()` leaves the running cycle going and wipes stop requests — restart while the old cycle still runs
- Where: `SyncLotTimer.java:137-147` (`s.shutdown(); ACTIVE.clear(); STOP_REQUESTED.clear();`), `DB_SYNC_SERVER_Timer.java:110-119`
  (`shutdown()` + `clear()`); `DB_SYNC_SERVER.run()` reads `getStatus()` only once (`:109`), loops in `SyncLots` check
  `isStopRequested` (`:1319, :1381, :1424`).
- Category: thread-safety / logic
- Evidence: `shutdown()` lets the in-flight task run to completion (hours for big tables); the registry and `STOP_REQUESTED`
  are cleared immediately.
- Failure scenario: "Остановить MSSQL" during a long cycle → `Status=Stop, Work=false` written while the cycle still runs and at
  its end writes `Work=false, Sync_Status=100`; a new start is accepted at once → two cycles on the same table; stop flags set
  earlier by `requestStop` are deleted, so the running cycle cannot be interrupted by that button.
- Proposed fix: do not clear the registry until the pool is terminated; keep the stop request:
  ```java
  public static void shutdownAll() {
      synchronized (LOCK) {
          for (ScheduledExecutorService s : ACTIVE.values()) { if (s != null && !s.isShutdown()) { s.shutdown(); } }
          STOP_REQUESTED.keySet().addAll(ACTIVE.keySet());     // ask every running cycle to stop
          ACTIVE.keySet().retainAll(java.util.Collections.emptySet()); // (remove only pools that are terminated, see activeTimers)
      }
  }
  ```
  (simplest: leave entries in `ACTIVE` until `SyncLotsRun/LotsRKSyncRun` call `unregister` after the task ends; `RunTimer`
  already replaces entries whose pool `isShutdown()`.)

### F-A-12 [MED] [CONFIRMED] Replication timers are only created for the hard-coded slave `D-0215`; `Start_Time` is ignored
- Where: `src/java/Admin/DB/Sync/DB_Sync.java:272-275`; `DB_SYNC_SERVER_Timer.java:51-59`.
- Category: logic
- Evidence:
  ```java
  if (server.get("IP").toString().equals("D-0215")){ ... server_start_timer.RunTimer(...); }
  ...
  long defTime=24*60*60*1000-(new Date().getTime()-current.getTime());   // computed, never used
  scheduledFuture = ses.scheduleWithFixedDelay(server, 0, timer, TimeUnit.MILLISECONDS);
  ```
- Failure scenario: any other `Role=Slave` row (or the same server after renaming) is listed, tested and "logged" but never
  replicated; the `Start_Time` shown in the UI/log ("Время старта 02:00") has no effect — the first run is immediate and the phase
  drifts with every restart. `Integer.valueOf(Sync_Timer)` NFE (`:58`) propagates to the JSP; `server.getStatus()` NPE at `:47`
  (F-A-02) aborts `DB_Sync.run()` after the table scan.
- Proposed fix: remove the `if`, and schedule from the configured time:
  ```java
  long initialDelay = defTime;   // ms until Start_Time, already computed above (0 <= d < 24 h)
  scheduledFuture = ses.scheduleWithFixedDelay(server, initialDelay, timer, TimeUnit.MILLISECONDS);
  ```
  (decide whether the immediate first run is wanted; if so use `Math.min(defTime, timer)`).

### F-A-13 [MED] [CONFIRMED] Scheduler threads are non-daemon and never stopped on redeploy/shutdown (class-loader leak)
- Where: `DB_SYNC_SERVER_Timer.java:44`, `SyncLotTimer.java:89` (`Executors.newScheduledThreadPool(1)` default factory);
  `web/WEB-INF/web.xml` has no `<listener>`; `shutdownAll()` is only called from two admin servlets.
- Category: leak
- Failure scenario: Tomcat `stop`/redeploy → the `pool-1-thread-1` threads keep running with references to the old
  `WebappClassLoader`, continuing to open DB connections and log to the old `SyncLogHub`; each redeploy leaks a class loader +
  scheduler and two JVMs may replicate concurrently (old and new) until Tomcat is killed.
- Proposed fix: daemon thread factory + a `ServletContextListener`:
  ```java
  private static final java.util.concurrent.ThreadFactory DAEMON = new java.util.concurrent.ThreadFactory() {
      public Thread newThread(Runnable r) { Thread t = new Thread(r, "sync-lot"); t.setDaemon(true); return t; }
  };
  ScheduledExecutorService ses = Executors.newScheduledThreadPool(1, DAEMON);
  // web.xml: <listener><listener-class>servlets.service.SyncContextListener</listener-class></listener>
  //   contextDestroyed → DB_SYNC_SERVER_Timer.shutdownAll(); SyncLotTimer.shutdownAll();
  ```

### F-A-14 [MED] [CONFIRMED] One JDBC connection per query, `Class.forName(...).newInstance()` per call, N+1 patterns in the sync loops
- Where: `Connect.java:27-54`; `BDService.makeRecordIndex :750-800` (per row: `slave.GetArray` + `st_slave.UpdatePR` → 2
  connections and `getColumnTypes` `Select * … LIMIT 0` per row, `UpdatePR :785-786`), `makeBlob :440-456` (one connection
  per inserted row, 10 rows per block), `clearTable :925-950`, `TestTable` (≈15-20 connections per table per pass:
  `registerStructureTableInSqlDbTables :1862-1921` 4 round trips, `GetCount`, `getPrimaryKey` 2 information_schema queries,
  `getTablesNames` for master and every slave, `getTableLastUpdate`, `getTableSyncOptions`, `st.update`), `SyncLots.JoinData :859-865`
  (`Извещение` lookup + connection per new row), `UpdatePR :784-786` (extra connection for column types per call), `delete(usl)` per row (`:1318-1330`).
- Category: performance
- Evidence: `Class.forName(serv.getDriver()).newInstance();` (`:33`) then `DriverManager.getConnection(serv.getURL(), properties)` (`:54`).
- Cost analysis (task item 1): `Class.forName` hits the class-loader cache and takes a few µs (but `ClassLoader.loadClass` is
  `synchronized` in Java 7 → a short global monitor for all DB threads); `newInstance()` allocates an unregistered driver
  object (the driver is registered once by its static initialiser — no growth of `DriverManager`'s list). Both are < 1 % of a
  call. The real cost is the un-pooled connect: TCP handshake + MySQL greeting/auth + `SET NAMES cp1251` ≈ 3-4 round trips,
  2-10 ms on LAN, plus a server thread per connection; on `makeRecordIndex` of a 125 000-row table that is ≥ 250 000
  connections (tens of minutes of pure overhead, 100 % CPU — the effect described in comments `:193-200`).
- Hang risk in `Connect`: `Class.forName`/`newInstance` never block; `DriverManager.getConnection` is bounded by
  `connectTimeout=15000`/`socketTimeout=180000` for MySQL/MariaDB, **not for MSSQL** (`sqljdbc4` ignores unknown properties: no
  socket/query timeout, default login timeout 15 s) and DNS resolution of `MES1`/hostnames is outside `connectTimeout`
  (resolver timeout, SUSPECTED). With an unreachable master a `resolveTableLocation` miss costs 2×15 s per server (`BDService :221-243`).
- Proposed fix: drop `newInstance()`, load once, bound login timeout, log the failure:
  ```java
  private static final java.util.Set<String> LOADED = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
  static { DriverManager.setLoginTimeout(15); }
  try { if (LOADED.add(serv.getDriver())) { Class.forName(serv.getDriver()); } }
  catch (ClassNotFoundException e) { throw new SQLException("JDBC driver not found: " + serv.getDriver(), e); }
  ```
  For MSSQL set `st.setQueryTimeout(60)` in every `SaveIntoBase` statement (`deleteBatchMSSQL`, `insertBatchMSSQL`, `update`, `deleteRQ`).
  Longer term: a tiny per-(IP,DB) single-connection pool with `try/finally` return.

### F-A-15 [MED] [CONFIRMED] `System.gc()` inside block loops and after every status write
- Where: `BDService.java:359-360, 387-388` (every `setSyncStatus`/`clearSyncStatus`), `:540, :651, :787, :803, :823, :837, :954, :969`;
  `SyncLots.java:460`.
- Category: performance
- Failure scenario: a full (stop-the-world in Java 7 default collectors) GC per 2000-row block / per table × 2 on a shared Tomcat
  JVM serving HTTP → periodic freezes of the whole portal during replication; the explicit calls give no benefit (the lists are
  already unreferenced).
- Proposed fix: delete all `System.gc();` lines (and `data_control=null;`), keep `Table_Main_Data=null;`.

### F-A-16 [MED] [CONFIRMED] Replication cannot be started while `slave_servers_list.Sync='Run'` (after a Tomcat restart)
- Where: `DB_SYNC_SERVER_Timer.java:47-77`; `DB_Sync.run :270-275`.
- Category: logic
- Evidence: `if (server.getStatus().equals("Stop")) { … start … } else { ses.shutdown(); Loging.DB_LOG(…, "Сервер уже запущен..."); }`.
- Failure scenario: `Sync` stays `Run` in the DB after a JVM restart (the status is persistent, the timer is not) → pressing
  "Запустить" (`start_mysql` just spawns `DB_Sync(true)`) ends with "Сбой запуска … Сервер уже запущен" and no timer; the
  operator must press "Остановить" first although nothing is running. The old code (commented out `:78-90`) tolerated `Run`.
- Proposed fix: `if (!"Run".equals(status) || !hasActiveTimer(ip))` — i.e. start unless this JVM already has a live pool for
  the IP; the `ACTIVE` registry check at `:35-41` already provides that, so simply drop the status condition:
  ```java
  server.setStatus("Run");   // idempotent
  scheduledFuture = ses.scheduleWithFixedDelay(server, initialDelay, timer, TimeUnit.MILLISECONDS);
  ```

### F-A-17 [MED] [CONFIRMED] `ServerDate.get()/getTime()/getDateStamp()` use 12-hour `hh` — ambiguous times in DB columns and logs
- Where: `src/java/Admin/Servers/ServerDate.java:42` (`"dd.MM.yy hh:mm:ss"`), `:55` (`"yyMMddhhmmss"`), `:70` (`"hh:mm:ss.S"`).
- Category: logic / locale
- Evidence: `SimpleDateFormat` `h` = hour in am/pm (1-12), `H` = hour in day (0-23). 15:04 is rendered `03:04`, midnight `12:00`.
- Failure scenario: `ServerDate.get()` is written into `Date`/`_Date` columns by 15 files (`SyncLots.java:879`, `Files.java`,
  `MdtWrite.java`, `LogError`, …) → 13:30 and 01:30 are indistinguishable; `getDateStamp()` is not monotonic (12:59 → `125959`,
  13:00 → `010000`) so stamped files/ordering break across noon and midnight; `getTime()` makes the live log misleading.
- Proposed fix:
  ```java
  public static String get(){ return get("dd.MM.yy HH:mm:ss"); }
  public static String getDateStamp(){ return get("yyMMddHHmmss"); }
  public static String getTime(){ return get("HH:mm:ss.S"); }
  ```
  (`SimpleDateFormat` is created per call → thread-safe as is.)

### F-A-18 [MED] [CONFIRMED] `TestTable` rebuilds the slave table from the master on *any* error of the status check with a non-atomic DROP+RENAME
- Where: `BDService.java:1602-1617` and `:1715-1730` (catch-all → `recreateTableFromMain`), `:1824-1828` (DROP, then RENAME),
  `:1836-1838` (catch drops the rebuild copy), `:2264-2273` (SQL error while reading status → rebuild).
- Category: logic / data safety
- Evidence:
  ```java
  st.execute("DROP TABLE IF EXISTS `"+SlaveName+"`");
  st.execute("RENAME TABLE `"+RebuildName+"` TO `"+SlaveName+"`");
  ```
- Failure scenario: a transient timeout/connection drop during `getTablesNames`/`GetCount` on one slave (socketTimeout 180 s,
  `max_statement_time`) is treated as "table broken" → a full copy of the table (for `archive_files` 125 000 rows) on every
  check; if RENAME fails after DROP (lock, disconnect) the catch deletes the rebuild copy → the slave is left **without the table**
  until the next check creates it empty. Note also the inverted branch `:2217-2228` (message says "slave has no PK" but the
  condition is `MainPrimaryKey==null`, i.e. the *master* has no PK) → one needless rebuild.
- Proposed fix: rebuild only when the error is a structural one, and swap atomically:
  ```java
  st.execute("RENAME TABLE `"+SlaveName+"` TO `"+SlaveName+"__sync_old`, `"+RebuildName+"` TO `"+SlaveName+"`");
  st.execute("DROP TABLE IF EXISTS `"+SlaveName+"__sync_old`");
  ```
  and in the `catch (Throwable exSrv)` blocks log the error and leave the table alone (status "0") unless
  `ex` is an `SQLException` with SQLState "42S02"/"42S22" (table/column missing).

### F-A-19 [MED] [CONFIRMED] Resolver inconsistency: `Work`/status writers and `TestTable` use hard-coded `bd_sync_tables` on the Control server
- Where: hard-coded: `BDService.java:349, 372, 276` (setSyncStatus/clearSyncStatus/resetWorkStatus), `:1065` (getSyncTableStatus),
  `:1082` (setServerSyncStatus on `slave_servers_list`), `:1103, :1124, :1243` (setTableSync/setTableForce/getSlaveServerN),
  `:1624, :1740` (TestTable `st.update`), `:1961, :1965, :2018, :2023` (normalizeServerColumns, bindSlaveServerToFreeSlot), `:2112, :2114` (getTableSyncOptions);
  resolver-based: `getSaveTableNames :1400`, `getServerTimer :1421`, `getServerSyncStatus :1145`, `getServerWorkStatus :1192`, `setServerWorkStatus :1175`, `setServerSyncData :298`.
- Category: logic
- Evidence: `SaveIntoBase st_Control = new SaveIntoBase("mySql","bd_sync_tables",ControlServer);` vs `TableLocation loc=locateControlTable("bd_sync_tables", ControlServer);`.
- Failure scenario: in exactly the installation the resolver was added for (table created as `BD_Sync_Tables` / in `coordinator`
  instead of `control`, `:1394-1400`), the cycle lists the tables through the resolver, then every `Work=1` write fails with 1146
  (logged SEVERE, ignored): the busy-table protection never works, `clearSyncStatus` never persists status 100 and the
  `TestTable` results (`st.update :1741`) are lost → every pass re-tests and re-syncs all tables. `setServerSyncStatus`
  additionally matches `Name = <IP>` (`:1084`) while `getServerSyncStatus`/`getServerWorkStatus` match `IP` (`:1148, :1195`); when
  `Name` is the host name and `IP` differs, "Запустить" changes nothing.
- Proposed fix: resolve once per `BDService` instance and reuse; unify the column:
  ```java
  private TableLocation locate(String wanted, HashMap server) throws SQLException { return locateControlTable(wanted, server); }
  // in setSyncStatus/clearSyncStatus/resetWorkStatus/getSyncTableStatus/...:
  TableLocation loc = locate("bd_sync_tables", ControlServer);
  SaveIntoBase st_Control = new SaveIntoBase("mySql", loc.table, loc.server);
  // setServerSyncStatus: usl.put("IP", SlaveServer.get("IP").toString());
  ```

### F-A-20 [MED] [CONFIRMED] `DB_SYNC_SERVER` works on a stale table snapshot; disabled tables are still tested every pass
- Where: `DB_SYNC_SERVER.java:36, 115, 153` (`TableSyncData` captured in `DB_Sync.run :256`), `:187` (TestTable for every row
  regardless of `Sync`), `BDService.java:421, 502, 589, 712, 1271` (`Sync.equals("1")` checked only inside the make methods) and the
  misleading "не требуется" log (`:474-478, 560-567`).
- Category: logic / performance
- Failure scenario: a table added to `bd_sync_tables` (or `Sync` switched to 1) after the timer started is never replicated until
  a restart; a table switched to `Sync=0` is still fully `TestTable`d (≈15 connections, status written) on every pass and then
  reported "Cинхронизация … не требуется" although it is disabled.
- Proposed fix: reload the list at the start of each `run()` (`db.getSaveTableNames(ControlServer)`, already resolver-aware) instead
  of relying on the constructor argument, and log "отключена (Sync=0)" in the else branch.

### F-A-21 [MED] [CONFIRMED] `UpdatePR`: a NULL value for a column missing from `FieldTypes` leaves the parameter unbound
- Where: `src/java/Admin/DB/Write/SaveIntoBase.java:824-847` and `:853-875`.
- Category: logic
- Evidence:
  ```java
  if (val!=null && !emptyNumeric) { st.setString(count, val.toString()); }
  else { if (FieldTypes.containsKey(te1)) { ... setNull ... } }     // no else → parameter never set
  ```
  `FieldTypes` comes from `getColumnTypes`, which returns an **empty** map on any SQLException (`GetElementsArray :274-276`); the
  WHERE branch (`:856`) does `FieldTypes.get(uslkey1).toString()` → NPE.
- Failure scenario: metadata query fails/times out once → every following update in that loop fails with "No value specified for
  parameter N" (or NPE) → the whole RecordIndex update phase is lost; `FieldTypes.get(te1).toString()` is `byte[]` for BLOB
  columns (`:825` → F-A-03).
- Proposed fix:
  ```java
  } else { st.setNull(count, FieldTypes.containsKey(te1) ? typeCode(FieldTypes.get(te1).toString()) : java.sql.Types.VARCHAR); }
  // WHERE part: Object t = FieldTypes.get(uslkey1); st.setNull(count, t == null ? java.sql.Types.VARCHAR : typeCode(t.toString()));
  ```

### F-A-22 [MED] [CONFIRMED] `makeRecord`, `makeFullSync(<20000 rows)`, `getDataSQL/getDataRQ` load whole tables (incl. BLOBs) into memory
- Where: `BDService.java:1005, 1009` (`GetArray(null,null,0,0)` of master **and** slave), `:1305-1307` (`GetTable()` for < 20 000 rows),
  `SyncLots.java:954, 967` (whole MSSQL/MySQL tables), `MSSQLStateCheck.scanDuplicates :428-429`, `GetElementsArray.GetTable :834-868`.
- Category: performance / memory
- Evidence: `ArrayList tempMain=main.GetArray(null,null, 0, 0);` (no LIMIT, all columns).
- Failure scenario: this is the "OutOfMemoryError: Java heap space" class (commit ed8da37): a table of 19 000 rows with a few
  MB BLOB each, or `getDataRQ` of a grown MSSQL table, exhausts the heap; the OOM is an `Error`, not caught by
  `catch (Exception)` in `LotsRKSyncRun :115` → `Work` stays `true` forever and the task dies (F-A-02).
- Proposed fix: stream in keyset pages (PK > last, ORDER BY PK, LIMIT 2000) and keep only keys/changed rows; or at least
  catch `Throwable` in `releaseAfterError` callers (`catch (Throwable ex) { releaseAfterError(...); }`).

### F-A-23 [MED] [SUSPECTED] `insertByBlockPR`/`insertBatchMSSQL` bind values by *each row's own* key order while the SQL uses the first row's order
- Where: `SaveIntoBase.java:268-281, 352-364, 403-416` (`te` from row 0; `te1=tempData.keySet().toArray()` per row; `tempData.get(te1[i])`).
- Category: logic
- Failure scenario: rows whose `HashMap` has a different key set/capacity (a row with a missing column, maps built by other code
  such as `JoinData :842-889` where keys are added conditionally) are bound positionally against the first row's column list →
  values written into wrong columns or `ArrayIndexOutOfBoundsException` (→ whole block lost). Today all rows come from `GetArray`
  with identical key sets, so it works by accident.
- Proposed fix: bind by name — `Object v = tempData.get(te[i]); st.setString(i+1, v==null?null:v.toString());` (with `bind(...)`
  from F-A-03), which also tolerates missing keys as NULL.

### F-A-24 [MED] [SUSPECTED] MSSQL `getString()` representations copied verbatim into MySQL (`bit`, `datetime`, `money`)
- Where: `GetElementsArray.GetArray :417-424` (every column via `getString`), `SyncLots.ChangeFieldsAR :1289-1297`, `mergeMySQLRowFromRQ :176` (`Включить` → `Use`), `:787, :886`.
- Category: logic
- Failure scenario: sqljdbc returns `bit` as `true`/`false` and `datetime` as `2024-05-01 12:30:00.0`-style strings; if `LotRK.Use`
  is a numeric column, MySQL strict mode rejects 'true' (non-strict → 0 for every enabled row) and the `Use` comparison in
  `mergeMySQLRowFromRQ` ("true" vs "1") reports a difference on every cycle. Needs the real column types/driver output to confirm.
- Proposed fix: normalise in `ChangeFieldsAR`: `if (v instanceof Boolean) v = ((Boolean) v ? "1" : "0");` is not enough for
  `getString`; read `bit` columns with `getBoolean` in `GetArray` when `getColumnType == Types.BIT` and format dates with `getTimestamp` + `SimpleDateFormat("yyyy-MM-dd HH:mm:ss")`.

### F-A-25 [MED] [SUSPECTED] `SyncLots` mixes the default server and `MainServer` (split-brain when the default ≠ master)
- Where: `SyncLots.java:965, 1317, 1368, 1379, 1422` (`Connect.getConnection("mySql", null)`, `new SaveIntoBase("mySql",TableSql)` — default
  server from `NPK2ServerConstants`), `:1069` (`ClearSQLTable` truncates on the default server), `:859` (`Извещение` lookup on the default),
  vs `AddRowIndex :420-422, :481` (MainServer). Same in `MSSQLStateCheck :192-193, :233-234, :309-310`, `SyncLots.getTableFields :1087`,
  `SaveIntoBase.CreateTable :1059`, `GetElementsArray("mySql",Table)` in `getDataSQL`.
- Category: logic
- Failure scenario: on an installation where `MYSQL_Main_Server` is not the `Role=Master` row (several application servers are
  served by this code), reads come from the default DB while `DeleteSql`/`UpdateSql`/`writeSql` write there too, but `AddRowIndex`
  and the status calculation use `MainServer` → data is split between two servers, status never converges.
- Proposed fix: pass the server explicitly everywhere (`new GetElementsArray("mySql",TableSql,MainServer)`, `Connect.getConnection("mySql", MainServer)`,
  `new SaveIntoBase("mySql",TableSql,MainServer)`).

### F-A-26 [MED] [CONFIRMED] `GetElementsHashMap`/`GetElementsVector`: NPE when `usl` has no `"Sort"`, value `"0"` silently means "no condition"
- Where: `GetElementsArray.java:564, 765` (`usl.get("Sort").toString()`), `:503, 724, 960` (`!usl.get(...).equals("0")` → condition dropped),
  `:581, 782` (`Limit>0` unboxing NPE for `null`), `:502, 723` (`usl.size()` NPE for `null`).
- Category: logic
- Evidence: `if (!usl.get("Sort").toString().equals("0")){ sql=sql+" Order by ";` — commit 61de432 fixed the caller, not the helper.
- Failure scenario: `GetElementsHashMap(uslWithoutSort, …)` throws NPE (the incident of 61de432); `usl.put("Work","0")` selects
  **all** rows (the caller believes it filters), `usl.put("IP","0")` likewise; `SortWay==null` → "Order by `x` null" SQL error.
- Proposed fix:
  ```java
  Object sort = usl == null ? null : usl.get("Sort");
  if (sort != null && !"0".equals(sort.toString())) { ... }
  // and: if (!"0".equals(usl.get(te[i].toString())) || "Sort".equals(te[i].toString())) ... → document that "0" cannot be searched; add a Sign/"Raw" key for exact 0.
  ```

### F-A-27 [MED] [CONFIRMED] `addUslString` produces broken SQL for a map containing only `Sign`/`Sort`; `GetCount` cannot take `Sort`
- Where: `GetElementsArray.java:111-131, 139-156`.
- Category: logic
- Evidence: after `usl.remove("Sign")` the loop does not run but `sql.delete(sql.length()-6, sql.length())` (`:125`) still cuts 6 chars
  from `" where `"` → `... from `t` wh`.
- Failure scenario: `GetArray(usl={Sort:"ID", Sign:">"}, …)` → SQLException on every call; `GetCount(usl)` with a `"Sort"` key →
  "`Sort`='ID'" unknown column.
- Proposed fix: covered by the non-mutating `addUslString` of F-A-04 (`if (copy.isEmpty()) return sql;` and `copy.remove("Sort")`).

### F-A-28 [MED] [CONFIRMED] `Servers.getActiveServer` throws `IndexOutOfBoundsException` when no active server is online
- Where: `src/java/Admin/Servers/Servers.java:231-235`; `ApplicationTest :44-45` (`status.equals("1")` NPE on no row);
  `test_server :289-291` and `DB_Sync.test_server :58-60` (`speed.get("Read").toString()` NPE when `Test_mySQL_Server` failed).
- Category: logic
- Evidence: `else if (res.isEmpty()){ String mes=...; Error(mes); } data=(HashMap)res.get(0);`
- Failure scenario: all servers of a type offline → the servlet calling `getActiveServer` (`Ajax/ActiveServer.java:43`) dies with
  an uncaught `IndexOutOfBoundsException` instead of an empty result; when `Test_mySQL_Server` hits a SQLException the empty
  `speed` map NPEs in `getMYSQLServers` → `SyncLots` constructor → F-A-02 chain.
- Proposed fix: `if (res.isEmpty()) { Error(mes); return data; }`; `test = status != null && status.equals("1");`;
  `Object r = speed.get("Read"); result.put("ReadTime", r == null ? "Error" : r.toString());`.

### F-A-29 [MED] [SUSPECTED] `Servers.getHostName()` performs a reverse-DNS lookup on every call (`getServerID` is on the hot path)
- Where: `Servers.java:157-193` (`in.getHostName()` at `:186`), used by `getServerID :99` → `Loging.LOG_ALL :158` (every `DB_LOG`/`MS_DB_LOG`),
  `getSyncDirectory :135, 139`, `Send.DataToAllServers :57`, `NPK2ServerConstants.get_SERVER_DIRECTORY`.
- Category: hang / performance
- Failure scenario: `InetAddress.getHostName()` does a reverse lookup the first time per address (no positive cache) → with a
  slow/dead DNS each log write/servlet call blocks for the resolver timeout (seconds); the "servers hang" class of 7aa2dff.
  Also `tr.contains("172")` (`:170`) matches `192.168.1.172`, IPv6 hex groups and picks the **last** match.
- Proposed fix: compute once and cache; compare by address:
  ```java
  private static volatile String cachedHost;
  public String getHostName(){
      String h = cachedHost; if (h != null) return h;
      ... existing loop, but choose the first non-loopback IPv4 site-local address: if (i instanceof Inet4Address && i.isSiteLocalAddress()) { in = i; break; }
      h = in != null ? in.getHostAddress() : InetAddress.getLocalHost().getHostName();   // no reverse lookup for the address
      cachedHost = h; return h;
  }
  ```

### F-A-30 [MED] [SUSPECTED] `SyncLots` constructor / `RunTimer` / `MSSQLStateCheck.getLot()` do seconds of synchronous DB work on the HTTP request thread
- Where: `SyncLots.java:49-68, 69-100, 368-400`; callers `SyncLotTimer.RunTimer :96, 106` (from `servlets/service/DB/Servlet/SyncMSSQL :55-58`,
  `Sync1CZakaz`, `SuncLotsRK`, `SyncMSKRQ`, `SyncNomenklatura`, `SyncRTypes`, `SyncLotsData`, `web/syncData.jsp :1290`), `MSSQLStateCheck :49`,
  `DB_Sync.run()` executed synchronously by `DB_Sync_Start :38` and `Get_DB_Tables_Sync_Status :46`.
- Category: hang / performance
- Evidence: the constructor calls `getMYSQLServers()` (→ `test_server` for master + every slave: `CreateTableIfNotExist` + `Test_mySQL_Server` writes)
  + `getControlServerLight()` (up to 8 connections) + `testControlServertables()` (6 × SHOW TABLES + registry read) + `getTableFields()`.
- Failure scenario: one offline server = 15 s `connectTimeout` per attempt × several attempts → "Запустить MSSQL" (7 tables →
  7 constructors) or the state check blocks the Tomcat worker for minutes (browser/connector timeout, no feedback).
- Proposed fix: move the constructor's work into a lazily initialised method executed inside the runnable (`SyncLots` =
  plain holder; `lot.init()` inside the `try` of `run()`), make `RunTimer` only register and schedule.

### F-A-31 [MED] [CONFIRMED] `BDService.log` grows without bound in the long-lived `DB_SYNC_SERVER` instance
- Where: `BDService.java:37, 55-59` (`log.add(mes)`); `DB_SYNC_SERVER.java:39, 46` (one `BDService` for the lifetime of the timer).
- Category: leak
- Failure scenario: `log` is only reset inside the `make*` methods; `TestTable`, `registerStructureTableInSqlDbTables`,
  `recreateTableFromMain`, `setSyncStatus`, `clearSyncStatus`, `getTableSyncStatusByIndex` append 10-20 lines per table per pass to the
  same list. When no table needs syncing (steady state) the list grows pass after pass (~100 tables × 15 lines × 8 passes/day ≈ 50 MB over a month).
- Proposed fix: keep a bounded deque (`ArrayDeque`, max 2000) or clear at the start of `TestTable`/each `run()`; drop the duplicate buffer — `SyncLogHub` already keeps the ring.

### F-A-32 [MED] [CONFIRMED] `resolveTableLocation`/`hasControlTables` open up to 8 connections per call and retry unreachable servers on every miss
- Where: `BDService.java:117, 146` (2 connections per server), `:197-200` (`hasControlTables` = 2 searches → up to 4 connections),
  `:221-243` (fallback to master and default: up to 6 more), callers `Servers.getControlServerLight :353, 364` (every `getMYSQLServers`, every
  `Loging`-free page poll), `locateControlTable :254-261` (each status read/write in the cycle).
- Category: performance / hang
- Failure scenario: when the master or the default server is down, every miss costs 2 × 15 s per server (`connectTimeout`) → a
  cycle with several control lookups per table spends minutes per table in timeouts; `getControlServerLight` is also called from the
  JSP poll every 5 s.
- Proposed fix: cache the resolved location per (server key, table name) for the lifetime of the `BDService` instance/one cycle
  (`HashMap<String,TableLocation> RESOLVED` keyed by `serverKey(server)+"|"+wanted.toLowerCase()`), invalidate after N minutes.

### F-A-33 [MED] [CONFIRMED] `Send.DataToAllServers` always returns `null`; `Send.Data` leaks streams and swallows errors
- Where: `src/java/Admin/Send/Send.java:24-43, 50-64`.
- Category: logic / leak / security
- Evidence: `Object[] result=null; ... return result;` (never assigned); `OutputStream outstream = con.getOutputStream(); ObjectOutputStream oos = …;
  InputStream instr = con.getInputStream(); ObjectInputStream inputFromServlet = …;` — none closed; `catch (IOException | ClassNotFoundException ex) {}` empty.
- Failure scenario: callers reading the result get `null` (NPE or silent "no answer"); the sends are sequential with 15 s + 60 s
  timeouts per unreachable server on the request thread (`CompressFile.java:96`); `ObjectInputStream.readObject()` deserialises
  whatever the remote host sends (gadget risk from any host listed in `ServerList`); `s.getServerID()` is re-queried inside the loop (DB + reverse DNS per server).
- Proposed fix:
  ```java
  int my = s.getServerID();                       // once
  ArrayList<Object> replies = new ArrayList<Object>();
  for (Object server : ServerList) { HashMap m = (HashMap) server;
      if (Integer.parseInt(m.get("ID").toString()) == my) continue;
      replies.add(Data(temp, servlet, m.get("IP").toString(), Integer.parseInt(m.get("Port").toString()))); }
  return replies.toArray();
  // Data(): try { ... } finally { closeQuietly(oos); closeQuietly(outstream); closeQuietly(inputFromServlet); closeQuietly(instr); } and log the exception
  ```

### F-A-34 [MED] [CONFIRMED] `Server_Options`: NPE on missing keys, empty database for unknown roles, `null` URL for non-MySQL types, no port for MSSQL
- Where: `src/java/Admin/Servers/Server_Options.java:31-33, 48-49, 54, 85-86` (`data.get(...).toString()`), `:62-67` (default `schema=""`),
  `:80-82` (`RqSql`), `:120-127` (default branch: MySQL driver + `information_schema`), `:157-169` (`getURL` returns `null` for any other type), `:160` (Port never used for MSSQL).
- Category: logic
- Failure scenario: (1) a server map without `Login`/`Role` (e.g. the `Schema_Override` clones are fine, but JSP-built maps) → NPE
  thrown as `SQLException`-masked failure in `Connect.getConnection`; (2) `Role` not in {Master, Slave, Control, mySql_SHEMA}
  (e.g. `""`/NULL read as `"0"` by `getRowHash`) → URL `jdbc:mysql://host:port/` → every query fails with "No database selected" (1046);
  (3) `Type="Access"` (used by `GetElementsArray("Access", …)` in `selectColumns`) → `com.mysql.jdbc.Driver` + `information_schema`
  and `getURL()==null` → `DriverManager.getConnection(null)`; (4) `Driver` key with an unexpected value → `getURL()==null`;
  (5) MSSQL URL ignores `Port` (works today only because `IP` carries the instance name `SQL4\SQLAPPS`).
- Proposed fix: validate and fail loudly, use the configured DB as default:
  ```java
  String role = data.get("Role") == null ? "" : data.get("Role").toString();
  ... default: schema = data.get("DB") == null ? "coordinator" : data.get("DB").toString();   // (1)(2)
  // getURL(): if (url == null) throw new IllegalStateException("Unsupported DB type: " + Type);  (callers already handle SQLException via a wrapper)  (3)(4)
  // MSSQL: url="jdbc:sqlserver://"+IP+(Port!=null && !Port.isEmpty()?":"+Port:"")+";databaseName="+DATABASE;
  ```
  null-safe getters: `data.get("IP")==null?null:...` with an `IllegalArgumentException("ServerList row without IP/Port/Login")`.

### F-A-35 [LOW] [CONFIRMED] `Connect.getConnection`: empty `catch` for driver errors, `Properties.setProperty(user, null)` NPE, `cp1251` hard-wired
- Where: `src/java/Admin/DB/Connect/Connect.java:32-36, 38-41, 52-53`.
- Category: robustness
- Evidence: `catch (ClassNotFoundException | IllegalAccessException | InstantiationException e) { }`.
- Failure scenario: missing driver jar → every call ends as "No suitable driver found" without the root cause; `setUser(null)` → NPE;
  `characterEncoding=cp1251` silently transcodes `utf8` columns.
- Proposed fix: see F-A-14 (`throw new SQLException("JDBC driver not found…", e)`); `if (serv.getUser()==null) throw new SQLException("no user for "+Type)`.

### F-A-36 [LOW] [CONFIRMED] `getServerWorkStatus` NPE on a missing row; `getServerSyncStatusValue` NumberFormatException on `""`
- Where: `BDService.java:1196` (`t.get(usl, "Work").equals("1")`), `:330-331` (`Double.valueOf(t.get(Server_N).toString())` — a
  `RuntimeException` inside a method that only declares `SQLException`, thrown at the end of every cycle `DB_SYNC_SERVER :326`
  → "КРИТИЧЕСКАЯ ОШИБКА" mail for a successful pass).
- Proposed fix: `Object w = t.get(usl,"Work"); result = w != null && w.equals("1");`; skip non-numeric values with a `try { … } catch (NumberFormatException)`.

### F-A-37 [LOW] [CONFIRMED] `getTableLastUpdate` hard-codes schema `coordinator` for every server
- Where: `BDService.java:1474-1487` (`usl.put("TABLE_SCHEMA", "coordinator")`); `GetElementsArray.getPrimaryKey :180` (`shema="coordinator"`, two information_schema queries when the DB is named differently).
- Failure scenario: `Update_Time` is always `""` on servers whose DB is not `coordinator` (Control role → `control`), and the extra
  information_schema query (slow on MySQL 5.x, the 60 s timeout reported in the comments) is paid on every call.
- Proposed fix: query `TABLE_SCHEMA = DATABASE()` first (as `getPrimaryKey` already does as fallback) and drop the hard-coded value.

### F-A-38 [LOW] [SUSPECTED] `searchTableOnServer` step 2 may pick a same-named table from an unrelated database
- Where: `BDService.java:150-155, 163-172`.
- Evidence: `… FROM information_schema.TABLES WHERE LOWER(TABLE_NAME)='x' AND TABLE_SCHEMA NOT IN (…) ORDER BY CASE WHEN TABLE_SCHEMA = DATABASE() THEN 0 ELSE 1 END, TABLE_SCHEMA LIMIT 1`.
- Failure scenario: a backup/legacy DB (`old`, `bak`) that still contains `slave_servers_list` becomes the control DB whenever the
  current DB lacks the table → settings/journals are read and **written** there.
- Proposed fix: restrict to an explicit allow-list (`coordinator`, `control`) or require the schema name to be configured
  (`Schema_Override` only from `ServerList`), otherwise return `null` with diagnostics.

### F-A-39 [LOW] [CONFIRMED] `DeleteAll`/`Trancate`/`CreateTableIfNotExist` and `contains()` are case-sensitive while the rest of the code tolerates case
- Where: `BDService.java:1457-1458` (`!Tables.contains(TableName)`), `:1772`, `:2066` (`contains(CleanName)||contains(CleanName.toLowerCase())`), `:1553`.
- Failure scenario: on Linux MySQL with `lower_case_table_names=1` (tables stored in lower case) `contains("LotRK")` is false →
  `CreateTable` is attempted each call → "table already exists" SQLException propagates from `DB_Sync.run :249` (whole start aborts,
  caught only as "ОШИБКА"), and from `SyncLots.getTablesSyncOptions :320`.
- Proposed fix: compare case-insensitively (`for (Object t : Tables) if (t.toString().equalsIgnoreCase(TableName)) …`) and use the actual name found.

### F-A-40 [LOW] [CONFIRMED] `SaveIntoBase.delete(HashMap)`/`deleteRQ()` always return `false`; `update(HashMap Fields, String source, String out, HashMap usl)` builds invalid SQL
- Where: `SaveIntoBase.java:686-710` (`s` never set), `:717-733`, `:628-659` (`builder.append("where ")` right after the last identifier →
  "`…col`where `a`='1'`), `:966-1004` (`update(usl,data,base)`: `usl==null` → `executeUpdate(null)`; empty `usl` → `delete(length-4)` yields
  "… W"; NULL text values become `''`).
- Proposed fix: `s = st.executeUpdate(sql) > 0;`; insert a space (`" where "`); in `update(..., base)` `if (usl == null || usl.isEmpty()) sql = sql_b.toString();`.

### F-A-41 [LOW] [CONFIRMED] `GetElementsArray.GetArray` with an empty `Fields` list builds "Select  from"; `Limit==null` NPE
- Where: `GetElementsArray.java:324-329, 350, 370, 581, 782`.
- Proposed fix: treat `Fields != null && !Fields.isEmpty()` (as `selectColumns` does); null-safe `Limit`.

### F-A-42 [LOW] [CONFIRMED] `getTableSyncStatusByIndex`: inverted diagnostic and a rebuild when the *master* has no PK
- Where: `BDService.java:2199-2228`.
- Proposed fix: log "у ОСНОВНОГО сервера нет первичного ключа" and simply `return getTableSyncStatus(...)` (no rebuild — the slave's PK is the better one).

### F-A-43 [LOW] [CONFIRMED] `normalizeServerColumns`/`registerStructureTableInSqlDbTables` execute DDL and SQL with table names taken from the DB
- Where: `BDService.java:1879` (`ALTER TABLE sql_db_tables ADD COLUMN BD` on the default server), `:1887, :1919` (concatenated
  `CleanName`), executed for **every** table on **every** `TestTable` (3-4 round trips each).
- Proposed fix: run once per JVM (`static volatile Boolean bdColumnChecked`) or only when `present==0`; keep `CleanName` sanitised as now.

### F-A-44 [LOW] [CONFIRMED] `NumericDateColumnsCache` is static, never invalidated and keyed without the server
- Where: `SaveIntoBase.java:910, 926, 951-955`.
- Failure scenario: a column changed from VARCHAR to INT is treated as text until redeploy (`''` written, strict-mode error); two servers
  with the same catalog/table but different schemas share one entry.
- Proposed fix: key = `base.getMetaData().getURL()+"|"+catalog+"|"+table` and clear the cache in the context listener (F-A-13).

### F-A-45 [LOW] [CONFIRMED] Un synchronised static collections
- Where: `SyncLots.java:1308` `WarnedUnknownFields` (`HashSet` read/modified from timer threads and JSP without synchronisation),
  `SyncLogHub.java:114-118` (`trim` → `ArrayList.remove(0)` copies 2000 refs under `LOCK` on every log line once the ring is full),
  `SyncProgress.java:43` (`PROGRESS` keys grow with every distinct transient table name — `__sync_rebuild`, lower-case variants).
- Proposed fix: `Collections.synchronizedSet(new HashSet())` for `WarnedUnknownFields`; `ArrayDeque`/ring index for `SyncLogHub`;
  delete `PROGRESS` entries older than a day or cap the map size.

### F-A-46 [LOW] [CONFIRMED] `makeBlob` is the only method still using `Double.valueOf(CurrentTable.get(...).toString())`
- Where: `BDService.java:418` (NPE on a `Servernull_*`/NULL status; the other five methods use `parseSyncStatus`), `:421` `& sync` with
  `CurrentTable.get("Sync").toString()` (also `:502, :589, :712, :1271`). `GetElementByID.getValue :112` NPE on a NULL column.
- Proposed fix: `double SyncStatus = parseSyncStatus(CurrentTable, server_N);` and `"1".equals(CurrentTable.get("Sync"))`;
  `result = t_hash.get(Field) == null ? "" : t_hash.get(Field).toString();`.

### F-A-47 [LOW] [CONFIRMED] `LotDedup`: rows with neither lot code nor numbers are logged as "warning" instead of "error"
- Where: `LotDedup.java:205-207` (`numbersEmpty ? "пустой набор номеров" : "отсутствует код партии…"`), consumed by `SyncLots.logDeleteRows :604`.
- Proposed fix: `lotStr.isEmpty() || "0".equals(lotStr) ? "отсутствует код партии заказа (LotCode)" : "пустой набор номеров"`.

### F-A-48 [LOW] [CONFIRMED] `SyncLots.GetStatus/GetWork/SetStatus/setWork/getTablesSyncOptions` use hard-coded lowercase `synctablesrq`
- Where: `SyncLots.java:1008, 1020, 1036, 1052, 349` vs `:292-300` (case detection). On `lower_case_table_names=0` servers where
  the table is `SyncTablesRQ` every read returns "Stop"/false and the timer shuts itself down at the first tick.
- Proposed fix: use the same detection (`AllTables.contains(table.toLowerCase())`) in all four methods, or `BDService.resolveTableLocation`.

### F-A-49 [LOW] [CONFIRMED] `SyncLots.getTablesSyncOptions`: NPE for a table missing from `getTableNamesMap`; whole row re-written
- Where: `SyncLots.java:327` (`TableNames.get(TableName).toString()`), `:349-350` (`st.update(usl, result)` writes every column of the row back,
  turning NULL text columns into `''`). `SyncLots.AddRowIndex :419, 421` NPE/NFE on a bad `Sync_Status`.
- Proposed fix: `String ms = (String) TableNames.get(TableName); if (ms == null) throw new SQLException("Нет соответствия MSSQL для " + TableName);`;
  update only `Sync_Status`.

### F-A-50 [LOW] [CONFIRMED] `MSSQLStateCheck`: connection leak in `testConnection`, "нет/недоступна" conflates errors, locale-dependent percent
- Where: `MSSQLStateCheck.java:102-120` (not closed on exception), `:172-180` (any SQLException reported as "table missing"),
  `:213` (`String.format("%.2f")` → comma in ru locale).
- Proposed fix: try-with-resources; `catch (SQLException ex) { return "ошибка: " + ex.getMessage(); }`; `String.format(java.util.Locale.ROOT, …)`.

### F-A-51 [LOW] [CONFIRMED] `Servers.testMSSQLServer(server)` ignores its argument and swallows errors; `getIPLocal` returns "host/ip"
- Where: `Servers.java:64-90` (`new GetElementsArray("MSSql","Номенклатура")` — default server; `catch (SQLException ex) {}` empty;
  `Fields` unused), `:198-215` (`return in.toString();` → `"D-0215/172.16.1.5"`, not an IP).
- Proposed fix: pass `server` (`new GetElementsArray("MSSql","Номенклатура",server)`), log the exception, return `in.getHostAddress()`.

### F-A-52 [LOW] [CONFIRMED] Dead/obsolete code that still carries the old defects
- `BDService.clearTable :896-971` (private, no callers — docs still describe it; `while(true)` with `continue` on a NULL key never advances
  `lastKey` → infinite loop if ever re-enabled), `GetElementsArray.GetColumnNames(Connection, HashMap) :937-1020` (closes caller's connection,
  empty catch), `GetElementsArray.listNew :1098-1147` (empty catch), `GetQuery :58-60` (empty `finally`), `ID_By_Name :23-24` (NPE on missing keys),
  `DB_SYNC_SERVER :302-307` (`temp_log==null` never true), `SyncLots.insert(Vector)`/`insertMSSQL` path with string-built INSERT (`SaveIntoBase :67-104`).
- Proposed fix: delete or fix with the same patterns as above.

---

## Sweeps

### S1. `static` non-final / mutable state (type, writer, thread, synchronised?)

| # | Field | Type | Who writes | Thread | Sync? | Growth |
|---|---|---|---|---|---|---|
| 1 | `SyncLogHub.nextID` (`:50`) | `long` | `log()` | any (request threads, scheduler threads) | yes (`LOCK`) | — |
| 2 | `SyncLogHub.MYSQL_LOG`, `MSSQL_LOG` (`:52-53`, final) | `ArrayList<HashMap>` | `log()`, `clear*()` | any | yes | bounded 2000 (`trim` O(n) under lock) |
| 3 | `SyncLogHub.DB_MARK` (`:59`) | `HashMap<String,Long>` | `setDbMark()` | JSP + sync | yes | 2 keys |
| 4 | `SyncProgress.PROGRESS` (`:43`) | `HashMap<String,HashMap>` | `set/done/error` | scheduler + JSP | yes (`LOCK`) | bounded by distinct table names (unbounded in theory, F-A-45) |
| 5 | `SyncProgress.NOTICES`, `CHECKS`, `checksTime` (`:45-49`, `checksTime` non-final) | maps / `String` | `putNotice/putCheck/clearNotices` | JSP + scheduler | yes | bounded |
| 6 | `DB_SYNC_SERVER_Timer.ACTIVE` (`:27`, final) | `HashMap<String,ScheduledExecutorService>` | `RunTimer`, `shutdownAll` | request threads, scheduler thread (self `shutdown`) | yes (`LOCK`) — but check-then-act gap (F-A-10) | bounded |
| 7 | `SyncLotTimer.ACTIVE`, `STOP_REQUESTED` (`:33, :39`) | maps | `RunTimer`, `requestStop`, `unregister`, `shutdownAll` | request threads + scheduler thread | yes | bounded |
| 8 | `SaveIntoBase.NumericDateColumnsCache` (`:910`) | `HashMap<String,HashSet>` | `numericDateColumns()` | any | yes (read & write under sync) | grows with tables/servers, never invalidated (F-A-44) |
| 9 | `SyncLots.WarnedUnknownFields` (`:1308`) | `HashSet<String>` | `ChangeFieldsAR` | scheduler threads (7 tables) + JSP | **no** | bounded by column names |
| 10 | `Server_Options` fields | final | — | — | — | — (instance) |
| 11 | `BDService.log` (instance `:37`) | `ArrayList` | `setLog` | scheduler thread (one `DB_SYNC_SERVER` per slave) | no (single thread) | **unbounded** in long-lived instance (F-A-31) |
| 12 | `DB_SYNC_SERVER.log`, `DB_Sync.log`, `SyncLotsRun.log`, `LotsRKSyncRun.log` (instances) | `ArrayList` | `log_text` | scheduler / JSP thread | no (single thread) | reset per run (DB_SYNC_SERVER), **not** reset in SyncLotsRun on repeated errors (2 lines/run) |
| 13 | `NPK2ServerConstants.BlockTables/SERVER_DIRECTORY` (outside area, used by `testBlockTables`) | static cache | first call | any | no | cached forever |

### S2. JDBC connections obtained in the area and whether `close()` is guaranteed

| File:line | Method | Closed on success | Closed on exception | Note |
|---|---|---|---|---|
| `Connect.java:54` | `getConnection` | n/a (returns) | — | `Class.forName().newInstance()` per call, empty catch |
| `BDService:117,146` | `searchTableOnServer` | yes (nested try/finally) | yes | 2 connections per server per call |
| `BDService:1294` | `makeFullSync` | yes (`finally :1342`) | yes | `base.close()` outside inner try but inside `finally` |
| `BDService:1376` | `getTablesNames` | yes (`:1383-1385`) | **no** | leak |
| `BDService:1783,1799,1824,1836,1862,1894,2071,2082` | rebuild/registry/create | yes (TWR) | yes | `:1918` Statement not closed (freed by connection) |
| `GetElementsArray:141,182,251,291,907` | GetCount/getPrimaryKey/getColumnTypes/GetArray/getColumnsMeta | yes (TWR) | yes | |
| `GetElementsArray:612` | `GetElementsVector(3-arg)` | yes (`:614`) | **no** | 7-arg closes only on success |
| `GetElementsArray:634` | `GetElements(4-arg)` | yes (`:641`) | **no** | |
| `GetElementsArray:685` | `GetDistinctElements(2-arg)` | only via 7-arg | **no** | `base` may be `null` → NPE |
| `GetElementsArray:822` | `GetList` | **no** | **no** | never closed |
| `GetElementsArray:834,871` | `GetTable`, `GetColumnNames()` | yes | **no** | |
| `GetElementsArray:937` | `GetColumnNames(Connection,HashMap)` | closes **caller's** `base` (`:1014`) | **no** (st/rs never) | contract violation |
| `GetElementsArray:1023,1048,1057,1069,1081` | `GetElementsHashMap*` wrappers | yes (finally) | yes | |
| `GetElementByID:65,119,165,195,273` | get/get(usl)/getFile/getRow/getRowHash | yes | **no** | `rs` never closed explicitly |
| `GetElementByID:327` | `getDataList` | yes (TWR) | yes | |
| `GetQuery:38` | `getData` | yes (TWR) | yes | |
| `SaveIntoBase:109` | `insertMSSQL` | yes (finally) | yes | |
| `SaveIntoBase:187,265,545,719,754,768,784` | insert/insertByBlockPR/insert(file)/deleteRQ/update/updateRQ/UpdatePR | yes (TWR) | yes | statements closed with connection |
| `SaveIntoBase:314,397,482` | transactionalReplace/insertBatchMSSQL/deleteBatchMSSQL | yes (finally) | yes | |
| `SaveIntoBase:593,630,663,689` | insert(fields)/update(fields)/delete×2 | yes (finally) | yes | |
| `SaveIntoBase:1012` | `DeleteAll` | **no** | **no** | |
| `SaveIntoBase:1031` | `Trancate` | **no** | **no** | called per BLOB sync |
| `SaveIntoBase:1065,1091,1101` | `CreateTable/DropTable/create` | yes | **no** | |
| `SyncLots:481` | `AddRowIndex` full branch | yes (finally) | yes | |
| `SyncLots:1176` | `checkAndAddMissingColumns` | yes (finally) | yes | |
| `SyncLots:1379,1422` | `UpdateSql/writeSql` | yes (finally) | yes | default server |
| `MSSQLStateCheck:85` | `isMSSQLReachable` | yes | nothing opened | |
| `MSSQLStateCheck:105` | `testConnection` | yes (`:113`) | **no** | |

### S3. Threads / timers / executors

| Where | Created | Daemon? | Shut down | On redeploy |
|---|---|---|---|---|
| `DB_SYNC_SERVER_Timer.java:44` `Executors.newScheduledThreadPool(1)` per slave IP | `RunTimer` (JSP `start_mysql` → `DB_Sync`) | **no** (default factory) | `shutdown()` on `Sync=Stop` tick (`DB_SYNC_SERVER:390`) or `shutdownAll()` (stop servlet) | **never** — no `ServletContextListener`; thread survives `stop`, pins class loader, keeps replicating (F-A-13); check-then-act race (F-A-10) |
| `SyncLotTimer.java:89` pool per table | `RunTimer` (7 servlets + JSP) | **no** | `shutdown()` on `Status=Stop` tick or `shutdownAll()`; in-flight cycle not interrupted, stop flags cleared (F-A-11) | **never** (F-A-13) |
| `DB_SYNC_SERVER` task | `scheduleWithFixedDelay` | — | dies permanently on any uncaught exception (F-A-02) | — |
| `SyncLotsRun`/`LotsRKSyncRun` tasks | idem | — | idem | — |
| `new Thread(new DB_Sync(true))` (`web/syncData.jsp:1219-1221`) | JSP | yes (`setDaemon(true)`) | one-shot | fine; but `DB_Sync.run()` also executed synchronously on request threads by `DB_Sync_Start :38`, `Get_DB_Tables_Sync_Status :46` |
| `Thread.sleep(20000)` ×10 (`DB_SYNC_SERVER:239`) | scheduler thread | — | bounded 200 s (comment says 5 min) | — |
| `LogError.MAIL_QUEUE` (outside area, used via `Servers.Error`) | static executor | daemon (per its code) | never | outside area |

### S4. File / stream I/O

| Where | Resource | Closed on success | Closed on exception |
|---|---|---|---|
| `Send.java:30-34` `Send.Data` | `OutputStream`, `ObjectOutputStream`, `InputStream`, `ObjectInputStream` from `URLConnection` | **no** | **no** |
| `SaveIntoBase.java:538` `ByteArrayInputStream` (no close needed) | — | n/a | n/a |
| `GetElementByID.java:176-179` `rs.getBlob(...)` read fully into `byte[]` (memory only) | — | n/a | — |
| No file I/O in the area. `CreateTable` executes DDL/`Data` scripts from DB rows (`:1075-1081`), no streams. | | | |

### S5. SQL strings built with request parameters or DB data (no escaping)

| Site | Values | Source | Escaped? |
|---|---|---|---|
| `GetElementsArray.java:123` `addUslString` (used by `GetCount`, `GetArray`) | all `usl` values | request params (JSPs/servlets), DB data (`getTableSyncStatusByIndex` `MainIndex`, `SyncLots :447` `MainIndex`), server IPs | **no** (NPE on null) |
| `GetElementsArray.java:505,508` `GetElementsVector` | `usl` values | request params, JSP | **no** |
| `GetElementsArray.java:741,758` `GetElementsHashMap` | `usl` values | request params (`syncData.jsp`, `Servers :226`), `SyncLots :979` | **no** |
| `GetElementsArray.java:964,967` `GetColumnNames(conn,usl)` | `usl` values | `WriteRunsTTS100/W2200` (other copy) | **no** |
| `GetElementsArray.java:190-191,201,221` `getPrimaryKey` | `Table` | code/DB | name only |
| `GetElementsArray.java:878` `OBJECT_ID('"+Table+"')` | `Table` | code | no |
| `GetElementsArray.java:882` `SHOW COLUMNS FROM` | `Table` | code | no |
| `GetElementByID.java:70,73` `get(ID,Name,IDName)` | `ID` | request params (`ID_By_Name`), DB | **no** |
| `GetElementByID.java:135-147` `get(usl,Field)` | `usl` values | request params (`Servers :41-44`, `Program_Update :37`, `Test_mySQL_Server :445`) | **no** |
| `GetElementByID.java:170,173` `getFile` | `Usl_Value` | request params | **no** |
| `GetElementByID.java:198,285` `getRow`, `getRowHash` | `ID` | request params, DB | **no** |
| `GetElementByID.java:340-344` `getDataList` | `usl` values | request params (`Program_Update`) | **no** |
| `SaveIntoBase.java:86-101` `getInsertString(Data,Type)` (→ `insertMSSQL`) | all values | `MSK/RQ/MSK.java :494,559` | **no** (null → "0") |
| `SaveIntoBase.java:598-616` `insert(fields…)` | `out`, `source`, `usl` | code/request | **no** |
| `SaveIntoBase.java:637-650` `update(Fields,source,out,usl)` | idem | code | **no** |
| `SaveIntoBase.java:667` `delete(id,idValue)` | `idValue` | request params, DB | **no** |
| `SaveIntoBase.java:694-699` `delete(usl)` | `usl` values | DB rows (`SyncLots.DeleteSql`), request | **no** |
| `SaveIntoBase.java:721-726` `deleteRQ` | `usl` values | DB/request | **no** |
| `SaveIntoBase.java:970-1002` `update(usl,data,base)` | **all** `data` and `usl` values | request params (every JSP `st.update`), DB rows (`TestTable :1625,1741`, `SyncLots :350`, `UpdateSql :1390` full rows) | **no** |
| `SaveIntoBase.java:1085,1094,1110-1124` DDL with `Table`/column definitions | `Table`, map values | code/DB (`create(Fields,"HEAP")`) | no |
| `BDService.java:150-155` information_schema search | `safe` (escaped `'`→`''`) | DB/table names | yes |
| `BDService.java:1785,1896,2073` `SHOW CREATE TABLE` | `CleanName` | DB table names | backticks stripped |
| `BDService.java:1887,1919` sql_db_tables registry | `CleanName`, `DBName` | DB | `'` stripped only |
| `BDService.java:1299,1801-1802,1826-1827,1837` DDL | `TableName`/`RebuildName` | DB | no |
| `BDService.java:1987,2028` `st.update(usl, result)` | status strings, `Update_Time` | DB | via `update()` — **no** |
| `SyncLots.java:303,528,862,979,1012,1061` `usl` maps | `Name`, `Code` | `synctablesrq` rows, MSSQL data | **no** |
| `SyncLots.java:485-486` `DELETE FROM` | `TableName` | code | no |
| `SyncLots.java:1185` `ALTER TABLE` | `TableSql`, `colName`, type | DB metadata | no |
| `SaveIntoBase.java:449-453,487` MSSQL INSERT/DELETE | `Table`, `KeyField` | code | no |

Prepared (safe): `insertByBlockPR`, `insert(Data, base)`, `insert(Data,file,Field)`, `insertBatchMSSQL`, `deleteBatchMSSQL`, `UpdatePR`, `GetQuery`.

### S6. Swallowed exceptions (empty catch or print-only) and what the user is left with

| Where | Catch | Effect |
|---|---|---|
| `Connect.java:34-36` | empty | "No suitable driver" instead of the real cause (F-A-35) |
| `BDService.java:140-142,184-186` | diag only | intended (diagnostics returned) |
| `BDService.java:282-284,307-309,356-358,384-386,1070-1072,1089-1091,1110-1112,1131-1133,1150-1152,1178-1180,1197-1199` | log SEVERE only | status/Work not written, caller sees stale value, no live-log entry |
| `BDService.java:467-470,1051-1054,1362-1365` | `setLog` + SEVERE | Work=1 stays (F-A-01) |
| `BDService.java:1524-1526,1582-1584,1590-1592,1602-1617,1651-1653,1701-1703,1715-1730,1775-1777,1832-1840,1920,1924-1927,1988-1990,1997-1999,2035-2037,2092-2096,2222-2225,2259-2274,2268-2271` | one line with `getSimpleName()` only | root cause (SQL text, error code) lost — "ошибка скрыта" by design; F-A-18 (rebuild on any error) |
| `BDService.java:400-402` (`parseSyncStatus`), `397` | return 0 | intended |
| `BDService.java:1838` | empty | intended cleanup |
| `DB_SYNC_SERVER.java:241-243` (InterruptedException) | SEVERE | sleep interrupted → loop continues |
| `DB_SYNC_SERVER.java:391-393` | SEVERE | `getLog()` null → NPE logged at first Stop tick |
| `DB_Sync.java:126-128,161-170` | logged | intended |
| `GetElementsArray.java:166-168,274-276,615-617,676-678,686-688,825-827,1015-1017,1143-1145` | SEVERE or **empty** (`:1015`, `:1143`) | `GetElementsCount` returns 0, `getColumnTypes` returns empty map (→ F-A-21), `GetElementsVector` returns empty, `GetList` returns empty, `GetDistinctElements(null base)` NPE |
| `GetElementsArray.java:230-239` | one line | intended (PK null) |
| `GetElementByID.java:234-236` | **empty** | `isNew` returns `false` = "new" on DB error → duplicate inserts possible |
| `GetElementByID.java:370-372` | **empty** | empty list, no error |
| `GetQuery.java:55-60` | SEVERE + empty `finally` | empty result |
| `ID_By_Name.java:25-27` | SEVERE | `null` |
| `SyncLots.java:891-893,955-957,968-970,997-1003,1015-1017,1030-1032,1046-1048,1072-1074,1080-1082,1131-1133,1194-1196,1328-1330,1359-1361,1391-1393,1398-1400,1434-1437,1443-1445,1472-1475` | `sqlError`/log | errors visible in live log; `GetStatus`→"Stop", `GetTimer`→60, `GetWork`→false, row not written |
| `SyncLots.java:1208-1215` (`NumberFormatException` → `precision=0`) | empty | `nvarchar(max)`→TEXT |
| `SyncLots.java:264-267` (mail) | stderr | intended |
| `SaveIntoBase.java:923-925,948-950` (`numericDateColumns`) | **empty** | metadata unavailable → `''` written → strict-mode error |
| `SaveIntoBase.java:326-340,430-446,505-520` (rollback) | SEVERE | rethrown |
| `Servers.java:86-88` (`testMSSQLServer`) | **empty** | result without `ReadTime` → NPE in callers |
| `Servers.java:46-49,111-113,145-148,176-178,204-207,236-239,260-263,283-286,423-427,473-475` | `Error()` (async mail + log) or SEVERE | `getServerID`→0, `getActiveServer` crash (F-A-28), `Test_mySQL_Server` partial map |
| `Servers.java:190-192` (`UnknownHostException`) | return "localhost" | intended |
| `Servers.java:313-315,361-363` | **empty** | `null` (intended "light") |
| `SyncLotTimer.java:141`, `DB_SYNC_SERVER_Timer.java:114` | empty ignore | shutdown best-effort |
| `SyncLotsRun.java:103-110`, `LotsRKSyncRun.java:154-166,184-191` | SEVERE | log write failed, silent |
| `MSSQLStateCheck.java:88-90` (`isMSSQLReachable`) | return false | intended |
| `MSSQLStateCheck.java:144-146,216-218,260-262,285-287,331-333,446-450` | result "ERROR" + log | visible |
| `MSSQLStateCheck.java:412-414` (`hasColumn`) | **empty** | column treated as missing |
| `Send.java:38-40` | **empty** | `null` returned |
| `SyncProgress`/`SyncLogHub`/`LotDedup`/`LotsCompare`/`Server_Options`/`ServerDate`/`DB_Interface` | none | — |

### S7. Loops depending on external input (exit guaranteed?)

| Where | Loop | Exit | Verdict |
|---|---|---|---|
| `BDService.java:438` `makeBlob` | `while(count>0)` count−=10 | arithmetic | guaranteed; OFFSET pages unordered (F-A-04) |
| `BDService.java:533,638,749` | `while(rowCount>0)` −2000/−BlockSize | arithmetic | guaranteed; pages unordered after 1st (F-A-04); `:750` one query per row to slave (N+1) |
| `BDService.java:920` `clearTable` (dead) | `while(true)` until page empty; `continue` on null key without advancing `lastKey` | page empty | **infinite loop if all keys NULL** — dead code |
| `BDService.java:123,157,938` | `while(rs.next())` / `GetArray` | result set | bounded by `socketTimeout`/`queryTimeout` (60 s) |
| `BDService.java:1315` `makeFullSync` | `while(count>0)` | arithmetic | guaranteed; OFFSET without ORDER BY |
| `BDService.java:1811` `recreateTableFromMain` | `while(true)` until `rows.isEmpty()` or `size<block` | result | guaranteed while the table does not grow faster than copying; unordered OFFSET (F-A-04) |
| `BDService.java:123` SHOW TABLES, `925` | n/a | | |
| `DB_SYNC_SERVER.java:152,236` | table iterator; wait loop `count<10` × `Thread.sleep(20000)` | bounded | guaranteed (200 s); `Work` reread may return `null` → proceeds as free |
| `DB_SYNC_SERVER.java:351` | `NoTableData` | bounded | |
| `DB_Sync.java:137,196,247,265` | iterators over tables/servers/arrays | bounded | |
| `SyncLots.java:272,451,489,600,627,655,734,803,814,911,1109-1125,1173-1178,1278` | data iterators / block loops | bounded / arithmetic | guaranteed; `:491` MSSQL `ORDER BY (SELECT NULL)` pages unordered |
| `SyncLots.java:1318,1380,1423` `DeleteSql/UpdateSql/writeSql` | `for` over rows + `isStopRequested` | bounded | guaranteed; stop honoured only if flag survives `shutdownAll` (F-A-11) |
| `SyncLots.java:1273` `JoinData` loops | bounded | |
| `LotDedup.java:199,219,242,279,299,317` | bounded | guaranteed (`indexOf` O(n) per dup key) |
| `LotsCompare.java:48,59,124,162,164` | bounded | |
| `MSSQLStateCheck.java:156,407` | bounded | |
| `SyncLogHub.java:115` `trim` | size ≤ 2000 | guaranteed |
| `SyncProgress.java:118,182` | iterators under lock | bounded | |
| `SaveIntoBase.java:127,274,357,409,489,599,613,640,646,697,723,794,815,852,937,1077` | bounded | `:274/:357` index `te1[i]` may exceed the row's key count (F-A-23) |
| `GetElementsArray.java:88,122-123,270,325,402,417,502,596,723,797,889,937` | `rs.next()` bounded by timeouts; counters bounded | `:123` iterates keys of a map mutated before the loop (`usl.remove("Sign")`) — safe today |
| `GetElementByID.java:132,201,297,333,354` | bounded | `:354` same map reused (F-A-09) |
| `Servers.java:105,161,166,306,345,380` | bounded | `:161` interfaces/enumerations; `:186` reverse DNS may block (F-A-29) |
| `Send.java:55` (`DataToAllServers`) | sequential HTTP, 15 s + 60 s per server | bounded by timeouts | |
| `ServerDate`/`Send`/`ID_By_Name`/`GetQuery`/`DB_Interface` | none | | |

---

## Testable units (no DB needed)

| Unit | Signature | What to assert |
|---|---|---|
| `BDService.getSlaveServerN` | `String getSlaveServerN(HashMap CurrentTable, HashMap SlaveServer)` | "1"/"2"/"3" by `ServerN_Name`, first match wins, `null` when none / `SlaveServer.IP` null-safe (needs hardening) |
| `BDService.parseSyncStatus` (private → package-private) | `double parseSyncStatus(HashMap, String)` | null/""/"0"→0, "99,5"→99.5, "abc"→0 |
| `BDService.serverKey` (private → package-private) | `String serverKey(HashMap)` | null → default server key, trims IP/Port |
| `BDService.testBlockTables` (after injecting the block list) | `boolean testBlockTables(String)` | substring match semantics, empty list → false |
| `BDService.TableLocation` | ctor/getters | fields immutable copies; `Schema_Override` clone built by `searchTableOnServer` (extract `pickSchema(List<String> schemas, String current)`) |
| `BDService` sync-type decision (new seam: `static String pickAction(double status, String force, String sync)`) | | status<100 → sync, >100 → full, ==100 && force → sync, else none |
| `GetElementsArray.selectColumns` | `String selectColumns(Vector Fields)` | null/empty → "*", mysql backticks, MSSQL brackets, unknown → raw |
| `GetElementsArray.addUslString` (private → package-private, make non-mutating) | `StringBuilder addUslString(StringBuilder, HashMap)` | `Sign` applied, `"Sort"`/`"SortWay"` ignored, only-Sign map → unchanged SQL, null value → no NPE, map unchanged after call |
| `GetElementsArray` where-builder for the Vector API (new seam `static String buildWhere(HashMap usl, String dbType)`) | | same cases + escaping of `'`/`\` |
| `SaveIntoBase.isNumericDateTypeName` | `static boolean isNumericDateTypeName(String)` (already tested) | keep |
| `SaveIntoBase.getInsertString` (private → package-private) | `StringBuilder getInsertString(HashMap Data, boolean Ignore)` | column list from keys, `?` count == size, "Insert IGNORE" only for mySql |
| `SaveIntoBase.buildMSSQLInsertString` (private → package-private) | `String buildMSSQLInsertString(HashMap)` | brackets, `?` count |
| `SaveIntoBase.bind` (new seam from F-A-03/F-A-05, `static void bind(PreparedStatement, int, Object, boolean)` with a proxy `PreparedStatement`) | | byte[] → setBytes, ""+numeric → setNull, null → setNull, String → setString |
| `SaveIntoBase` batch binder order (new seam `static Object valueForRow(HashMap first, Object key, HashMap row)`) | | binds by name, missing key → null |
| `SaveIntoBase.mapNumericType` (extract `typeCode(String)` from `UpdatePR`) | `static int typeCode(String typeName)` | CHAR/INT/FLOAT/DOUBLE/DECIMAL/other mapping |
| `SyncLots.normalizeSyncType` | `static String normalizeSyncType(Object)` | null→"", trims (tested) |
| `SyncLots.normalizeCount`, `noticeForRQ`, `mergeMySQLRowFromRQ`, `getTableNamesMap` | static (tested) | keep; add `mergeMySQLRowFromRQ` with `null` `Numbers`/`Use` |
| `SyncLots.mapMSSQLTypeToMySQL` (private instance → static) | `static String mapMSSQLTypeToMySQL(HashMap colMeta)` | int→INT, bit→TINYINT(1), nvarchar(50)→VARCHAR(50), varchar(max)→TEXT, datetime→CHAR(30), decimal(10,2), money, uniqueidentifier, image→BLOB, unknown with precision |
| `SyncLots.AddRowIndex` branch choice (new seam `static int chooseBranch(double status, String syncType)`) | | <100 & !Full → add; Add → add; >100.2 & !Add or Full → full; 100..100.2 → none |
| `SyncLots.ClearDataFraim`/`ClearDataFraimRQ` delegates | | delegate to `LotDedup` (tested) |
| `LotDedup.normalizeNumbers`, `clearDataFraimMySQL`, `clearDataFraimRQ` | static (tested, 29 tests) | add: both-empty junk reason (F-A-47), PK dup winner choice |
| `LotsCompare.compare` | static (tested) | add: duplicate MSSQL codes, trim |
| `MSSQLStateCheck.analyzeNoticeData`, `cutVersion` (private static → package-private), `getTableNames` | static (tested) | keep |
| `SyncLogHub.log/getLog/clear/clearAll/setDbMark/getDbMark` | static, in-memory | ids monotonic, ring bound 2000, AfterID/limit, channel isolation, marks |
| `SyncProgress.start/set/done/error/snapshot/putNotice/putCheck/snapshotChecks/clearNotices` | static, in-memory | percent clamp, channels, statuses |
| `SyncLotTimer.requestStop/isStopRequested/clearStop/unregister/activeTimers/shutdownAll` | static registry (no DB) | request persists until clear, `shutdownAll` keeps stop flags after fix (F-A-11) |
| `DB_SYNC_SERVER_Timer.activeTimers/shutdownAll` | static registry | empty by default, safe on empty; after fix: reservation semantics |
| `ServerDate.get/getDateString/getDateStamp/getDB_STR/getTime` | static | after fix F-A-17: 24-hour (`HH`) regex `\d{2}\.\d{2}\.\d{2} \d{2}:\d{2}:\d{2}`, `getDateStamp` 12 digits and monotonic across noon |
| `Server_Options(String, HashMap)` + `getUser/getPassword/getDriver/getURL` | pure | roles → DB (`coordinator`/`control`/`information_schema`), `Schema_Override` (tested), `Driver` key MariaDB/MSSql, NPE cases after hardening, `getURL` null for unknown types, MSSQL port after fix |
| `Server_Options(String)` | pure (static constants) | default DB/driver per type |
| `Servers.getMYSQLServers` result assembly (new seam `static HashMap serverResult(HashMap server, Object read, Object write)`) | | null-safe `ReadTime`/`WriteTime` (F-A-28) |
| `Send.Connect.Connect` URL building (seam `static String buildUrl(String servlet, String host, int port)`) | | "/Main/" prefix |
| `SyncLogHub`-style bounded deque (if `BDService.log` becomes a ring, F-A-31) | | max size |

Tests that need a DB should keep using the existing hidden-DB technique (closed port `127.0.0.1:1` → `SQLException` path, as in
`BDServiceResolveTest`) plus `java.lang.reflect.Proxy` for `Connection`/`PreparedStatement`/`ResultSet` to assert close/binding
behaviour of the leak fixes (F-A-03, F-A-05, F-A-08) without a server.
