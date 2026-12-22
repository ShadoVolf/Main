/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Admin.DB.Sync.MSSQL;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Тесты реестра таймеров SyncLotTimer (защита от дублирования планировщиков
 * - утечка потоков/CPU при повторных нажатиях «Запуск синхронизации MSSQL»).
 * БЕЗ БД: проверяется только реестр/штатные методы, RunTimer не вызывается
 * (ему нужна БД для чтения synctablesrq).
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
}
