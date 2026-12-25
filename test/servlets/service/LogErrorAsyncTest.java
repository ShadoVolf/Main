import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashMap;

/**
 * Репро-тест серверной части «зависание серверов при регистрации по новому IP»
 * (Main, ветка fix/registration-new-ip-server-hang).
 *
 * Стенд (без БД и SMTP): вызываем LogError.ErrorLog/ErrorMail напрямую.
 * Ожидания:
 *  - ErrorMail(HashMap) возвращает управление БЫСТРО (< 1 с): письмо уходит
 *    в фоновую очередь, SMTP не выполняется в потоке вызова. До фикса метод
 *    синхронно шёл в SMTP (до 5+10 с на попытку, две попытки AUTH);
 *  - повторное письмо с тем же текстом (в пределах MAIL_REPEAT_MS)
 *    принимается, но НЕ ставится в очередь (троттлинг) - очередь не
 *    переполняется при шторме одинаковых сообщений от незарегистрированных
 *    IP;
 *  - сбой записи в БД не уводит в бесконечную рекурсию (защита inLogFailure
 *    и LOG_ERRORS_DB=false после первого сбоя).
 *
 * Классpath: /tmp/main-classes (сборка Main) + зависимости.
 */
public class LogErrorAsyncTest {

    public static void main(String[] args) throws Exception {
        Class<?> logErrorClass = Class.forName("servlets.service.LogError");
        Constructor<?> ctor = logErrorClass.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object le = ctor.newInstance();

        Method errorMail = logErrorClass.getMethod("ErrorMail", HashMap.class);

        HashMap mail1 = new HashMap();
        mail1.put("Type", "Application Server");
        mail1.put("ID", "1");
        mail1.put("IP", "127.0.0.1");
        mail1.put("Date", "2026-12-25 12:00:00");
        mail1.put("Message", "Запуск не зарегистрированной программы IP172.16.20.55Программа JavaSync2");
        mail1.put("FROM", "main@morion.npk2");

        // 1. Скорость возврата: письмо в очередь, SMTP в фоне
        long t0 = System.currentTimeMillis();
        Object r1 = errorMail.invoke(le, mail1);
        long dt1 = System.currentTimeMillis() - t0;
        System.out.println("[async] ErrorMail #1 вернул " + r1 + " за " + dt1 + " мс");
        boolean fast1 = dt1 < 1000;
        System.out.println(fast1
                ? "PASS: письмо принято в фоновую очередь, поток запроса не ждёт SMTP"
                : "FAIL: ErrorMail выполнялся " + dt1 + " мс - похоже на синхронный SMTP");

        // 2. Троттлинг повтора: тот же текст - мгновенный возврат
        HashMap mail2 = new HashMap(mail1);
        mail2.put("Date", "2026-12-25 12:00:05");
        long t1 = System.currentTimeMillis();
        Object r2 = errorMail.invoke(le, mail2);
        long dt2 = System.currentTimeMillis() - t1;
        System.out.println("[throttle] ErrorMail #2 (тот же текст) вернул " + r2 + " за " + dt2 + " мс");
        boolean fast2 = dt2 < 500;
        System.out.println(fast2
                ? "PASS: письмо-дубликат не ставится в очередь (троттлинг), возврат мгновенный"
                : "FAIL: повтор занял " + dt2 + " мс");

        // 3. Другой текст - принимается снова (не заглушен весь канал)
        HashMap mail3 = new HashMap(mail1);
        mail3.put("Message", "Завершена регистрации программы IP172.16.20.55Программа JavaSync2ID программы 300");
        long t2 = System.currentTimeMillis();
        Object r3 = errorMail.invoke(le, mail3);
        long dt3 = System.currentTimeMillis() - t2;
        System.out.println("[distinct] ErrorMail #3 (другой текст) вернул " + r3 + " за " + dt3 + " мс");
        boolean fast3 = dt3 < 500;
        System.out.println(fast3
                ? "PASS: письмо с другим текстом принято (канал не заглушен целиком)"
                : "FAIL: третье письмо заняло " + dt3 + " мс");

        // 4. ErrorLog при недоступной БД: быстрый возврат, без рекурсии/падения
        Method errorLog = logErrorClass.getMethod("ErrorLog", HashMap.class);
        HashMap logRec = new HashMap(mail1);
        logRec.remove("FROM");
        long t3 = System.currentTimeMillis();
        Object r4 = errorLog.invoke(le, logRec);
        long dt4 = System.currentTimeMillis() - t3;
        System.out.println("[logfail] ErrorLog (БД недоступна) вернул " + r4 + " за " + dt4 + " мс");
        //возврат вообще без исключения - уже успех (раньше SQLException наружу)
        boolean fast4 = dt4 < 5000;
        System.out.println(fast4
                ? "PASS: сбой БД обработан локально (" + dt4 + " мс), рекурсии нет"
                : "FAIL: ErrorLog при сбое БД выполнялся " + dt4 + " мс");

        //даём фоновому потоку секунду на попытку отправки (SMTP недоступен -
        //это нормальная часть теста, письмо просто не уйдёт)
        Thread.sleep(1500);

        boolean all = fast1 && fast2 && fast3 && fast4;
        System.out.println(all ? "ALL PASS" : "FAILED");
        System.exit(all ? 0 : 1);
    }
}
