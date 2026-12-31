/*
 * Проект Main (портал НПК-2). Тесты вспомогательных методов веб-просмотра маркировки.
 */
package servlets.marker.web;

import org.junit.Test;
import static org.junit.Assert.*;

public class MarkerWebTest {

    @Test
    public void jsonEscaping() {
        StringBuilder sb = new StringBuilder();
        MarkerWeb.json(sb, "a\"b\\c\n</script>&\u0001");
        assertEquals("\"a\\\"b\\\\c\\n\\u003c/script\\u003e\\u0026\\u0001\"", sb.toString());
        sb.setLength(0);
        MarkerWeb.json(sb, null);
        assertEquals("null", sb.toString());
        sb.setLength(0);
        MarkerWeb.json(sb, "");
        assertEquals("\"\"", sb.toString());
    }

    @Test
    public void likeEscaping() {
        assertEquals("a\\%b\\_c\\\\d", MarkerWeb.escapeLike("a%b_c\\d"));
        assertEquals("", MarkerWeb.escapeLike(""));
    }

    @Test
    public void imageTypes() {
        assertEquals("image/png", MarkerWeb.detectImageType(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 13, 10, 26, 10}));
        assertEquals("image/jpeg", MarkerWeb.detectImageType(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}));
        assertEquals("image/gif", MarkerWeb.detectImageType(new byte[]{'G', 'I', 'F', '8'}));
        assertEquals("image/bmp", MarkerWeb.detectImageType(new byte[]{'B', 'M', 0, 0}));
        assertEquals("application/octet-stream", MarkerWeb.detectImageType(new byte[]{1, 2, 3}));
        assertEquals("application/octet-stream", MarkerWeb.detectImageType(null));
        assertEquals("application/octet-stream", MarkerWeb.detectImageType(new byte[0]));
    }

    @Test
    public void paramsAndLimits() {
        assertEquals(50, MarkerWeb.parseInt("50", 10, 1, 1000));
        assertEquals(1, MarkerWeb.parseInt("0", 10, 1, 1000));
        assertEquals(1000, MarkerWeb.parseInt("99999", 10, 1, 1000));
        assertEquals(10, MarkerWeb.parseInt("abc", 10, 1, 1000));
        assertEquals("", MarkerWeb.param(null, "x"));
        assertEquals("", MarkerWeb.limitText(null, 10));
        assertEquals("abc", MarkerWeb.limitText("a\u0000b\tc", 10));
        assertEquals("abcde", MarkerWeb.limitText("abcdef", 5));
    }
}
