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
import java.util.Vector;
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
 *   - скриншот -> диск, папка W2200_screens в КОРНЕ сервера (корень
 *     веб-приложения Main, передаётся сервлетом UploadScreenShot;
 *     корень недоступен — W2200_SCREENS_DIRECTORY из servers_options,
 *     затем SYNC_FILES_DIRECTORY/W2200_screens как раньше), метаданные ->
 *     таблица w2200_screens;
 *   - файлы из папки КОРНЯ сервера отдаются по HTTP НАПРЯМУЮ (Tomcat
 *     отдаёт статику: http://сервер:порт/W2200_screens/<имя>.png) БЕЗ
 *     входа на портал — так последний скрин забирает бот RoketBot
 *     (команда «скрин <№>»);
 *   - просмотр: web/w2200.jsp (модуль «Состояние установки W2200»),
 *     web/w2200Shot.jsp отдаёт PNG по ID (читает все места хранения —
 *     и корень, и прежние каталоги), psiInstallations.jsp показывает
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
     * Кэш последних статусов камер для детекта СМЕНЫ статуса:
     * ключ "Program_ID|Camera" -> статус RUN/STOP последней записи.
     * Заполняется из w2200_status при первом запросе после старта сервера,
     * дальше обновляется каждой записью. Смена статуса STOP->RUN /
     * RUN->STOP и аварийные сигналы камер (Alarm WARNING/ERROR)
     * дублируются в Rocket.Chat (канал ПСИ, alert-сервер RoketBot).
     */
    private static final java.util.Map<String, String> LAST_STATUS
            = new java.util.concurrent.ConcurrentHashMap<String, String>();
    /** Кэш заполнен из БД (сброс при перезапуске сервера не критичен). */
    private static volatile boolean statusCacheLoaded = false;

    /**
     * Папка скриншотов в КОРНЕ сервера (корне веб-приложения Main):
     * файлы из неё Tomcat отдаёт по HTTP напрямую
     * (http://сервер:порт/W2200_screens/<имя>) БЕЗ входа на портал —
     * так картинку забирает бот RoketBot (команда «скрин <№>»).
     */
    public static final String SCREENS_FOLDER = "W2200_screens";

    /**
     * Корень веб-приложения (каталог, куда Main развёрнут в Tomcat):
     * передаётся сервлетом UploadScreenShot при старте —
     * getServletContext().getRealPath("/"). NULL — приложение развёрнуто
     * запакованным WAR-архивом без распаковки: скриншоты храним как
     * раньше (каталоги из servers_options).
     */
    private static volatile String WEBAPP_ROOT = null;

    /** Корень веб-приложения от сервлета UploadScreenShot (getRealPath). */
    public static void setWebappRoot(String root) {
        WEBAPP_ROOT = (root == null) ? null : root.trim();
    }

    /** Корень веб-приложения (null — не передан сервлетом). */
    public static String getWebappRoot() {
        return WEBAPP_ROOT;
    }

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
        String serial = nvl(data.get("Serial"));
        String dateTime = nvl(data.get("DateTime"));
        String serverTime = Utils.ServerDate.get();
        // Одна отправка клиента = одно alert-сообщение об установке, даже
        // если камер две: сообщения камер объединяются
        StringBuilder alertText = new StringBuilder();
        String alertLevel = null;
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
            String status = nvl(ch.get("Status")).toUpperCase();
            String alarm = nvl(ch.get("Alarm")).toUpperCase();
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
                // Детект событий для alert (смена статуса камеры / авария):
                // сравнение с последней записью той же камеры (кэш)
                String chamberAlert = detectChamberEvent(id, camNo, status, alarm,
                        nvl(ch.get("SetTemp")), nvl(ch.get("ActualTemp")));
                if (chamberAlert.length() > 0) {
                    if (alertText.length() > 0) {
                        alertText.append("; ");
                    }
                    alertText.append(chamberAlert);
                }
                // уровень всего сообщения: ошибка > предупреждение > инфо
                if ("ERROR".equals(alarm)) {
                    alertLevel = "error";
                } else if (alertLevel == null || (!"error".equals(alertLevel)
                        && ("WARNING".equals(alarm) || "STOP".equals(status)))) {
                    alertLevel = "WARNING".equals(alarm) ? "warning"
                            : ("STOP".equals(status) ? "warning" : alertLevel);
                }
            } catch (Throwable t) {
                // одна камера не записалась - остальные пишем дальше
                LogError log = new LogError();
                log.ErrorLog("W2200: не записана строка состояния камеры " + nvl(ch.get("Camera")) + ": " + t);
            }
        }
        // Смена статуса или авария камеры -> асинхронное сообщение в канал
        // ПСИ Rocket.Chat (alert-сервер RoketBot): сбой доставки не влияет
        // на запись w2200_status
        if (alertText.length() > 0 && alertLevel != null) {
            String source = "W2200 " + (serial.length() > 0 ? "(серийный " + serial + ")"
                    : (id.length() > 0 ? "(ID " + id + ")" : ""));
            AlertSender.sendInstallationMessage(alertLevel, source,
                    alertText.toString() + (ip.length() > 0 ? " (IP " + ip + ")" : ""));
        }
        return stored;
    }

    /**
     * События одной камеры для alert-сообщения: смена статуса STOP->RUN
     * («Установка запущена») / RUN->STOP («Установка остановлена») и
     * аварийные сигналы (Alarm WARNING/ERROR - температура).
     * Сравнение с последней записью камеры в кэше; при первом старте
     * сервера кэш подгружается из w2200_status (без alert о прошлом).
     *
     * @return текст события ("" - ничего интересного: статус не менялся,
     *         Alarm OK/пусто)
     */
    private String detectChamberEvent(String id, int camNo, String status, String alarm,
            String setTemp, String actualTemp) {
        String key = id + "|" + camNo;
        String last = LAST_STATUS.get(key);
        if (last == null) {
            loadStatusCache();
            last = LAST_STATUS.get(key);
        }
        LAST_STATUS.put(key, status);
        StringBuilder ev = new StringBuilder();
        if (last != null && !last.equals(status)) {
            if ("RUN".equals(status)) {
                ev.append("Установка запущена");
            } else if ("STOP".equals(status)) {
                ev.append("Установка остановлена");
            }
            ev.append(" (камера ").append(camNo);
            ev.append(", было ").append(last.toLowerCase()).append(")");
        }
        if ("WARNING".equals(alarm) || "ERROR".equals(alarm)) {
            if (ev.length() > 0) {
                ev.append("; ");
            }
            ev.append("WARNING".equals(alarm) ? "Предупреждение температуры"
                    : "Ошибка температуры");
            ev.append(" (камера ").append(camNo);
            if (setTemp.length() > 0 || actualTemp.length() > 0) {
                ev.append(", уставка ").append(setTemp.length() > 0 ? setTemp : "?");
                ev.append(", факт ").append(actualTemp.length() > 0 ? actualTemp : "?");
            }
            ev.append(")");
        }
        return ev.toString();
    }

    /**
     * Заполнение кэша последних статусов камер из w2200_status (один раз
     * после старта сервера): иначе после рестарта Main первое состояние
     * каждой камеры выглядело бы «событием», хотя смена была давно.
     */
    private static void loadStatusCache() {
        if (statusCacheLoaded) {
            return;
        }
        synchronized (LAST_STATUS) {
            if (statusCacheLoaded) {
                return;
            }
            try {
                // последняя строка каждой камеры: w2200Data.jsp читает те же
                // данные через GetElementsHashMapDesc - используем его
                GetElementsArray ge = new GetElementsArray("mySql", TABLE_STATUS);
                HashMap usl = new HashMap();
                usl.put("Sort", "ID");
                Vector rows = ge.GetElementsHashMapDesc(usl, null, 0, STATUS_CACHE_ROWS);
                if (rows != null) {
                    for (int i = 0; i < rows.size(); i++) {
                        Object r = rows.get(i);
                        if (!(r instanceof HashMap)) {
                            continue;
                        }
                        HashMap row = (HashMap) r;
                        String pid = nvl(row.get("Program_ID"));
                        String cam = nvl(row.get("Camera"));
                        if (pid.length() == 0 || cam.length() == 0) {
                            continue;
                        }
                        String key = pid + "|" + cam;
                        if (!LAST_STATUS.containsKey(key)) {
                            LAST_STATUS.put(key, nvl(row.get("Status")).toUpperCase());
                        }
                    }
                }
            } catch (Throwable ignore) {
                // БД недоступна - кэш останется пустым, при следующей
                // записи камер попытка повторится
                return;
            }
            statusCacheLoaded = true;
        }
    }
    /** Сколько последних строк w2200_status читать для первичного кэша. */
    private static final int STATUS_CACHE_ROWS = 500;

    /**
     * Сохранение скриншота: PNG на диск (папка W2200_screens в КОРНЕ
     * сервера — см. screensDirectory) + строка в w2200_screens.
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
     * Каталог записи скриншотов — ОСНОВНОЕ место: папка W2200_screens в
     * КОРНЕ сервера (корне веб-приложения Main, см. setWebappRoot).
     * Файл из неё доступен по HTTP напрямую
     * (http://сервер:порт/W2200_screens/<имя>) БЕЗ входа на портал.
     *
     * Корень недоступен (приложение развёрнуто запакованным WAR-архивом
     * без распаковки, getRealPath вернул null) -> прежняя цепочка
     * каталогов из servers_options (см. screensDirectoryLegacy):
     * именно так локально получалось «Server\W2200_screens» — подкаталог
     * каталога файлов синхронизации, относительный путь зависел от
     * рабочего каталога Tomcat.
     */
    public static String screensDirectory() {
        String root = getWebappRoot();
        if (root != null && root.length() > 0) {
            String clean = root.replaceAll("[\\\\/]+$", "");
            if (clean.length() > 0) {
                return clean + File.separator + SCREENS_FOLDER;
            }
        }
        return screensDirectoryLegacy();
    }

    /**
     * Прежняя цепочка каталогов скриншотов (когда корень веб-приложения
     * недоступен): W2200_SCREENS_DIRECTORY из servers_options ->
     * SYNC_FILES_DIRECTORY/W2200_screens -> относительная W2200_screens
     * (разрешается от рабочего каталога сервера).
     */
    private static String screensDirectoryLegacy() {
        try {
            HashMap dirs = NPK2ServerConstants.get_SERVER_DIRECTORY();
            if (dirs != null) {
                Object v = dirs.get("W2200_SCREENS_DIRECTORY");
                if (v != null && v.toString().trim().length() > 0) {
                    return v.toString().trim();
                }
                Object sync = dirs.get("SYNC_FILES_DIRECTORY");
                if (sync != null && sync.toString().trim().length() > 0) {
                    String clean = sync.toString().trim().replaceAll("[\\\\/]+$", "");
                    return clean + File.separator + SCREENS_FOLDER;
                }
            }
        } catch (Throwable ignore) {
        }
        return SCREENS_FOLDER;
    }

    /**
     * Все места, где при ЧТЕНИИ ищется файл скриншота (по порядку):
     * корень сервера (папка W2200_screens) + прежний каталог. Прежние
     * файлы («Server\W2200_screens» и др.) остаются доступными в портале
     * и через w2200Shot.jsp.
     */
    public static File[] screenSearchDirs() {
        java.util.ArrayList list = new java.util.ArrayList();
        addDir(list, screensDirectory());
        String legacy = screensDirectoryLegacy();
        if (!legacy.equals(screensDirectory())) {
            addDir(list, legacy);
        }
        File[] out = new File[list.size()];
        for (int i = 0; i < list.size(); i++) {
            out[i] = (File) list.get(i);
        }
        return out;
    }

    private static void addDir(java.util.ArrayList list, String dir) {
        if (dir == null || dir.trim().length() == 0) {
            return;
        }
        File d = new File(dir.trim());
        try {
            for (int i = 0; i < list.size(); i++) {
                if (((File) list.get(i)).getCanonicalPath().equals(
                        d.getCanonicalPath())) {
                    return;                                   // уже есть
                }
            }
        } catch (Throwable ignore) {
            // не удалось сравнить пути — добавляем как есть
        }
        list.add(d);
    }

    /**
     * Поиск файла скриншота по имени во всех местах хранения. Найденный
     * файл — с любого места (и из корня, и из прежних каталогов);
     * не найден — файл в ОСНОВНОМ месте (для сообщения об ошибке с
     * путём, куда сервер пишет).
     */
    public static File findScreenFile(String fileName) {
        String safe = new File(fileName == null ? "" : fileName).getName();
        File[] dirs = screenSearchDirs();
        for (int i = 0; i < dirs.length; i++) {
            File f = new File(dirs[i], safe);
            if (f.exists() && f.isFile()) {
                return f;
            }
        }
        return new File(dirs.length > 0 ? dirs[0] : new File("."), safe);
    }

    /** Каталоги поиска одним текстом — для сообщений об ошибке/диагностики. */
    public static String searchDirsText() {
        File[] dirs = screenSearchDirs();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dirs.length; i++) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(dirs[i].getAbsolutePath());
        }
        return sb.toString();
    }

    private static String nvl(Object o) {
        return o == null ? "" : o.toString().trim();
    }
}
