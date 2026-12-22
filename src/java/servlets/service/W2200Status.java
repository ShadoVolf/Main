/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates.
 * and open the template in the editor.
 */
package servlets.service;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import servlets.Options.NPK2ServerConstants;

/**
 * Приём и хранение состояния установки W2200 и её скриншотов.
 *
 * Клиент JavaSync_New (цикл ScreenShotSync, ветка web8-w2200-screens) каждые
 * ScreenShotIntervalMin минут присылает на сервлет UploadScreenShot HashMap:
 *
 *   Состояние (без ключа ScreenShot):
 *     ID, IP, Type, DateTime, ScreenW, ScreenH,
 *     HasWarning, HasError,
 *     Chambers = ArrayList<HashMap>{Camera, Status(RUN/STOP), Set, Actual,
 *                                   SetTemp, ActualTemp, Alarm(OK/WARNING/ERROR),
 *                                   DateTime}
 *   Скриншот (с ключом ScreenShot):
 *     ID, IP, DateTime, FileName, ScreenShot = byte[] (аннотированный PNG)
 *
 * Хранение:
 *   - строки состояния -> таблица w2200_status (по строке на камеру);
 *   - скриншот -> диск, каталог W2200_SCREENS_DIRECTORY из servers_options
 *     (та же таблица, что и каталоги синхронизации; создаётся при
 *     отсутствии), метаданные -> таблица w2200_screens;
 *   - просмотр: web/w2200.jsp (модуль «Состояние установки W2200»),
 *     web/w2200Shot.jsp отдаёт PNG по ID, psiInstallations.jsp показывает
 *     последнее состояние в дашборде установок.
 *
 * Java 1.7 (сервер), без внешних библиотек.
 */
public class W2200Status {

    /** Имя таблицы журнала состояний камер. */
    public static final String TABLE_STATUS = "w2200_status";
    /** Имя таблицы журнала скриншотов. */
    public static final String TABLE_SCREENS = "w2200_screens";
    /**
     * Максимум камер у одной установки W2200. У установки физически не
     * больше двух камер; строки с Camera > 2 — ошибка определения у
     * СТАРОГО клиента (ветки до web9-w2200-cam2-files-transfer), на
     * сервере они в w2200_status не записываются.
     */
    public static final int MAX_CHAMBERS = 2;

    /**
     * Обработка одного запроса клиента. Различает состояние и скриншот
     * по наличию ключа ScreenShot (byte[]).
     *
     * @return HashMap для ответа клиенту: {Status: True/False, Message}
     */
    public HashMap receive(HashMap data) {
        HashMap out = new HashMap();
        try {
            if (data.get("ScreenShot") instanceof byte[]) {
                boolean ok = storeScreen(data);
                out.put("Status", ok ? "True" : "False");
                out.put("Message", ok ? "Screenshot stored" : "Screenshot not stored");
            } else {
                int n = storeStatus(data);
                out.put("Status", n > 0 ? "True" : "False");
                out.put("Message", n + " chamber rows stored");
            }
        } catch (Throwable t) {
            // Ошибка приёма - в журнал и почту сервера (ящик main_error)
            LogError log = new LogError();
            log.ErrorLog("Ошибка приёма состояния W2200: " + t);
            log.ErrorMail("Ошибка приёма состояния W2200: " + t);
            out.put("Status", "False");
            out.put("Message", String.valueOf(t));
        }
        return out;
    }

    /**
     * Запись состояния камер: по строке на камеру в w2200_status.
     *
     * @return число записанных строк (0 — Chambers нет/пуст)
     */
    private int storeStatus(HashMap data) {
        Object chambersObj = data.get("Chambers");
        if (!(chambersObj instanceof ArrayList)) {
            return 0;
        }
        ArrayList chambers = (ArrayList) chambersObj;
        String id = nvl(data.get("ID"));
        String ip = nvl(data.get("IP"));
        String dateTime = nvl(data.get("DateTime"));
        String serverTime = Utils.ServerDate.get();
        int stored = 0;
        for (int i = 0; i < chambers.size(); i++) {
            Object row = chambers.get(i);
            if (!(row instanceof HashMap)) {
                continue;
            }
            HashMap ch = (HashMap) row;
            // камер у установки не больше MAX_CHAMBERS (2): «камеры» 3-6 и
            // далее — ошибка определения (ложный блоб на экране), строки
            // в w2200_status не пишем
            int camNo = 0;
            try {
                camNo = Integer.parseInt(nvl(ch.get("Camera")));
            } catch (NumberFormatException ex) {
                camNo = 0;
            }
            if (camNo < 1 || camNo > MAX_CHAMBERS) {
                continue;
            }
            try {
                HashMap sav = new HashMap();
                sav.put("Program_ID", id);
                sav.put("IP", ip);
                sav.put("Camera", nvl(ch.get("Camera")));
                sav.put("Status", nvl(ch.get("Status")));
                sav.put("Set", nvl(ch.get("Set")));
                sav.put("Actual", nvl(ch.get("Actual")));
                // числа: пустая строка -> NULL
                String setT = nvl(ch.get("SetTemp"));
                String actT = nvl(ch.get("ActualTemp"));
                sav.put("SetTemp", setT.length() == 0 ? null : setT);
                sav.put("ActualTemp", actT.length() == 0 ? null : actT);
                sav.put("Alarm", nvl(ch.get("Alarm")));
                sav.put("DateTime", dateTime);
                sav.put("ServerTime", serverTime);
                SaveIntoBase t = new SaveIntoBase("mySql", TABLE_STATUS);
                t.insert(sav);
                stored++;
            } catch (Throwable t) {
                // одна камера не записалась - остальные пишем дальше
                LogError log = new LogError();
                log.ErrorLog("W2200: не записана строка состояния камеры " + nvl(ch.get("Camera")) + ": " + t);
            }
        }
        return stored;
    }

    /**
     * Сохранение скриншота: PNG на диск + строка в w2200_screens.
     *
     * @return true при успехе
     */
    private boolean storeScreen(HashMap data) {
        byte[] png = (byte[]) data.get("ScreenShot");
        String fileName = nvl(data.get("FileName"));
        if (png == null || png.length == 0) {
            return false;
        }
        if (fileName.length() == 0) {
            fileName = "W2200_" + Utils.ServerDate.get().replaceAll("[^0-9]", "") + ".png";
        }
        String dir = screensDirectory();
        try {
            File folder = new File(dir);
            if (!folder.exists()) {
                folder.mkdirs();
            }
            // имя без пути: защита от «..» из клиента
            String safeName = new File(fileName).getName();
            // серийный номер установки: если клиент его прислал (ключ Serial),
            // а в имени файла его нет (старый клиент) — добавляем в имя:
            // W2200_76648_20261221_160530.png
            String serial = nvl(data.get("Serial"));
            String cleanSerial = serial.replaceAll("[^0-9A-Za-z_-]", "");
            if (cleanSerial.length() > 0 && safeName.indexOf(cleanSerial) < 0
                    && safeName.toLowerCase().startsWith("w2200_")) {
                safeName = "W2200_" + cleanSerial + "_" + safeName.substring(6);
            }
            File out = new File(folder, safeName);
            FileOutputStream fos = new FileOutputStream(out);
            try {
                fos.write(png);
            } finally {
                fos.close();
            }
            HashMap sav = new HashMap();
            sav.put("Program_ID", nvl(data.get("ID")));
            sav.put("IP", nvl(data.get("IP")));
            sav.put("FileName", safeName);
            sav.put("Size", String.valueOf(png.length));
            sav.put("HasWarning", nvl(data.get("HasWarning")));
            sav.put("HasError", nvl(data.get("HasError")));
            sav.put("DateTime", nvl(data.get("DateTime")));
            sav.put("ServerTime", Utils.ServerDate.get());
            SaveIntoBase t = new SaveIntoBase("mySql", TABLE_SCREENS);
            t.insert(sav);
            return true;
        } catch (Throwable t) {
            LogError log = new LogError();
            log.ErrorLog("W2200: не сохранён скриншот " + fileName + ": " + t);
            log.ErrorMail("W2200: не сохранён скриншот " + fileName + ": " + t);
            return false;
        }
    }

    /**
     * Каталог скриншотов W2200: W2200_SCREENS_DIRECTORY из servers_options
     * (fallback: подкаталог W2200_Screens внутри каталога файлов
     * синхронизации; при полном отсутствии - W2200_Screens в текущем
     * каталоге сервера).
     */
    public static String screensDirectory() {
        try {
            HashMap dirs = NPK2ServerConstants.get_SERVER_DIRECTORY();
            if (dirs != null) {
                Object v = dirs.get("W2200_SCREENS_DIRECTORY");
                if (v != null && v.toString().trim().length() > 0) {
                    return v.toString().trim();
                }
                Object sync = dirs.get("SYNC_FILES_DIRECTORY");
                if (sync != null && sync.toString().trim().length() > 0) {
                    return sync.toString().trim() + File.separator + "W2200_Screens";
                }
            }
        } catch (Throwable ignore) {
        }
        return "W2200_Screens";
    }

    private static String nvl(Object o) {
        return o == null ? "" : o.toString().trim();
    }
}
