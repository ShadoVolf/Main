# Review: file synchronisation / archive / program-registration servlets (servlets.SyncFiles, archive, po, programs, update, Utils.FilesUtils, WriteArhiveFile)

Area reviewed line by line: `src/java/servlets/SyncFiles/*.java` (18 files + `iintefaces/SyncFilesWrite`), `servlets/SyncFiles/Ajax/*.java` (16), `servlets/archive/*.java` (5), `servlets/po/*.java` (5), `servlets/programs/*.java` + `Servlet/Ajax/*.java` (11), `servlets/update/**` (3), `Utils/FilesUtils.java`, `Utils/Ajaх/WriteArhiveFile.java`. Tracing required reading the helper classes the area depends on: both copies of `GetElementsArray` / `GetElementByID` / `SaveIntoBase` (`Admin.DB.*` and `servlets.service.*`), `Admin.DB.Connect.Connect`, `servlets.service.Connect.ConnectAccess`, `LogError`, `Loging`, `NPK2ServerConstants`, `Servers`, `ClassConstants`, `Admin.Send.*`, `web/WEB-INF/web.xml` (no `filter`, no `security-constraint`, no `login-config`: every servlet below is reachable without authentication).

## Summary
- 43 findings: 7 HIGH, 27 MED, 9 LOW (42 CONFIRMED by code trace, 1 SUSPECTED-schema group; several HIGH ones have a client-behaviour caveat noted in place).
- Security (HIGH): every servlet in the area deserializes arbitrary Java objects from an unauthenticated request (`new ObjectInputStream(request.getInputStream()).readObject()`); client-supplied names are concatenated into filesystem paths — `Files.WriteToDisk` (F-SF-02), `FilesUtils.WriteToAchive` (`WriteArhiveFile` servlet) and the delete-by-mask servlet `DeleteFromServer` give arbitrary file write / delete on the server.
- Hang (HIGH): `MdtWrite.renameFile` is an unbounded `while (!renameTo) Thread.sleep(5000)` on the request thread — the Tomcat worker is lost forever (F-SF-03).
- Data loss with "success" (HIGH): run-file copies (`WriteRunsW2200`/`WriteRunsTTS100`) — the service copy of `GetElementsArray.GetColumnNames` closes the caller's Access connection, so the data are never copied, yet `Copy()` returns `true` and the file is deleted (F-SF-04). `Files.WriteToDBSyncFiles` inserts the `files` row (`Complete=1`) before the data copy and only the Saunders writer removes it on failure → non-Saunders failures leave a row that `testFiles` reports as "not new" (F-SF-05).
- `po` upload servlets (HIGH, F-SF-06): the `ProgramFile pp` state is a servlet instance field shared by all concurrent uploads; no upload size limit; the file is written before the login check; INSERT built by string concatenation.
- `NPK2ServerConstants.get_SERVER_DIRECTORY()` caches an empty map forever → one DB hiccup at first use disables all file sync until restart (F-SF-07).
- OOM history (concern 3): `SetupFilesAdmin.transferOne` → `Files.setupFileExistsInMain` still issues `Select *` on `Setup_Machine_Files` (Fields == null) and therefore loads the BLOB of the matching rows (F-SF-11); other `Select *` sites are enumerated in the sweep.
- BLOB/content transfer: whole uploads, whole zips (replication, restore), whole `softversion.Bin` are held in `byte[]` per request; two non-daemon threads are started per uploaded file (F-SF-16, F-SF-21, F-SF-43).
- Connection leaks on the exception path are systematic: `MdbWrite` (5 methods), `MdtWrite`, `CopyMDB_Vertical`, the `servlets.service` copies of the helpers (no `try/finally`, no statement timeout), and `GetElementsCount` which never closes at all (F-SF-12/13/15/22/27).
- The Setup-file command transfer (concern 6) works for Command=3 but Command=4 (`INSERT…SELECT`) is not idempotent, the staging delete is by `Command` (race loses rows set between SELECT and DELETE), REPLACE does not copy `FileType`, and rows with NULL keys are re-reported every cycle (F-SF-08).
- Program registration (concern 4): check-then-insert race (duplicates), NPE/500 when `Serial` is absent, normal flow logged as errors with mail, `getMachine` costs 7 connections and `LoadProgramOptions` N+1 (F-SF-19/20/34).
- Commons-fileupload (concern 1) is used only in `po` (no size limits, temp dir = Tomcat tempdir, item temp files are cleaned by fileupload itself; `getName()` unsanitised). All other upload paths are Java-serialization (`byte[]` in memory, no limit).

## Findings (ordered by severity)

### F-SF-01 [HIGH] [CONFIRMED] Unauthenticated Java deserialization in every servlet of the area (RCE class)
- Where: all 28 servlets, e.g. `src/java/servlets/SyncFiles/Ajax/WriteFile.java:40-41`, `UploadRunFile.java:40-41`, `isNew.java:40-41`, `Send_Setup_File.java:40-41`, `Get_Setup_Files_Table.java:42-43`, `TestSetupFilesServlet.java:40-41`, `SyncFiles/Ajax/*` (DeleteFromServer:42-44, GetCalFilesNames:42-43, GetWriteFilesData:40-41, Upload_Call_Files_Servlet:41-42, getSyncStatus:40-41, get_File_Type:40-41, isUpdateRF:40-41, Write_Setup_Files_Servlet:40-41), `servlets/programs/Servlet/Ajax/*` (RegProgramID:41-42, getProgramID:41-43, GetProgramTypID:42-43, LoadOptions:41-42, Programs:43-44, Update_Servlet:41-42, getLibs_Servlet:41-42, getMachineServlet:41-42, getProgram_Type_Servlet:42-43, setStatus:39-40), `servlets/update/Sevlet/Ajax/*` (Update:43-45, IsUpToDate:43-44), `src/java/Utils/Ajaх/WriteArhiveFile.java:40-41`. `web/WEB-INF/web.xml` has no filter / security-constraint / login-config.
- Category: security
- Evidence: `ObjectInputStream inputFromApplet = new ObjectInputStream(in); HashMap echo = (HashMap)inputFromApplet.readObject();` (WriteFile.java:40-41); `grep -n "filter\|security\|login-config" web/WEB-INF/web.xml` → only `session-config` (1503).
- Failure scenario: any host that can reach Tomcat posts a serialized gadget graph (JDK 7 + commons/lang/mail on the classpath) to `/Main/WriteFile` or any other endpoint — code executes during `readObject()`, before the cast; no authentication is required.
- Proposed fix: (1) a whitelisting `ObjectInputStream` used everywhere (Java 7, no `ObjectInputFilter` available):
```java
// servlets/SyncFiles/Ajax/SafeOIS.java (new)
public final class SafeOIS extends ObjectInputStream {
    private static final Set<String> ALLOWED = new HashSet<String>(Arrays.asList(
        "java.util.HashMap", "java.util.Vector", "java.util.ArrayList", "java.lang.String",
        "java.lang.Boolean", "java.lang.Integer", "java.lang.Long", "java.lang.Double",
        "java.lang.Number", "java.util.Date"));
    public SafeOIS(InputStream in) throws IOException { super(in); }
    @Override protected Class<?> resolveClass(ObjectStreamClass d) throws IOException, ClassNotFoundException {
        if (!d.getName().startsWith("[") && !ALLOWED.contains(d.getName())) {
            throw new InvalidClassException("deserialization refused: ", d.getName());
        }
        return super.resolveClass(d);
    }
}
// in every servlet: ObjectInputStream inputFromApplet = new SafeOIS(in);
```
  (2) protect the machine endpoints with a servlet filter (session or shared token) — a seam that needs a design decision; the whitelisting alone removes the gadget-chain vector.

### F-SF-02 [HIGH] [CONFIRMED] Path traversal: client-controlled names are concatenated into server paths (arbitrary file write / delete)
- Where: `src/java/servlets/SyncFiles/Files.java:572` (`WriteToDisk`), `:634`, `:637` (called with client `FileName`/`ReportFileName`), `:1131` (`writeRunFile`); `:745-777` + `:601-603` (`deleteFileMask`); `src/java/servlets/SyncFiles/Ajax/DeleteFromServer.java:49-52`; `src/java/Utils/FilesUtils.java:83-96` (`WriteToAchive`); `src/java/Utils/Ajaх/WriteArhiveFile.java:41-43`.
- Category: security
- Evidence: `File file= new File(Path+"\\"+FileName);` (Files.java:572); `String Path = NPK2ServerConstants.get_SERVER_DIRECTORY().get("SYNC_FILES_DIRECTORY").toString()+"\\"+echo.get("Path").toString(); String Name=echo.get("FileName").toString(); ff.DeleteFromDisk(Name, Path);` (DeleteFromServer.java:49-52); `String Path = ServerPath+"\\"+Directory;` … `WriteToDisk(FileName,Path,File)` (FilesUtils.java:89-91) with `Directory`/`FileName` taken from the deserialized request.
- Failure scenario: (a) `WriteFile` with `FileName="..\\..\\webapps\\ROOT\\x.jsp"` writes the request body anywhere on the server (the archive/`deleteFileMask` steps do not remove it — mask is `""`); (b) `WriteArhiveFile` with `Directory="..\\..\\webapps\\ROOT"` and `File=<jsp bytes>` is an unauthenticated arbitrary file write → web shell; (c) `DeleteFromServer` with `Path="..\\..\\webapps\\Main"` and `FileName="index.x"` deletes every `index.*` in that folder (only guarded by `isInDB`, i.e. by knowing any stored MD5).
- Proposed fix: one guard used at all four sites:
```java
// servlets/SyncFiles/Files.java
public static String safeName(String s) {                       // null = invalid
    if (s == null) return null;
    String n = s.trim();
    if (n.length() == 0 || n.length() > 128 || n.contains("..") || n.equals(".")) return null;
    for (int i = 0; i < n.length(); i++) {
        char c = n.charAt(i);
        if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|' || c < 32) return null;
    }
    return n;
}
public String WriteToDisk(String FileName,String Path,byte[] File) throws FileNotFoundException, IOException{
    String safe = safeName(FileName);
    if (safe == null) throw new IOException("Недопустимое имя файла: " + FileName);
    File dir = new File(Path).getCanonicalFile();
    File target = new File(dir, safe).getCanonicalFile();
    if (!target.getPath().startsWith(dir.getPath() + File.separator)) throw new IOException("Файл вне каталога синхронизации: " + FileName);
    ...  // rest unchanged, using target / safe instead of Path+"\\"+Name
```
  `DeleteFromServer`: validate `echo.get("Path")` with `safeName` (no separators) and `FileName` likewise before building `Path`; `FilesUtils.WriteToAchive`: `Directory` and `FileName` through `safeName`, and build the target relative to `ServerPath` with the canonical-path check above.

### F-SF-03 [HIGH] [CONFIRMED] Unbounded rename loop with sleep on the request thread (`MdtWrite.renameFile`)
- Where: `src/java/servlets/SyncFiles/MdtWrite.java:60-83` (called at `:92` and `:244-247`); related bounded-but-slow loops: `src/java/Utils/FilesUtils.java:32-54` (10 × 5 s, used by the unused `MDTWrite_1`), `src/java/servlets/SyncFiles/MdbWrite.java:1164-1169`.
- Category: hang / logic
- Evidence: `while (!f2){ String filenamedbf=FileMask.getPointIndex(FileName)+filtr; File f1 = new File(path+"/"+filenamedbf); f2=f.renameTo(f1); if (!f2){ try { Thread.sleep(5000); } catch (InterruptedException ex) { } } else { dbf=filenamedbf; } }` (MdtWrite.java:64-78); `while (!conn.isClosed()){ Thread.sleep(1000); conn.close(); }` … `System.gc();` (MdbWrite.java:1164-1169).
- Failure scenario: on Windows `File.renameTo` fails whenever the target already exists or the file is open (AV scanner, a concurrent upload of the same file). The loop has no attempt limit and the `InterruptedException` is swallowed without restoring the interrupt flag → the request thread spins with 5 s sleeps forever; the client times out (180 s) and retries → each retry adds another hung worker until the Tomcat pool is exhausted and the whole application stops answering. In `finally` (MdtWrite.java:239-255) the same loop runs when `dbf` is `null` → NPE inside `finally`.
- Proposed fix:
```java
private boolean renameFile(String FileName,String filtr){
    File f = new File(path + "\\" + FileName);
    if (!f.exists()) return false;
    File f1 = new File(path + "\\" + FileMask.getPointIndex(FileName) + filtr);
    for (int attempt = 0; attempt < 6; attempt++) {
        if (f.renameTo(f1)) { dbf = f1.getName(); return true; }
        try { Thread.sleep(500); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); return false; }
    }
    Error("Не удалось переименовать файл " + FileName + " в " + f1.getName() + " (файл занят?)");
    return false;
}
// writeTransat: if (!renameFile(serverName,".dbf")) { f=false; return false; }
// finally: reader/inputStream closed only when != null; rename back only if dbf != null.
```
  and in `MdbWrite.copyDBSaunders` replace lines 1164-1169 by a single `conn.close()` inside `try/catch(SQLException)` and drop `System.gc()`; re-interrupt in `catch (InterruptedException)`.

### F-SF-04 [HIGH] [CONFIRMED] Run-file copy closes its own Access connection and reports success (`WriteRunsW2200` / `WriteRunsTTS100`)
- Where: `src/java/servlets/SyncFiles/WriteRunsW2200.java:38-48,58-79`; `src/java/servlets/SyncFiles/WriteRunsTTS100.java:31,36-43,81-84,107-119`; root cause `src/java/servlets/service/GetElementsArray.java:579-661` (`GetColumnNames(Connection base, HashMap usl)`); caller `src/java/servlets/SyncFiles/Files.java:1149-1154`.
- Category: logic / data loss
- Evidence: `HashMap Fields=tt.GetColumnNames(conn, usl);` … `Vector sqldata=tt.GetElementsHashMap(usl,null,0,0, conn);` (WriteRunsW2200.java:38,48) while the helper ends with `base.close();` (service GetElementsArray.java:655) — `base` is the caller's `conn`. `boolean f= true;` (TTS100:31); `f=sav.create(Fields,"HEAP");` → `create` returns `true` when `executeUpdate` returns 0 (service SaveIntoBase.java:539-542); the `catch (Exception ex)` (W2200:70, TTS100:107) never resets `f`.
- Failure scenario: after `GetColumnNames` the connection is closed, so the very next `GetElementsHashMap(..., conn)` throws (`connection closed`), the catch logs "Ошибка копирование Run файла" + mail, and `f` keeps the `true` from `create`. `writeRunFile` then executes `DeleteFromDisk(ServerName,Path)` and `UploadRunFile` answers `true`: the measurement-run file is destroyed and never copied to `Runs_*` (for W2200 `UpdateTable()` is also skipped, so `Run_files.MD5` is not updated and the client re-uploads the file every cycle, producing two mails per cycle). Runtime fact to double-check: that UCanAccess refuses `createStatement()` after `close()` (JDBC requires it).
- Proposed fix:
```java
// service GetElementsArray.GetColumnNames(Connection base, HashMap usl): delete line 655 (base.close()) —
// the connection belongs to the caller; close only the statement/ResultSet:
        Statement st = base.createStatement(); ResultSet rs = null;
        try { rs = st.executeQuery(sql); ... } finally { if (rs != null) rs.close(); st.close(); }
// WriteRunsW2200.Copy / WriteRunsTTS100.Copy
boolean f = false;
try { ... ; f = true; }            // only after ALL tables were read and inserted
catch (Exception ex) { f = false; ... }
```
  and `create(...)` must not be allowed to set `f` (it is not a copy result).

### F-SF-05 [HIGH] [CONFIRMED server side / SUSPECTED client effect] The `files` row is inserted before the data copy and is not removed when the copy fails (non-Saunders writers)
- Where: `src/java/servlets/SyncFiles/Files.java:657-658` (`f=t.insert(sav)` with `Complete="1"` at `:651`), `:684-722` (copy and failure branches), `:732-741` (outer catch); only `MdbWrite.copyDBSaunders` removes it (`MdbWrite.java:1192-1193`); `CSVWrite.java:36-44`, `DBFWrite.java:37-47`, `KH2200_Data_Write.java:35-44`, `MDB_NA_Write.java:34-43`, `MdtWrite.java:197-214` delete only their own data tables; `Files.testFiles.java:84-101` treats any row with the same `Name/Size/MD5` as "not new".
- Category: logic / data loss
- Evidence: `SaveIntoBase t = new SaveIntoBase("mySql","files"); f=t.insert(sav);` (Files.java:657-658) → later `if (res_write.get("Status").toString().equals("True")){...} else { f=false; }` (`:719-722`) — nothing deletes the row.
- Failure scenario: a CSV/KH7700/W5250/KH2200/Transat file is written to disk, archived and registered in `files` (`Complete=1`, `WriteBD` NULL); `CopyToDB` then fails (SQL error, missing RPT, header-only CSV, NPE). The client receives `Status=False`, keeps the file, but on the next cycle `isNew`/`testFiles` finds the row (`New=false`) so, unless the client re-sends on its own, the file is never uploaded again — the measurement data are lost while `files` claims the file is complete. A re-send by the client would instead add another `files` row per attempt (`File_ID` is looked up by MD5 → the oldest row).
- Proposed fix (minimal): remove the row whenever the copy did not succeed; also insert with `Complete=0` and set `1` only after success.
```java
sav.put("Complete", "0");                                   // line 651
...
String timeStr = (String) sav.get("Time");
if (res_write.get("Status").toString().equals("True")) { ... existing code ... }
else {
    f = false;
    deleteOwnFilesRow(ServerName, data.get("MD5").toString(), data.get("ID").toString(), timeStr);
}
// outer catch (line 732): if (f) deleteOwnFilesRow(...)   // f = result of insert
// helper
private void deleteOwnFilesRow(String name, String md5, String programID, String time) {
    HashMap del = new HashMap();
    del.put("Name", name); del.put("MD5", md5); del.put("ProgramID", programID); del.put("Time", time);
    try { new SaveIntoBase("mySql","files").delete(del); }
    catch (SQLException ex) { ErrorSend("Не удалена строка files после сбоя записи файла "+name+": "+ex); }
}
```
  (the `files.Time` column keeps the insert time, so the delete is specific to the row just inserted). Testable seam: `deleteOwnFilesRow` takes a `SaveIntoBase`.

### F-SF-06 [HIGH] [CONFIRMED] `po` upload servlets: servlet-instance state shared by all requests, no size limits, file written before the login check, SQL injection, hard-coded JBoss path
- Where: `src/java/servlets/po/UploadFilesServlet.java:41,68-89,120-144,168-230`; `src/java/servlets/po/RefreshFilesServlet.java:40,67-89,104-131,155-215`.
- Category: security / thread-safety / logic
- Evidence: `ProgramFile pp = new ProgramFile();` (UploadFilesServlet.java:41, RefreshFilesServlet.java:40 — instance field of a singleton servlet); `ServletFileUpload upload = new ServletFileUpload(factory); List items = upload.parseRequest(request);` (UploadFilesServlet.java:191-194 — no `setSizeMax`/`setFileSizeMax`); `String sql="Insert into `po_main` (...) values ('"+ff.getRazdel()+"',...,'"+ff.getNote()+"',...)"` (`:129-132`); `User user = (User) session.getAttribute("loginuser"); pp.setAuthorID(Integer.toString(user.getUserID()));` (`:210-211`, after `processUploadedFile` at `:205`); `"C:/BitNamiJBossStack/jboss/welcome-content/Software/"+temp.get(3).toString()+"/"+temp.get(2).toString()+"/"+pp.getName()+"/"+pp.getVersion()+"/"+item.getName()` (`:77`).
- Failure scenario: (1) two users upload concurrently → `pp` fields are overwritten by the other request → the file of user A is saved into the folder/name/version of user B and the `po_main` row gets the wrong name/author; if the file part precedes the form fields in the multipart body the stale values of the previous upload are used. (2) An unauthenticated POST: the file is written to disk, then `user` is `null` → NPE → 500, orphan file remains. (3) Unlimited upload size fills the temp disk / memory (`setSizeThreshold(1 MB)` only moves the overflow to disk). (4) `item.getName()` and the `Name` field are unsanitised → `../` in the multipart filename escapes the Software folder. (5) `'` or any SQL in `Name`/`Note` → injection. (6) The hard-coded JBoss path is not the Tomcat docroot, whereas `SoftDetail.jsp:163` links `/Software/...` inside the web app → uploads land outside the served tree (SUSPECTED on deployment: depends on where `Software` is really hosted).
- Proposed fix (both servlets):
```java
protected void doPost(...) {
    HttpSession session = request.getSession(false);
    User user = session == null ? null : (User) session.getAttribute("loginuser");
    if (user == null) { response.sendError(HttpServletResponse.SC_FORBIDDEN); return; }   // before touching the disk
    request.setCharacterEncoding("Cp1251");
    final ProgramFile pp = new ProgramFile();                 // per request
    ServletFileUpload upload = new ServletFileUpload(factory);
    upload.setSizeMax(200L * 1024 * 1024);                  // whole request
    upload.setFileSizeMax(100L * 1024 * 1024);               // single file
    ... // pass pp into processFormField(pp, item) / processUploadedFile(pp, item)
    String base = getServletContext().getRealPath("/Software");   // instead of C:/BitNamiJBossStack/...
    String name = servlets.SyncFiles.Files.safeName(item.getName()); if (name == null) throw new IOException("Недопустимое имя файла");
}
// savePoNote with a PreparedStatement:
PreparedStatement st = base.prepareStatement("Insert into `po_main` (`Razdel`,`SubRazdel`,`Name`,`FileName`,`Note`,`AuthorID`,`Version`,`Date`,`FileSize`) values (?,?,?,?,?,?,?,?,?)");
st.setString(1, ff.getRazdel()); ... st.setString(9, String.valueOf(ff.getSize())); st.executeUpdate();
```
  Testable seam: the path-building (`base` + razdel/subrazdel/name/version + safeName) and the field-decoding should be static methods.

### F-SF-07 [HIGH] [CONFIRMED] `get_SERVER_DIRECTORY()` caches an empty map forever → NPE in every file-sync request until restart
- Where: `src/java/servlets/Options/NPK2ServerConstants.java:101-110` (unsynchronised lazy static); consumed unsafely in `src/java/servlets/SyncFiles/Files.java:621,643,1119`, `src/java/servlets/SyncFiles/Ajax/DeleteFromServer.java:49`, `src/java/Utils/FilesUtils.java:87` (graceful only in `ArchiveFileDownload.java:295-309`); producer `src/java/servlets/service/Servers.java:97-118` returns an empty map on any SQL error or when the row is missing; `set_SERVER_DIRECTORY()` is never called.
- Category: hang (outage) / logic
- Evidence: `if (SERVER_DIRECTORY != null){ return SERVER_DIRECTORY; } else { Servers ser = new Servers(); SERVER_DIRECTORY = ser.getSyncDirectory(); return SERVER_DIRECTORY; }` (NPK2ServerConstants.java:102-109); `String Path = NPK2ServerConstants.get_SERVER_DIRECTORY().get("SYNC_FILES_DIRECTORY").toString();` (Files.java:621).
- Failure scenario: the first call happens while MySQL is not yet reachable (Tomcat starts before the DB after a reboot, or a transient timeout) → `getSyncDirectory()` returns `{}` → cached → from then on every `WriteFile`, `UploadRunFile`, `DeleteFromServer`, `WriteArhiveFile` request throws NPE (500, empty body) until the JVM restarts; `ErrorLog` keeps no trace because the NPE is outside every `try`.
- Proposed fix (NPK2ServerConstants):
```java
private static final Object DIR_LOCK = new Object();
public static HashMap get_SERVER_DIRECTORY(){
    HashMap d = SERVER_DIRECTORY;
    if (d != null && !d.isEmpty()) return d;
    synchronized (DIR_LOCK) {
        d = SERVER_DIRECTORY;
        if (d != null && !d.isEmpty()) return d;
        d = new Servers().getSyncDirectory();
        if (!d.isEmpty()) SERVER_DIRECTORY = d;      // never cache a failure
        return d;
    }
}
```
  and in the consumers: `Object dir = ...get("SYNC_FILES_DIRECTORY"); if (dir == null) throw new SQLException("Не задана SYNC_FILES_DIRECTORY в servers_options");` inside the existing `try` blocks so the client receives `Status=False` instead of an empty 500.

### F-SF-08 [MED] [CONFIRMED] `Sync_Setup_Files`: Command=4 is not idempotent, staging delete by `Command` races, REPLACE keeps a stale `FileType`, NULL-key rows are re-reported every cycle
- Where: `src/java/servlets/SyncFiles/Files.java:416-429` (Command=4), `:434-471` (Command=3), `:445-451` (NULL keys), `:492-500` (`setupFileExistsInMain`), `:505-519` (`updateSetupFileFromNew`, `FF` at `:506-512`), `:560-568`; concurrent manual path `src/java/servlets/SyncFiles/SetupFilesAdmin.java:193-237`.
- Category: logic
- Evidence: `tt.insert(s_fields, s_fields,"Setup_Machine_Files_New" , "Setup_Machine_Files", insUsl);` then `tt.delete("Command", "4");` (Files.java:423,428) — `INSERT…SELECT` has no existence check and the two statements run on different autocommit connections; `FF.put("M_Type","M_Type"); FF.put("File","File"); FF.put("Path","Path"); FF.put("MD5","MD5"); FF.put("Size","Size"); FF.put("Date","Date");` (`:506-512`) — no `FileType`; `ErrorSend("Синхронизация установочных файлов: строка ... без FileName/M_Type ...")` (`:448`) runs for every cycle.
- Failure scenario: (a) any failure between the INSERT and the DELETE for Command=4 (SQL error in `markSetupFileActive` — e.g. a file name with `'` — a timeout, a lost connection) leaves the rows in staging; the next cycle inserts them AGAIN → duplicate rows in `Setup_Machine_Files` (all set to `Status='3'`), so the client downloads the same file several times. Command=4 on a file that already exists in the main set produces a second active row by design of the code. (b) Rows whose `Command` the administrator sets between `GetElementsHashMap` (`:419`/`:437`) and `tt.delete("Command",…)` (`:428`/`:466`) are deleted without being transferred (the file must be re-uploaded by the machine). (c) REPLACE never copies `FileType`/`FileName`-related metadata → after a replace with another file type the row keeps the old `FileType` and auto-download (which filters by `FileType`) misses it — the "file is in the base but not written to disk" symptom. (d) A staging row with NULL `FileName/M_Type` is left in place and reported with ErrorLog+mail on every client cycle. (e) `SetupFilesAdmin.transferOne` running concurrently with the client cycle both pass `setupFileExistsInMain` and both insert → duplicate.
- Proposed fix:
```java
// Command=4: insert only rows that are not in the main set yet, delete by processed IDs
Vector datar = d.GetElementsHashMap(usl4, Fields, 0, 0);
Vector done = new Vector();
for (Iterator it = datar.iterator(); it.hasNext();) {
    HashMap r = (HashMap) it.next();
    if (r.get("FileName") == null || r.get("M_Type") == null) { ErrorSend(...); continue; }
    if (!setupFileExistsInMain(r)) { copySetupFileFromNew(r); }   // same add/replace semantics as manual transfer
    markSetupFileActive(tt1, r, data_Up, base);
    done.add(r.get("ID").toString());
}
if (!done.isEmpty()) tt.delete("ID", done);        // new helper: Delete ... where ID in (...)
// replace: copy FileType as well
FF.put("FileType", "FileType");
```
  and for Command=3 delete by the IDs actually processed (collect them) instead of `delete("Command","3")`. Testable seam: `syncRow(HashMap row, …)` extracted per row.

### F-SF-09 [MED] [CONFIRMED] `getMeasurePlatingID`: errors swallowed → `Measure_ID="000"`, re-read-by-MSK race, whole-MSK re-read without LIMIT
- Where: `src/java/servlets/SyncFiles/WriteDataFiles.java:357-397` (`:366-370` unknown MSK, `:379-388` re-read, `:391-393` log-only catch).
- Category: logic / performance
- Evidence: `temp_res = Rq_read.GetArray(usl, null, 0, 0); if (temp_res.size()>0){ ... my_write.insert(result); ... usl_read.put("Sort","ID"); usl_read.put("SortWay","DESC"); ArrayList temp_r = my_read.GetArray(usl_read, null, 0, 0); if (temp_r.size()>0){ ID = temp.get("ID").toString(); } }` … `} catch (SQLException ex) { Logger...log(...) } return ID;` with `String ID="000";` (lines 359-396).
- Failure scenario: (1) the MSK is absent from MSSQL `МСК` or the INSERT fails → the method returns `"000"` silently and the measurement rows are inserted with `Measure_ID=000` while `Copy()` returns `true` (file archived and deleted, `files.WriteBD=1`). (2) The new ID is obtained by re-selecting ALL rows of that MSK ordered by ID DESC (no LIMIT, `Select *`) — for a frequently measured MSK thousands of rows are materialised for the sake of one value, and two concurrent uploads for the same MSK both get the same (latest) ID → one measurement's rows are attributed to the other. (3) A later failure in the copy leaves the `final_plating_id` row behind (not cleaned by any writer).
- Proposed fix: use the generated key and one statement; treat failures as failures.
```java
public String getMeasurePlatingID(HashMap MeasureType) throws SQLException {   // no swallowing
    GetElementsArray Rq_read = new GetElementsArray("MSSql","МСК");
    HashMap usl = new HashMap(); usl.put("мскРеал", MeasureType.get("MSK").toString());
    ArrayList temp_res = Rq_read.GetArray(usl, null, 0, 0);
    if (temp_res.isEmpty()) throw new SQLException("МСК не найдена в RQ: " + MeasureType.get("MSK"));
    HashMap msk = (HashMap) temp_res.get(0); ... result.put(...) as before
    Connection base = Connect.getConnection("mySql");
    try {
        StringBuilder sql = getInsertString(result);                       // same builder as SaveIntoBase
        PreparedStatement st = base.prepareStatement(sql.toString(), Statement.RETURN_GENERATED_KEYS);
        ... bind as SaveIntoBase.insert(Data, base) ...
        st.executeUpdate();
        ResultSet keys = st.getGeneratedKeys();
        if (keys.next()) return keys.getString(1);
        throw new SQLException("Не получен ID final_plating_id для МСК " + MeasureType.get("MSK"));
    } finally { base.close(); }
}
```
  Testable seam: `buildPlatingIdRow(HashMap measureType, String mskId, String spcId, String fileId)` → pure.

### F-SF-10 [MED] [CONFIRMED] CSV/DBF writers report `false` while side rows are already committed (header-only or empty file → false failure, inconsistent state)
- Where: `src/java/servlets/SyncFiles/WriteDataFiles.java:562-608` (`:584 data.remove(0)`, `:596-600`), `:610-742` (`:621-627`, `:717`, `:730-734`), `:749-812` (`:785-787`); callers `CSVWrite.java:32-48`, `KH2200_Data_Write.java:32-48`, `DBFWrite.java:33-50`.
- Category: logic
- Evidence: `dbWrite(); FilesUpdate(); if (data.size()>0){ result=true; }` (WriteDataFiles.java:596-600); `HashMap MeasureType =GetMeasureType(); String Measure_ID = getMeasurePlatingID(MeasureType);` (`:586-587`, before the loop); `String[] values = line.split(","); if (values[0].equals("Setup reference F")){ Nominal = values[1]; }` (`:620-622`).
- Failure scenario: a CSV with a header line but zero data rows (or rows filtered out by `Status`): a `final_plating_id` row is inserted, a `final_plating_files` row is inserted and `files.WriteBD=1` is set — then `result=false`, the writer deletes the (non-existent) measurement rows, `ErrorSend` mails, the client receives `Status=False` and keeps a file that can never succeed; the DB contains a measurement record without measurements. An empty file makes `data.remove(0)` throw `IndexOutOfBoundsException` (not caught by `IOException|SQLException`), a RPT line without a comma makes `values[1` throw `ArrayIndexOutOfBoundsException` — both surface as `Stage=WriteFile` after the side rows were written. In `CopyDBF` a DBF with zero records also returns `false` although `dbWrite()` already inserted the `saunders` row.
- Proposed fix: decide before writing side rows.
```java
// after reading the data (CopyCSV / CopyCSV_KH2200 / CopyDBF):
if (data.isEmpty()) { Error("Файл без строк данных " + Name + " установка " + Program_ID); return false; }   // before getMeasurePlatingID/dbWrite
...
dbWrite(); FilesUpdate(); result = true;          // success once everything above succeeded
// CopyCSV_KH2200: if (values.length > 1) { ... } else continue / skip the line
```
  and in `CopyDBF` move `dbWrite()`/`logMes()` inside a `if (count > 0)` guard returning `false` otherwise.

### F-SF-11 [MED] [CONFIRMED] `setupFileExistsInMain` still reads the BLOB column of `Setup_Machine_Files` (`Fields == null` → `Select *`)
- Where: `src/java/servlets/SyncFiles/Files.java:492-500` (`Vector temp = t.GetElementsHashMap(usl, null, 0, 0);` at `:498`), called per staging row from `Sync_Setup_Files` (`:452`) and `SetupFilesAdmin.transferOne` (`:213`); helper `Admin/DB/Read/GetElementsArray.java:83-86` returns `"*"` for empty/null `Fields` and `:801` reads every column with `rs.getString`.
- Category: performance (the 28.12 OOM fix is incomplete here)
- Evidence: `GetElementsArray t = new GetElementsArray("mySql","Setup_Machine_Files"); HashMap usl = new HashMap(); usl.put("FileName", ...); usl.put("M_Type", ...); usl.put("Sort","0"); Vector temp = t.GetElementsHashMap(usl, null, 0, 0); return temp.size()>0;`
- Failure scenario: for every Command=3/4 row, per cycle, the content of each matching file (an MDB of several MB in set 27) is transferred from MySQL and decoded to a `String` (≈ 2× the file size in heap) only to learn whether the row exists; a set of N files costs N×(file size) per cycle, and a concurrent `transferByIds` multiplies it. Other `Select *`/`null-Fields` sites in the area (no BLOB known: `Files.java:132 Machine_Call_Files`, `:914/:942/:1009/:1029` data tables and `machine_write_tables` via `getFileData`; `WriteDataFiles.java:179/:283 final_plating_measure_type`; `programs.java:398/:434/:445/:490/:590/:636`) are listed in the sweep table — schema check needed for `Machine_Call_Files` (SUSPECTED).
- Proposed fix:
```java
Vector Fields = new Vector(); Fields.addElement("ID");
Vector temp = t.GetElementsHashMap(usl, Fields, 0, 0);      // Files.java:498
```
  Same for `Files.UploadCallFiles` (`:132`: pass `Fields` = Name/Path/MD5) and `GetCalFilesNames` (`:48`). A `Select *`-guard in `selectColumns` (refuse `"*"` for tables known to hold BLOBs) is a stronger seam.

### F-SF-12 [MED] [CONFIRMED] `MdbWrite`: statements/connections leaked on the exception path in 4 methods, NPE in the constructor's `catch`, per-row SQL concatenation, `System.gc()` + sleep loop
- Where: `src/java/servlets/SyncFiles/MdbWrite.java:44-61` (ctor `catch` at `:54-57`), `:113-115`+`:247-250` (`writeCrystalData`), `:275-287`+`:658-661` (`writePostProcessData`), `:685-687`+`:896-899` (`writeSetupData`), `:958-960`+`:1027` (`writeSetupHeaders`, MySQL side is try-with-resources), `:1105-1107`+`:1129-1132` (`writeTemperatureTable`), `:1162-1169`, `:1217-1228`.
- Category: leak / hang / security (concat)
- Evidence: `Connection base = Connect.getConnection("mySql"); Statement temp = base.createStatement(); ... while(...){ String sql= "INSERT INTO `crystal data` (...) VALUES ('"+ rs.getInt(1)+"','"+...+rs.getString(3)+"',...` ... `temp.executeUpdate(sql);` }` — `s.close(); temp.close(); base.close();` only after the loop (`:247-250`), the `catch(Exception ex)` just calls `Error(Mes)`; constructor: `machine= new HashMap(); ... } catch (SQLException ex) { String Mes="... "+machine.get("Name").toString()+" ...` (NPE in `catch`, `machine` is still empty).
- Failure scenario: one bad row (a string with `'` from the MDB, a value too long for the column, a lost connection) throws inside the loop → the Access `Statement`/`ResultSet` and the MySQL `Connection`/`Statement` are never closed (the file handle stays open until GC, so the later `deleteFileMask` fails and the file is reported "занят"); this happens on every retry. The `catch` in the constructor throws NPE instead of logging, so the caller only sees `Status=False` without an ErrorLog entry. `System.gc()` and the sleep loop run on the request thread; `InterruptedException` is swallowed.
- Proposed fix (same shape for the 4 methods):
```java
Connection base = Connect.getConnection("mySql");
Statement temp = base.createStatement();
try {
    PreparedStatement ps = base.prepareStatement("INSERT INTO `crystal data` (nDataID,...,File_ID) VALUES (?,?,...)");
    while (rs.next()) { ...bind with ps.setInt/ps.setString/ps.setDouble...; ps.executeUpdate(); }
} finally { try { rs.close(); s.close(); } catch (SQLException ignore) {} try { temp.close(); base.close(); } catch (SQLException ignore) {} }
// constructor catch: String Mes = "... ID "+ID+" файл "+Name+" (установка не определена): "+ex; Error(Mes); conn=null;
```
  (the Access `s`/`rs` must be created before the `try` so the `finally` can close them). Replace `while (!conn.isClosed())` with a single `close()` in `try/catch`, remove `System.gc()`, re-interrupt in `catch (InterruptedException)`.

### F-SF-13 [MED] [CONFIRMED] `MdtWrite.writeTransat`: connection leak, no cleanup for runtime exceptions, NPE inside `finally`, synchronous mail on the request thread
- Where: `src/java/servlets/SyncFiles/MdtWrite.java:93-95`, `:98-99`, `:162-172`, `:177-178`, `:197-214`, `:224-238`, `:239-255`.
- Category: leak / logic
- Evidence: `Connection basewrite = Connect.getConnection("mySql"); Statement tempwriteT = basewrite.createStatement(); ... tempwriteT.close(); basewrite.close();` (`:98-99`, `:177-178` — only on success); `double Fol; if (rowObjects[19]!=null){ Fol=Double.valueOf(rowObjects[19].toString()); }` (`:106-107`, `NumberFormatException` for an empty string is caught by neither `SQLException` nor `DBFException`); `finally { try { reader.close(); inputStream.close(); if (f){ f=renameFile(dbf,".mdt"); } else { renameFile(dbf,".mdt"); } }` (`:239-248`, `reader`/`dbf` are `null` after `FileNotFoundException` or a failed rename → NPE in `finally`); `m.sendMultiMessage(..., path+"\\"+Name, ...)` (`:212`, synchronous SMTP in the request thread).
- Failure scenario: a non-numeric DBF cell or a DBF with fewer columns throws `NumberFormatException`/`ArrayIndexOutOfBoundsException` → the rows inserted so far stay in `transat` under the `File_ID` (the cleanup exists only for `SQLException`/`DBFException`), the MySQL connection stays open, and the next attempt inserts the same rows again → duplicates. After a `FileNotFoundException` the NPE from `finally` replaces the real error; the client gets `Status=False` with no ErrorLog.
- Proposed fix: use the `finally` for resources, catch `Exception` for the cleanup, and keep the rename-back outside the resource block:
```java
finally {
    try { if (reader != null) reader.close(); } catch (IOException ignore) {}
    try { if (inputStream != null) inputStream.close(); } catch (IOException ignore) {}
    try { if (tempwriteT != null) tempwriteT.close(); if (basewrite != null) basewrite.close(); } catch (SQLException ignore) {}
}
catch (Exception ex) { deleteTransatRows(); Error(...); f=false; }        // instead of SQLException/DBFException only
```
  (declare `basewrite`/`tempwriteT` before the `try`). Send the mail asynchronously (`new Loging().LogMail(map)` already is asynchronous).

### F-SF-14 [MED] [CONFIRMED] `WriteToMSFiles`: the INSERT column list contains `Data` twice → `MS_Files` insert always fails, error mail for every KH7700 file
- Where: `src/java/servlets/SyncFiles/WriteDataFiles.java:818-838` (`save.put("Data", FilesUtils.ToZip(Data)); result=st.insert(save, null, "Data");` at `:830-832`), helper `src/java/servlets/service/SaveIntoBase.java:261-293` (`:270-274` builds the column list from the map keys and then appends `Field` again).
- Category: logic
- Evidence: `sql="Insert into "+Table +"("; for (...){ sql=sql+te[i]+","; } sql=sql+Field+") VALUES (";` — `te` already contains `"Data"`; `st.setString(k1, Data.get(te[i]).toString());` (`:282`) would NPE if the value were `null`.
- Failure scenario: MySQL rejects `Column 'Data' specified twice` (error 1110) → `SQLException` → `Error("Ошибка отправки файла в таблицу MS_Files ...")` (ErrorLog + mail) for every DBF file of every KH7700 machine; the compressed copy of the KH7700 rows is never stored in `MS_Files`.
- Proposed fix:
```java
// WriteDataFiles.WriteToMSFiles: let the helper own the BLOB column
save.remove("Data");
result = st.insert(save, new ByteArrayInputStream(FilesUtils.ToZip(Data)), "Data");
// service SaveIntoBase.insert(HashMap Data, InputStream file, String Field): build the list without duplicates
boolean has = Data.containsKey(Field);
for (...) sql = sql + te[i] + ","; if (!has) sql = sql + Field; sql = sql + ") VALUES ("; ...
```

### F-SF-15 [MED] [CONFIRMED] `CopyMDB_Vertical`: `CL` never set when `ReferenceCL` is not a number (copy-paste), Access connection not closed on the exception path, `FilesUpdate` executed twice
- Where: `src/java/servlets/SyncFiles/WriteDataFiles.java:409` (`conn=ConnectAccess.ConnectAccessFile(...)`), `:425-430`, `:476-477` (`conn.commit(); conn.close();` only on success), `:547-548`.
- Category: logic / leak
- Evidence: `if (Utility.isValidDouble(t.get("ReferenceCL").toString())){ CL = t.get("ReferenceCL").toString(); } else{ Nominal = String.valueOf("0"); }` (WriteDataFiles.java:425-430) — the `else` assigns `Nominal`, not `CL`.
- Failure scenario: (1) a W5250 MDB whose `Setup.ReferenceCL` is empty/text → every `final_plating` row of the file is stored with `CL=''` (instead of `0`), which MySQL strict mode rejects for a numeric column (whole file fails) or stores as a wrong value. (2) any exception between `:409` and `:477` (NPE on a NULL Access cell, SQL error) leaves the UCanAccess connection open → the jackcess file handle keeps `path\<mask>.mdb` locked → `deleteFileMask` in the background thread cannot delete the file ("файл занят") on every retry. (3) `dbWrite()` already calls `FilesUpdate()`, line 548 repeats the UPDATE.
- Proposed fix:
```java
} else { CL = String.valueOf("0"); }                      // line 429
Connection conn = ConnectAccess.ConnectAccessFile(path, FileMask.getPointIndex(Name)+".mdb");
try { ... whole body ... } finally { try { conn.close(); } catch (SQLException ignore) {} }   // and remove conn.commit()/close() from the body
// delete line 548 (second FilesUpdate())
```

### F-SF-16 [MED] [CONFIRMED] `CompressFile`: streams leak and an empty/partial `.zip` is left on failure; replication thread reads the whole zip into memory and may replicate a truncated copy
- Where: `src/java/servlets/SyncFiles/CompressFile.java:36-65` (`addMask`), `:68-111` (thread `:82-101`), `:113-140`; consumer of the resulting file `src/java/servlets/archive/ArchiveFileDownload.java:112-115`.
- Category: leak / logic / performance
- Evidence: `FileOutputStream dest = new FileOutputStream(pathZip+"\\"+mask+".zip"); ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(dest)); ... String files[] = f.list(new FileMask(mask)); for (String file : files) { FileInputStream fi = new FileInputStream(path+"\\" + file); origin = new BufferedInputStream(fi, BUFFER); ... origin.close(); } f1=true; out.close(); } catch(Exception e) { }` (CompressFile.java:40-63); `byte[] fileInArray = new byte[(int)Size]; FileInputStream File_Stream = new FileInputStream(FileName); File_Stream.read(fileInArray); File_Stream.close();` (`:88-91`).
- Failure scenario: (a) the output stream is opened BEFORE the input is checked: when `path` is missing (`f.list()` → `null` → NPE) or a file is locked, the exception is swallowed, `out`/`dest`/`fi`/`origin` stay open until GC and a 0-byte or partial `<mask>.zip` remains in the archive directory — a later `ArchiveFileDownload` serves that corrupt file (`isFile()` is true) and never restores the good copy. (b) The replication thread allocates the whole zip (and the `Send` serialisation a second copy) per upload; `read(byte[])` may return fewer bytes than the file length → the other servers receive a truncated zip which `FilesUtils.WriteToDisk` happily stores; an `IOException`/`OutOfMemoryError` leaves the stream open. Two non-daemon threads (`WriteFile-tail`, `Archive-replication`) are created per uploaded file, with no bound.
- Proposed fix:
```java
private boolean addMask(String mask){
    File f = new File(path);
    String files[] = f == null ? null : f.list(new FileMask(mask));
    if (files == null || files.length == 0) { return false; }               // before opening the target
    File zip = new File(pathZip, mask + ".zip");
    File tmp = new File(pathZip, mask + ".zip.tmp");
    ZipOutputStream out = null;
    try {
        out = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp), BUFFER));
        byte data[] = new byte[BUFFER];
        for (String file : files) {
            FileInputStream fi = new FileInputStream(new File(f, file));
            try { out.putNextEntry(new ZipEntry(file)); int count; while ((count = fi.read(data)) != -1) out.write(data, 0, count); out.closeEntry(); }
            finally { fi.close(); }
        }
        out.finish(); out.close(); out = null;
        if (!tmp.renameTo(zip)) { tmp.delete(); return false; }
        return true;
    } catch (IOException ex) { LogError...ErrorLog("Ошибка архивирования " + mask + ": " + ex); tmp.delete(); return false; }
    finally { if (out != null) try { out.close(); } catch (IOException ignore) {} }
}
// replication thread: stream the file instead of buffering it — use a shared single-thread executor and the
// Admin.Send "File" field from a FileInputStream wrapped in a bounded buffer (or check read == Size, else skip).
```

### F-SF-17 [MED] [CONFIRMED] `Files.WriteToDisk` renames a collision copy to `<mask>_N.mdb`, but CSV/DBF/MDT readers look for `<name>.CSV/.DBF/.mdb` → file not found; `Change_Ext` only handles `.xls`
- Where: `src/java/servlets/SyncFiles/Files.java:569-600` (`Name=getMask(FileName)+"_"+String.valueOf(i)+".mdb";` at `:578`), readers `WriteDataFiles.java:565,613-614,756` (`path+"\\"+FileMask.getPointIndex(Name)+".CSV"/".RPT"/".DBF"`), `:409` (`+".mdb"`), `MdtWrite.java:93` (`+".dbf"`), `MdbWrite.java:51`; `WriteDataFiles.java:119-139` (`Change_Ext` looks for `.xls`, always returns `false`).
- Category: logic
- Evidence: `Name=getMask(FileName)+"_"+String.valueOf(i)+".mdb";` (Files.java:578) vs `try (BufferedReader br = new BufferedReader(new FileReader(path+"\\"+FileMask.getPointIndex(Name)+".CSV"))) {` (WriteDataFiles.java:565).
- Failure scenario: when the previous copy of the same file cannot be deleted (locked by a concurrent upload or by an AV scanner) the server writes `mask_0.mdb`; `CopyCSV` then opens `mask_0.CSV`, `CopyDBF` `mask_0.DBF`, `MdtWrite` renames to `mask_0.dbf` — none exists → "Ошибка открытия файла на сервере" on every cycle while the locked original is never removed. Independently of that, the parsers' hard-coded extensions mean a client file `name.txt`/`name.csv.lower` is never read even though `WriteToDisk` stored it under its real name; `Change_Ext` only renames an `.xls` upload and reports an error otherwise.
- Proposed fix: make the writers use the server file that was actually written, and stop guessing extensions:
```java
// Files.WriteToDisk: keep the extension of the original when choosing a free name
String ext = FileName.substring(FileName.lastIndexOf('.'));        // ".csv"
Name = getMask(FileName) + "_" + i + ext;
// WriteDataFiles: resolve the real file once in the constructor
protected final File serverFile = new File(path, file.get("Name").toString());   // and use serverFile in CopyCSV/CopyCSV_KH2200/CopyDBF/CopyMDB_Vertical and MdtWrite
```
  Testable seam: `static String freeName(String fileName, int i)`.

### F-SF-18 [MED] [CONFIRMED] Several servlets still end with empty `catch` blocks and the main write path dereferences request data before its `try` → empty 500, client hangs
- Where: `src/java/servlets/SyncFiles/Ajax/WriteFile.java:50-52`, `UploadRunFile.java:50-53`, `Upload_Call_Files_Servlet.java:58-61`, `DeleteFromServer.java:60-63`, `GetWriteFilesData.java:52-54`, `getSyncStatus.java:49-53`, `isNew.java:51-54`, `isUpdateRF.java:50-53`, `src/java/Utils/Ajaх/WriteArhiveFile.java:55-57`, all `servlets/programs/Servlet/Ajax/*` (`RegProgramID.java:73-76`, `getProgramID.java:61-64`, `GetProgramTypID.java:52-55`, `LoadOptions.java:51-54`, `Programs.java:76-79`, `Update_Servlet.java:51-55`, `getLibs_Servlet.java:51-55`, `getMachineServlet.java:51-56`, `getProgram_Type_Servlet.java:52-56`, `setStatus.java:56-58`), `servlets/update/Sevlet/Ajax/Update.java:71-74`, `IsUpToDate.java:68-71`; pre-`try` dereferences `src/java/servlets/SyncFiles/Files.java:612-624` and `:1119-1126`.
- Category: hang (client side) / robustness
- Evidence: `} catch (IOException e) { }` (WriteFile.java:50-52); `String FileName=data.get("FileName").toString(); byte [] File=(byte[])data.get("File"); ... String Path = NPK2ServerConstants.get_SERVER_DIRECTORY().get("SYNC_FILES_DIRECTORY").toString(); programs pr = new programs(); HashMap options = pr.LoadProgramOptions(data.get("ID").toString()); String folder=options.get("ServerFileDirectory").toString();` (Files.java:612-624, outside the `try` that starts at `:632`).
- Failure scenario: a request without `FileName`/`ID`, or a program without options (`ServerFileDirectory` NULL), or the empty directory map of F-SF-07 → NPE propagates out of `WriteToDBSyncFiles` → Tomcat answers 500 with an empty body; `WriteFile` only catches `IOException|ClassNotFoundException`, nothing is logged in ErrorLog and the client cannot distinguish the failure from a dead server (the exact symptom described in docs/sync_files.md for the Setup servlets, but the fix `ServletError.report` was applied only to 7 of them). `GetWriteFilesData.getFileData` throws `IndexOutOfBoundsException` on empty data (F-SF-28) with the same effect; `writeRunFile` throws NPE for an unknown program (`Files.java:1134-1135`).
- Proposed fix: apply the existing pattern everywhere and move the dereferences inside the `try`:
```java
// WriteFile / UploadRunFile / isNew / isUpdateRF / Upload_Call_Files_Servlet / DeleteFromServer / GetWriteFilesData / getSyncStatus
} catch (Throwable ex) { ServletError.report("WriteFile", ex, response); }
// Files.WriteToDBSyncFiles: move lines 612-631 inside the try (result is then Status=False + Stage=WriteFile)
```
  (`ServletError.report` already exists in the package; for `WriteArhiveFile`, `programs` and `update` copy the 25-line helper or make it `public` in a common package).

### F-SF-19 [MED] [CONFIRMED] Registration endpoints: NPE/500 without response when `Serial`/`IP`/`Type` are missing, `setStatus` NPE before its null check, `updateServerDir` NPE for an unknown row
- Where: `src/java/servlets/programs/Servlet/Ajax/RegProgramID.java:45-55`; `src/java/servlets/programs/programs.java:195-197` (`data.get("Serial").toString()`), `:32-33`, `:392-405` (`pr_options.get("Machine_Type").toString()` on an empty map), `:524-541` (`if (Type.equals("User"))` precedes `if (ID!=null & Type!=null & IP!=null)`), `:591` (`temp.get(0)`), `getProgramID.java:43-45`, `getMachineServlet.java:42-44`, `LoadOptions.java:42-44`.
- Category: logic / robustness
- Evidence: `if (echo.containsKey("Serial")){ if (echo.get("Serial").toString().equals("User")){...} else { t =pr.regProgram(echo); } } else { t =pr.regProgram(echo); }` (RegProgramID.java:45-55) and `String Serial =data.get("Serial").toString();` (programs.java:195) — the `else` branch calls `regProgram` without `Serial`.
- Failure scenario: a request without `Serial` (older client, or `Serial: null`) → NPE in `regProgram` → 500 with empty body: the client sees "Unexpected end of file from server" and retries forever (the very scenario the comment at RegProgramID.java:56-64 describes). `setStatus(ID, null, IP)` NPEs at line 528 before the guard at 541 (e.g. `getProgramTypeID` returning `null` for an unknown type at `:213/:330`); `updateServerDir` NPEs for a program whose `program_options_id` row is absent (`:404`), which aborts `regProgram` after the `Program_Options_ID` row was inserted; `setStatus(ID)` throws `IndexOutOfBoundsException` for an unknown ID.
- Proposed fix:
```java
// RegProgramID: String serial = echo.get("Serial") == null ? null : echo.get("Serial").toString();
if (serial == null) { t = pr.regUserProgram(echo); }      // or an explicit empty answer
// programs.regProgram / regUserProgram: String Serial = data.get("Serial") == null ? "" : data.get("Serial").toString();
// programs.setStatus: move the null check to the top: if (ID == null || Type == null || IP == null) { Error(...); return false; }
// programs.updateServerDir: if (temp_res.isEmpty()) { Error("Нет строки program_options_id для "+usl_f); return; }
// programs.setStatus(String): if (temp.isEmpty()) { Error("Неизвестная программа ID "+ID); return false; }
```

### F-SF-20 [MED] [CONFIRMED] Program registration: check-then-insert race (duplicate `Program_Options_ID`), normal flow logged as errors with mail, unbounded `ErrorLog` growth
- Where: `src/java/servlets/programs/programs.java:205-215` + `:221-240` (`getProgramID` then `s.insert(sav)`), `:60-62` (`logOnly` for unregistered IP), `:211-212`, `:217-218`, `:264-265`, `:505-506`, `:649-653` (`Error` = ErrorLog + ErrorMail), `:562-564`.
- Category: logic / performance
- Evidence: `String ExistID = getProgramID(exist_check); if (ExistID != null && ExistID.length() > 0){ ... return ExistID; }` (programs.java:209-215) … `boolean good=s.insert(sav);` (`:240`); `String mes="Созданы настройки опций программы ID"+ID+"Программа "+pr_Type+""; Error(mes);` (`:505-506`); `String mes="Запуск не зарегистрированной программы IP"+IP+"Программа "+Type; logOnly(mes);` (`:60-61`).
- Failure scenario: two registration requests for the same machine (client retry after a lost answer, or two servers) both pass the existence check and both insert → two `Program_Options_ID` rows for one machine; `getProgramID` (no ORDER BY) keeps returning the first, the second becomes an orphan that `getMachine`/status updates never touch. Each registration writes 4–5 ErrorLog rows and mails ("Начало регистрации", "Повторная регистрация не выполнена", "Созданы настройки", "Завершена регистрация") although all are normal events; an unregistered client calling `getProgramID` every cycle grows `ErrorLog` by one row per cycle.
- Proposed fix: (1) a unique key is the only real cure — `ALTER TABLE Program_Options_ID ADD UNIQUE KEY u_ip_type_serial (IP, Type, Serial)` (SUSPECTED on existing duplicates: clean first); then catch the duplicate-key `SQLException` in `regProgram` and return `getProgramID(d)`. (2) Replace `Error(mes)` for informational messages with `logOnly(mes)` and keep `Error` for failures.

### F-SF-21 [MED] [CONFIRMED] `UpdatePrograms`: `isUpdate` compares MD5 and Version to the same value → binaries sent on every call and held in memory
- Where: `src/java/servlets/programs/UpdatePrograms.java:97-128` (`:103-104`), `:21-46`, `:69` (`temp.get(0)`), `:47-54` (one connection per library), `:115-117`; `src/java/servlets/update/Program_Update.java:81-101` (`:91-93`), `:152-164`, `:170-183`; `servlets/update/Sevlet/Ajax/Update.java:57-62`.
- Category: logic / performance
- Evidence: `String MD5=data.get(key).toString(); String Ver=data.get(key).toString(); if(isUpdate(ID,MD5,Ver)){` (UpdatePrograms.java:103-105) with `if (!res.get("MD5").toString().equals(MD5) || !res.get("Version").toString().equals(Ver)){ result=true; }` (`:35`); `byte[] file=ff.getFile(usl); temp.put("File", file);` (`:117-118`); `byte[] file_data=t.getFile(usl); result.put("File", file_data);` (Program_Update.java:91-92).
- Failure scenario: `MD5.equals(Ver)` is always true, so `isUpdate` returns `true` unless BOTH the stored MD5 and the stored Version equal the single value the client sent — in practice every call of `Update_Servlet` returns the whole `softversion.Bin` of the program (and `Program_Update.UpdateFile`/`getUpdatedFiles` do the same for the `Update` servlet): a `getBlob().getBytes()` of a multi-megabyte jar per program, all of them in one response HashMap → heap pressure/OOM with several programs or a few concurrent clients, and a lot of traffic. `getLibs` throws `IndexOutOfBoundsException` for a program without a `softversion` row (not caught) → 500.
- Proposed fix: give MD5 and Version separate sources and stream large blobs one at a time:
```java
public Vector Update(HashMap data){            // data: ID -> "MD5|Version" (or two maps)
    ...
    String[] parts = data.get(key).toString().split("\\|");
    String MD5 = parts[0]; String Ver = parts.length > 1 ? parts[1] : "";
    if (isUpdate(ID, MD5, Ver)) { ... }
}
// UpdatePrograms.getLibs: if (temp.isEmpty()) { Error("Нет softversion для Program_ID "+ID); return result; }
```
  (the separator contract must be agreed with the client — a SUSPECTED point; the current one-value-two-comparisons logic is certainly wrong).

### F-SF-22 [MED] [CONFIRMED] `servlets.service` helper copies never close JDBC resources on the exception path (no `try/finally`, no statement timeout) — leaks reached from this area
- Where (helper): `src/java/servlets/service/GetElementsArray.java:704-712` (4-arg `GetElementsHashMap`, no `finally`), `:81-123` (`GetElementsCount`: statement never closed, connection NEVER closed even on success), `:502-516` (`GetList`), `:324-335`; `src/java/servlets/service/GetElementByID.java:40-59` (`get`), `:104-125` (`getFile`), `:60-102`; `src/java/servlets/service/SaveIntoBase.java:81-122`, `:188-260`, `:261-293`, `:362-393`, `:406-440`, `:513-546`. Call sites in the area: `SyncFiles/Ajax/GetCalFilesNames.java:48`, `Get_Setup_Files_Table.java:60`, `get_File_Type.java:44,46`, `SyncFiles/CompressFile.java:136`, `WriteRunsFiles.java:48`, `WriteRunsW2200.java:41,49,54`, `WriteRunsTTS100.java:41,44,49,86,87,93`, `MdbWrite.java:91-92`, `MdtWrite.java:199-201,225-227`, `UpdatePrograms.java:32,51,67,115,117`, `Program_Update.java:37`, `ArchiveData.java:24` (`PageCount`), `web/filearchive.jsp:159-160`.
- Category: leak
- Evidence: `public Vector GetElementsHashMap(HashMap usl ,Vector Fields, Integer Begin,Integer Limit) throws SQLException{ Connection base=getConnection(DBType); Vector result=GetElementsHashMap(usl,Fields,Begin,Limit,base); if (!base.isClosed()){ base.close(); } return result; }` (service GetElementsArray.java:704-712); `GetElementsCount(HashMap usl)`: `Connection base = null; try { base = getConnection(DBType); } catch ...; return GetElementsCount(usl,base);` — never closed (`:115-123`).
- Failure scenario: every `SQLException` (60 s query timeout in the Admin copy only — the service copy sets no timeout; syntax error from an apostrophe; lost connection) leaks a `Connection` + `Statement` until GC; `GetElementsCount` leaks on every call, i.e. one per `filearchive.jsp` page view. Under load these accumulate faster than GC frees them (MySQL `wait_timeout` 8 h).
- Proposed fix: bring the service copy to the shape of the Admin copy (`try (Connection base = …; Statement st = …)`), at least in the four methods above:
```java
public Integer GetElementsCount(HashMap usl){
    try (Connection base = getConnection(DBType); Statement st = base.createStatement()) {
        st.setQueryTimeout(60);
        ... build sql as today ...
        try (ResultSet rsg = st.executeQuery(sql)) { rsg.next(); return rsg.getInt(1); }
    } catch (SQLException ex) { Logger...log(Level.SEVERE, null, ex); }
    return 0;
}
```
  and the 4-arg `GetElementsHashMap`: `try { ... } finally { try { base.close(); } catch (SQLException ignore) {} }`.

### F-SF-23 [MED] [CONFIRMED] Error logging can be switched off for the rest of the JVM life by one bad message; `Loging.Log` loses entries with `'` or NULL `IP`
- Where: root cause `src/java/servlets/service/LogError.java:116-130` (SQL by concatenation, `NPK2ServerConstants.LOG_ERRORS_DB=false` on any `SQLException`), `src/java/servlets/service/Loging.java:42-60` (NPE on `temp.get("IP").toString()` when IP is NULL, `SQLException` on `'`); triggers in the area: `src/java/servlets/SyncFiles/Files.java:485` (`"... "+ex`), `:333` (`": "+exDel`), `:714`, file names inside messages (`Files.java:1067`, `WriteDataFiles.java:96,786`), `Files.java:663` (`log.put("IP", IP)` with `IP` from `Program_Options_ID`), `:1178-1182` (`ErrorSend`).
- Category: robustness
- Evidence: `sql=sql+temp.get("Message").toString()+"','"; ... } catch (SQLException ex) { NPK2ServerConstants.LOG_ERRORS_DB=false; ...` (LogError.java:119-130); `String Mes="Ошибка переноса установочных файлов ... (строки с Command 3/4 оставлены в Setup_Machine_Files_New): "+ex; ErrorSend(Mes);` (Files.java:485).
- Failure scenario: `Files.Sync_Setup_Files` reports a `SQLException` whose text contains `'` (`... near ''''' at line 1`) → the ErrorLog INSERT itself fails with a syntax error → the global flag is cleared → from this moment on NO error of any module is written to the ErrorLog until restart (and `ErrorLog()` even returns `true`). Likewise a file name with `'` makes every `Loging.Log` of that upload fail (and mail "Ошибка записи Лога"), and a program with NULL `IP` makes `Files.WriteToDBSyncFiles` fail with NPE inside `ll.Log(log)` although the `files` row was already inserted.
- Proposed fix: sanitize in `ErrorSend` and harden `Loging.Log`:
```java
// servlets/SyncFiles/Files.java
protected void ErrorSend(String Mes){ String safe = Mes.replace('\'', '"').replace('\\', '/'); if (safe.length() > 500) safe = safe.substring(0, 500); LogError log = new LogError(); log.ErrorLog(safe); log.ErrorMail(safe); }
// Loging.Log: temp.put("IP", temp.get("IP") == null ? "" : temp.get("IP"));  and a PreparedStatement instead of concatenation
// LogError.ErrorLog(HashMap): PreparedStatement; and set LOG_ERRORS_DB=false only for "Communications link failure"-class errors, never for syntax errors of the message itself
```

### F-SF-24 [MED] [CONFIRMED] SQL built by concatenation with client input (injection and breakage on `'` / `\`)
- Where (request → SQL): `SyncFiles/Ajax/Get_Setup_Files_Table.java:60` (the whole client map becomes `WHERE col='value'`, column names included), `GetCalFilesNames.java:47-48` (`M_Type`), `get_File_Type.java:44,46` (`Filtr='echo'`), `Send_Setup_File.java:43` → `Admin/DB/Read/GetElementByID.java:344` (client map as WHERE), `isNew.java:44` → `Files.java:73-84` (`Name`, `Size`), `Upload_Call_Files_Servlet.java:44` → `Files.java:129-132,146-159` (`Machine_ID`, `Name`, `Path`), `isUpdateRF.java:43` → `Files.java:1083-1087` (`M_ID`, `Name`), `UploadRunFile.java:43` → `Files.java:1105-1106,1139`, `GetWriteFilesData.java:45` → `Files.java:941` (`File_ID`), `LoadOptions.java:44` → `programs.java:631,640`, `getMachineServlet.java:44` → `programs.java:156-185` (7 concatenated lookups), `getProgramID.java:45`/`RegProgramID.java:47-54` → `programs.java:43,50,223,230,232`, `getProgram_Type_Servlet.java:45` → `:122`, `GetProgramTypID.java:45` → `:133`, `Update_Servlet.java:44` → `UpdatePrograms.java:32,51,115`, `Update.java:47-59` → `Program_Update.java:37,52,89,176`, `IsUpToDate.java:52-57` → `:71`; DB-content → SQL: `Files.java:212-218,246` (M_Type), `:323-328` (`dd.delete(del)` with file names), `:495-496`, `:514-516`, `:565-566` (`markSetupFileActive` → `Admin/SaveIntoBase.update(usl,data,base)` concatenation `:997-999`), `SetupFilesAdmin.java:147-150,165,217-221,230,243`; writers with row-level concatenation: `MdbWrite.java:234-239,641-653,877-887,989-1022,1118-1123`, `MdtWrite.java:162-171`, service `SaveIntoBase.insertByBlock` (`:222-243`, no escaping, used by `WriteRuns*`), `WriteDataFiles.java:362,381` (MSK from the file name → MSSQL `МСК`); GET params: `GetDateArchive.java:61-69` → `ArchiveData.java:35-53`, `GetSubR.java:62-64` → `servlets/GetPoSubRazdel.getRazdel`, `GetPoR.java:62-64` → `servlets/GetPo.get`, `GetPoVersion.java:61-63` → `GetPo.getVersion`, `ArchiveData.java:59-78` (values already filtered by `filearchive.jsp:71-80,126-130`), `po` servlets `savePoNote` (`UploadFilesServlet.java:129-132`, `RefreshFilesServlet.java:113-117`), `LogError.java:116-121`, `Loging.java:42-47`.
- Category: security / logic
- Evidence: `Vector t=tt.GetElementsHashMap(echo, Fields,0,0);` (Get_Setup_Files_Table.java:60) → `sql=sql+"='"+usl.get(te[i].toString())+"' "` (service GetElementsArray.java:450); `String temp=tt1.get(echo, "ID", "Filtr");` (get_File_Type.java:44) → `"Select `"+Name+"` from "+table+" where "+IDName+"='"+ID+"'"` (service GetElementByID.java:49).
- Failure scenario: every desktop servlet is an unauthenticated SQL-injection point (e.g. `get_File_Type` with `"x' OR '1'='1"`); on the benign side, a file name containing `'` (`Saunders's.mdb`) breaks `Write_Setup_Files` cleanup, `markSetupFileActive`, `Files.testFiles` and every `MdbWrite`/`MdtWrite` row, so a legitimate file can never be processed.
- Proposed fix: a single escape helper used at every concatenation site, then migrate the hottest ones to prepared statements:
```java
// Utils/Utility.java
public static String esc(String v){ return v == null ? "" : v.replace("\\", "\\\\").replace("'", "\\'"); }
// e.g. GetElementByID.get: "... where "+IDName+"='"+Utility.esc(ID)+"'";   GetElementsArray: usl.get(..) -> Utility.esc(usl.get(..).toString())
// Get_Setup_Files_Table: build the WHERE from an explicit whitelist of columns:
String[] cols = {"M_Type","Status","FileType","FileName","Path"}; for (String c : cols) if (echo.get(c) != null) usl.put(c, echo.get(c).toString()); usl.put("Sort","0");
```

### F-SF-25 [MED] [CONFIRMED] `GetDateArchive` / `GetSubR` / `GetPoR`: `substring` on an empty result → 500; `doPost` of `GetDateArchive`/`ArchiveFiltr` answers with an empty page; GET parameters decoded as ISO-8859-1
- Where: `src/java/servlets/archive/GetDateArchive.java:61-83` (`:75`), `:28-46` (`processRequest` prints nothing), `src/java/servlets/po/GetSubR.java:62-77` (`:70`), `src/java/servlets/po/GetPoR.java:62-77` (`:70`), `src/java/servlets/po/GetPoVersion.java:61-69` (`getVersion` returns `null` → `out.println((null))` prints "null"), `src/java/servlets/archive/ArchiveFiltr.java:28-46`.
- Category: logic
- Evidence: `String spcout=""; for (int i=0;i<outwr.size();i++){ spcout=spcout+outwr.get(i).toString()+"|"; } String suba1=spcout.substring(0,spcout.length()-1);` (GetDateArchive.java:71-75).
- Failure scenario: an empty `archive_files` (new server), a `Year` with no months, a `Razdel` without sub-sections, or a DB error (all helpers return an empty Vector and only print to stderr) → `StringIndexOutOfBoundsException` → 500 HTML page breaks the year→month→date cascade and the software page; `GetDateArchive.doPost` and `ArchiveFiltr.doGet` deliberately output nothing (the "TODO" template) while `doPost` of `GetDateArchive` calls it — any POST caller gets an empty 200. Parameters are read without `setCharacterEncoding`, so Cyrillic `Razdel`/`Program` names arrive as ISO-8859-1 mojibake.
- Proposed fix:
```java
StringBuilder sb = new StringBuilder(); for (int i = 0; i < outwr.size(); i++) { if (sb.length() > 0) sb.append('|'); sb.append(outwr.get(i)); }
out.print(sb.toString());                                     // instead of substring(0, length()-1)
request.setCharacterEncoding("Cp1251");                       // before getParameter (match the form encoding)
```
  and give `processRequest` the same body as `doGet` (or return 405).

### F-SF-26 [MED] [CONFIRMED] `ArchiveFileDownload`: no authorization, a mail per 404 request, `.restore` temp files left behind, worst-case latency N × 130 s; `ArchiveFiltr` keeps a per-request bean in application scope
- Where: `src/java/servlets/archive/ArchiveFileDownload.java:88-132` (`:128-130 logMail`, `:97`), `:143-186`, `:221-252` (`tempFile` not deleted on exception), `:195-216`; `src/java/servlets/archive/ArchiveFiltr.java:72-88` (`ctx.setAttribute("archiveFiltr", tt)` at `:86`).
- Category: security / robustness / performance
- Evidence: `logMail("Файловый архив: файл " + fileName + " (папка " + folder + ") не найден на текущем сервере и на других серверах приложений (ServerList)"); response.sendError(HttpServletResponse.SC_NOT_FOUND);` (ArchiveFileDownload.java:128-130); `File tempFile = new File(dir, fileName + ".restore" + System.nanoTime());` (`:221`) with no `delete()` in `finally`.
- Failure scenario: (1) anyone on the intranet can download any archive zip by guessable name (no session check, `web.xml` has no constraint). (2) Each 404 writes an ErrorLog row AND queues a mail — a link rot or a scanner produces a mail storm (the 10-minute throttle only suppresses identical consecutive texts). (3) A read timeout/IO error while restoring leaves `<name>.zip.restoreNNN` in the archive directory forever. (4) With several unreachable servers a single click blocks a worker for N × (10 s + 120 s). `ArchiveFiltr` stores the filter bean of the last POST in the `ServletContext` (`application` scope): every user sees the filter of whoever posted last. Path handling itself (`safeFileName`/`safeFolderPath`, `:317-385`) was checked and is sound (zip content is never unpacked, so no zip-slip).
- Proposed fix:
```java
HttpSession s = request.getSession(false);                       // archive page requires login — same rule here
if (s == null || s.getAttribute("loginuser") == null) { response.sendError(HttpServletResponse.SC_UNAUTHORIZED); return; }
...
logDB("... не найден ...");                                      // line 128: ErrorLog only, no ErrorMail (or rate-limit by file)
...
} finally { try { out.close(); } catch (IOException ignored) {} try { in.close(); } catch (IOException ignored) {}
          if (!renamed && tempFile.exists()) tempFile.delete(); }
// ArchiveFiltr.doPost: request.setAttribute("archiveFiltr", tt);   // request scope instead of ctx.setAttribute
```

### F-SF-27 [MED] [CONFIRMED] `ArchiveData.getPageNumbers` / `PageCount` / `filearchive.jsp`: connection + statement leak per call, page count off by one
- Where: `src/java/servlets/archive/ArchiveData.java:21-26`, `src/java/servlets/PageCount.java:22-29` (`k=(ff.GetElementsCount(usl) /PageN)+1`), `web/filearchive.jsp:159-161` (`totalRecords = cnt.GetElementsCount(countMap).intValue(); totalPages = (totalRecords / 200) + 1;`), helper `src/java/servlets/service/GetElementsArray.java:81-123`.
- Category: leak / logic
- Evidence: `GetElementsArray ff= new GetElementsArray(Type,Table); k=(ff.GetElementsCount(usl) /PageN)+1;` (PageCount.java:25-27); `GetElementsCount(HashMap usl)` never closes the connection (see F-SF-22).
- Failure scenario: each page view of "Файловый архив" leaks a connection and a statement (the page calls `GetElementsCount` directly at line 160; `ArchiveData.getPageNumbers` is the second, unused-by-the-page route); when the row count is a multiple of 200 the last page is empty (`400/200+1 = 3`).
- Proposed fix: fix `GetElementsCount` as in F-SF-22; `totalPages = (totalRecords + 199) / 200` (both in the JSP and in `PageCount`).

### F-SF-28 [MED] [CONFIRMED] `Files.getFileData`: `IndexOutOfBounds`/NPE for files without rows, whole data tables loaded per request
- Where: `src/java/servlets/SyncFiles/Files.java:930-995` (`:955 FileData.get(0)`, `:956-958`, `:946` headers read inside the loop, `:939-942` `GetArray(usl, null, 0, 0)`), `:1001-1016` (`measure_list.get(0)`).
- Category: logic / performance
- Evidence: `if (tableName.equals("final_plating")){ HashMap temp = (HashMap)FileData.get(0); result.put("MSK", temp.get("MSK").toString());` (Files.java:954-956).
- Failure scenario: the client asks the data of a file whose rows are absent (failed copy, non-Saunders file recorded by the zombie row of F-SF-05) → `IndexOutOfBoundsException` → `GetWriteFilesData` answers 500 with an empty body (empty `catch`, F-SF-18). All rows of every data table for the `File_ID` (`Select *`) and `MS_Table_Headers` (re-queried once per table although the result does not depend on it) are materialised per request; a NULL `MSK`/`Measure_Type`/`Out_Fields` cell produces an NPE.
- Proposed fix:
```java
HashMap keys_hash = getTableHeaders("Default", machine.get("Type").toString());   // once, before the loop
...
if (tableName.equals("final_plating") && !FileData.isEmpty()){ HashMap temp = (HashMap) FileData.get(0); result.put("MSK", temp.get("MSK") == null ? "" : temp.get("MSK").toString()); ... }
// getMeasureTypeName: if (measure_list.isEmpty()) return "";   (and guard Out_Fields null)
```

### F-SF-29 [MED] [CONFIRMED] `Write_Setup_Files` returns only the result of the last insert; delete-then-insert is not atomic; [SUSPECTED] large BLOBs
- Where: `src/java/servlets/SyncFiles/Files.java:313-362` (`f=ss.insert(sav,in, "File")` at `:354` inside the loop, `return f` at `:362`), `:323-334` (`dd.delete(del)` before the insert).
- Category: logic
- Evidence: `for (Iterator it = Data.iterator(); it.hasNext();) { ... try { f=ss.insert(sav,in, "File"); } catch (SQLException ex) { ErrorSend(...); } }` → `return f;`.
- Failure scenario: a batch with files A, B, C where B fails is answered `"True"` (the result of C) — the client assumes all three are staged; B is only re-sent if its MD5 is not already in staging. If the previous version of the file was in staging with `Command=2`, the cleanup delete runs before the insert, so a failed insert (e.g. `PacketTooBigException` for a setup MDB larger than `max_allowed_packet` / the BLOB column type — SUSPECTED on schema and server config) has already destroyed the only pending copy of the previous version.
- Proposed fix:
```java
boolean all = true;                                             // instead of f
for (...) { ... boolean ok = false; try { ok = ss.insert(sav, in, "File"); } catch (SQLException ex) { ErrorSend(...); } if (!ok) all = false; }
return all;
// order: insert the new row first, then delete the old Command=2 rows of the same file (delete by "Date < new Date" or by old ID)
```

### F-SF-30 [MED] [CONFIRMED] Run-file bookkeeping: client map keys become INSERT columns; `GetRunFileID` returns `""` on error; `Files.isNeedUpdateRunFile` inserts on SQL error
- Where: `src/java/servlets/SyncFiles/Files.java:1075-1100`, `:1101-1114`, `:1165-1177`, `:1139`; helper `Admin/DB/Write/SaveIntoBase.java:202-240` (`insert(Data, base)` builds the column list from the keys).
- Category: logic / security
- Evidence: `catch (SQLException ex) { addRun_File(data); f=true; }` (Files.java:1094-1097) and `f=t.insert(data);` (`:1169`) with `data` = the client map (`M_ID`, `Name`, `MD5`, … any extra key); `result=t.get(usl, "ID"); } catch (SQLException ex) { ... } return result;` (`:1108-1113`, `result` is `""`).
- Failure scenario: (1) a `SQLException` while reading `Run_files` (e.g. a quote in the file name) makes the servlet INSERT the whole client map as a row: an unexpected key (e.g. `Size` format or `File`) → "Unknown column" → the row is never registered and the run file is re-uploaded every cycle; a crafted key name is a column-name injection vector (keys are back-quoted but not escaped). (2) `GetRunFileID` returning `""` gives `Runs_ID=''` → `sav.delete("Runs_ID", "")` deletes nothing and the inserts write an empty key (or fail on an INT column) → the rows of the previous run stay and the new run is appended under a wrong key.
- Proposed fix:
```java
private boolean addRun_File(HashMap data){
    HashMap row = new HashMap(); for (String k : new String[]{"M_ID","Name","MD5","Size","Date"}) if (data.get(k) != null) row.put(k, data.get(k));
    if (row.size() < 3) { ErrorSend("Run_files: неполные данные "+data.keySet()); return false; }
    ...insert(row)...
}
// GetRunFileID: return null;   writeRunFile: String runId = GetRunFileID(file); if (runId == null || runId.length() == 0) { ErrorSend(...); return false; }
// isNeedUpdateRunFile: on SQLException report and return true WITHOUT inserting
```

### F-SF-31 [MED] [CONFIRMED] `po` form decoding: `URLDecoder` applied to raw field values (`+` → space, `%` → exception); the two servlets decode differently; 12-hour date format
- Where: `src/java/servlets/po/UploadFilesServlet.java:90-119` (`:93-94`, `:102-103`), `src/java/servlets/po/RefreshFilesServlet.java:90-103` (`item.getString()` directly), `:212` and `:199` (`new SimpleDateFormat ("dd.MM.yyyy hh:mm:ss")`).
- Category: logic / encoding
- Evidence: `String caption = new String(item.getString().getBytes("ISO-8859-1"),"Cp1251"); String nam = URLDecoder.decode(caption,"Cp1251");` (UploadFilesServlet.java:93-94).
- Failure scenario: the ISO-8859-1 → Cp1251 step is right for fileupload 1.2.2 (parts carry no charset), but the value is raw form data, not URL-encoded: a name/note containing `+` ("C++ утилита" → "C  утилита" — and the folder is created under the corrupted name), a trailing `%` ("100%") → `IllegalArgumentException` → 500 after the file was already written. `RefreshFilesServlet` skips the whole conversion, so the same field is decoded as mojibake there (`GetPo.getName` fails and the path is built from `null`). `hh:` stores 15:30 as "03:30".
- Proposed fix: `pp.setName(item.getString("Cp1251"))` (fileupload's `getString(String charset)` decodes the raw bytes directly) in both servlets, drop `URLDecoder`; `new SimpleDateFormat("dd.MM.yyyy HH:mm:ss")`.

### F-SF-32 [MED] [CONFIRMED] `Program_Update` (update package): `get(0)`/NPE → 500 with empty body, `addToLog` never logs, `IsUpToDate` serves only the first element, `Update` swallows errors
- Where: `src/java/servlets/update/Program_Update.java:42-61` (`:59 result=(HashMap)temp.get(0)`; NPE when the query failed), `:106-146` (`:114 temp_list.get(0)`, `:122 Data.get("Libs").toString()`, `:135 Data.get("Lib_Folder").toString()` — NPE for NULL columns, not caught: only `SQLException`), `:124-137` (one query per library), `:152-164` (`getDataList` with the shared-map bug → the last row's BLOB for a `Name` shared by several rows), `:185-193` (`addToLog` builds a map and does nothing), `src/java/servlets/update/Sevlet/Ajax/Update.java:47-49` (`NPE` on missing `Command/IP/ID`), `IsUpToDate.java:47-59` (only `echo.get(0)`).
- Category: logic / robustness
- Evidence: `public void addToLog(String Mes){ HashMap data = new HashMap(); data.put("IP",IP); ... data.put("Date",ServerDate.getDB_STR()); }` — no insert.
- Failure scenario: a program type without `softversion` row, or a row with NULL `Libs`/`Lib_Folder` → uncaught `IndexOutOfBoundsException`/`NullPointerException` → 500 with empty body → the desktop updater treats the server as dead; the "List" request is never logged although the method exists; a `GetFiles` request for N files loads all N binaries into memory at once (F-SF-21).
- Proposed fix: guard the lookups (`if (temp_list.isEmpty()) throw new SQLException(...)`, `Object libs = Data.get("Libs"); if (libs == null) libs = "";`) and catch `Exception` in the two servlets with `ServletError.report`-like logging; implement `addToLog` with a prepared insert into the log table or delete the method; `IsUpToDate`: iterate over all elements.

### F-SF-33 [MED] [CONFIRMED] `CopyCSV_KH2200`: the RPT `BufferedReader` is never closed; a missing RPT or a comma-less line fails the whole file
- Where: `src/java/servlets/SyncFiles/WriteDataFiles.java:613-628` (`brRPT` at `:614`), `:619-627`.
- Category: leak / logic
- Evidence: `try (BufferedReader br = new BufferedReader(new FileReader(path+"\\"+FileMask.getPointIndex(Name)+".CSV"))) { BufferedReader brRPT = new BufferedReader(new FileReader(path+"\\"+FileMask.getPointIndex(Name)+".RPT")); //Читаем файл настроек` (inside the try-with-resources, but not managed by it).
- Failure scenario: one leaked file handle per KH2200 file (Windows keeps the RPT locked → `deleteFileMask` cannot remove it and the background thread sleeps 3 × 2 s per retry); a KH2200 upload without `ReportFile` → `FileNotFoundException` → "Ошибка открытия файла" + `Status=False` although the CSV itself is complete; a line `Setup project name` without a comma → `ArrayIndexOutOfBoundsException` outside the two catches.
- Proposed fix:
```java
try (BufferedReader br = ...; BufferedReader brRPT = new BufferedReader(new FileReader(...".RPT"))) {
    String line; while ((line = brRPT.readLine()) != null) { String[] values = line.split(",", 2); if (values.length < 2) continue; ... }
```
  (or read the RPT only when `file` contains a report and treat its absence as non-fatal for the CSV).

### F-SF-34 [MED] [CONFIRMED] Per-request connection storms: `LoadProgramOptions` N+1, `getMachine` 7 lookups, one connection per inserted row
- Where: `src/java/servlets/programs/programs.java:627-648` (`GetElementByID t1 = new GetElementByID(...)` inside the loop, `:639-640`), `:152-187` (7 `GetElementByID.get` calls = 7 connections, called by every writer constructor and by `Files.testSetupFiles`/`Write_Setup_Files`), `:31-75` (2–5 connections), `src/java/servlets/SyncFiles/WriteDataFiles.java:527,544,594,728,782-783` (`my_save.insert(ins_data)` → `Admin SaveIntoBase.insert(HashMap)` opens a connection per row; `insert(Data, base)` exists and is not used), `:176-179`/`:273-283` (`final_plating_measure_type` fully re-read per file), `Files.java:905-923` headers per writer, `UpdatePrograms.java:47-54`, `Program_Update.java:124-137`.
- Category: performance
- Evidence: `for (Iterator it = temp.iterator(); it.hasNext();) { HashMap temp1 = (HashMap)it.next(); GetElementByID t1= new GetElementByID("mySql","Program_Options_Parameters"); String ParName =t1.get(temp1.get("Parametr").toString(),"Name", "ID");` (programs.java:637-640).
- Failure scenario: one uploaded measurement file costs ≈ 20–25 `DriverManager.getConnection` calls (no pool), a DBF with N rows adds N more; each is a TCP+auth handshake to MySQL/MariaDB — on a busy sync cycle the server spends most of the sync time opening connections (the same anti-pattern the commit history fixed for `insertByBlockPR`).
- Proposed fix: use the connection-taking overloads: `GetArray(usl, fields, 0, 0, base)`/`GetElementsHashMap(usl, fields, 0, 0, base)` and `insert(data, base)` with one `Connection base = Connect.getConnection("mySql")` per operation; read `Program_Options_Parameters` once into a map and `final_plating_measure_type` once per file (or once per hour in a static cache).

### F-SF-35 [LOW] [CONFIRMED] `Files.GetMD5String`: MD5 hex without leading zeros, stream not closed on error, empty map → NPE in the caller
- Where: `src/java/servlets/SyncFiles/Files.java:869-898` (`:887-889`), caller `src/java/servlets/SyncFiles/CompressFile.java:119-124`.
- Category: logic / leak
- Evidence: `BigInteger bigInt = new BigInteger(1, md5sum); dat.put("MD5",bigInt.toString(16));` (Files.java:887-888); `is.close();` only after the loop; `catch (NoSuchAlgorithmException | IOException e) { }` (empty).
- Failure scenario: an MD5 whose first byte is < 0x10 is stored with 31 or fewer hex digits (not comparable with the 32-char MD5 of the client and of `archive_files.MD5` producers); an `IOException` leaks the `FileInputStream` and returns an empty map → `MD5.get("Size").toString()` NPE in `WriteToArchiveTable` → `WriteToDBSyncFiles` fails although the file and the archive are already written.
- Proposed fix:
```java
StringBuilder sb = new StringBuilder(); for (byte b : md5sum) sb.append(String.format("%02x", b)); dat.put("MD5", sb.toString());
try { ... } finally { if (is != null) try { is.close(); } catch (IOException ignore) {} }
// CompressFile.WriteToArchiveTable: if (MD5.get("Size") == null || MD5.get("MD5") == null) { throw new SQLException("Не вычислен MD5 архива " + FileName); }
```

### F-SF-36 [LOW] [CONFIRMED] `FilesUtils`: replicas accumulate `_name` copies, no directory creation on the receiving server, NPE in `finally` of `ToZip`/`WriteToBinFile`
- Where: `src/java/Utils/FilesUtils.java:64-77` (`if (file.exists()){ FileName="_"+FileName; }`), `:83-96` (`WriteToAchive`: no `mkdirs`), `:133-155` (`:149 gzip.close()` when `gzip` is null), `:103-126` (`:121 f.close()` when `f` is null; hard-coded `E:\Server_Bin_FIles\temp.bin`).
- Category: logic / leak
- Evidence: `if (file.exists()){ FileName="_"+FileName; } FileOutputStream t = new FileOutputStream(Path+"\\"+FileName);` (FilesUtils.java:67-71).
- Failure scenario: re-replication or a restore of an existing archive file creates `_x.zip`, then `__x.zip` (never cleaned, never served); the first replication for a new machine folder fails with `FileNotFoundException` on the other servers because `CompressFile` creates the folder only on the originating server — the sender ignores `"False"` and the archive on the replicas silently lacks the file. `WriteToAchive` throws NPE for a request without `Directory`/`File` → 500.
- Proposed fix:
```java
if (file.exists()) { return true; }                       // identical replica is already there (or compare length and overwrite)
File dir = new File(Path); if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Нет каталога " + Path);
FileOutputStream t = new FileOutputStream(new File(Path, FileName)); try { t.write(File); } finally { t.close(); }
// ToZip: finally { if (gzip != null) try { gzip.close(); } catch (IOException ignore) {} } — WriteToBinFile: if (f != null) f.close()
```

### F-SF-37 [LOW] [CONFIRMED] `DeleteFromServer` answers `"True"` unconditionally
- Where: `src/java/servlets/SyncFiles/Ajax/DeleteFromServer.java:45-58`.
- Category: logic
- Evidence: `String t="True"; Files ff = new Files(); if (ff.isInDB(echo)){ ... ff.DeleteFromDisk(Name, Path); } ... oos.writeObject(t);`
- Failure scenario: when `isInDB` is false or the file is locked (`deleteFileMask` returns `false`), the client still receives `"True"` and forgets the local file; the orphan stays on the server forever.
- Proposed fix: `t = String.valueOf(ff.isInDB(echo) && ff.DeleteFromDisk(Name, Path));` (make `DeleteFromDisk` return the boolean of `deleteFileMask`).

### F-SF-38 [LOW] [CONFIRMED] Constructors of `WriteFiles`/`WriteRunsFiles`/`WriteDataFiles` leave `machine`/`conn` NULL and NPE in their own error path
- Where: `src/java/servlets/SyncFiles/WriteFiles.java:32-37` (empty `catch`, `machine` stays NULL → NPE in `:35` of `WriteRunsFiles`), `src/java/servlets/SyncFiles/WriteRunsFiles.java:28-34` (`conn` NULL after a failure → NPE in `Copy()`), `src/java/servlets/SyncFiles/WriteDataFiles.java:53-60` (`machine` = empty map → NPE in `dbWrite`/`addFilesData`/`logMes`).
- Category: robustness
- Evidence: `try { programs pr = new programs(); machine=pr.getMachine(ProgramID); } catch (SQLException ex) { }` (WriteFiles.java:32-37); `ErrorSend("Не удается открыть файл данных путь "+ path+" файл "+Name+" установка "+ID+" тип установки "+machine.get("Name").toString()+...)` (WriteRunsFiles.java:31, inside the `catch` — NPE).
- Failure scenario: an unknown program ID or an unopenable MDB produces an NPE thrown from the constructor instead of the intended error message; the servlet answers 500 and nothing is logged.
- Proposed fix: initialise `machine = new HashMap()` in `WriteFiles`, build messages with `String.valueOf(machine.get("Name"))`, and let `Copy()` start with `if (conn == null) { ErrorSend("Нет соединения с файлом " + Name); return false; }`.

### F-SF-39 [LOW] [CONFIRMED] `ClassConstants.sync`: unsynchronised static `HashMap` written from request threads; the status is always `true`
- Where: `src/java/servlets/Options/ClassConstants.java:14-32`, servlet `src/java/servlets/SyncFiles/Ajax/getSyncStatus.java:42`.
- Category: thread-safety / logic
- Evidence: `private static HashMap sync = new HashMap();` … `sync.put(ID, temp);` (ClassConstants.java:15-19); the only writer on the server is `getSyncFiles` itself (sets `true`).
- Failure scenario: concurrent `put`/`get` on a plain `HashMap` from several worker threads; functionally `getSyncStatus` can never report "not in sync" because nothing ever sets `false`.
- Proposed fix: `private static final Map<String, Boolean> sync = Collections.synchronizedMap(new HashMap<String, Boolean>());` (and a real setter when a client needs to report a state).

### F-SF-40 [LOW] [CONFIRMED] Dead or ineffective code in the area
- Where: `src/java/servlets/SyncFiles/MDTWrite_1.java` (no caller), `FileNameFilter.java` (no caller; `Matcher m` instance field reassigned in `accept`), `src/java/servlets/programs/programs.java:473-516` (`boolean f=false;` never set, `createProgramOptions` always returns `false`), `src/java/servlets/SyncFiles/WriteDataFiles.java:119-139` (`Change_Ext` returns `false` unconditionally, result ignored), `src/java/servlets/programs/Program_Update.addToLog` (F-SF-32), `src/java/Utils/FilesUtils.java:103-126` (`WriteToBinFile`, no caller, hard-coded path), `Admin/DB/Write/SaveIntoBase.java:686-710` and service `:376-393` (`delete(HashMap)` always returns `false`), `src/java/servlets/archive/GetDateArchive.java:28-46` / `ArchiveFiltr.java:28-46` (`processRequest` template prints nothing), `src/java/servlets/programs/UpdatePrograms.java:47-54` (`getLibsNames` → one connection per library).
- Category: logic (maintenance risk)
- Failure scenario: callers relying on these return values (`createProgramOptions`, `delete(HashMap)`) get `false` for successful operations; dead upload paths (`MDTWrite_1` with the 50-s `renameFile`) remain as traps.
- Proposed fix: delete the dead classes or fix the returns (`s = true` after a successful `executeUpdate` in `delete(HashMap)`; `f = true` at the end of `createProgramOptions`).

### F-SF-41 [LOW] [CONFIRMED] Static mail executors never shut down, unbounded queue, single-slot throttle
- Where: `src/java/servlets/service/LogError.java:59-67,152-188`, `src/java/servlets/service/Loging.java:28-38,72-124` (class-loader leak on redeploy; the Tomcat `ThreadLocal` `inLogFailure`).
- Category: leak / hang
- Evidence: `private static final ExecutorService MAIL_QUEUE = Executors.newSingleThreadExecutor(...)` (LogError.java:59-60; Loging.java:28-29) — no `shutdown`, `LinkedBlockingQueue` without capacity; `if (message.equals(last) && now - lastMailMs < MAIL_REPEAT_MS) return true;` (LogError.java:163-166, remembers ONE text only).
- Failure scenario: on redeploy the daemon threads survive with a reference to the old class loader (Tomcat "appears to have started a thread…"); when the SMTP server is down the queue grows without bound (every error mail of every module is queued); two alternating messages bypass the throttle entirely (A, B, A, B … each is a "new" text) — relevant for `Files.Sync_Setup_Files` reporting the same two broken rows every cycle.
- Proposed fix: register a `ServletContextListener` that calls `shutdown()` on both executors on `contextDestroyed`; use `new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(1000))` with `DiscardPolicy`; throttle on a bounded `LinkedHashMap<String,Long>` of recent messages.

### F-SF-42 [LOW] [SUSPECTED] Schema/config-dependent items that need a runtime check
- Where/what: (1) `WriteDataFiles.java:707-887` (`MdbWrite.writeSetupData`) and `:215-232,` write out-of-range doubles as `1E30`/`1E+30` strings (`"#.#####"`) — fails on `DECIMAL` columns; (2) `WriteDataFiles.java:151,200-201,371,536-543` — `MSK_Count`/`MSK_List` keys are inserted into `final_plating_id` and data rows (`MSK_List` is removed for the main MSK but `MSK_Count` never) — fails if the tables have no such column; (3) `Files.java:423` Command=4 inserts without `Status` — fails under strict mode when `Setup_Machine_Files.Status` is `NOT NULL` without default; (4) `Files.java:352-354` — `Setup_Machine_Files_New.File` type/`max_allowed_packet` vs setup MDB sizes (writes fail with `PacketTooBigException` or silently truncate on a 64 KB `BLOB`); (5) `Files.java:132` `Select * from Machine_Call_Files` and `:942` data tables (`Select *`) — BLOB columns present?; (6) `WriteRuns*.create(...,"HEAP")` with `AVG_ROW_LENGTH=25 ROW_FORMAT=FIXED` on MariaDB/MEMORY; (7) `UploadFilesServlet.java:77` hard-coded JBoss path vs `SoftDetail.jsp:163` `/Software/...` links.
- Category: logic (conditional)
- Failure scenario: each of these turns a whole writer into a permanent failure with an ErrorMail per file; they cannot be decided without the DB schema and server config.
- Proposed fix: check with `SHOW CREATE TABLE` for the 7 tables; for (2) strip `MSK_Count` before `my_write.insert(result)`/`ins_data.putAll(MeasureType)`; for (3) include `Status` in `s_fields`/`data_Up` before the INSERT.

### F-SF-43 [LOW] [CONFIRMED] One non-daemon thread per uploaded file in two places
- Where: `src/java/servlets/SyncFiles/Files.java:704-717` (`new Thread(..., "WriteFile-tail")`), `src/java/servlets/SyncFiles/CompressFile.java:82-101` (`"Archive-replication"`); sleeping inside: `Files.java:755-764` (3 × 2 s per file), `CompressFile` reading + HTTP to N servers.
- Category: hang / thread-safety
- Evidence: `new Thread(new Runnable(){ public void run(){ ... } },"WriteFile-tail").start();` per request.
- Failure scenario: a burst of K uploads creates 2K threads; each may hold up to 6 s (delete retries) or 15 s + 60 s per unreachable server (replication); no upper bound, no shutdown on redeploy (non-daemon → keeps the class loader alive until the threads finish).
- Proposed fix: two shared single-thread executors (daemon threads, bounded queue) created once in a `ServletContextListener` and shut down in `contextDestroyed`; the work itself is already safe (it uses only final copies).

## Sweeps

### S1 — static non-final / mutable fields and shared instance state
| File:line | Field | Written by / thread | Synchronised? | Verdict |
|---|---|---|---|---|
| `Options/NPK2ServerConstants.java:96` | `static HashMap SERVER_DIRECTORY` | `get_SERVER_DIRECTORY()` from any request thread | no (lazy init racy; empty map cached forever) | F-SF-07 |
| `Options/NPK2ServerConstants.java:64-65,70-76` | `static boolean LOG_ERRORS_DB/LOG_ERRORS_MAIL`, `MAIL_*` strings | `LogError`/`MailServerConfig` | no | F-SF-23 |
| `Options/ClassConstants.java:15` | `static HashMap sync` | `getSyncFiles` from `getSyncStatus` requests | no | F-SF-39 |
| `service/LogError.java:59,70-71` | `static ExecutorService MAIL_QUEUE`, `volatile lastMailMessage/lastMailMs` | any thread | executor yes, fields racy | F-SF-41 |
| `service/Loging.java:28` | `static ExecutorService MAIL_QUEUE` | any thread | executor yes | F-SF-41 |
| `Admin/DB/Write/SaveIntoBase.java:910` | `static HashMap NumericDateColumnsCache` | `numericDateColumns` | `synchronized` blocks | OK |
| `po/UploadFilesServlet.java:41`, `po/RefreshFilesServlet.java:40` | servlet instance field `ProgramFile pp` | all request threads | no | F-SF-06 |
| `SyncFiles/MdbWrite.java:43` (`conn`), `MdtWrite` fields, `FileNameFilter.java:14-16` (`Matcher m`) | instance fields | per request / unused | n/a | OK (MdbWrite conn closed, see S2) |
| ServletContext attributes | `archiveFiltr` (`ArchiveFiltr.java:86`), `File` (`UploadFilesServlet.java:217`, `RefreshFilesServlet.java:203`) | per-request objects stored in application scope | no | F-SF-26 / F-SF-06 |

### S2 — JDBC connections: close guaranteed on all paths?
Helper facts: Admin copy `GetElementsHashMap(usl,Fields,0,0)` → `finally` close (OK); Admin `GetArray` → try-with-resources (OK); Admin `GetElementByID.get/getRow/getRowHash/getFile` and `getColumnTypes`-style methods → no `finally` (leak on exception); Admin `SaveIntoBase` → `finally` everywhere; service copies → `close()` only on the success path; `GetElementsCount` → never closed; service `GetColumnNames(base,…)` → closes the caller's connection.
| Site | How obtained | Closed on exception path? |
|---|---|---|
| `SyncFiles/Files.java:410` `Sync_Setup_Files` | `Connect.getConnection` | yes (`finally` :472-476) |
| `SyncFiles/MdbWrite.java:122,293,691,1111` | `Connect.getConnection` | **NO** — `close()` after the loop only (247-250, 658-661, 896-899, 1129-1132); Access `Statement s`/`ResultSet rs` (:113-115, 275-287, 685-687, 1105-1107) also not closed on exception |
| `SyncFiles/MdbWrite.java:962` | try-with-resources | yes (but `s`/`rs` of :958-960 closed only on success) |
| `SyncFiles/MdbWrite.java:51` Access conn | `ConnectAccess.ConnectAccessFile` | yes in `copyDBSaunders` (:1163, :1221) unless NPE before it |
| `SyncFiles/MdtWrite.java:98` | `Connect.getConnection` | **NO** (closed only at 177-178 on success) |
| `SyncFiles/MdtWrite` Access file | DBF stream | closed in `finally` (NPE if reader null) |
| `SyncFiles/WriteDataFiles.java:409` Access conn | `ConnectAccess.ConnectAccessFile` | **NO** (closed at 476-477 on success only) |
| `SyncFiles/WriteRunsFiles.java:29` Access conn | `ConnectAccessFile` | yes (W2200 :58/:72, TTS100 :97/:111) |
| `SyncFiles/WriteRunsTTS100.java:81`, `WriteRunsW2200.java:38` | `GetColumnNames(conn, usl)` | **closes the caller's connection** (service :655) — F-SF-04 |
| `SyncFiles/Files.java:84,132,218,246,419,437,498`; `SetupFilesAdmin.java:57,82,126,251` | Admin `GetElementsHashMap` 4-arg | yes |
| `SyncFiles/Files.java:914,942,1009,1029`; `programs.java:398,434,445,490,590,636`; `UpdatePrograms`/`Program_Update` via `getValue` | Admin `GetArray` 4-arg | yes |
| `archive/ArchiveData.java:32,41,51` | Admin `GetDistinctElements` | **NO** on exception (connection closed after the loop only) |
| `SyncFiles/Ajax/GetCalFilesNames.java:48`, `Get_Setup_Files_Table.java:60`, `UpdatePrograms.java:32,67`, `MdbWrite.java:79` (own conn, OK) | service `GetElementsHashMap` 4-arg | **NO** |
| `web/filearchive.jsp:160`, `archive/ArchiveData.java:24` via `PageCount` | service `GetElementsCount` | **NEVER** |
| `SyncFiles/Ajax/get_File_Type.java:44,46`, `UpdatePrograms.java:51,115`, `Program_Update.java:37` | service `GetElementByID.get` | **NO** |
| `UpdatePrograms.java:117`, `Program_Update.java:91`, `Files.java:283,535` | `getFile` / `getDataList` | service `getFile` NO; Admin `getDataList` yes |
| `Files.java:654,655,680,802,857,861,862,1087,1108`; `programs.java:43,50,94,95,122,133,144,156,157,170,179,181,183,223,230,232,337,544,557,640`; `UpdatePrograms.isUpdate`… | Admin `GetElementByID.get` | **NO** (no `finally`) |
| `SyncFiles/CompressFile.java:136`, `WriteRunsFiles.java:48`, `WriteRuns*.java:41,49,54,86,87,93`, `MdbWrite.java:91-92`, `MdtWrite.java:199,201,225` | service `SaveIntoBase` | **NO** |
| `Files.java:144,148,160,328,350,405,408,553,1060`; `WriteDataFiles.java:85,107,377,509,585,719,782,820`; `CSVWrite`/`DBFWrite`/`KH2200`/`MDB_NA` cleanups; `SetupFilesAdmin.java:150,165,221,230`; `programs.java:106,233,274,338,381,497,540,646`; `po/UploadFilesServlet.java:126,128`, `RefreshFilesServlet.java:110,112` | Admin `SaveIntoBase` | yes (po: **NO**, no `finally`) |
| `SyncFiles/Files.java:673,688,712`; `WriteDataFiles.java:883`; `MdbWrite.java:1183`; `MdtWrite.java:188`; `WriteRuns*:106/68` | `Loging.Log` | **NO** |
| every `ErrorSend`/`Error`/`logDB` | `LogError.ErrorLog(HashMap)` | **NO** |
| `po/GetSubR`,`GetPoR`,`GetPoVersion` helpers `servlets/GetPo*`, `GetPoNames` | `Connect.getConnection` | **NO** on exception; `rs.first()` throws on empty result |

### S3 — threads / executors / timers
| Site | Kind | Daemon? | Ever stopped? | Redeploy effect |
|---|---|---|---|---|
| `SyncFiles/Files.java:704-717` | `new Thread("WriteFile-tail")` per upload | no | no (ends after mail/delete) | running threads pin the old class loader |
| `SyncFiles/CompressFile.java:82-101` | `new Thread("Archive-replication")` per upload | no | no | idem; unbounded under load |
| `service/LogError.java:59`, `service/Loging.java:28` | static single-thread executors | yes | **never** (no listener) | class-loader leak per redeploy (Tomcat warning) |
| `SyncFiles/MdtWrite.java:64-78` | `while(true)` + `Thread.sleep(5000)` on the request thread | – | never exits if rename fails | F-SF-03 |
| `SyncFiles/MdbWrite.java:1164-1167` | `while (!isClosed())` + `sleep(1000)` + `System.gc()` on request thread | – | normally 1 iteration | F-SF-03 |
| `Utils/FilesUtils.java:37-49` | `while` + `sleep(5000)` ×10 (unused path) | – | bounded 50 s | – |
| `SyncFiles/Files.java:755-764` | `sleep(2000)` ×3 in background thread | – | bounded | – |
| `servlets/Options/ClassConstants.java:28-29` | recursive call | – | terminates (HashMap.put) | – |
| commons-fileupload parsing (`po/*`) | blocking read without size limit | – | depends on client | worker held |

### S4 — file / stream I/O closed on all paths?
| Site | Resource | Closed on exception? |
|---|---|---|
| `SyncFiles/Files.java:594-597` `WriteToDisk` | `FileOutputStream` | **NO** |
| `SyncFiles/Files.java:879-889` `GetMD5String` | `FileInputStream` | **NO** (and not on empty result) |
| `SyncFiles/CompressFile.java:40-60` `addMask` | `FileOutputStream`, `ZipOutputStream`, `FileInputStream`, `BufferedInputStream` | **NO**; `catch(Exception){}`; partial zip left |
| `SyncFiles/CompressFile.java:89-91` replication | `FileInputStream` | **NO** (IOException / OOM) |
| `SyncFiles/WriteDataFiles.java:565` `CopyCSV` | `BufferedReader` | yes |
| `SyncFiles/WriteDataFiles.java:613-614` `CopyCSV_KH2200` | `br` yes, **`brRPT` never closed** |
| `SyncFiles/WriteDataFiles.java:751-804` `CopyDBF` | `FileInputStream`, `DBFReader` | yes unless `new DBFReader` fails (inputStream then not closed) |
| `SyncFiles/MdbWrite.java:113-115,275-287,685-687,958-960,1105-1107` | Access `Statement`/`ResultSet` | **NO** on exception (closed after loop) |
| `SyncFiles/MdtWrite.java:93-95,239-255` | DBF stream/reader | yes in `finally` (NPE when null) |
| `archive/ArchiveFileDownload.java:266-287` `serveFile` | `FileInputStream` | yes; temp `.restore` files left on error (F-SF-26) |
| `archive/ArchiveFileDownload.java:195-256` | `HttpURLConnection`, streams | yes (`finally`/`disconnect`) |
| `Utils/FilesUtils.java:71-74` `WriteToDisk` | `FileOutputStream` | **NO** |
| `Utils/FilesUtils.java:137-153` `ToZip` | GZIP/ByteArray streams | yes (NPE in `finally` if GZIP ctor fails) |
| `Utils/FilesUtils.java:108-124` `WriteToBinFile` | `FileOutputStream`/`ObjectOutputStream` | NPE in `finally` when `f` null (unused) |
| `SyncFiles/Ajax/WriteFile.java:40,55` and all serialising servlets | `ObjectInputStream` (request) / `ObjectOutputStream` | request stream never closed (container handles); output closed except `RegProgramID`/`getProgramID`/`Programs`/`Update` (yes) |
| `po/*` multipart items | temp files of `DiskFileItem` | handled by fileupload (`write()` moves the temp file; other items wait for GC) |

### S5 — SQL concatenation with request parameters / DB values (quote handling)
See F-SF-24 for the complete list; summary by class of input:
| Input class | Sites | Escaped? |
|---|---|---|
| Client map as WHERE (`GetElementByID.get(usl,…)` / `GetElementsHashMap(echo,…)`) | `Get_Setup_Files_Table:60`, `Send_Setup_File:43`, `isUpdateRF`→`Files:1087`, `GetRunFileID` `Files:1108`, `updateServerDir` `programs:398`, `Program_Update.Get_File:176` | no |
| Client strings | `GetCalFilesNames:47`, `get_File_Type:44,46`, `Files.testFiles:84` (Name/Size), `Files.getFileData:941`, `LoadOptions:44`→`programs:631,640`, `getMachineServlet`→`programs:156-185`, `getProgramID`/`RegProgramID`→`programs:43,50,223-232`, `getProgram_Type_Servlet`, `GetProgramTypID`, `Update_Servlet`→`UpdatePrograms:32,51,115`, `Update`/`IsUpToDate`→`Program_Update:37,52,89`, `GetDateArchive:61-69`, `GetSubR/GetPoR/GetPoVersion` (+ `servlets/GetPo*` helpers) | no |
| Client → INSERT column names | `Files.addRun_File:1169` (map keys as columns) | back-quoted only |
| DB / file-derived values | `Files.testSetupFiles:212-246`, `Write_Setup_Files:323-328`, `setupFileExistsInMain:495-496`, `updateSetupFileFromNew:514-516`, `markSetupFileActive:565-566`, `SetupFilesAdmin:147,165,217,230`, `WriteDataFiles.getMeasurePlatingID:362,381` (file name → MSSQL), `Loging.Log:42-47`, `LogError.ErrorLog:116-121` | no |
| Row-level INSERT builders | `MdbWrite:234-239,641-653,877-887,989-1022,1118-1123`, `MdtWrite:162-171`, service `SaveIntoBase.insertByBlock:222-243` | no |
| Form fields (`po`) | `UploadFilesServlet:129-132`, `RefreshFilesServlet:113-117` | no (direct injection) |
| Already safe (prepared / escaped) | Admin `insert(HashMap)`, `insert(Data, InputStream, Field)`, `UpdatePR`; service `insert(HashMap)` (escaped since 2026-12-22); `CompressFile:136` | yes |

### S6 — swallowed exceptions (empty catch / log-only) where the client is left without an answer
| Site | Catch | Effect |
|---|---|---|
| `SyncFiles/Ajax/WriteFile.java:50-52` | `catch (IOException \| ClassNotFoundException) {}` | empty 200 on read errors; runtime exceptions → 500 |
| `UploadRunFile.java:50-53`, `isNew.java:51-54`, `isUpdateRF.java:50-53`, `Upload_Call_Files_Servlet.java:58-61`, `DeleteFromServer.java:60-63`, `GetWriteFilesData.java:52-54`, `getSyncStatus.java:49-53` | same | same |
| `Utils/Ajaх/WriteArhiveFile.java:55-57` | same | replica answers empty → sender ignores |
| `programs/Servlet/Ajax/*` (10 files, lines 51-79 each), `update/Sevlet/Ajax/Update.java:71-74`, `IsUpToDate.java:68-71` | same | 500/empty for NPE (`echo.get("Command")`, …) |
| `SyncFiles/CompressFile.java:61-63` | `catch(Exception e){}` | archive failure reported only as `f=false`→ErrorSend, streams leaked, empty zip left |
| `SyncFiles/Files.java:200-202` (`testSetupFiles` getMachine), `:863-865` (`isInDB`), `:1012-1014` (`getMeasureTypeName`) | empty `catch (SQLException)` | handled by later null checks (`result` empty → client sees "no files") |
| `SyncFiles/Files.java:1178-1182` / `WriteDataFiles.java:889-893` / `MdbWrite`/`MdtWrite` `Error` | ErrorLog + async mail, no rethrow | callers return `false`/empty |
| `SyncFiles/WriteDataFiles.java:224-226,293-295,391-393` | log-only | `Measure_ID="000"` written (F-SF-09) |
| `SyncFiles/WriteDataFiles.java:800-802`, `CSVWrite.java:40-42` and siblings (`catch (SQLException ex1) {}`) | empty | cleanup failure ignored |
| `SyncFiles/MdbWrite.java:1226-1228` (`InterruptedException`), `MdtWrite.java:69-73` | empty | interrupt lost |
| `archive/ArchiveFileDownload.java:411,422` | `catch (Exception ignored)` | log failure silently dropped |
| `Admin/DB/Read/GetElementByID.java:370-372` `getDataList` | empty `catch (SQLException)` | `Get_Setup_File` returns an empty map → client NPE/hang |
| `service/GetElementsArray.java:656-658` `GetColumnNames` | empty | table created with wrong columns |
| `po/UploadFilesServlet.java:224-228` | `printStackTrace` + 500 | ErrorUpload.jsp not used; file already on disk |
| `archive/GetDateArchive.java`/`po/Get*` helpers (`servlets/GetPo*`) | `System.err.print` | empty result → `substring` 500 |

### S7 — loops depending on external input (exit guaranteed?)
| Site | Loop | Exit |
|---|---|---|
| `SyncFiles/MdtWrite.java:64-78` `renameFile` | `while (!f2)` | **NOT guaranteed** (F-SF-03) |
| `SyncFiles/MdbWrite.java:1164-1167` | `while (!conn.isClosed())` | normally 1 iteration; relies on driver |
| `Utils/FilesUtils.java:37-49` | `while (!f2 & count<10)` | bounded (50 s on request thread) |
| `SyncFiles/Files.java:577-588` `WriteToDisk` | `while (!test)` | bounded by existing `_N.mdb` files |
| `SyncFiles/Files.java:756-764` `deleteFileMask` | `while (!g.delete() && attempts<3)` | bounded (6 s per file) |
| `SyncFiles/Files.java:882` `GetMD5String`, `CompressFile.java:54`, `ArchiveFileDownload.java:227,277` | `read() > 0 / != -1` | EOF-terminated (local files) |
| `MdbWrite.write*` `while (rs.next())`, `MdtWrite`/`WriteDataFiles.CopyDBF` `while (reader.nextRecord()!=null)`, `CopyCSV*` `readLine()` | result-set / file driven | yes |
| `SyncFiles/Files.java:60-115,133-163,219-264,443-464` and all `Iterator` loops | collection driven | yes |
| `WriteRunsTTS100.java:45-94` | over `sqldata`, chambers `{"0","1"}` | yes |
| `po/UploadFilesServlet.java:197-207` `parseRequest` items | memory-bound by upload size | unbounded input size (F-SF-06) |
| `Options/ClassConstants.java:22-31` | recursion | terminates after `put` |

## Testable units (no DB needed)
| Class / method (signature) | Kind | What to assert |
|---|---|---|
| `servlets.SyncFiles.Files.getMask(String)` | pure | `"abc.csv"`→`"abc"`; `"a.b.c"`→`"a"` (first dot); `"noext"`→`""`; `".hidden"`→`""` |
| `servlets.SyncFiles.FileMask.getPointIndex(String)` (static) | pure | same vectors; `accept(dir, name)` true only for exact base match |
| `servlets.SyncFiles.FileMask.accept(File, String)` | pure | filter semantics used by `deleteFileMask`/`addMask` (which files would be deleted/zipped) |
| `servlets.SyncFiles.Files.safeName(String)` (new, F-SF-02) | pure | rejects `..`, separators, drive colon, control chars, >128; keeps `123-456-01.12.26.zip` |
| `servlets.SyncFiles.Files.setupType(HashMap)` (make package-visible) | pure | `Setup_Type` wins over `Type`; `"null"`, `null`, blanks fall back to `Type` |
| `servlets.SyncFiles.Files.DeleteFromDisk` (make return boolean) | temp dir | true iff the named file is gone; `_N` siblings with the same base are removed |
| `servlets.SyncFiles.Files.WriteToDisk(String,String,byte[])` | temp dir | overwrites existing file; collision when the file is locked yields `freeName(fileName, 0)` with the original extension; rejects traversal names |
| `servlets.SyncFiles.Files.freeName(String, int)` (new, F-SF-17) | pure | `"a.csv",0`→`"a_0.csv"` |
| `servlets.SyncFiles.Files.GetMD5String(String)` (after F-SF-35) | temp dir | 32 lowercase hex chars incl. leading zeros; empty file → `d41d8cd98f00b204e9800998ecf8427e`; missing file → empty map |
| `servlets.archive.ArchiveFileDownload.safeFileName(String)` / `safeFolderPath(String)` (make static package-visible) | pure | `//Archive//W2200-1`→`W2200-1`; `//Archive//a/b/c/d` ok, depth 5 → null; `..`, `a..b`, `C:`, `CON`? ; name with `/`,`\`,`..`,`:` → null; 129 chars → null |
| `servlets.SyncFiles.SetupFilesAdmin.nv(Object)` (static, make package-visible) | pure | `null`→`""`, trims |
| `servlets.SyncFiles.SetupFilesAdmin.setCommand` command validation (extract `isValidCommand(String)`) | pure | `"2","3","4"` true; `"1","5","",null," 4 "` → throw/trimmed |
| `servlets.SyncFiles.MdbWrite.transliterate(String)` (make static) | pure | Cyrillic → Latin for both cases, other chars unchanged, `null`→`null` |
| `servlets.SyncFiles.MdtWrite.renameFile` (after F-SF-03, temp dir) | temp dir | renames once when target free; returns false after bounded attempts when target exists/locked (Windows-only behaviour: test the Linux `renameTo`-overwrite case and the attempt counter separately) |
| `servlets.SyncFiles.MdtWrite` row conversion (extract `toDouble(Object)` returning 0 for null/blank/invalid) | pure | `null`→0, `""`→0 (no NumberFormatException), `"1.5"`→1.5 |
| `servlets.SyncFiles.CompressFile.addMask` (temp dir) | temp dir | zips all files sharing the mask base; returns false and leaves NO target file when nothing matches; stream closed on failure |
| `servlets.programs.UpdatePrograms` version parsing (extract `isUpdate(String storedMd5, String storedVer, String md5, String ver)`) | pure | equal pair → false; either differs → true |
| `servlets.update.Program_Update.addToLog` (after F-SF-32) — map building (extract `logRow(...)`) | pure | row keys IP/ID/Type/Mes/Date present |
| `Utils.FilesUtils.ToZip(Object)` | pure (serialization) | round-trip of a `Vector<HashMap>`; non-null result; `gzip` NPE path removed |
| `Utils.FilesUtils.renameFile(HashMap, String)` | temp dir | target exists → false after bounded attempts |
| `servlets.SyncFiles.Ajax.SafeOIS` (new, F-SF-01) | pure | accepts `HashMap`/`Vector`/`String`/`byte[]`; throws `InvalidClassException` for any other class |
| `Utils.Utility.isValidDouble(String)`, `findMissingChars(String,String)`, `removeHashKeysWhiteList(HashMap,List)` (used by `CopyMDB_Vertical`/`getFileData`) | pure | existing `test/Utils/UtilityNGTest` can be extended |
| `servlets.Options.ClassConstants.getSyncFiles/setSyncFiles` | pure (static) | default `true`; after `setSyncFiles(false,id)` returns `false` (today it cannot) |
| `servlets.PageCount.getPageCount` formula (extract `pagesOf(int total,int size)`) | pure | 400 rows/200 → 2 pages (today 3) |
