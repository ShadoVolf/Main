/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package servlets.SyncFiles;

import Admin.DB.Read.GetElementsArray;
import Admin.DB.Write.SaveIntoBase;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Vector;

/**
 * Ручное управление staging-таблицей файлов установки (страница
 * setupFiles.jsp, раздел «Синхронизация и установки»): список строк
 * Setup_Machine_Files_New, выбор команды и НЕМЕДЛЕННЫЙ перенос выбранных
 * строк в основной набор Setup_Machine_Files самим сервером.
 *
 * ЗАЧЕМ: перенос по команде (Command=3/4) запускается запросом клиента
 * (Sync_Setup_Files_Servlet из цикла файлов установки syncSetupFiles). Если
 * цикл установки не работает (завис — старая версия клиента уходила в
 * бесконечный цикл deleteFile на занятом файле, связь, старый клиент без
 * вызова), строки с установленной командой НЕ переносились — «команда
 * установлена, а файлы из Setup_Machine_Files_New не уходят в основную
 * таблицу» (набор Setup_M_Type=27, W2200(72739)). Страница выполняет тот же
 * перенос руками администратора и показывает результат по КАЖДОЙ строке
 * (перенесена / заменена / причина ошибки), не дожидаясь клиента.
 *
 * Перенос идёт по строкам и идемпотентен (как Files.Sync_Setup_Files):
 * файл FileName+M_Type есть в основном наборе — REPLACE данными строки
 * staging; нет — INSERT как новый (Status='3'); после успешного переноса
 * строка удаляется из staging, при ошибке — остаётся.
 */
public class SetupFilesAdmin {

    /**
     * Список строк staging Setup_Machine_Files_New (без BLOB файла) —
     * выгруженные установками файлы, ожидающие решения администратора.
     */
    public static Vector listStaging() throws SQLException {
        GetElementsArray t = new GetElementsArray("mySql","Setup_Machine_Files_New");
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        Vector Fields = new Vector();
        Fields.addElement("ID");
        Fields.addElement("M_Type");
        Fields.addElement("FileName");
        Fields.addElement("Path");
        Fields.addElement("MD5");
        Fields.addElement("Size");
        Fields.addElement("FileType");
        Fields.addElement("Status");
        Fields.addElement("Command");
        Fields.addElement("Date");
        return t.GetElementsHashMap(usl, Fields, 0, 0);
    }

    /**
     * Список строк основного набора Setup_Machine_Files по коду набора
     * (пустой код — все; клиент скачивает файлы со Status='3').
     */
    public static Vector listMain(String mType) throws SQLException {
        GetElementsArray t = new GetElementsArray("mySql","Setup_Machine_Files");
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        String mt = mType == null ? "" : mType.trim();
        if (mt.length() > 0 && !mt.equals("0")){
            usl.put("M_Type", mt);
        }
        Vector Fields = new Vector();
        Fields.addElement("ID");
        Fields.addElement("M_Type");
        Fields.addElement("FileName");
        Fields.addElement("Path");
        Fields.addElement("MD5");
        Fields.addElement("Size");
        Fields.addElement("FileType");
        Fields.addElement("Status");
        Fields.addElement("Date");
        return t.GetElementsHashMap(usl, Fields, 0, 0);
    }

    /**
     * Установки (machines) с их кодами: machines.Setup_M_Type задаёт
     * отдельный набор файлов установки, NULL/пусто — по machines.M_Type
     * (см. sql/2026-12-23_machines_setup_m_type.sql). Если колонки ещё нет
     * (ALTER TABLE не применён) — возвращается список без неё (set = M_Type).
     */
    public static Vector listMachines() {
        Vector rows;
        try {
            rows = readMachines(true);
        } catch (SQLException noSetupColumn) {
            //колонки machines.Setup_M_Type ещё нет — порядок внедрения
            //«SQL -> сервер» допускает работу сервера до миграции
            try {
                rows = readMachines(false);
            } catch (SQLException ex) {
                rows = new Vector();
            }
        }
        //резолв кода набора: Setup_M_Type ?? M_Type — как Files.setupType
        for (Iterator it = rows.iterator(); it.hasNext();) {
            HashMap m = (HashMap) it.next();
            String setup = nv(m.get("Setup_M_Type"));
            String mtype = nv(m.get("M_Type"));
            m.put("Set_Type", setup.length() > 0 ? setup : mtype);
        }
        return rows;
    }

    private static Vector readMachines(boolean withSetupType) throws SQLException {
        GetElementsArray t = new GetElementsArray("mySql","machines");
        HashMap usl = new HashMap();
        usl.put("Sort", "ID");
        Vector Fields = new Vector();
        Fields.addElement("ID");
        Fields.addElement("Name");
        Fields.addElement("Type");
        Fields.addElement("M_Type");
        if (withSetupType){
            Fields.addElement("Setup_M_Type");
        }
        return t.GetElementsHashMap(usl, Fields, 0, 0);
    }

    /**
     * Устанавливает Command для выбранных строк staging.
     * Command: 2 — выгружено, ждёт решения; 3 — ЗАМЕНИТЬ файл в основном
     * наборе; 4 — ДОБАВИТЬ файл в основной набор (обработка — Files.Sync_Setup_Files
     * по циклу клиента или вручную со страницы).
     */
    public static int setCommand(Vector ids, String command) throws SQLException {
        String cmd = command == null ? "" : command.trim();
        if (!cmd.equals("2") && !cmd.equals("3") && !cmd.equals("4")){
            throw new SQLException("Недопустимая команда: " + cmd + " (допустимо 2 — ждёт, 3 — заменить, 4 — добавить)");
        }
        int done = 0;
        for (Iterator it = ids.iterator(); it.hasNext();) {
            String id = nv(it.next());
            if (id.length() == 0){
                continue;
            }
            HashMap usl = new HashMap();
            usl.put("ID", id);
            HashMap data = new HashMap();
            data.put("Command", cmd);
            if (new SaveIntoBase("mySql","Setup_Machine_Files_New").update(usl, data)){
                done++;
            }
        }
        return done;
    }

    /** Удаляет выбранные строки staging (например, мусорные дубли). */
    public static int deleteRows(Vector ids) throws SQLException {
        int done = 0;
        for (Iterator it = ids.iterator(); it.hasNext();) {
            String id = nv(it.next());
            if (id.length() == 0){
                continue;
            }
            if (new SaveIntoBase("mySql","Setup_Machine_Files_New").delete("ID", id)){
                done++;
            }
        }
        return done;
    }

    /**
     * НЕМЕДЛЕННЫЙ перенос выбранных строк staging в основной набор —
     * сервером, без ожидания цикла клиента. Возвращает вектор результатов
     * по каждой строке: {ID, FileName, M_Type, ok, action|message}.
     */
    public static Vector transferByIds(Vector ids) {
        Vector results = new Vector();
        if (ids == null){
            return results;
        }
        for (Iterator it = ids.iterator(); it.hasNext();) {
            String id = nv(it.next());
            if (id.length() == 0){
                continue;
            }
            results.addElement(transferOne(id));
        }
        return results;
    }

    /** Перенос одной строки staging в основной набор (см. transferByIds). */
    public static HashMap transferOne(String id) {
        HashMap res = new HashMap();
        res.put("ID", id);
        Files ff = new Files();
        try {
            HashMap row = readStagingRow(id);
            if (row == null){
                res.put("ok", Boolean.FALSE);
                res.put("message", "строка не найдена в Setup_Machine_Files_New (возможно, уже перенесена)");
                return res;
            }
            if (row.get("FileName") == null || row.get("M_Type") == null || row.get("ID") == null){
                res.put("ok", Boolean.FALSE);
                res.put("message", "строка без FileName/M_Type — перенести нельзя (заполните значения или удалите строку)");
                res.put("FileName", nv(row.get("FileName")));
                res.put("M_Type", nv(row.get("M_Type")));
                return res;
            }
            res.put("FileName", nv(row.get("FileName")));
            res.put("M_Type", nv(row.get("M_Type")));
            if (ff.setupFileExistsInMain(row)){
                ff.updateSetupFileFromNew(row);
                //Status='3' (активный файл набора) по FileName+M_Type
                HashMap usl3 = new HashMap();
                usl3.put("FileName", nv(row.get("FileName")));
                usl3.put("M_Type", nv(row.get("M_Type")));
                HashMap data = new HashMap();
                data.put("Status", "3");
                new SaveIntoBase("mySql","Setup_Machine_Files").update(usl3, data);
                res.put("action", "заменён в основном наборе");
            }
            else {
                ff.copySetupFileFromNew(row);
                res.put("action", "добавлен в основной набор");
            }
            //перенесено — строка staging больше не нужна (при ошибке выше
            //строка остаётся и выводится причина)
            new SaveIntoBase("mySql","Setup_Machine_Files_New").delete("ID", id);
            res.put("ok", Boolean.TRUE);
        } catch (SQLException ex) {
            res.put("ok", Boolean.FALSE);
            res.put("message", ex.toString());
        }
        return res;
    }

    /** Читает строку staging (ID, FileName, Path, MD5, M_Type — без BLOB). */
    static HashMap readStagingRow(String id) throws SQLException {
        GetElementsArray t = new GetElementsArray("mySql","Setup_Machine_Files_New");
        HashMap usl = new HashMap();
        usl.put("ID", id);
        usl.put("Sort", "0");
        Vector Fields = new Vector();
        Fields.addElement("ID");
        Fields.addElement("FileName");
        Fields.addElement("Path");
        Fields.addElement("MD5");
        Fields.addElement("M_Type");
        Vector temp = t.GetElementsHashMap(usl, Fields, 0, 0);
        if (temp.size() > 0){
            return (HashMap) temp.get(0);
        }
        return null;
    }

    private static String nv(Object o) {
        return o == null ? "" : o.toString().trim();
    }
}
