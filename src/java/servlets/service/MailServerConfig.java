/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates.
 * and open the template in the editor.
 */
package servlets.service;

import Admin.DB.Read.GetElementsArray;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Properties;
import servlets.Options.NPK2ServerConstants;

/**
 * Настройка работы с почтовым сервером (P Mail Server).
 *
 * IP/Port/Login/Password/Domain почтового сервера берутся из той же таблицы
 * ServerList, что и настройки mySql/Aplication серверов (Type='Mail',
 * Online='1'), и кэшируются в локальном файле config (MAIL_CONFIG_FILE,
 * каталог приложения). Если при старте нет соединения с БД, настройки
 * берутся из этого файла; при отсутствии файла используется резерв из
 * NPK2ServerConstants. Логика выбора сервера - как у mySql/Aplication
 * серверов (Servers.listServers / getActiveServer), т.е. приоритет Active.
 *
 * @author dima
 */
public class MailServerConfig {

    //Ключи config-файла
    public static final String KEY_IP = "IP";
    public static final String KEY_PORT = "Port";
    public static final String KEY_LOGIN = "Login";
    public static final String KEY_PASSWORD = "Password";
    public static final String KEY_DOMAIN = "Domain";
    public static final String[] CONFIG_KEYS = {KEY_IP, KEY_PORT, KEY_LOGIN, KEY_PASSWORD, KEY_DOMAIN};

    //Состояние: удалось ли прочитать настройки из БД при последнем чтении
    private static boolean dbAvailable = false;
    private static boolean loaded = false;
    //Если при первом обращении БД была недоступна, настройки из неё читаются
    //повторно с этим интервалом (чтобы IP обновился при восстановлении БД
    //без перезапуска сервера приложений)
    private static final long RETRY_INTERVAL_MS = 60000;
    private static long lastAttempt = 0;
    private static final Object LOCK = new Object();

    /**
     * Загружает настройки почтового сервера: БД -> config-файл -> резерв.
     * При недоступной БД в момент первого обращения работает от config-файла,
     * но раз в RETRY_INTERVAL_MS пробует БД снова. Синхронизировано, чтобы
     * несколько потоков (сервлеты, таймеры) не перезаписали друг друга.
     *
     * @return HashMap с ключами IP, Port, Login, Password, Domain
     */
    public static HashMap<String, String> get() {
        synchronized (LOCK) {
            if (!loaded) {
                loadFromDB();
                if (!dbAvailable) {
                    //Нет соединения с БД - берём сохранённый config
                    loadFromFile();
                    applyToConstants();
                    loaded = true;
                    lastAttempt = System.currentTimeMillis();
                }
                else {
                    applyToConstants();
                    loaded = true;
                }
            }
            else if (!dbAvailable && System.currentTimeMillis() - lastAttempt >= RETRY_INTERVAL_MS) {
                //БД была недоступна: периодическая повторная попытка
                loadFromDB();
                lastAttempt = System.currentTimeMillis();
                if (dbAvailable) {
                    saveToFile();
                    applyToConstants();
                }
            }
        }
        HashMap<String, String> result = new HashMap<String, String>();
        result.put(KEY_IP, NPK2ServerConstants.MAIL_SERVER_IP);
        result.put(KEY_PORT, NPK2ServerConstants.MAIL_SERVER_PORT);
        result.put(KEY_LOGIN, NPK2ServerConstants.MAIL_SENDER_LOGIN);
        result.put(KEY_PASSWORD, NPK2ServerConstants.MAIL_SENDER_PASSWORD);
        result.put(KEY_DOMAIN, NPK2ServerConstants.MAIL_DOMAIN);
        return result;
    }

    /**
     * Принудительная перезагрузка настроек при следующем обращении.
     */
    public static void reload() {
        synchronized (LOCK) {
            loaded = false;
        }
    }

    /**
     * Читает активный сервер Type='Mail' из ServerList (Active='1' Online='1').
     * При наличии нескольких активных берётся первый по Sort, как у mySql.
     * При успешном чтении копирует данные в file-config и константы.
     */
    private static void loadFromDB() {
        try {
            //Та же таблица, что для mysql и application серверов; логика выбора та же
            GetElementsArray t = new GetElementsArray("mySql", "ServerList");
            HashMap usl = new HashMap();
            usl.put("Type", "Mail");
            usl.put("Online", "1");
            usl.put("Active", "1");
            //GetArray использует значение Sort как имя колонки ORDER BY,
            //поэтому сортируем по существующей колонке ID
            usl.put("Sort", "ID");
            usl.put("SortWay", "ASC");
            ArrayList rows = t.GetArray(usl, null, 0, 0);
            if (!rows.isEmpty()) {
                HashMap row = (HashMap) rows.get(0);
                String ip = row.get("IP") == null ? null : row.get("IP").toString().trim();
                if (ip != null && !ip.isEmpty()) {
                    NPK2ServerConstants.MAIL_SERVER_IP = ip;
                    String port = row.get("Port") == null ? "" : row.get("Port").toString().trim();
                    if (!port.isEmpty()) {
                        NPK2ServerConstants.MAIL_SERVER_PORT = port;
                    }
                    //Login/Password/Domain опциональны в ServerList; пустые не перезаписывают
                    String login = row.get("Login") == null ? "" : row.get("Login").toString().trim();
                    if (!login.isEmpty()) {
                        NPK2ServerConstants.MAIL_SENDER_LOGIN = login;
                    }
                    String password = row.get("Password") == null ? "" : row.get("Password").toString().trim();
                    if (!password.isEmpty()) {
                        NPK2ServerConstants.MAIL_SENDER_PASSWORD = password;
                    }
                    String domain = row.get("Domain") == null ? "" : row.get("Domain").toString().trim();
                    if (!domain.isEmpty()) {
                        NPK2ServerConstants.MAIL_DOMAIN = domain;
                        NPK2ServerConstants.EMAIL = NPK2ServerConstants.MAIL_SENDER_LOGIN + "@" + domain;
                    }
                    dbAvailable = true;
                    saveToFile();
                }
            }
        } catch (Exception ex) {
            //Нет соединения с БД (или таблица не найдена) - остаёмся на config-файле
            dbAvailable = false;
        }
    }

    /**
     * Читает сохранённый config-файл (mail_server.config в каталоге приложения).
     */
    private static void loadFromFile() {
        File f = configFile();
        if (!f.exists()) {
            return;
        }
        Properties props = new Properties();
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            props.load(new java.io.InputStreamReader(fis, "UTF-8"));
        } catch (IOException ex) {
            return;
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (IOException ex) {
                }
            }
        }
        String ip = props.getProperty(KEY_IP, "").trim();
        if (!ip.isEmpty()) {
            NPK2ServerConstants.MAIL_SERVER_IP = ip;
        }
        String port = props.getProperty(KEY_PORT, "").trim();
        if (!port.isEmpty()) {
            NPK2ServerConstants.MAIL_SERVER_PORT = port;
        }
        String login = props.getProperty(KEY_LOGIN, "").trim();
        if (!login.isEmpty()) {
            NPK2ServerConstants.MAIL_SENDER_LOGIN = login;
        }
        String password = props.getProperty(KEY_PASSWORD, "").trim();
        if (!password.isEmpty()) {
            NPK2ServerConstants.MAIL_SENDER_PASSWORD = password;
        }
        String domain = props.getProperty(KEY_DOMAIN, "").trim();
        if (!domain.isEmpty()) {
            NPK2ServerConstants.MAIL_DOMAIN = domain;
        }
    }

    /**
     * Сохраняет актуальные настройки в config-файл (создаёт при отсутствии).
     * Ошибки записи не прерывают работу: config - только кэш.
     */
    private static void saveToFile() {
        File f = configFile();
        Properties props = new Properties();
        props.setProperty(KEY_IP, NPK2ServerConstants.MAIL_SERVER_IP);
        props.setProperty(KEY_PORT, NPK2ServerConstants.MAIL_SERVER_PORT);
        props.setProperty(KEY_LOGIN, NPK2ServerConstants.MAIL_SENDER_LOGIN);
        props.setProperty(KEY_PASSWORD, NPK2ServerConstants.MAIL_SENDER_PASSWORD);
        props.setProperty(KEY_DOMAIN, NPK2ServerConstants.MAIL_DOMAIN);
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(f);
            props.store(new java.io.OutputStreamWriter(fos, "UTF-8"), "P Mail Server settings (cache of ServerList Type='Mail')");
        } catch (IOException ex) {
            //Кэш не записался - не критично
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException ex) {
                }
            }
        }
    }

    /**
     * Файл config: mail_server.config в рабочем каталоге приложения
     * (для Tomcat - bin/ или корень приложения, задаётся через MAIL_CONFIG_FILE).
     */
    private static File configFile() {
        return new File(NPK2ServerConstants.MAIL_CONFIG_FILE);
    }

    private static void applyToConstants() {
        //EMAIL всегда соответствует домену и ящику-отправителю
        NPK2ServerConstants.EMAIL = NPK2ServerConstants.MAIL_SENDER_LOGIN + "@" + NPK2ServerConstants.MAIL_DOMAIN;
    }

    /**
     * Успешно ли прочитаны настройки из БД при последнем load
     * (false - работаем от config-файла/резерва).
     */
    public static boolean isDbAvailable() {
        get();
        return dbAvailable;
    }
}
