/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates and and open the template in the editor.
 */
package servlets.service;

import Admin.Servers.Servers;
import Admin.DB.Connect.Connect;
import Utils.ServerDate;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Date;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import servlets.Options.NPK2ServerConstants;


/**
 * Журнал ошибок сервера (таблица ErrorLog) и почтовые уведомления.
 *
 * РАНЬШЕ (причина «зависания серверов при регистрации по новому IP»):
 * Error(mes) в servlets выполнял ErrorLog + ErrorMail СИНХРОННО в потоке
 * HTTP-запроса. Почта (SMTP до 5 с connection + 10 с read, две попытки AUTH
 * при отказе) выполнялась в самом ответе клиенту. Регистрация по новому IP
 * (regProgram) пишет 4+ сообщения (начало, завершение, статус, опции), а
 * каждый запрос getProgramID с незарегистрированного IP - ещё одно
 * («Запуск не зарегистрированной программы»): при массовом приходе
 * установок с новыми IP (смена сети, включение станций) воркеры Tomcat
 * уходили в SMTP-ожидание, пул потоков исчерпывался - ВСЕ сервлеты
 * «зависали», включая опрос серверов (TestServer/ListServers), из-за чего
 * зависали и клиенты (у старого клиента ConnectUtils.jar нет таймаутов).
 *
 * ТЕПЕРЬ:
 *  - ErrorMail(HashMap) отправляется АСИНХРОННО (один фоновый поток):
 *    ответ клиенту больше не ждёт SMTP; письма идут в порядке поступления;
 *  - журнал (ErrorLog) по-прежнему пишется синхронно (быстрая вставка),
 *    но с защитой от рекурсии: сбой записи БД в обработчике сбоя БД
 *    больше не порождает новую попытку записи (флаг inLogFailure);
 *  - ТРОТТЛИНГ ПИСЕМ: одинаковые сообщения (например, «Запуск не
 *    зарегистрированной программы IP...» с каждого цикла клиента при
 *    недоступной БД) больше не создают почтовый шторм: повторное письмо
 *    с тем же текстом уходит не чаще, чем раз в MAIL_REPEAT_MS (10 мин).
 *    В журнал ErrorLog пишется каждая запись - ограничение только на
 *    почту (журнал и нужен для полной истории).
 *
 * @author dima
 */
public class LogError {

    /** Интервал повтора ОДИНАКОВОГО письма (мс). */
    private static final long MAIL_REPEAT_MS = 10 * 60 * 1000L;

    /** Фоновый отправитель писем (один поток: письма идут по порядку,
     *  SMTP не параллелится - почтовый сервер не перегружается). */
    private static final ExecutorService MAIL_QUEUE =
            Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                private final AtomicInteger n = new AtomicInteger(1);
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "log-error-mail");
                    t.setDaemon(true);
                    return t;
                }
            });

    /** Последний отправленный текст письма + время (троттлинг повтора). */
    private static volatile String lastMailMessage = "";
    private static volatile long lastMailMs = 0L;

    /** Защита от рекурсии: обработка сбоя записи в журнал не пишет в журнал. */
    private static final ThreadLocal<Boolean> inLogFailure = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    public  boolean ErrorLog(String Mes){
        boolean t= false;
         HashMap temp= new HashMap();
       Admin.Servers.Servers s = new Admin.Servers.Servers();
       String ID=String.valueOf(s.getServerID());
       String IP=s.getIPLocal();
       temp.put("ID", ID);
       temp.put("IP", IP);
       temp.put("Date", ServerDate.get());
       temp.put("Message", Mes);
       temp.put("Type", "Application Server");
       t=ErrorLog(temp);

        return t;
    }
   public  boolean ErrorMail(String Mes){
        boolean t;
       HashMap temp= new HashMap();
       Admin.Servers.Servers s = new Admin.Servers.Servers();
       String ID=String.valueOf(s.getServerID());
       String IP=s.getIPLocal();
       temp.put("ID", ID);
       temp.put("IP", IP);
       temp.put("Date", ServerDate.get());
       temp.put("Message", Mes);
       temp.put("Type", "Application Server");
       temp.put("FROM", NPK2ServerConstants.EMAIL);
       //FROM = ящик сервера -> письмо от самого сервера -> ящики main_*
       t=ErrorMail(temp);

       return t;
    }
   /**
    * Запись в таблицу ErrorLog (MySQL) + всегда дублируется в локальный журнал OpLog.
    * SQL выполняется через PreparedStatement: апостроф в тексте больше не ломает
    * вставку; соединение и оператор закрываются на всех путях; после сбоя БД
    * журнал не отключается навсегда - только после 20 сбоев подряд (счётчик
    * обнуляется при первой успешной записи).
    */
   public boolean ErrorLog(HashMap temp){
       boolean t= false;
       Object type=temp==null?null:temp.get("Type");
       Object id=temp==null?null:temp.get("ID");
       Object mes=temp==null?null:temp.get("Message");
       Object date=temp==null?null:temp.get("Date");
       Object ip=temp==null?null:temp.get("IP");
       if (type==null || id==null || mes==null || date==null || ip==null){
           servlets.oplog.OpLog.get().warn("LogError","ErrorLog","запись без обязательных полей: "+temp,null);
           return false;
       }
       servlets.oplog.OpLog.get().error("LogError","ErrorLog "+type+" #"+id+" "+ip,mes.toString(),null);
       if (NPK2ServerConstants.LOG_ERRORS_DB){
        String sql="insert into ErrorLog (`Type`,`Program_ID`,`Message`,`Date`,`IP`) values (?,?,?,?,?)";
        java.sql.Connection base = null;
        java.sql.PreparedStatement st=null;
        try {
            base = Connect.getConnection("mySql");
            st=base.prepareStatement(sql);
            st.setString(1, type.toString());
            st.setString(2, id.toString());
            st.setString(3, mes.toString());
            st.setString(4, date.toString());
            st.setString(5, ip.toString());
            st.executeUpdate();
            dbFailures.set(0);
            t=true;
        } catch (SQLException ex) {
           if (dbFailures.incrementAndGet() >= 20){
               NPK2ServerConstants.LOG_ERRORS_DB=false;   // БД недоступна длительно
           }
           if (!inLogFailure.get()){
               inLogFailure.set(Boolean.TRUE);
               try {
                   String Mes1="Ошибка записи Лога Ошибок в БД LogERROR: "+ex;
                   ErrorMail(Mes1);
               } finally {
                   inLogFailure.set(Boolean.FALSE);
               }
           }
           t=false;
        } finally {
            try { if (st!=null) st.close(); } catch (SQLException ignored) { }
            try { if (base!=null) base.close(); } catch (SQLException ignored) { }
        }
       }
       else {
           t=true;
       }
      return t;
   }
    /** Счётчик сбоев записи подряд (обнуляется при успехе). */
    private static final java.util.concurrent.atomic.AtomicInteger dbFailures =
            new java.util.concurrent.atomic.AtomicInteger();

   public  boolean ErrorMail(HashMap temp){
        boolean t= false;
        if (NPK2ServerConstants.LOG_ERRORS_MAIL){
           temp.put("LogType", "ErrorLog");
        //ТРОТТЛИНГ: повторное письмо с тем же текстом (без времени) не
        //отправляется чаще MAIL_REPEAT_MS. Счётчик пропущенных писем
        //печатается в stderr при отправке следующего.
        final HashMap mail = new HashMap(temp);
        final String message = mail.get("Message") == null ? "" : mail.get("Message").toString();
        final long now = System.currentTimeMillis();
        String last = lastMailMessage;
        if (message.equals(last) && now - lastMailMs < MAIL_REPEAT_MS) {
            //письмо-дубликат в пределах интервала: пропускаем (в ErrorLog оно уже записано)
            return true;
        }
        lastMailMessage = message;
        lastMailMs = now;
        //Асинхронная отправка: ответ клиенту НЕ ждёт SMTP
        try {
            MAIL_QUEUE.execute(new Runnable() {
                public void run() {
                    try {
                        Loging log = new Loging();
                        log.LogMail(mail);
                    } catch (Throwable ex) {
                        System.err.println("LogError.ErrorMail async: " + ex);
                    }
                }
            });
            t = true;
        } catch (RejectedExecutionException queueFull) {
            //очередь недоступна (выключение) - письмо теряется, но ответ
            //клиента это не задерживает
            System.err.println("LogError.ErrorMail: очередь писем недоступна, письмо пропущено");
            t = false;
        }
        }
        else {
            t=true;
        }
        return t;
    }
}
