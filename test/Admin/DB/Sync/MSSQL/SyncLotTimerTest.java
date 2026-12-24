package Admin.DB.Sync.MSSQL;

import org.testng.annotations.Test;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

/**
 * Тесты реестра таймеров и команд остановки SyncLotTimer (БЕЗ сети и БД;
 * RunTimer не вызывается - ему нужна БД для чтения synctablesrq).
 *
 * Реестр планировщиков - защита от дублирования таймеров при повторных
 * нажатиях «Запуск синхронизации MSSQL».
 *
 * Реестр команд остановки (requestStop) - кнопка «Остановить» раньше писала
 * только Status=Stop в synctablesrq: останавливались только СЛЕДУЮЩИЕ запуски,
 * а текущий цикл десятков тысяч строк продолжал молотить ЦП до конца прогона.
 * Теперь writeSql/UpdateSql/DeleteSql проверяют флаг и выходят сразу.
 *
 * @author dima
 */
public class SyncLotTimerTest {

    @Test
    public void testRegistryIsEmptyByDefault() {
        assertEquals(0, SyncLotTimer.activeTimers());
    }

    @Test
    public void testShutdownAllIsSafeOnEmpty() {
        SyncLotTimer.shutdownAll();
        assertEquals(0, SyncLotTimer.activeTimers());
    }

    @Test
    public void stopFlagLifecycle() {
        String t = "ТестТаблица_" + System.nanoTime();
        assertFalse(SyncLotTimer.isStopRequested(t),
                "без команды остановки флаг должен отсутствовать");
        SyncLotTimer.requestStop(t);
        assertTrue(SyncLotTimer.isStopRequested(t),
                "после requestStop флаг должен быть установлен");
        SyncLotTimer.clearStop(t);
        assertFalse(SyncLotTimer.isStopRequested(t),
                "после clearStop флаг должен быть снят");
    }

    @Test
    public void unregisterClearsStopFlag() {
        String t = "ТестТаблица2_" + System.nanoTime();
        SyncLotTimer.requestStop(t);
        assertTrue(SyncLotTimer.isStopRequested(t));
        SyncLotTimer.unregister(t);
        assertFalse(SyncLotTimer.isStopRequested(t),
                "unregister снимает и команду остановки");
    }

    @Test
    public void unknownTableIsNotStopped() {
        assertFalse(SyncLotTimer.isStopRequested("НетТакойТаблицы_" + System.nanoTime()));
    }
}
