package Admin.DB.Sync.MSSQL;

import org.testng.annotations.Test;
import static org.testng.Assert.assertEquals;

/**
 * Тесты нормализации типа синхронизации (колонка Sync_Type таблицы
 * synctablesrq). Раньше SyncLotsRun.run делал
 * CurrentTable.get("Sync_Type").toString() без проверки на null:
 * у всех таблиц кроме LotRK колонка пуста (NULL) и каждый тик таймера
 * падал NullPointerException - синхронизация resonatorType_RQ,
 * nomeklatura_rk, msk_rk, Извещение не выполнялась никогда. Теперь
 * null/пусто = "" - штатный инкрементальный режим (не "Full", не "Add").
 * Тесты без сети и БД.
 *
 * @author dima
 */
public class SyncLotsSyncTypeTest {

    @Test
    public void nullMeansIncremental() {
        assertEquals(SyncLots.normalizeSyncType(null), "",
                "NULL Sync_Type = инкрементальный режим (пустая строка)");
    }

    @Test
    public void emptyMeansIncremental() {
        assertEquals(SyncLots.normalizeSyncType(""), "");
        assertEquals(SyncLots.normalizeSyncType("   "), "",
                "пробелы тоже дают пустой (инкрементальный) тип");
    }

    @Test
    public void fullAndAddAreKept() {
        assertEquals(SyncLots.normalizeSyncType("Full"), "Full");
        assertEquals(SyncLots.normalizeSyncType("Add"), "Add");
        assertEquals(SyncLots.normalizeSyncType(" Full "), "Full",
                "обрамляющие пробелы срезаются");
    }

    @Test
    public void unknownValueIsPassedThrough() {
        assertEquals(SyncLots.normalizeSyncType("SomeType"), "SomeType");
    }
}
