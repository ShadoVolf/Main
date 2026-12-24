package Admin.DB.Write;

import org.testng.annotations.Test;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

/**
 * Тесты SaveIntoBase.isNumericDateTypeName - классификация типов колонок
 * для замены пустого значения ('') на NULL при записи в MySQL strict.
 * Причина: "Data truncation: Incorrect integer value: '' for column
 * coordinator.lotrk.Count" при синхронизации заказы1с_новые - NULL из MSSQL
 * превращался в '' и строка не переносилась (MySQL strict отвергает '',
 * MSSQL принимал молча как 0). Тесты без сети и БД (TestNG - JUnit-классы
 * данным suite не запускаются).
 *
 * @author dima
 */
public class SaveIntoBaseTest {

    @Test
    public void numericTypesAreNumericDate() {
        String[] types = {"INT", "int", "BIGINT", "INT UNSIGNED", "TINYINT",
            "SMALLINT", "MEDIUMINT", "DECIMAL(10,2)", "NUMERIC", "DOUBLE",
            "float", "REAL", "bigint unsigned"};
        for (String t : types) {
            assertTrue(SaveIntoBase.isNumericDateTypeName(t), "ожидался числовой тип: " + t);
        }
    }

    @Test
    public void dateTimeTypesAreNumericDate() {
        String[] types = {"DATE", "DATETIME", "TIMESTAMP", "TIME", "datetime2", "YEAR"};
        for (String t : types) {
            assertTrue(SaveIntoBase.isNumericDateTypeName(t), "ожидался датовый тип: " + t);
        }
    }

    @Test
    public void charAndOtherTypesAreNotNumericDate() {
        String[] types = {null, "", "VARCHAR", "CHAR(10)", "TEXT", "LONGTEXT",
            "ENUM", "SET", "BIT", "BLOB", "VARCHAR(255) CHARACTER SET utf8"};
        for (String t : types) {
            assertFalse(SaveIntoBase.isNumericDateTypeName(t), "не числовой/датовый тип: " + t);
        }
    }
}
